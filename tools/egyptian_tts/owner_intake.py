#!/usr/bin/env python3
"""Private intake workflow for owner-supplied voice recordings.

This tool is safe to commit: it contains no recordings, names, transcripts or hashes. It is run
against PRIVATE folders outside the repository:

  probe    record container facts (ffprobe), decode warnings, stereo identity, and an opaque-ID
           inventory in a private manifest
  convert  make 24 kHz mono signed-16-bit WAV derivatives from the ORIGINAL files (originals are
           read, never written); the exact ffmpeg command and version are logged
  check    run the existing validator (dataset_wav.py) and the strict metadata checks below
  build    hand the derivatives and the metadata to the existing dataset_manifest.py gate, then to
           dataset_adapter.build_examples; the training adapter refuses to run without eligible rows
  summary  write a public-safe summary (counts and reason codes only)

Nothing here sets a transcript, licence, consent or speaker as approved. Those fields come only from
the owner's private intake CSV. A missing or unverified value stays missing or unverified, and the
existing gate blocks the row.
"""
from __future__ import annotations

import argparse
import array
import csv
import json
import re
import shutil
import subprocess
import sys
from pathlib import Path
from typing import Any

import dataset_manifest as dm
from dataset_wav import analyze_wav, sha256_file
from recording_prompts import compare_key, excluded_sentences, load as load_prompts

OPAQUE_ID = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_-]{1,31}$")
SPEAKER_ID = re.compile(r"^SPK\d{3}$")
UNATTRIBUTED_SPEAKER = "SPK000"  # reserved: speaker identity unknown; never trainable
INTAKE_COLUMNS = ["opaque_id", "speaker_id", "source_type", "prompt_id", "text", "transcript_verified",
                  "transcript_verifier", "license", "consent", "recording_group"]
PROMPTS_CSV = Path(__file__).resolve().parents[2] / "docs/voice/recording-kit/egyptian_recording_prompts.csv"
DECODE_WARNING = re.compile(r"Header missing|Invalid data|Error|error", re.IGNORECASE)


class IntakeError(ValueError):
    pass


def _run(cmd: list[str]) -> subprocess.CompletedProcess:
    return subprocess.run(cmd, capture_output=True, text=True, check=False)


def ffmpeg_version(ffmpeg: str = "ffmpeg") -> str:
    if shutil.which(ffmpeg) is None:
        raise IntakeError("ffmpeg is not installed")
    return _run([ffmpeg, "-version"]).stdout.splitlines()[0]


def probe(path: Path) -> dict[str, Any]:
    """Container and stream facts from ffprobe. Nothing is decoded here."""
    result = _run(["ffprobe", "-v", "error", "-show_entries",
                   "format=duration,size,bit_rate,format_name:stream=codec_name,codec_type,sample_rate,channels,"
                   "channel_layout,bit_rate", "-of", "json", str(path)])
    if result.returncode != 0:
        raise IntakeError(f"ffprobe failed: {result.stderr.strip()[:200]}")
    data = json.loads(result.stdout)
    stream = next((s for s in data.get("streams", []) if s.get("codec_type") == "audio"), None)
    if stream is None:
        raise IntakeError("no audio stream")
    fmt = data.get("format", {})
    return {
        "bytes": int(fmt.get("size", 0)),
        "container": fmt.get("format_name"),
        "codec": stream.get("codec_name"),
        "sample_rate_hz": int(stream.get("sample_rate", 0)),
        "channels": int(stream.get("channels", 0)),
        "channel_layout": stream.get("channel_layout"),
        "stream_bitrate_kbps": round(int(stream.get("bit_rate", 0)) / 1000) if stream.get("bit_rate") else None,
        "duration_s": round(float(fmt.get("duration", 0)), 3),
    }


def decode_warnings(path: Path, ffmpeg: str = "ffmpeg") -> int:
    """Number of decoder warnings. Each is reported, never hidden."""
    result = _run([ffmpeg, "-v", "warning", "-i", str(path), "-f", "null", "-"])
    return sum(1 for line in result.stderr.splitlines() if DECODE_WARNING.search(line))


def stereo_channels_identical(path: Path, ffmpeg: str = "ffmpeg") -> dict[str, Any] | None:
    """For stereo sources: decode to 16-bit stereo and compare the two channels sample by sample."""
    result = subprocess.run([ffmpeg, "-v", "error", "-i", str(path), "-f", "s16le", "-acodec", "pcm_s16le",
                             "-ac", "2", "-ar", "48000", "-"], capture_output=True, check=False)
    if result.returncode != 0:
        raise IntakeError("decode failed during stereo check")
    samples = array.array("h")
    samples.frombytes(result.stdout)
    left, right = samples[0::2], samples[1::2]
    diff = max((abs(a - b) for a, b in zip(left, right)), default=0)
    return {"max_left_right_difference": diff, "identical": diff == 0}


def convert(source: Path, destination: Path, ffmpeg: str = "ffmpeg") -> list[str]:
    """Downmix identical channels and resample once to 24 kHz mono signed 16-bit PCM WAV.

    The source is only read. No denoise, gain, pitch, time-stretch or gender transformation is applied.
    """
    if destination.exists():
        raise IntakeError(f"refusing to overwrite {destination.name}")
    destination.parent.mkdir(parents=True, exist_ok=True)
    command = [ffmpeg, "-v", "error", "-n", "-i", str(source), "-vn", "-af", "pan=mono|c0=c0",
               "-ar", "24000", "-ac", "1", "-c:a", "pcm_s16le", str(destination)]
    result = _run(command)
    if result.returncode != 0:
        raise IntakeError(f"conversion failed: {result.stderr.strip()[:200]}")
    return command


def read_intake(path: Path) -> list[dict[str, str]]:
    with path.open(encoding="utf-8", newline="") as handle:
        reader = csv.DictReader(handle)
        missing = [c for c in INTAKE_COLUMNS if c not in (reader.fieldnames or [])]
        if missing:
            raise IntakeError(f"intake CSV is missing columns: {missing}")
        return [{k: (v or "").strip() for k, v in row.items()} for row in reader]


def check_intake_rows(rows: list[dict[str, str]], prompts: dict[str, str] | None = None,
                      excluded: set[str] | None = None) -> dict[str, list[str]]:
    """Strict metadata checks. Returns {opaque_id: [problems]} for rows with problems.

    These are hard metadata errors (malformed or contradictory). A row that passes them can still be
    blocked by the training gate; it is never made eligible here.
    """
    prompts = prompts if prompts is not None else {r["prompt_id"]: r["text"] for r in load_prompts(PROMPTS_CSV)}
    excluded = excluded if excluded is not None else {compare_key(t) for t in excluded_sentences().values()}
    problems: dict[str, list[str]] = {}
    seen: dict[str, int] = {}
    for index, row in enumerate(rows, start=1):
        oid = row.get("opaque_id", "")
        issues: list[str] = []
        if not OPAQUE_ID.match(oid):
            issues.append("opaque_id is missing or malformed")
        seen[oid] = seen.get(oid, 0) + 1
        if row.get("speaker_id") and not SPEAKER_ID.match(row["speaker_id"]):
            issues.append("speaker_id must look like SPK001 (no names)")
        if row.get("source_type") and row["source_type"] not in dm.SOURCE_TYPES:
            issues.append(f"unknown source_type {row['source_type']!r}")
        verified = row.get("transcript_verified", "").lower()
        if verified not in ("", "yes", "no", "true", "false", "1", "0"):
            issues.append(f"transcript_verified {row['transcript_verified']!r} is not yes/no")
        if verified in ("yes", "true", "1") and not row.get("transcript_verifier"):
            issues.append("transcript marked verified without a named verifier")
        text = row.get("text", "")
        prompt_id = row.get("prompt_id", "")
        if prompt_id:
            if prompt_id not in prompts:
                issues.append(f"prompt_id {prompt_id} is not in the recording kit")
            elif text and compare_key(text) != compare_key(prompts[prompt_id]):
                issues.append("transcript does not match the prompt it is assigned to")
        if text and compare_key(text) in excluded:
            issues.append("transcript is an evaluation or owner test sentence; it must not train the model")
        problems[oid or f"row-{index}"] = issues
    for oid, count in seen.items():
        if count > 1 and oid:
            problems.setdefault(oid, []).append("duplicate opaque_id")
    return {k: v for k, v in problems.items() if v}


def to_metadata(rows: list[dict[str, str]], wav_names: dict[str, str]) -> dict[str, dict[str, str]]:
    """Maps the manifest's file names to the intake metadata. wav_names: opaque_id -> WAV file name."""
    metadata: dict[str, dict[str, str]] = {}
    for row in rows:
        name = wav_names.get(row["opaque_id"])
        if name is None:
            raise IntakeError(f"no WAV derivative for {row['opaque_id']}")
        metadata[name] = {
            "file": name, "speaker_id": row.get("speaker_id", ""), "source_type": row.get("source_type", ""),
            "text": row.get("text", ""), "transcript_verified": "yes" if row.get("transcript_verified", "").lower()
            in ("yes", "true", "1") else "no", "license": row.get("license", ""), "consent": row.get("consent", ""),
            "recording_group": row.get("recording_group", ""),
        }
    return metadata


def build_gate(audio_dir: Path, rows: list[dict[str, str]], wav_names: dict[str, str]) -> dict[str, Any]:
    """Runs the existing manifest gate, then the adapter. The adapter refuses without eligible rows."""
    import dataset_adapter as da

    manifest = dm.build_rows(audio_dir, to_metadata(rows, wav_names))
    for row in manifest:
        # A clip whose speaker has not been attributed cannot be split by speaker or checked for
        # identity, so it is excluded even when every other field passes. Not excluded for being
        # "not the owner's voice": speaker attribution is the reason.
        if row.get("speaker_id") == UNATTRIBUTED_SPEAKER:
            row["training_eligible"] = False
            row.setdefault("exclusion_reasons", []).append(f"speaker not attributed ({UNATTRIBUTED_SPEAKER})")
    eligible = [r for r in manifest if r.get("training_eligible")]
    reasons: dict[str, int] = {}
    for row in manifest:
        for reason in row.get("exclusion_reasons", []):
            key = re.sub(r"\d+", "#", reason.split(";")[0])[:80]
            reasons[key] = reasons.get(key, 0) + 1
    adapter_state = "closed"
    adapter_message = ""
    try:
        da.build_examples(audio_dir, manifest, {})
        adapter_state = "open"
    except da.DatasetAdapterError as exc:
        adapter_message = str(exc)
    return {"manifest": manifest, "eligible_count": len(eligible), "total": len(manifest),
            "reason_counts": reasons, "adapter_state": adapter_state, "adapter_message": adapter_message}


def _read_mono_float(path: Path) -> Any:
    import wave

    import numpy as np

    with wave.open(str(path), "rb") as wav:
        if wav.getnchannels() != 1 or wav.getsampwidth() != 2:
            raise IntakeError(f"expected mono 16-bit WAV for duplicate check: {path.name}")
        raw = wav.readframes(wav.getnframes())
    x = np.frombuffer(raw, dtype="<i2").astype(np.float64)
    x = x - x.mean()
    norm = np.linalg.norm(x)
    return x / norm if norm > 0 else x


def duplicate_report(wav_paths: dict[str, Path], max_lag_s: float = 0.5, threshold: float = 0.8) -> list[dict[str, Any]]:
    """Pairwise normalized cross-correlation at the best lag within +/- max_lag_s.

    A copy that differs only by gain, channel layout or container scores near 1.0. Different
    utterances score low. Returns opaque-ID pairs only, for pairs at or above threshold, plus all scores.
    """
    import numpy as np

    sig = {oid: _read_mono_float(p) for oid, p in sorted(wav_paths.items())}
    pairs = []
    ids = list(sig)
    for i, a in enumerate(ids):
        for b in ids[i + 1:]:
            x, y = sig[a], sig[b]
            n = len(x) + len(y)
            size = 1 << (n - 1).bit_length()
            corr = np.fft.irfft(np.fft.rfft(x, size) * np.conj(np.fft.rfft(y, size)), size)
            max_lag = int(max_lag_s * 24000)
            lags = np.concatenate([corr[-max_lag:], corr[:max_lag + 1]])
            score = float(np.max(np.abs(lags)))
            pairs.append({"a": a, "b": b, "score": round(score, 4), "duplicate": score >= threshold})
    return pairs


def technical_from_probe(report: dict[str, Any]) -> dict[str, Any]:
    """Container and stereo identity, taken from the private probe report (never assumed)."""
    files = report.get("files", [])
    codecs = sorted({str(f.get("codec")) for f in files if f.get("codec")})
    stereo = [f["stereo"] for f in files if f.get("stereo")]
    return {
        "container": "/".join(codecs) if codecs else "unknown",
        "stereo_identical": all(s["identical"] for s in stereo) if stereo else None,
    }


def public_summary(gate: dict[str, Any], technical: dict[str, Any], checks: dict[str, list[str]]) -> dict[str, Any]:
    """No names, file names, paths, hashes or transcripts. Counts and reason categories only."""
    return {
        "attachments_inspected": technical["count"],
        "container": technical["container"],
        "validator_pass": technical["validator_pass"],
        "stereo_identical": technical["stereo_identical"],
        "duplicate_pairs_at_or_above_0_8": technical.get("duplicate_pairs"),
        "max_pair_correlation": technical.get("max_pair_score"),
        "metadata_problems": sum(1 for v in checks.values() if v),
        "manifest_total": gate["total"],
        "training_eligible": gate["eligible_count"],
        "reason_counts": gate["reason_counts"],
        "adapter_state": gate["adapter_state"],
        "adapter_message": gate["adapter_message"],
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    sub = parser.add_subparsers(dest="cmd", required=True)
    p_probe = sub.add_parser("probe")
    p_probe.add_argument("--source-dir", type=Path, required=True)
    p_probe.add_argument("--out", type=Path, required=True, help="private JSON report")
    p_conv = sub.add_parser("convert")
    p_conv.add_argument("--source-dir", type=Path, required=True)
    p_conv.add_argument("--ids", type=Path, required=True, help="private JSON {opaque_id: source file name}")
    p_conv.add_argument("--wav-dir", type=Path, required=True)
    p_conv.add_argument("--log", type=Path, required=True)
    p_build = sub.add_parser("build")
    p_build.add_argument("--intake", type=Path, required=True, help="private intake CSV")
    p_build.add_argument("--wav-dir", type=Path, required=True)
    p_build.add_argument("--ids", type=Path, required=True)
    p_build.add_argument("--summary", type=Path, help="public-safe summary")
    p_build.add_argument("--probe", type=Path, help="private probe report (container and stereo facts)")
    p_build.add_argument("--private-out", type=Path, required=True)
    args = parser.parse_args(argv)

    try:
        if args.cmd == "probe":
            files = sorted(args.source_dir.glob("*.mp3"))
            report = {"ffmpeg": ffmpeg_version(), "files": []}
            for index, path in enumerate(files, start=1):
                facts = probe(path)
                facts.update({"index": index, "decode_warnings": decode_warnings(path),
                              "sha256": sha256_file(path)})
                if facts["channels"] == 2:
                    facts["stereo"] = stereo_channels_identical(path)
                report["files"].append(facts)
            args.out.write_text(json.dumps(report, ensure_ascii=False, indent=1), encoding="utf-8")
            print(json.dumps({"files": len(files)}))
        elif args.cmd == "convert":
            ids = json.loads(args.ids.read_text(encoding="utf-8"))
            log = []
            for oid in sorted(ids):
                dst = args.wav_dir / f"{oid}.wav"
                command = convert(args.source_dir / ids[oid], dst)
                log.append({"opaque_id": oid, "command": command, "sha256": sha256_file(dst)})
            args.log.write_text(json.dumps({"ffmpeg": ffmpeg_version(), "conversions": log}, ensure_ascii=False,
                                           indent=1), encoding="utf-8")
            print(json.dumps({"converted": len(log)}))
        elif args.cmd == "build":
            rows = read_intake(args.intake)
            ids = json.loads(args.ids.read_text(encoding="utf-8"))
            wav_names = {oid: f"{oid}.wav" for oid in ids}
            checks = check_intake_rows(rows)
            gate = build_gate(args.wav_dir, rows, wav_names)
            technical = {"count": len(ids), "container": "unknown", "validator_pass": 0, "stereo_identical": None}
            if args.probe:
                technical.update(technical_from_probe(json.loads(args.probe.read_text(encoding="utf-8"))))
            for oid in ids:
                verdict = analyze_wav(args.wav_dir / f"{oid}.wav")["verdict"]
                technical["validator_pass"] += verdict == "pass"
            dup = duplicate_report({oid: args.wav_dir / f"{oid}.wav" for oid in ids})
            technical["duplicate_pairs"] = sum(p["duplicate"] for p in dup)
            technical["max_pair_score"] = max((p["score"] for p in dup), default=None)
            args.private_out.parent.mkdir(parents=True, exist_ok=True)
            args.private_out.write_text(json.dumps({"checks": checks, "gate": {k: v for k, v in gate.items()
                                                                               if k != "manifest"},
                                                    "manifest": gate["manifest"]}, ensure_ascii=False, indent=1),
                                        encoding="utf-8")
            if args.summary:
                args.summary.write_text(json.dumps(public_summary(gate, technical, checks), ensure_ascii=False,
                                                   indent=1) + "\n", encoding="utf-8")
            print(json.dumps({"total": gate["total"], "eligible": gate["eligible_count"],
                              "adapter": gate["adapter_state"]}))
        return 0
    except (IntakeError, OSError, ValueError, json.JSONDecodeError) as exc:
        print(f"owner intake blocked: {exc}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
