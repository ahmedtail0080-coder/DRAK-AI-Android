#!/usr/bin/env python3
"""Generate Python golden vectors for Egyptian text normalization, phrase split and runs.

The pinned upstream text front end is used at its immutable checkpoint revision.
Arabic-Indic digits are normalized by DRAK's documented adapter before the
upstream splitter, matching the Kotlin adapter behavior.
"""
from __future__ import annotations

import argparse
import base64
import gzip
import hashlib
import io
import json
from pathlib import Path

from generate_arabic_ipa_golden import load_reference_module

MODEL_REVISION = "608ae27657690b44f18559a44f68b743e7c5604e"


def b64(value: str) -> str:
    return base64.urlsafe_b64encode(value.encode("utf-8")).decode("ascii").rstrip("=")


def encode_runs(runs) -> str:
    encoded = []
    for kind, text, article in runs:
        if article is None:
            prefix = article_value = "-"
        else:
            prefix = b64(article[0])
            article_value = b64(article[1])
        encoded.append("~".join((kind, b64(text), prefix, article_value)))
    return ",".join(encoded)


def generate(*, baseline: Path, reference_root: Path, output: Path) -> dict:
    data = json.loads(baseline.read_text(encoding="utf-8"))
    revision = data.get("model_revision", data.get("source_revision"))
    if revision != MODEL_REVISION:
        raise RuntimeError("Reference baseline does not match the pinned model revision")

    reference_root = Path(reference_root).resolve(strict=True)
    source_manifest = json.loads(
        (reference_root / "SOURCE_MANIFEST.json").read_text(encoding="utf-8")
    )
    if source_manifest.get("revision") != MODEL_REVISION:
        raise RuntimeError("Reference source snapshot does not match the pinned revision")

    frontend = load_reference_module(reference_root)
    rows = [
        "# repository=oddadmix/tiny-voca-neural-egyptian-code-switching",
        f"# revision={MODEL_REVISION}",
        "# stages=normalize,split_phrases,runs",
        "# columns=case_id<TAB>original_b64<TAB>normalized_b64<TAB>phrases",
        "# phrase=phrase_b64^punct_b64_or_dash^runs; run=kind~text_b64~article_prefix_b64_or_dash~article_value_b64_or_dash",
    ]

    phrase_count = 0
    run_count = 0
    records = data.get("records", [])
    expected_ids = [f"EG{i:02d}" for i in range(1, 31)]
    if [record.get("id") for record in records] != expected_ids:
        raise RuntimeError("Baseline records are not the canonical EG01..EG30 corpus")

    for record in records:
        original = record["text"]
        frontend_input = record.get("frontend_input", original)
        normalized = frontend.normalize(frontend_input)
        encoded_phrases = []
        for phrase, punctuation in frontend.split_phrases(frontend_input):
            phrase_runs = frontend.runs(phrase)
            encoded_phrases.append("^".join((
                b64(phrase),
                b64(punctuation) if punctuation else "-",
                encode_runs(phrase_runs),
            )))
            phrase_count += 1
            run_count += len(phrase_runs)
        rows.append("\t".join((
            record["id"],
            b64(original),
            b64(normalized),
            ";".join(encoded_phrases),
        )))

    if len(records) != 30 or phrase_count != 43 or run_count != 58:
        raise RuntimeError(
            f"Unexpected corpus shape: {len(records)} cases, "
            f"{phrase_count} phrases, {run_count} runs"
        )

    raw = ("\n".join(rows) + "\n").encode("utf-8")
    output.parent.mkdir(parents=True, exist_ok=True)
    buffer = io.BytesIO()
    with gzip.GzipFile(filename="", mode="wb", fileobj=buffer, compresslevel=9, mtime=0) as stream:
        stream.write(raw)
    encoded_archive = base64.b64encode(buffer.getvalue()) + b"\n"
    output.write_bytes(encoded_archive)
    return {
        "cases": len(records),
        "phrases": phrase_count,
        "runs": run_count,
        "raw_bytes": len(raw),
        "archive_bytes": len(encoded_archive),
        "raw_sha256": hashlib.sha256(raw).hexdigest(),
        "archive_sha256": hashlib.sha256(encoded_archive).hexdigest(),
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--baseline", required=True, type=Path)
    parser.add_argument("--reference-root", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args(argv)
    print(json.dumps(generate(**vars(args)), ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
