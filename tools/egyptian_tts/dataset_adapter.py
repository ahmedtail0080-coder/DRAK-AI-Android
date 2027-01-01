#!/usr/bin/env python3
"""Build a checked IPA/token manifest from already-eligible Egyptian WAV recordings.

This is an adapter, not a G2P engine and not a training loop. Arabic IPA must be supplied by a
pinned, independently reviewed G2P output. Every phrase/run is re-derived from the verified
transcript and compared with the supplied IPA row. No audio is resampled or rewritten.

IPA JSONL row schema:
{
  "file": "speaker01/clip001.wav",
  "text_sha256": "<sha256 of exact text_raw UTF-8>",
  "g2p": {"engine": "espeak-ng-arz", "revision": "<immutable source revision>"},
  "phrases": [
    {"runs": [{"text": "Arabic run exactly as derived from transcript", "ipa": "..."}],
     "punctuation": "?"}
  ]
}

Only Arabic runs are accepted here. English Dizione integration is a separate unimplemented stage.
The output contains token IDs and the audio path/format metadata; it does not decode audio tensors,
train weights, or claim that the ONNX graph is differentiable.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from functools import lru_cache
from pathlib import Path
from typing import Any

from dataset_manifest import _row, normalize_text
from dataset_wav import analyze_wav
from frontend_parity import (
    PhrasePhones, SYMBOL_TO_ID, assemble, split_phrases, split_runs,
    tokenize_ipa,
)

TARGET_RATE_HZ = 24000
REPO_ROOT = Path(__file__).resolve().parents[2]
EVALUATION_CORPUS = REPO_ROOT / "docs/voice/EGYPTIAN_TTS_TEST_CORPUS.md"
OWNER_SENTENCES = REPO_ROOT / "app/src/test/resources/egyptian_owner_sentences_reference_lexicon_on.json"
_WORDS = re.compile(r"[ء-يٱA-Za-z0-9]+")


class DatasetAdapterError(ValueError):
    pass


@lru_cache(maxsize=1)
def _evaluation_token_sequences() -> list[tuple[str, ...]]:
    """Load the protected evaluation and owner phrases from the checked-in sources."""
    texts: list[str] = []
    if EVALUATION_CORPUS.is_file():
        for line in EVALUATION_CORPUS.read_text(encoding="utf-8").splitlines():
            if not re.match(r"^\|\s*EG\d{2}\s*\|", line):
                continue
            columns = [column.strip() for column in line.strip().strip("|").split("|")]
            if len(columns) >= 3 and columns[0].startswith("EG"):
                texts.append(columns[2])
    if OWNER_SENTENCES.is_file():
        try:
            owner_data = json.loads(OWNER_SENTENCES.read_text(encoding="utf-8"))
            texts.extend(item["text"] for item in owner_data.get("sentences", [])
                         if isinstance(item, dict) and isinstance(item.get("text"), str))
        except (OSError, json.JSONDecodeError, TypeError):
            raise DatasetAdapterError("owner evaluation fixture is unreadable; refusing training adapter")
    if not texts:
        raise DatasetAdapterError("protected evaluation/owner text sources are missing; refusing training adapter")
    sequences = []
    for text in texts:
        tokens = tuple(token.casefold() for token in _WORDS.findall(normalize_text(text)))
        if tokens:
            sequences.append(tokens)
    return sequences


def _assert_not_evaluation_overlap(text: str, file_name: str) -> None:
    """Reject any complete protected test-case token sequence inside a training transcript."""
    candidate = tuple(token.casefold() for token in _WORDS.findall(normalize_text(text)))
    if not candidate:
        raise DatasetAdapterError(f"transcript has no words for evaluation leakage check: {file_name}")
    for protected in _evaluation_token_sequences():
        width = len(protected)
        if width <= len(candidate) and any(candidate[index:index + width] == protected
                                           for index in range(len(candidate) - width + 1)):
            raise DatasetAdapterError(
                f"training transcript overlaps protected evaluation/owner sentence: {file_name}"
            )


def _sha256_text(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def _load_jsonl(path: Path, key: str) -> dict[str, dict[str, Any]]:
    records: dict[str, dict[str, Any]] = {}
    with path.open("r", encoding="utf-8") as handle:
        for line_number, line in enumerate(handle, 1):
            if not line.strip():
                continue
            try:
                item = json.loads(line)
            except json.JSONDecodeError as exc:
                raise DatasetAdapterError(f"{path}:{line_number}: invalid JSON: {exc}") from exc
            name = item.get(key)
            if not isinstance(name, str) or not name.strip():
                raise DatasetAdapterError(f"{path}:{line_number}: missing {key}")
            name = name.strip()
            if name in records:
                raise DatasetAdapterError(f"{path}:{line_number}: duplicate {key} {name!r}")
            records[name] = item
    return records


def _safe_audio_path(audio_dir: Path, relative: str) -> Path:
    root = audio_dir.resolve()
    candidate = (root / relative).resolve()
    try:
        candidate.relative_to(root)
    except ValueError as exc:
        raise DatasetAdapterError(f"audio path escapes audio directory: {relative}") from exc
    if not candidate.is_file():
        raise DatasetAdapterError(f"audio file does not exist: {relative}")
    return candidate


def _recheck_training_gate(row: dict[str, Any], wav_report: dict[str, Any]) -> None:
    if not row.get("training_eligible"):
        raise DatasetAdapterError(f"manifest row is not training-eligible: {row.get('exclusion_reasons', [])}")
    if row.get("validator_verdict") != "pass" or wav_report.get("verdict") != "pass":
        raise DatasetAdapterError("WAV must pass the validator both in the manifest and at adapter time")
    if row.get("sha256") != wav_report.get("sha256"):
        raise DatasetAdapterError("WAV SHA-256 changed since the manifest was built")
    if row.get("bytes") != wav_report.get("bytes"):
        raise DatasetAdapterError("WAV byte size changed since the manifest was built")
    if (wav_report.get("sample_rate_hz") != TARGET_RATE_HZ
            or wav_report.get("channels") != 1 or wav_report.get("bits") != 16):
        raise DatasetAdapterError("training WAV must be 24 kHz, mono, 16-bit PCM")

    metadata = {
        "speaker_id": row.get("speaker_id", ""),
        "source_type": row.get("source_type", ""),
        "text": row.get("text_raw") or "",
        "transcript_verified": "yes" if row.get("transcript_status") == "human_verified" else "no",
        "license": row.get("license", ""),
        "consent": row.get("consent", ""),
        "recording_group": row.get("group_id", ""),
    }
    rechecked = _row(str(row.get("file", "")), wav_report, metadata)
    if rechecked["exclusion_reasons"]:
        raise DatasetAdapterError("training gate no longer passes: " + "; ".join(rechecked["exclusion_reasons"]))
    if row.get("source_type") != "human_recording":
        raise DatasetAdapterError("only verified human recordings can enter the adapter")
    if not row.get("speaker_id") or row.get("transcript_status") != "human_verified":
        raise DatasetAdapterError("speaker identity and human-verified transcript are required")
    if not row.get("license") or str(row["license"]).lower() == "unknown":
        raise DatasetAdapterError("licence reference is missing")
    if not row.get("consent") or str(row["consent"]).lower() == "unknown":
        raise DatasetAdapterError("consent reference is missing")


def _build_phrase_phones(text: str, ipa_record: dict[str, Any]) -> tuple[list[PhrasePhones], list[dict[str, Any]]]:
    g2p = ipa_record.get("g2p")
    if (not isinstance(g2p, dict) or not isinstance(g2p.get("engine"), str)
            or not g2p["engine"].strip() or not isinstance(g2p.get("revision"), str)
            or not re.fullmatch(r"[0-9a-fA-F]{7,64}", g2p["revision"])):
        raise DatasetAdapterError("IPA provenance must include a named engine and immutable hexadecimal revision")
    if ipa_record.get("text_sha256") != _sha256_text(text):
        raise DatasetAdapterError("IPA transcript hash does not match the verified manifest text")

    expected_phrases = split_phrases(text)
    supplied_phrases = ipa_record.get("phrases")
    if not expected_phrases or not isinstance(supplied_phrases, list):
        raise DatasetAdapterError("transcript or supplied IPA phrase list is empty/invalid")
    if len(expected_phrases) != len(supplied_phrases):
        raise DatasetAdapterError("IPA phrase count does not match Kotlin frontend phrase splitting")

    phrase_phones: list[PhrasePhones] = []
    provenance_phrases: list[dict[str, Any]] = []
    for phrase_index, (expected, supplied) in enumerate(zip(expected_phrases, supplied_phrases)):
        if not isinstance(supplied, dict):
            raise DatasetAdapterError(f"phrase {phrase_index}: expected object")
        supplied_runs = supplied.get("runs")
        expected_runs = split_runs(expected.text)
        if not isinstance(supplied_runs, list) or len(supplied_runs) != len(expected_runs):
            raise DatasetAdapterError(f"phrase {phrase_index}: IPA run count does not match frontend")
        words = []
        run_rows: list[dict[str, Any]] = []
        for run_index, (expected_run, supplied_run) in enumerate(zip(expected_runs, supplied_runs)):
            if expected_run.kind != "ARABIC":
                raise DatasetAdapterError(
                    f"phrase {phrase_index} run {run_index}: English runs need the separate Dizione adapter")
            if not isinstance(supplied_run, dict) or supplied_run.get("text") != expected_run.text:
                raise DatasetAdapterError(f"phrase {phrase_index} run {run_index}: run text mismatch")
            ipa = supplied_run.get("ipa")
            if not isinstance(ipa, str) or not ipa.strip():
                raise DatasetAdapterError(f"phrase {phrase_index} run {run_index}: IPA is empty")
            tokenized = tokenize_ipa(ipa)
            if not tokenized:
                raise DatasetAdapterError(f"phrase {phrase_index} run {run_index}: IPA has no phones")
            for word in tokenized:
                for phone in word.phones:
                    if phone.symbol not in SYMBOL_TO_ID:
                        raise DatasetAdapterError(
                            f"phrase {phrase_index} run {run_index}: phone outside checkpoint inventory: {phone.symbol!r}")
            words.extend(tokenized)
            run_rows.append({"text": expected_run.text, "ipa": ipa})
        punctuation = supplied.get("punctuation")
        if punctuation != expected.punctuation:
            raise DatasetAdapterError(f"phrase {phrase_index}: punctuation mismatch")
        phrase_phones.append(PhrasePhones(tuple(words), punctuation))
        provenance_phrases.append({"runs": run_rows, "punctuation": punctuation})
    return phrase_phones, provenance_phrases


def build_examples(audio_dir: Path, manifest_rows: list[dict[str, Any]],
                   ipa_records: dict[str, dict[str, Any]]) -> list[dict[str, Any]]:
    eligible_rows = [row for row in manifest_rows if row.get("training_eligible")]
    if not eligible_rows:
        raise DatasetAdapterError("no training-eligible human recordings; training adapter remains closed")
    manifest_file_list = [str(row.get("file", "")) for row in manifest_rows]
    if len(manifest_file_list) != len(set(manifest_file_list)):
        raise DatasetAdapterError("manifest contains duplicate file entries")
    manifest_files = set(manifest_file_list)
    extra_ipa = sorted(set(ipa_records) - manifest_files)
    if extra_ipa:
        raise DatasetAdapterError(f"IPA rows have no matching manifest entries: {extra_ipa}")

    seen_hashes: set[str] = set()
    examples: list[dict[str, Any]] = []
    for row in eligible_rows:
        name = str(row.get("file", ""))
        if not name:
            raise DatasetAdapterError("manifest row has no file name")
        ipa_record = ipa_records.get(name)
        if ipa_record is None:
            raise DatasetAdapterError(f"missing IPA row for eligible recording: {name}")
        path = _safe_audio_path(audio_dir, name)
        report = analyze_wav(path)
        _recheck_training_gate(row, report)
        digest = report["sha256"]
        if digest in seen_hashes:
            raise DatasetAdapterError(f"duplicate audio content in training candidates: {name}")
        seen_hashes.add(digest)

        text = row.get("text_raw")
        if not isinstance(text, str) or not text:
            raise DatasetAdapterError(f"verified raw transcript missing for {name}")
        _assert_not_evaluation_overlap(text, name)
        phrases, provenance_phrases = _build_phrase_phones(text, ipa_record)
        output = assemble(phrases)
        if output.unknown_phones:
            raise DatasetAdapterError(f"unknown phones in {name}: {output.unknown_phones}")
        if len(output.token_ids) != len(output.stress_ids) or len(output.token_ids) != len(output.optional_flags):
            raise DatasetAdapterError(f"token/stress/optional array length mismatch for {name}")

        examples.append({
            "file": name,
            "audio_path": name,
            "audio_sha256": digest,
            "audio_format": {"sample_rate_hz": TARGET_RATE_HZ, "channels": 1, "bits": 16, "encoding": "PCM_S16LE"},
            "speaker_id": row["speaker_id"],
            "text_raw": text,
            "text_normalized": normalize_text(text),
            "text_sha256": _sha256_text(text),
            "g2p": ipa_record["g2p"],
            "phrases": provenance_phrases,
            "symbols": list(output.symbols),
            "token_ids": list(output.token_ids),
            "stress_ids": list(output.stress_ids),
            "optional_flags": list(output.optional_flags),
            "token_count": len(output.token_ids),
            "training_eligible": True,
        })
    if len(examples) != len(eligible_rows):
        raise DatasetAdapterError("adapter output count differs from eligible manifest row count")
    return examples


def read_manifest(path: Path) -> list[dict[str, Any]]:
    rows: list[dict[str, Any]] = []
    with path.open("r", encoding="utf-8") as handle:
        for line_number, line in enumerate(handle, 1):
            if not line.strip():
                continue
            try:
                rows.append(json.loads(line))
            except json.JSONDecodeError as exc:
                raise DatasetAdapterError(f"{path}:{line_number}: invalid manifest JSON: {exc}") from exc
    return rows


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--audio-dir", required=True, type=Path)
    parser.add_argument("--manifest", required=True, type=Path)
    parser.add_argument("--ipa-jsonl", required=True, type=Path,
                        help="pinned G2P output; this tool does not create IPA")
    parser.add_argument("--out", required=True, type=Path)
    args = parser.parse_args(argv)
    try:
        rows = read_manifest(args.manifest)
        ipa = _load_jsonl(args.ipa_jsonl, "file")
        examples = build_examples(args.audio_dir, rows, ipa)
        args.out.parent.mkdir(parents=True, exist_ok=True)
        with args.out.open("w", encoding="utf-8") as handle:
            for example in examples:
                handle.write(json.dumps(example, ensure_ascii=False) + "\n")
        print(json.dumps({"examples": len(examples), "eligible": len(examples),
                          "g2p": sorted({item["g2p"]["engine"] for item in examples}),
                          "audio_sample_rate_hz": TARGET_RATE_HZ}, ensure_ascii=False))
        return 0
    except (DatasetAdapterError, OSError, ValueError, KeyError) as exc:
        print(f"dataset adapter blocked: {exc}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
