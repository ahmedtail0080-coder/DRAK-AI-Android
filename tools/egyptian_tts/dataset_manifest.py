#!/usr/bin/env python3
"""Build a JSONL manifest for Egyptian voice recordings, with a training-eligibility gate.

Every WAV gets one row: validator verdict, audio facts, provenance, transcript status, and the
reasons it is or is not eligible for training. Eligibility needs ALL of:

- validator verdict ``pass``;
- ``source_type`` = ``human_recording`` (synthetic model output is never training data);
- a non-empty ``speaker_id``;
- a transcript that a person has verified (``transcript_verified`` = yes);
- a ``license`` and a ``consent`` reference, both filled in and not ``unknown``;
- not a byte-for-byte duplicate of an earlier file.

The original transcript is kept as ``text_raw``. ``text_normalized`` only removes invisible characters
and tatweel, and applies NFKC. It keeps diacritics, spelling, and Egyptian forms, and never converts to MSA.

Metadata CSV columns (header required; missing cells are empty):
``file, speaker_id, source_type, text, transcript_verified, license, consent, recording_group``
"""

from __future__ import annotations

import argparse
import csv
import hashlib
import json
import sys
import unicodedata
from pathlib import Path
from typing import Any, Callable

from dataset_wav import analyze_wav

NORMALIZATION_VERSION = "dialect-preserving-v1"
SOURCE_TYPES = {"human_recording", "synthetic_model_output", "unknown"}
INVISIBLE = {"\u200b", "\u200c", "\u200d", "\u200e", "\u200f", "\ufeff"}
TATWEEL = "\u0640"


def normalize_text(text: str) -> str:
    """Dialect-preserving normalization. Keeps spelling, diacritics and Egyptian forms."""
    text = unicodedata.normalize("NFKC", text)
    text = "".join(ch for ch in text if ch not in INVISIBLE and ch != TATWEEL)
    return " ".join(text.split())


def sha256_text(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def load_metadata(path: Path | None) -> dict[str, dict[str, str]]:
    if path is None:
        return {}
    with path.open("r", encoding="utf-8", newline="") as handle:
        reader = csv.DictReader(handle)
        required = {"file", "speaker_id", "source_type", "text", "transcript_verified", "license", "consent", "recording_group"}
        missing = required - set(reader.fieldnames or [])
        if missing:
            raise ValueError(f"metadata CSV is missing columns: {sorted(missing)}")
        rows = {}
        for row in reader:
            name = (row["file"] or "").strip()
            if not name:
                raise ValueError("metadata row without a file name")
            if name in rows:
                raise ValueError(f"duplicate metadata row for {name}")
            rows[name] = {k: (v or "").strip() for k, v in row.items()}
        return rows


def build_rows(audio_dir: Path, metadata: dict[str, dict[str, str]],
               analyze: Callable[[Path], dict[str, Any]] = analyze_wav) -> list[dict[str, Any]]:
    files = sorted(audio_dir.rglob("*.wav"))
    missing = sorted(set(metadata) - {str(p.relative_to(audio_dir)) for p in files} - {p.name for p in files})
    if missing:
        raise ValueError(f"metadata lists files that are not in {audio_dir}: {missing}")
    rows: list[dict[str, Any]] = []
    seen_sha: dict[str, str] = {}
    for path in files:
        rel = str(path.relative_to(audio_dir))
        meta = metadata.get(rel) or metadata.get(path.name) or {}
        report = analyze(path)
        row = _row(rel, report, meta)
        if report["sha256"] in seen_sha:
            row["duplicate_of"] = seen_sha[report["sha256"]]
            row["exclusion_reasons"].append(f"duplicate of {seen_sha[report['sha256']]}")
        else:
            seen_sha[report["sha256"]] = rel
        row["training_eligible"] = not row["exclusion_reasons"]
        rows.append(row)
    return rows


def _row(rel: str, report: dict[str, Any], meta: dict[str, str]) -> dict[str, Any]:
    text = meta.get("text", "")
    source_type = meta.get("source_type", "") or "unknown"
    verified = meta.get("transcript_verified", "").lower() in {"yes", "true", "1"}
    if not text:
        transcript_status = "missing"
    elif verified:
        transcript_status = "human_verified"
    else:
        transcript_status = "unverified_text"
    text_normalized = normalize_text(text) if text else ""
    group = meta.get("recording_group") or (sha256_text(text_normalized)[:16] if text_normalized else f"file:{report['sha256'][:16]}")

    reasons: list[str] = []
    if not meta:
        reasons.append("no metadata row")
    if report["verdict"] != "pass":
        reasons.append(f"validator verdict is {report['verdict']}")
    if source_type not in SOURCE_TYPES:
        reasons.append(f"unknown source_type '{source_type}'")
    elif source_type != "human_recording":
        reasons.append(f"source_type is {source_type}; only human recordings can train the voice")
    if not meta.get("speaker_id"):
        reasons.append("missing speaker_id")
    if transcript_status != "human_verified":
        reasons.append(f"transcript is {transcript_status}; a person must verify it")
    if meta.get("license", "").lower() in {"", "unknown"}:
        reasons.append("license missing")
    if meta.get("consent", "").lower() in {"", "unknown"}:
        reasons.append("consent reference missing")

    return {
        "file": rel,
        "sha256": report["sha256"],
        "bytes": report["bytes"],
        "sample_rate_hz": report.get("sample_rate_hz"),
        "channels": report.get("channels"),
        "bits": report.get("bits"),
        "duration_s": report.get("duration_s"),
        "validator_verdict": report["verdict"],
        "validator_reasons": report["reject_reasons"] + report["review_reasons"],
        "source_type": source_type,
        "speaker_id": meta.get("speaker_id", ""),
        "text_raw": text or None,
        "text_normalized": text_normalized or None,
        "normalization": NORMALIZATION_VERSION,
        "transcript_status": transcript_status,
        "license": meta.get("license", ""),
        "consent": meta.get("consent", ""),
        "group_id": group,
        "exclusion_reasons": reasons,
        "training_eligible": False,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--audio-dir", required=True, type=Path)
    parser.add_argument("--metadata", type=Path, help="CSV described in the module docstring")
    parser.add_argument("--out", required=True, type=Path, help="manifest JSONL to write")
    args = parser.parse_args(argv)

    rows = build_rows(args.audio_dir, load_metadata(args.metadata))
    args.out.parent.mkdir(parents=True, exist_ok=True)
    with args.out.open("w", encoding="utf-8") as handle:
        for row in rows:
            handle.write(json.dumps(row, ensure_ascii=False) + "\n")
    eligible = sum(1 for r in rows if r["training_eligible"])
    print(json.dumps({"rows": len(rows), "training_eligible": eligible, "excluded": len(rows) - eligible}, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())
