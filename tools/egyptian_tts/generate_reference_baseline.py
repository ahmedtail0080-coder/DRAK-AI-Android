#!/usr/bin/env python3
"""Generate pinned Python frontend baseline vectors for the 30 Egyptian TTS cases.

This first baseline deliberately runs with ARZ_LEXICON=off because the generated
paradigm-context dump is a separate, expensive context layer. Outputs must not
be described as full contextual parity until that layer is enabled and tested.
"""
from __future__ import annotations
import argparse, hashlib, json, os, re, sys
from pathlib import Path
from typing import Any

MODEL_REVISION = "608ae27657690b44f18559a44f68b743e7c5604e"
CORPUS_PATTERN = re.compile(r"^\|\s*(EG\d{2})\s*\|[^|]*\|\s*(.*?)\s*\|\s*$", re.MULTILINE)
DIGIT_TRANSLATION = str.maketrans("٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹", "01234567890123456789")


class BaselineError(RuntimeError):
    """Raised when the pinned source or canonical corpus is inconsistent."""


def normalize_unicode_digits(text: str) -> str:
    """Map Arabic-Indic and Eastern-Arabic/Persian digits to ASCII digits."""
    return text.translate(DIGIT_TRANSLATION)


def read_corpus(path: Path) -> list[dict[str, str]]:
    raw = path.read_text(encoding="utf-8")
    matches = [{"id": m.group(1), "text": m.group(2)} for m in CORPUS_PATTERN.finditer(raw)]
    expected = [f"EG{i:02d}" for i in range(1, 31)]
    ids = [record["id"] for record in matches]
    if ids != expected:
        raise BaselineError(f"canonical corpus IDs must be EG01..EG30 in order; found {ids!r}")
    return matches


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def generate_baseline(*, corpus_path: Path, reference_root: Path, espeak_root: Path, dizione_data: Path) -> dict[str, Any]:
    reference_root = reference_root.resolve(strict=True)
    espeak_root = espeak_root.resolve(strict=True)
    dizione_data = dizione_data.resolve(strict=True)
    manifest = json.loads((reference_root / "SOURCE_MANIFEST.json").read_text(encoding="utf-8"))
    if manifest.get("revision") != MODEL_REVISION:
        raise BaselineError("reference source manifest does not match the pinned revision")
    if not (espeak_root / "src/espeak-ng").is_file() or not (espeak_root / "espeak-ng-data").is_dir():
        raise BaselineError("Cairene eSpeak binary/data is missing under --espeak-root")
    if not dizione_data.is_dir() or not (dizione_data / "g2p.npz").is_file():
        raise BaselineError("pinned Dizione data directory is incomplete")

    os.environ["ARZ_ESPEAK_ROOT"] = str(espeak_root)
    os.environ["ESPEAK_DATA_PATH"] = str(espeak_root)
    os.environ["DIZIONE_DATA"] = str(dizione_data)
    os.environ["ARZ_LEXICON"] = "off"
    os.environ["PYTHONPATH"] = str(reference_root / "code") + os.pathsep + os.environ.get("PYTHONPATH", "")
    sys.path.insert(0, str(reference_root / "code"))
    # Import only tiny_voca.text. Importing the package __init__ would also
    # load the PyTorch acoustic model, which is unnecessary for G2P baselines.
    package_root = reference_root / "code" / "tiny_voca"
    package = types.ModuleType("tiny_voca")
    package.__path__ = [str(package_root)]
    sys.modules["tiny_voca"] = package
    sys.modules.pop("tiny_voca.text", None)
    module_name = "tiny_voca.text"
    spec = importlib.util.spec_from_file_location(module_name, package_root / "text.py")
    if spec is None or spec.loader is None:
        raise BaselineError("could not load pinned tiny_voca.text module")
    reference_text = importlib.util.module_from_spec(spec)
    sys.modules[module_name] = reference_text
    spec.loader.exec_module(reference_text)

    records: list[dict[str, Any]] = []
    for case in read_corpus(corpus_path):
        frontend_input = normalize_unicode_digits(case["text"])
        result = reference_text.phonemize(frontend_input)
        lengths = {len(result.symbols), len(result.ids), len(result.stress), len(result.optional)}
        if len(lengths) != 1:
            raise BaselineError(f"{case['id']}: symbol/ID/stress/optional lengths differ")
        if result.symbols[0] != "<bos>" or result.symbols[-1] != "<eos>":
            raise BaselineError(f"{case['id']}: missing BOS/EOS boundaries")
        records.append({
            "id": case["id"], "text": case["text"], "frontend_input": frontend_input,
            "symbols": list(result.symbols), "token_ids": [int(v) for v in result.ids],
            "stress_ids": [int(v) for v in result.stress], "optional_flags": [int(v) for v in result.optional],
            "unknown_phones": list(result.unknown), "diacritized_runs": list(result.diacritized),
        })
    return {
        "schema_version": 1,
        "model_repository": "oddadmix/tiny-voca-neural-egyptian-code-switching",
        "model_revision": MODEL_REVISION,
        "frontend_version": reference_text.FRONTEND_VERSION,
        "frontend_fingerprint": reference_text.frontend_fingerprint(),
        "frontend_runtime": reference_text.frontend_runtime(),
        "corpus_sha256": sha256_file(corpus_path),
        "corpus_count": len(records),
        "reference_mode": "ARZ_LEXICON=off; shape rules active; generated paradigm-context dump disabled",
        "unicode_digit_normalization": "U+0660..U+0669 and U+06F0..U+06F9 mapped to ASCII 0..9 before the pinned frontend",
        "espeak_voice": "arz",
        "espeak_build_sha256": sha256_file(espeak_root / "src/espeak-ng"),
        "dizione_data_sha256": sha256_file(dizione_data / "g2p.npz"),
        "sample_rate_hz": 24000,
        "records": records,
        "limitations": [
            "This is a reference baseline, not Kotlin parity evidence.",
            "ARZ_LEXICON=off disables the generated paradigm-context lexicon; homograph and contextual gender decisions can differ from the full frontend.",
            "No ONNX inference or audio listening/scoring is performed by this script.",
        ],
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--corpus", required=True, type=Path)
    parser.add_argument("--reference-root", required=True, type=Path)
    parser.add_argument("--espeak-root", required=True, type=Path)
    parser.add_argument("--dizione-data", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args(argv)
    result = generate_baseline(corpus_path=args.corpus, reference_root=args.reference_root,
                               espeak_root=args.espeak_root, dizione_data=args.dizione_data)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({
        "output": str(args.output), "corpus_count": result["corpus_count"],
        "frontend_version": result["frontend_version"], "reference_mode": result["reference_mode"],
        "total_tokens": sum(len(r["token_ids"]) for r in result["records"]),
        "unknown_phone_count": sum(len(r["unknown_phones"]) for r in result["records"]),
    }, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
