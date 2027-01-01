#!/usr/bin/env python3
"""Validate WAV recordings for the Egyptian voice dataset (stdlib only).

Reads 16-bit PCM WAV files and reports format, duration, levels, silence, clipping, DC offset,
and click-like sample steps. Each file gets a verdict:

- ``reject``: unusable as it stands (unreadable, compressed or non-16-bit, truncated, silent, clipped, too short).
- ``review``: usable only after a person or a preprocessing step checks it (resampling, long silence, DC, clicks).
- ``pass``: no finding.

The audio itself is never modified. Thresholds are module constants so a reviewer can see and change them.
"""

from __future__ import annotations

import argparse
import array
import hashlib
import json
import math
import sys
import wave
from pathlib import Path
from typing import Any

FULL_SCALE = 32768.0
TARGET_RATE_HZ = 24000
MIN_RATE_REJECT_HZ = 16000
MIN_DURATION_REJECT_S = 0.5
MAX_DURATION_REVIEW_S = 30.0
PEAK_REJECT_BELOW = 0.05
RMS_REJECT_BELOW = 0.005
CLIP_REJECT_FRACTION = 0.01
CLIP_REVIEW_FRACTION = 0.001
SILENCE_RMS = 0.003
WINDOW_MS = 20
EDGE_SILENCE_REVIEW_MS = 1000
LONG_SILENCE_REVIEW_MS = 1500
SILENCE_FRACTION_REVIEW = 0.6
DC_REVIEW = 0.01
CLICK_STEP_REVIEW = 0.75


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def analyze_wav(path: Path) -> dict[str, Any]:
    """Return a JSON-serialisable report for one WAV file. Never raises for bad input."""
    report: dict[str, Any] = {
        "file": path.name,
        "bytes": path.stat().st_size,
        "sha256": sha256_file(path),
        "reject_reasons": [],
        "review_reasons": [],
    }
    try:
        with wave.open(str(path), "rb") as wav:
            channels = wav.getnchannels()
            width = wav.getsampwidth()
            rate = wav.getframerate()
            frames = wav.getnframes()
            compression = wav.getcomptype()
            raw = wav.readframes(frames)
    except (wave.Error, EOFError, OSError, ValueError) as exc:
        report["reject_reasons"].append(f"unreadable or non-PCM WAV: {exc}")
        report["verdict"] = "reject"
        return report

    report.update(sample_rate_hz=rate, channels=channels, bits=width * 8, header_frames=frames)
    report["duration_s"] = round(frames / rate, 3) if rate else 0.0

    if compression != "NONE":
        report["reject_reasons"].append(f"compressed WAV ({compression}); export 16-bit PCM")
    if width != 2:
        report["reject_reasons"].append(f"not 16-bit PCM (got {width * 8}-bit); convert to 16-bit PCM")
    if len(raw) != frames * channels * width:
        actual = len(raw) // (channels * width) if channels and width else 0
        report["reject_reasons"].append(f"truncated data chunk: header says {frames} frames, file holds {actual}")
    if not report["reject_reasons"]:
        _analyze_samples(raw, channels, rate, report)
    report["verdict"] = _verdict(report)
    return report


def _analyze_samples(raw: bytes, channels: int, rate: int, report: dict[str, Any]) -> None:
    samples = array.array("h")
    samples.frombytes(raw)
    if sys.byteorder == "big":
        samples.byteswap()
    n = len(samples)
    reject, review = report["reject_reasons"], report["review_reasons"]
    if n == 0:
        reject.append("no audio samples")
        return

    duration = n / channels / rate
    report["duration_s"] = round(duration, 3)
    if duration < MIN_DURATION_REJECT_S:
        reject.append(f"shorter than {MIN_DURATION_REJECT_S} s")
    elif duration > MAX_DURATION_REVIEW_S:
        review.append(f"longer than {MAX_DURATION_REVIEW_S} s; split before use")
    if rate < MIN_RATE_REJECT_HZ:
        reject.append(f"sample rate {rate} Hz is below {MIN_RATE_REJECT_HZ} Hz")
    elif rate != TARGET_RATE_HZ:
        review.append(f"resample {rate} Hz to {TARGET_RATE_HZ} Hz before training")
    if channels != 1:
        review.append(f"{channels} channels; downmix to mono before training")

    peak = max(abs(x) for x in samples) / FULL_SCALE
    rms = math.sqrt(sum(x * x for x in samples) / n) / FULL_SCALE
    dc = (sum(samples) / n) / FULL_SCALE
    clipped = sum(1 for x in samples if x >= 32767 or x <= -32768)
    clip_fraction = clipped / n
    steps = sum(1 for i in range(1, n) if abs(samples[i] - samples[i - 1]) / FULL_SCALE > CLICK_STEP_REVIEW)
    report.update(
        peak_norm=round(peak, 4),
        rms_norm=round(rms, 4),
        dc_offset_norm=round(dc, 6),
        clipped_samples=clipped,
        clip_fraction=round(clip_fraction, 6),
        distinct_values=len(set(samples)),
        click_steps=steps,
    )

    if peak < PEAK_REJECT_BELOW or rms < RMS_REJECT_BELOW:
        reject.append(f"silent or near-silent (peak {peak:.4f}, rms {rms:.4f})")
    if clip_fraction > CLIP_REJECT_FRACTION:
        reject.append(f"clipped: {clip_fraction:.2%} of samples at full scale")
    elif clip_fraction > CLIP_REVIEW_FRACTION:
        review.append(f"possible clipping: {clip_fraction:.3%} of samples at full scale")
    if abs(dc) > DC_REVIEW:
        review.append(f"DC offset {dc:.4f}")
    if steps:
        review.append(f"{steps} sample steps above {CLICK_STEP_REVIEW} full scale (possible click)")

    _analyze_silence(samples, channels, rate, report, review)


def _analyze_silence(samples: array.array, channels: int, rate: int, report: dict[str, Any], review: list[str]) -> None:
    window = max(1, int(rate * WINDOW_MS / 1000)) * channels
    silent: list[bool] = []
    for start in range(0, len(samples) - window + 1, window):
        chunk = samples[start:start + window]
        rms = math.sqrt(sum(x * x for x in chunk) / len(chunk)) / FULL_SCALE
        silent.append(rms < SILENCE_RMS)
    if not silent:
        return
    lead = next((i for i, s in enumerate(silent) if not s), len(silent))
    trail = next((i for i, s in enumerate(reversed(silent)) if not s), len(silent))
    longest = current = 0
    for s in silent:
        current = current + 1 if s else 0
        longest = max(longest, current)
    fraction = sum(silent) / len(silent)
    report.update(
        leading_silence_ms=lead * WINDOW_MS,
        trailing_silence_ms=trail * WINDOW_MS,
        longest_silence_ms=longest * WINDOW_MS,
        silence_fraction=round(fraction, 3),
    )
    if lead * WINDOW_MS > EDGE_SILENCE_REVIEW_MS or trail * WINDOW_MS > EDGE_SILENCE_REVIEW_MS:
        review.append("long leading or trailing silence; trim before training")
    if longest * WINDOW_MS > LONG_SILENCE_REVIEW_MS:
        review.append(f"{longest * WINDOW_MS} ms continuous silence inside the clip")
    if fraction > SILENCE_FRACTION_REVIEW:
        review.append(f"{fraction:.0%} of the clip is silent")


def _verdict(report: dict[str, Any]) -> str:
    if report["reject_reasons"]:
        return "reject"
    if report["review_reasons"]:
        return "review"
    return "pass"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("paths", nargs="+", type=Path, help="WAV files or directories")
    parser.add_argument("--json", type=Path, help="write the full per-file report here")
    args = parser.parse_args(argv)

    files: list[Path] = []
    for item in args.paths:
        files.extend(sorted(item.rglob("*.wav")) if item.is_dir() else [item])
    reports = [analyze_wav(path) for path in files]
    counts = {v: sum(1 for r in reports if r["verdict"] == v) for v in ("pass", "review", "reject")}
    print(json.dumps({"files": len(reports), **counts}, ensure_ascii=False))
    if args.json:
        args.json.write_text(json.dumps(reports, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
