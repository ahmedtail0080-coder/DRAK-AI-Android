#!/usr/bin/env python3
"""Run a synthetic-phone CPU smoke inference against the Egyptian ONNX graph.

This verifies graph execution and waveform output only. It does not test Arabic
text normalization, Cairene G2P, Dizione, or whether the synthetic phones form a
natural Egyptian word or sentence.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path
from typing import Any

SAMPLE_RATE_HZ = 24_000
TOKEN_IDS = [1, 12, 44, 2]  # BOS, /b/, /a/, EOS — synthetic phone smoke sequence
STRESS_IDS = [0, 0, 0, 0]
VOICE_IDS = (0, 1)  # checkpoint order: male, female


def run_smoke(session: Any, np: Any) -> dict[str, Any]:
    input_meta = {item.name: item for item in session.get_inputs()}
    output_meta = {item.name: item for item in session.get_outputs()}
    expected_inputs = {"tokens", "stress", "voice", "speed"}
    expected_outputs = {"audio", "durations"}
    if set(input_meta) != expected_inputs:
        raise RuntimeError(f"unexpected ONNX inputs: {sorted(input_meta)}")
    if set(output_meta) != expected_outputs:
        raise RuntimeError(f"unexpected ONNX outputs: {sorted(output_meta)}")

    for name in ("tokens", "stress", "voice"):
        if input_meta[name].type != "tensor(int64)":
            raise RuntimeError(f"{name} must be tensor(int64), got {input_meta[name].type}")
    if input_meta["speed"].type != "tensor(float)":
        raise RuntimeError(f"speed must be tensor(float), got {input_meta['speed'].type}")

    token_array = np.asarray([TOKEN_IDS], dtype=np.int64)
    stress_array = np.asarray([STRESS_IDS], dtype=np.int64)
    results = []
    for voice_id in VOICE_IDS:
        feeds = {
            "tokens": token_array,
            "stress": stress_array,
            "voice": np.asarray([voice_id], dtype=np.int64),
            "speed": np.asarray([1.0], dtype=np.float32),
        }
        audio, durations = session.run(["audio", "durations"], feeds)
        if audio.dtype != np.float32 or audio.ndim != 2 or audio.shape[0] != 1:
            raise RuntimeError(f"voice {voice_id}: invalid audio shape/type {audio.shape}/{audio.dtype}")
        if durations.dtype != np.int64 or durations.shape != (1, len(TOKEN_IDS)):
            raise RuntimeError(f"voice {voice_id}: invalid durations shape/type {durations.shape}/{durations.dtype}")
        if audio.shape[1] == 0 or not np.isfinite(audio).all():
            raise RuntimeError(f"voice {voice_id}: waveform is empty or contains non-finite samples")
        if (durations < 0).any():
            raise RuntimeError(f"voice {voice_id}: negative token duration detected")
        peak = float(np.max(np.abs(audio)))
        rms = float(np.sqrt(np.mean(np.square(audio, dtype=np.float64))))
        if peak <= 0.0 or not np.isfinite(rms):
            raise RuntimeError(f"voice {voice_id}: waveform has no valid energy")
        results.append({
            "voice_id": voice_id,
            "voice_name": "male" if voice_id == 0 else "female",
            "audio_shape": list(audio.shape),
            "audio_dtype": str(audio.dtype),
            "audio_samples": int(audio.shape[1]),
            "audio_seconds": round(float(audio.shape[1]) / SAMPLE_RATE_HZ, 6),
            "audio_peak_abs": peak,
            "audio_rms": rms,
            "duration_shape": list(durations.shape),
            "duration_values": [int(value) for value in durations[0]],
        })
    return {
        "inference_executed": True,
        "provider": "CPUExecutionProvider",
        "sample_rate_hz": SAMPLE_RATE_HZ,
        "synthetic_token_ids": TOKEN_IDS,
        "stress_ids": STRESS_IDS,
        "voices": results,
        "boundary": "Synthetic phone smoke only; no raw-text frontend or speech-quality validation.",
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model", required=True, type=Path)
    parser.add_argument("--report", required=True, type=Path)
    args = parser.parse_args(argv)
    try:
        import numpy as np
        import onnxruntime as ort
    except ImportError as exc:
        raise SystemExit("Install numpy and onnxruntime to run the ONNX smoke inference") from exc

    options = ort.SessionOptions()
    options.intra_op_num_threads = 1
    session = ort.InferenceSession(
        str(args.model), sess_options=options, providers=["CPUExecutionProvider"]
    )
    if "CPUExecutionProvider" not in session.get_providers():
        raise RuntimeError("ONNX Runtime did not activate CPUExecutionProvider")
    report = run_smoke(session, np)
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.report.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
