#!/usr/bin/env python3
"""Strictly load the official PyTorch checkpoint and compare it with the pinned ONNX graph.

This verifies provenance, the upstream strict state-dict loader, parameter count, real text
phonemization, and PyTorch-vs-ONNX inference parity. It does not train or fine-tune weights.
"""
from __future__ import annotations

import argparse
import importlib.util
import json
import math
import os
from pathlib import Path
import sys
from typing import Any

import numpy as np
import onnxruntime as ort
import torch

EXPECTED_PARAMETERS = 5_731_159
EXPECTED_VOICES = ["arzcs_male", "arzcs_female"]
DEFAULT_TEXTS = [
    "صباح الخير يا جماعة، عاملين إيه النهارده؟",
    "الـ meeting بتاع الـ team هيبقى على Zoom.",
]


def _load_export_module(code_root: Path):
    path = code_root / "export_neural_onnx.py"
    spec = importlib.util.spec_from_file_location("drak_export_neural_onnx", path)
    if spec is None or spec.loader is None:
        raise RuntimeError(f"cannot import official ONNX exporter from {path}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def compare_checkpoint(
    checkpoint: Path,
    onnx_path: Path,
    reference_root: Path,
    output: Path,
    *,
    texts: list[str] | None = None,
) -> dict[str, Any]:
    checkpoint = checkpoint.resolve(strict=True)
    onnx_path = onnx_path.resolve(strict=True)
    reference_root = reference_root.resolve(strict=True)
    code_root = reference_root / "code"
    if not (code_root / "tiny_voca_neural.py").is_file():
        raise RuntimeError(f"pinned tiny-voca source is missing under {reference_root}")

    if str(code_root) not in sys.path:
        sys.path.insert(0, str(code_root))

    # Both environment variables must exist before importing tiny_voca.text.
    espeak_root = os.environ.get("ARZ_ESPEAK_ROOT")
    dizione_data = os.environ.get("DIZIONE_DATA")
    if not espeak_root or not Path(espeak_root).is_dir():
        raise RuntimeError("ARZ_ESPEAK_ROOT must point to the built pinned Cairene eSpeak tree")
    if not dizione_data or not Path(dizione_data).is_dir():
        raise RuntimeError("DIZIONE_DATA must point to the pinned phonemizer directory")

    import tiny_voca_neural as tvn
    from tiny_voca.text import phonemize

    # Official loader checks architecture, format version, frontend fingerprint and strict=True keys.
    model = tvn.load(str(checkpoint), device="cpu", check_frontend=True)
    parameter_count = sum(parameter.numel() for parameter in model.parameters())
    if parameter_count != EXPECTED_PARAMETERS:
        raise RuntimeError(
            f"parameter-count mismatch: expected {EXPECTED_PARAMETERS}, received {parameter_count}"
        )
    if list(model.config.speakers) != EXPECTED_VOICES:
        raise RuntimeError(f"speaker order mismatch: {list(model.config.speakers)}")

    exporter = _load_export_module(code_root)
    export_model = exporter.ExportableNeural(model).eval()
    session = ort.InferenceSession(str(onnx_path), providers=["CPUExecutionProvider"])
    ort_inputs = {item.name: item for item in session.get_inputs()}
    required_inputs = {"tokens", "stress", "voice", "speed"}
    if set(ort_inputs) != required_inputs:
        raise RuntimeError(f"ONNX input contract mismatch: {sorted(ort_inputs)}")

    records = []
    for text in (texts or DEFAULT_TEXTS):
        phones = phonemize(text)
        token_ids = list(phones.ids)
        stress_ids = list(phones.stress)
        if not token_ids or len(token_ids) != len(stress_ids):
            raise RuntimeError("pinned G2P produced empty or misaligned token/stress arrays")
        if any(not 0 <= token < 84 for token in token_ids):
            raise RuntimeError("pinned G2P produced token ID outside the 84-symbol checkpoint inventory")
        if any(value not in (0, 1, 2) for value in stress_ids):
            raise RuntimeError("pinned G2P produced invalid stress ID")
        if phones.unknown:
            raise RuntimeError(f"pinned G2P produced unknown phones: {phones.unknown}")

        tokens = torch.tensor([token_ids], dtype=torch.int64)
        stress = torch.tensor([stress_ids], dtype=torch.int64)
        speed = torch.tensor([1.0], dtype=torch.float32)
        for voice_index, voice_name in enumerate(EXPECTED_VOICES):
            voice = torch.tensor([voice_index], dtype=torch.int64)
            with torch.inference_mode():
                torch_audio, torch_durations = export_model(tokens, stress, voice, speed)
            ort_audio, ort_durations = session.run(None, {
                "tokens": tokens.numpy(),
                "stress": stress.numpy(),
                "voice": voice.numpy(),
                "speed": speed.numpy(),
            })
            reference = torch_audio[0].detach().cpu().numpy().astype(np.float64)
            actual = ort_audio[0].astype(np.float64)
            if reference.shape != actual.shape:
                raise RuntimeError(
                    f"PyTorch/ONNX waveform shape mismatch for {voice_name}: {reference.shape} vs {actual.shape}"
                )
            if not np.isfinite(reference).all() or not np.isfinite(actual).all():
                raise RuntimeError(f"non-finite waveform for {voice_name}")
            if float(np.max(np.abs(actual))) <= 1e-5:
                raise RuntimeError(f"silent ONNX waveform for {voice_name}")
            torch_d = torch_durations[0].detach().cpu().numpy()
            ort_d = ort_durations[0]
            durations_equal = bool(np.array_equal(torch_d, ort_d))
            if not durations_equal:
                raise RuntimeError(f"PyTorch/ONNX duration mismatch for {voice_name}")
            difference = reference - actual
            max_abs = float(np.max(np.abs(difference))) if difference.size else 0.0
            rmse = float(np.sqrt(np.mean(difference ** 2))) if difference.size else 0.0
            signal_energy = float(np.sum(reference ** 2))
            error_energy = float(np.sum(difference ** 2))
            snr_db = 10.0 * math.log10(signal_energy / max(error_energy, 1e-30))
            # The official exporter documents ~99.8 dB on its reference smoke.
            if max_abs > 1e-3 or snr_db < 50.0:
                raise RuntimeError(
                    f"PyTorch/ONNX parity below gate for {voice_name}: max_abs={max_abs:.6g}, SNR={snr_db:.2f} dB"
                )
            records.append({
                "text": text,
                "voice": voice_name,
                "voice_index": voice_index,
                "tokens": len(token_ids),
                "samples": int(actual.size),
                "seconds": round(actual.size / 24000.0, 4),
                "durations_equal": durations_equal,
                "max_abs_error": max_abs,
                "rmse": rmse,
                "snr_db": round(snr_db, 3),
            })

    report = {
        "status": "passed",
        "checkpoint": checkpoint.name,
        "checkpoint_bytes": checkpoint.stat().st_size,
        "pytorch_version": torch.__version__,
        "onnxruntime_version": ort.__version__,
        "architecture": tvn.ARCHITECTURE,
        "parameters": parameter_count,
        "speakers": list(model.config.speakers),
        "frontend_fingerprint": tvn.frontend_fingerprint(),
        "texts_tested": len(texts or DEFAULT_TEXTS),
        "comparisons": records,
        "training_performed": False,
        "app_integrated": False,
        "quality_claim": "inference parity only; no naturalness or OPPO A3s claim",
    }
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return report


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--checkpoint", type=Path, required=True)
    parser.add_argument("--onnx", type=Path, required=True)
    parser.add_argument("--reference-root", type=Path, required=True)
    parser.add_argument("--report", type=Path, required=True)
    args = parser.parse_args(argv)
    try:
        report = compare_checkpoint(args.checkpoint, args.onnx, args.reference_root, args.report)
    except Exception as exc:
        print(f"CHECKPOINT_VERIFY_FAILED: {type(exc).__name__}: {exc}", file=sys.stderr)
        return 2
    print(json.dumps(report, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
