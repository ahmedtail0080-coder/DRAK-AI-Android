#!/usr/bin/env python3
"""Render WAV samples from the pinned Egyptian ONNX model for the owner reference sentences.

Inputs are the verified token_ids and stress_ids stored in the reference fixture (produced by the
Kotlin-parity frontend), so no G2P runs here. Voices are the checkpoint's own IDs (0 male, 1 female).
No owner voice, no cloning, no effects: the model output is written as-is (float -> 16-bit PCM, 24 kHz mono).

This checks that the pinned model produces audible, finite speech for real Egyptian token sequences.
It does NOT prove naturalness, pronunciation quality or dialect accuracy; those need a listening review.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import wave
from pathlib import Path
from typing import Any

SAMPLE_RATE_HZ = 24_000
VOICES = {"male": 0, "female": 1}
EXPECTED_SHA256 = "f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64"
FIXTURE = Path(__file__).resolve().parents[2] / "app/src/test/resources/egyptian_owner_sentences_reference_lexicon_on.json"
SUPPORTED_IDS = ("OWN01", "OWN02")  # OWN03 contains English; it stays unsupported by design


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def load_fixture(path: Path = FIXTURE) -> list[dict[str, Any]]:
    data = json.loads(path.read_text(encoding="utf-8"))
    items = data if isinstance(data, list) else data.get("sentences", data.get("items", []))
    selected = [item for item in items if item.get("id") in SUPPORTED_IDS]
    for item in selected:
        if len(item["ids"]) != len(item["stress"]) or not item["ids"]:
            raise ValueError(f"{item['id']}: ids and stress are not aligned")
    return selected


def synthesize(session: Any, ids: list[int], stress: list[int], voice: int, speed: float = 1.0) -> Any:
    import numpy as np

    audio, durations = session.run(
        ["audio", "durations"],
        {
            "tokens": np.asarray([ids], dtype=np.int64),
            "stress": np.asarray([stress], dtype=np.int64),
            "voice": np.asarray([voice], dtype=np.int64),
            "speed": np.asarray([speed], dtype=np.float32),
        },
    )
    return np.asarray(audio[0], dtype=np.float32), np.asarray(durations[0], dtype=np.int64)


def measure(samples: Any) -> dict[str, Any]:
    import numpy as np

    finite = bool(np.all(np.isfinite(samples)))
    x = np.nan_to_num(samples)
    frame = SAMPLE_RATE_HZ // 50  # 20 ms
    n_frames = len(x) // frame
    rms = np.sqrt(np.mean(x[: n_frames * frame].reshape(n_frames, frame) ** 2, axis=1) + 1e-12)
    db = 20 * np.log10(rms)
    silent = db < -45.0
    lead = int(np.argmax(~silent)) if (~silent).any() else n_frames
    trail = int(np.argmax(~silent[::-1])) if (~silent).any() else n_frames
    runs, best, cur = 0, 0, 0
    for s in silent[lead: n_frames - trail]:
        cur = cur + 1 if s else 0
        best = max(best, cur)
    peak = float(np.max(np.abs(x))) if len(x) else 0.0
    return {
        "samples": int(len(x)),
        "duration_s": round(len(x) / SAMPLE_RATE_HZ, 3),
        "finite": finite,
        "peak": round(peak, 4),
        "peak_dbfs": round(20 * np.log10(peak + 1e-12), 2),
        "rms_dbfs": round(float(20 * np.log10(np.sqrt(np.mean(x ** 2)) + 1e-12)), 2),
        "clipped_samples": int(np.sum(np.abs(x) >= 0.999)),
        "lead_silence_s": round(lead * 0.02, 3),
        "trail_silence_s": round(trail * 0.02, 3),
        "longest_internal_silence_s": round(best * 0.02, 3),
    }


def write_wav(path: Path, samples: Any) -> None:
    import numpy as np

    pcm = (np.clip(np.nan_to_num(samples), -1.0, 1.0) * 32767).astype("<i2")
    with wave.open(str(path), "wb") as handle:
        handle.setnchannels(1)
        handle.setsampwidth(2)
        handle.setframerate(SAMPLE_RATE_HZ)
        handle.writeframes(pcm.tobytes())


def render(model: Path, out_dir: Path, manifest_path: Path) -> dict[str, Any]:
    import onnxruntime as ort

    digest = sha256_file(model)
    if digest != EXPECTED_SHA256:
        raise SystemExit(f"model hash mismatch: {digest}")
    session = ort.InferenceSession(str(model), providers=["CPUExecutionProvider"])
    out_dir.mkdir(parents=True, exist_ok=True)
    rows = []
    for item in load_fixture():
        for voice_name, voice_id in VOICES.items():
            samples, durations = synthesize(session, item["ids"], item["stress"], voice_id)
            wav = out_dir / f"{item['id']}_{voice_name}.wav"
            write_wav(wav, samples)
            row = {"id": item["id"], "voice": voice_name, "voice_id": voice_id, "tokens": len(item["ids"]),
                   "duration_sum_frames": int(durations.sum()), "wav_sha256": sha256_file(wav),
                   "wav_bytes": wav.stat().st_size}
            row.update(measure(samples))
            rows.append(row)
    manifest = {"model_sha256": digest, "sample_rate_hz": SAMPLE_RATE_HZ, "onnxruntime": ort.__version__,
                "speed": 1.0, "renders": rows,
                "limits": "Automatic measurements only. No listening review has been performed."}
    manifest_path.parent.mkdir(parents=True, exist_ok=True)
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    return manifest


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--model", type=Path, required=True)
    parser.add_argument("--out-dir", type=Path, required=True)
    parser.add_argument("--manifest", type=Path, required=True)
    args = parser.parse_args(argv)
    manifest = render(args.model, args.out_dir, args.manifest)
    print(json.dumps({"renders": len(manifest["renders"])}))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
