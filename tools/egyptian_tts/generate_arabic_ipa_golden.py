#!/usr/bin/env python3
"""Generate pinned Arabic IPA phone/stress vectors for Kotlin tokenizer parity.

Uses the original frontend and eSpeak-NG arz voice at the model's immutable
revision. The ambiguous.tsv table is enabled, while the expensive generated
paradigm-context tag dump is deliberately disabled. This is an intermediate
reference for IPA segmentation/stress, not full context-sensitive G2P parity.
"""
from __future__ import annotations

import argparse
import base64
import gzip
import hashlib
import importlib.util
import io
import json
import os
import sys
import types
from pathlib import Path
from typing import Any

MODEL_REVISION = "608ae27657690b44f18559a44f68b743e7c5604e"
DIGIT_TRANSLATION = str.maketrans("٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹", "01234567890123456789")


def normalize_unicode_digits(value: str) -> str:
    return value.translate(DIGIT_TRANSLATION)


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def encode_symbol(symbol: str) -> str:
    return base64.urlsafe_b64encode(symbol.encode("utf-8")).decode("ascii").rstrip("=")


def encode_ipa_words(words: list[list[tuple[str, int, int]]]) -> str:
    """Encode word boundaries, phone symbols and stress; optional is 0 for IPA phones."""
    return ";".join(",".join(f"{encode_symbol(symbol)}@{int(stress)}" for symbol, stress, _optional in word)
                     for word in words)


def load_reference_module(reference_root: Path):
    code_root = reference_root / "code"
    if str(code_root) not in sys.path:
        sys.path.insert(0, str(code_root))

    # Keep the pinned ambiguous.tsv readings; skip only the costly generated
    # paradigms dump so this fixture can be regenerated inside CI predictably.
    os.environ["ARZ_LEXICON"] = "on"
    import arz_frontend.lexicon as lexicon_module
    lexicon_module.Lexicon._load_dump = lambda self: None

    package_root = code_root / "tiny_voca"
    text_path = package_root / "text.py"
    if not text_path.is_file():
        raise RuntimeError(f"Pinned reference frontend missing: {text_path}")
    package = types.ModuleType("tiny_voca")
    package.__path__ = [str(package_root)]
    package.__package__ = "tiny_voca"
    sys.modules["tiny_voca"] = package
    sys.modules.pop("tiny_voca.text", None)
    spec = importlib.util.spec_from_file_location("tiny_voca.text", text_path)
    if spec is None or spec.loader is None:
        raise RuntimeError("Could not load pinned tiny_voca.text")
    module = importlib.util.module_from_spec(spec)
    sys.modules["tiny_voca.text"] = module
    spec.loader.exec_module(module)
    return module


def generate(*, baseline: Path, reference_root: Path, espeak_root: Path,
             dizione_data: Path, output: Path) -> dict[str, Any]:
    reference_root = reference_root.resolve(strict=True)
    espeak_root = espeak_root.resolve(strict=True)
    dizione_data = dizione_data.resolve(strict=True)

    source_manifest = json.loads((reference_root / "SOURCE_MANIFEST.json").read_text(encoding="utf-8"))
    if source_manifest.get("revision") != MODEL_REVISION:
        raise RuntimeError("Reference source revision does not match pinned model revision")
    if not (espeak_root / "src/espeak-ng").is_file() or not (espeak_root / "espeak-ng-data").is_dir():
        raise RuntimeError("Pinned Cairene eSpeak source/build/data is incomplete")
    if not (dizione_data / "g2p.npz").is_file():
        raise RuntimeError("Pinned Dizione G2P data is missing")

    os.environ["ARZ_ESPEAK_ROOT"] = str(espeak_root)
    os.environ["ESPEAK_DATA_PATH"] = str(espeak_root / "espeak-ng-data")
    os.environ["DIZIONE_DATA"] = str(dizione_data)
    reference = load_reference_module(reference_root)

    baseline_data = json.loads(baseline.read_text(encoding="utf-8"))
    if baseline_data.get("model_revision") != MODEL_REVISION:
        raise RuntimeError("Baseline does not match the pinned model revision")
    records = baseline_data.get("records", [])
    expected_ids = [f"EG{i:02d}" for i in range(1, 31)]
    if [record.get("id") for record in records] != expected_ids:
        raise RuntimeError("Baseline cases must be EG01..EG30 in canonical order")

    lines = [
        "# repository=oddadmix/tiny-voca-neural-egyptian-code-switching",
        f"# revision={MODEL_REVISION}",
        "# lexicon_mode=ambiguous.tsv; generated paradigm-context dump disabled",
        "# columns=case_id<TAB>arabic_run_index<TAB>ipa_utf8<TAB>word_phone_stress_vectors",
    ]
    run_count = 0
    phone_count = 0
    for record in records:
        case_id = record["id"]
        text = normalize_unicode_digits(record["text"])
        if text != record["frontend_input"]:
            raise RuntimeError(f"{case_id}: normalized input differs from pinned baseline")
        phrases = reference.split_phrases(text)
        phrase_runs = [reference.runs(phrase) for phrase, _punctuation in phrases]
        arabic_runs = [run_text for runs in phrase_runs for kind, run_text, _article in runs if kind == "ar"]
        ipa_runs = reference._egyptian(arabic_runs, None, text)
        if len(arabic_runs) != len(ipa_runs):
            raise RuntimeError(f"{case_id}: Arabic run/IPA count mismatch")
        for run_index, ipa in enumerate(ipa_runs):
            words = reference.tokenize_ipa(ipa)
            lines.append("\t".join((case_id, str(run_index), ipa, encode_ipa_words(words))))
            run_count += 1
            phone_count += sum(len(word) for word in words)

    if run_count != 48:
        raise RuntimeError(f"Expected 48 Arabic runs from 30 sentences; got {run_count}")
    output.parent.mkdir(parents=True, exist_ok=True)
    raw = ("\n".join(lines) + "\n").encode("utf-8")
    buffer = io.BytesIO()
    with gzip.GzipFile(filename="", mode="wb", fileobj=buffer, compresslevel=9, mtime=0) as compressed:
        compressed.write(raw)
    encoded = base64.b64encode(buffer.getvalue()) + b"\n"
    output.write_bytes(encoded)
    return {
        "cases": len(records),
        "arabic_runs": run_count,
        "phone_tokens": phone_count,
        "uncompressed_tsv_bytes": len(raw),
        "output_bytes": output.stat().st_size,
        "sha256": sha256(output),
        "reference_mode": "pinned ambiguous.tsv; generated paradigm-context dump disabled",
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--baseline", required=True, type=Path)
    parser.add_argument("--reference-root", required=True, type=Path)
    parser.add_argument("--espeak-root", required=True, type=Path)
    parser.add_argument("--dizione-data", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args(argv)
    result = generate(**vars(args))
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
