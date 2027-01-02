#!/usr/bin/env python3
"""Package the production Egyptian sample set into one ZIP with manifest, hashes and a quality report.

Input: the device manifest (dahrooga-prod-manifest.json) and WAVs (dahrooga-prod-P??.wav) pulled from the
emulator run. Every WAV is re-read here: RIFF/WAVE, PCM, mono, 16-bit, 24 kHz, non-empty, finite, non-silent,
and its SHA-256 must match the hash the device recorded. Anything else is excluded and reported.

The run fails (exit 1) unless at least --required sentences pass every check. Nothing is padded with old or
fallback audio. The quality report states that these are automatic checks only; no listening review is done here.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
import struct
import sys
import zipfile
from pathlib import Path
from typing import Any

SAMPLE_RATE_HZ = 24_000
MODEL_SHA256 = "f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64"


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def read_pcm_wav(path: Path) -> tuple[dict[str, int], list[int]]:
    data = path.read_bytes()
    if len(data) < 44 or data[0:4] != b"RIFF" or data[8:12] != b"WAVE":
        raise ValueError("not a RIFF/WAVE file")
    pos, fmt, pcm = 12, None, None
    while pos + 8 <= len(data):
        chunk_id = data[pos:pos + 4]
        size = struct.unpack("<I", data[pos + 4:pos + 8])[0]
        body = data[pos + 8:pos + 8 + size]
        if chunk_id == b"fmt ":
            audio_format, channels, rate, _, _, bits = struct.unpack("<HHIIHH", body[:16])
            fmt = {"format": audio_format, "channels": channels, "rate": rate, "bits": bits}
        elif chunk_id == b"data":
            pcm = body
            break
        pos += 8 + size + (size & 1)
    if fmt is None or pcm is None:
        raise ValueError("missing fmt or data chunk")
    if fmt != {"format": 1, "channels": 1, "rate": SAMPLE_RATE_HZ, "bits": 16}:
        raise ValueError(f"unexpected format {fmt}")
    if len(pcm) % 2 or not pcm:
        raise ValueError("empty or odd-length PCM data")
    samples = list(struct.unpack("<" + "h" * (len(pcm) // 2), pcm))
    return fmt, samples


def check_wav(path: Path, expected_sha256: str | None) -> dict[str, Any]:
    fmt, samples = read_pcm_wav(path)
    peak = max(abs(s) for s in samples) / 32767.0
    rms = (sum(s * s for s in samples) / len(samples)) ** 0.5 / 32767.0
    clipped = sum(1 for s in samples if abs(s) >= 32767)
    sha = sha256_file(path)
    problems = []
    if peak < 0.01:
        problems.append("silent")
    if len(samples) / SAMPLE_RATE_HZ < 0.5:
        problems.append("shorter than 0.5 s")
    if expected_sha256 and sha != expected_sha256:
        problems.append("sha256 differs from the device record")
    return {
        "sha256": sha,
        "bytes": path.stat().st_size,
        "sample_rate_hz": fmt["rate"],
        "channels": fmt["channels"],
        "bits": fmt["bits"],
        "duration_s": round(len(samples) / SAMPLE_RATE_HZ, 3),
        "peak_dbfs": round(20 * math.log10(peak), 2) if peak > 0 else None,
        "rms_dbfs": round(20 * math.log10(rms), 2) if rms > 0 else None,
        "clipped_samples": clipped,
        "problems": problems,
    }


def package(production_dir: Path, model: Path, out_dir: Path, zip_path: Path, required: int,
            model_sha256: str = MODEL_SHA256) -> dict[str, Any]:
    if sha256_file(model) != model_sha256:
        raise SystemExit("model hash does not match the pinned model")
    manifests = sorted(production_dir.rglob("dahrooga-prod-manifest.json"))
    if len(manifests) != 1:
        raise SystemExit(f"expected exactly one device manifest, found {len(manifests)}")
    device = json.loads(manifests[0].read_text(encoding="utf-8"))
    if device.get("model_sha256") != model_sha256:
        raise SystemExit("device manifest was produced with a different model")
    wav_files = {p.name: p for p in production_dir.rglob("dahrooga-prod-P*.wav")}

    out_dir.mkdir(parents=True, exist_ok=True)
    entries, rejected = [], []
    for row in device["sentences"]:
        sid = row["id"]
        name = f"dahrooga-prod-{sid}.wav"
        if row.get("status") != "ok":
            rejected.append({"id": sid, "reason": row.get("reason", "not produced")})
            continue
        path = wav_files.get(name)
        if path is None:
            rejected.append({"id": sid, "reason": "WAV missing from the pulled artifacts"})
            continue
        try:
            checked = check_wav(path, row.get("wav_sha256"))
        except (ValueError, struct.error) as err:
            rejected.append({"id": sid, "reason": f"invalid WAV: {err}"})
            continue
        if checked["problems"]:
            rejected.append({"id": sid, "reason": "; ".join(checked["problems"])})
            continue
        target = out_dir / f"{sid}.wav"
        target.write_bytes(path.read_bytes())
        entries.append({
            "id": sid,
            "file": f"{sid}.wav",
            "text": row["text"],
            "g2p_runs": row.get("g2p_runs", []),
            **checked,
        })

    manifest = {
        "model": {
            "file": "tiny-voca-neural-egyptian-fp32.onnx",
            "sha256": model_sha256,
            "source": "oddadmix/tiny-voca-neural-egyptian-code-switching rev 608ae27657690b44f18559a44f68b743e7c5604e",
            "licence": "NOT VERIFIED",
            "voice_id": 0,
            "speed": 1.0,
        },
        "sample_rate_hz": SAMPLE_RATE_HZ,
        "required": required,
        "produced": len(entries),
        "sentences": entries,
        "rejected": rejected,
        "device_sdk": device.get("sdk"),
    }
    (out_dir / "manifest.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    (out_dir / "texts.txt").write_text("".join(f"{e['id']}\t{e['text']}\n" for e in entries), encoding="utf-8")
    (out_dir / "quality-report.md").write_text(quality_report(manifest), encoding="utf-8")
    (out_dir / "model_settings.json").write_text(json.dumps(manifest["model"], ensure_ascii=False, indent=1) + "\n", encoding="utf-8")

    included = sorted(p for p in out_dir.iterdir() if p.is_file())
    (out_dir / "SHA256SUMS.txt").write_text(
        "".join(f"{sha256_file(p)}  {p.name}\n" for p in included if p.name != "SHA256SUMS.txt"), encoding="utf-8")
    with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_DEFLATED) as archive:
        for p in sorted(out_dir.iterdir()):
            if p.is_file():
                archive.write(p, arcname=p.name)
    manifest["zip_sha256"] = sha256_file(zip_path)
    return manifest


def quality_report(manifest: dict[str, Any]) -> str:
    lines = [
        "# DRAK Egyptian TTS: production sample set (automatic checks only)",
        "",
        f"Produced: {manifest['produced']} of {manifest['required']} required sentences.",
        "",
        "Automatic checks per file: RIFF/PCM header, mono, 16-bit, 24 kHz, non-empty, finite,",
        "not silent (peak >= -40 dBFS), at least 0.5 s, SHA-256 equal to the device record.",
        "",
        "**No listening review has been performed.** Pronunciation, prosody, pauses and Egyptian accuracy",
        "are NOT judged by these checks and must be reviewed by a listener.",
        "",
        "| id | duration s | peak dBFS | clipped | sha256 (first 16) |",
        "|---|---|---|---|---|",
    ]
    for e in manifest["sentences"]:
        lines.append(f"| {e['id']} | {e['duration_s']} | {e['peak_dbfs']} | {e['clipped_samples']} | {e['sha256'][:16]} |")
    if manifest["rejected"]:
        lines += ["", "## Not produced or rejected", ""]
        lines += [f"- {r['id']}: {r['reason']}" for r in manifest["rejected"]]
    lines += ["", "Model licence: NOT VERIFIED. See handoff notes."]
    return "\n".join(lines) + "\n"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[1])
    parser.add_argument("--production-dir", type=Path, required=True)
    parser.add_argument("--model", type=Path, required=True)
    parser.add_argument("--out-dir", type=Path, required=True)
    parser.add_argument("--zip", type=Path, required=True)
    parser.add_argument("--required", type=int, default=15)
    args = parser.parse_args(argv)
    manifest = package(args.production_dir, args.model, args.out_dir, args.zip, args.required)
    print(json.dumps({"produced": manifest["produced"], "required": args.required,
                      "rejected": manifest["rejected"], "zip_sha256": manifest["zip_sha256"]}, ensure_ascii=False))
    return 0 if manifest["produced"] >= args.required else 1


if __name__ == "__main__":
    sys.exit(main())
