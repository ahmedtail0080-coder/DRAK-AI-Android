#!/usr/bin/env python3
"""Fetch the exact upstream Egyptian TTS frontend sources at a pinned revision.

This acquisition step downloads source only; it does not build eSpeak, run G2P,
load the ONNX graph, or synthesize audio. It keeps the Android port tied to the
same immutable frontend implementation as the checkpoint.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import shutil
import sys
from pathlib import Path
from typing import Any

MODEL_REPOSITORY = "oddadmix/tiny-voca-neural-egyptian-code-switching"
MODEL_REVISION = "608ae27657690b44f18559a44f68b743e7c5604e"
MODEL_URL = f"https://huggingface.co/{MODEL_REPOSITORY}"
ALLOW_PATTERNS = [
    "LICENSE",
    "README.md",
    "config.json",
    "code/**",
    "phonemizer/**",
    "espeak-ng-arz.tar.gz",
]
REQUIRED_PATHS = [
    "LICENSE",
    "README.md",
    "config.json",
    "code/tiny_voca_neural.py",
    "code/tiny_voca/text.py",
    "code/arz_frontend",
    "code/dizione",
    "phonemizer",
    "espeak-ng-arz.tar.gz",
]


class SourceBundleError(RuntimeError):
    """Raised when the downloaded reference source is incomplete or unsafe."""


def validate_source_tree(root: Path) -> None:
    root = root.resolve(strict=True)
    missing: list[str] = []
    for relative in REQUIRED_PATHS:
        candidate = root / relative
        if not candidate.exists():
            missing.append(relative)
            continue
        if candidate.is_dir() and not any(p.is_file() for p in candidate.rglob("*")):
            missing.append(f"{relative} (empty directory)")
    if missing:
        raise SourceBundleError(
            "Pinned reference snapshot is missing required paths: " + ", ".join(missing)
        )


def sha256_file(path: Path) -> tuple[int, str]:
    digest = hashlib.sha256()
    size = 0
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            size += len(chunk)
            digest.update(chunk)
    return size, digest.hexdigest()


def source_manifest(root: Path) -> list[dict[str, Any]]:
    root = root.resolve(strict=True)
    records: list[dict[str, Any]] = []
    for path in sorted(root.rglob("*")):
        if not path.is_file():
            continue
        relative = path.relative_to(root)
        if ".cache" in relative.parts:
            continue
        resolved = path.resolve(strict=True)
        if not resolved.is_relative_to(root):
            raise SourceBundleError(f"Reference source escaped output directory: {relative}")
        size, digest = sha256_file(resolved)
        records.append({"path": relative.as_posix(), "bytes": size, "sha256": digest})
    if not records:
        raise SourceBundleError("No source files were downloaded")
    return records


def write_provenance(root: Path, records: list[dict[str, Any]]) -> None:
    payload = {
        "repository": MODEL_REPOSITORY,
        "revision": MODEL_REVISION,
        "source_url": MODEL_URL,
        "allow_patterns": ALLOW_PATTERNS,
        "file_count": len(records),
        "files": records,
        "important_boundary": (
            "Reference source only. No Android JNI binary is built, no code is executed, "
            "and no speech is synthesized by this acquisition step."
        ),
    }
    (root / "SOURCE_MANIFEST.json").write_text(
        json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    (root / "SHA256SUMS.txt").write_text(
        "".join(f"{item['sha256']}  {item['path']}\n" for item in records),
        encoding="utf-8",
    )
    info = (
        f"Repository: {MODEL_REPOSITORY}\n"
        f"Revision: {MODEL_REVISION}\n"
        f"Source: {MODEL_URL}\n"
        f"Files: {len(records)}\n"
        "Included: code/, Dizione/phonemizer data, config, README, and GPL-3.0 "
        "Cairene eSpeak-NG source archive.\n"
        "This is an inspection/reference artifact, not an Android runtime bundle.\n"
    )
    (root / "SOURCE_INFO.txt").write_text(info, encoding="utf-8")


def fetch_reference_source(output: Path, snapshot_download: Any) -> dict[str, Any]:
    output = Path(output)
    if output.exists() and any(output.iterdir()):
        raise SourceBundleError(
            f"Output directory is not empty: {output}; choose a fresh build/ directory"
        )
    output.mkdir(parents=True, exist_ok=True)
    snapshot_download(
        repo_id=MODEL_REPOSITORY,
        repo_type="model",
        revision=MODEL_REVISION,
        allow_patterns=ALLOW_PATTERNS,
        local_dir=str(output),
    )
    # Hugging Face local_dir bookkeeping is not part of the pinned source bundle.
    shutil.rmtree(output / ".cache", ignore_errors=True)
    validate_source_tree(output)
    records = source_manifest(output)
    write_provenance(output, records)
    return {
        "repository": MODEL_REPOSITORY,
        "revision": MODEL_REVISION,
        "directory": str(output),
        "file_count": len(records),
        "files": records,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--output",
        type=Path,
        default=Path("build/egyptian-tts-reference-source"),
        help="fresh output directory for the pinned upstream source",
    )
    args = parser.parse_args(argv)
    try:
        from huggingface_hub import snapshot_download
    except ImportError:
        print(
            "ERROR: install the pinned dependency: "
            "python -m pip install huggingface_hub==1.16.1",
            file=sys.stderr,
        )
        return 2
    try:
        result = fetch_reference_source(args.output, snapshot_download)
    except Exception as exc:  # preserve actionable upstream/network errors in CI
        print(f"ERROR: {type(exc).__name__}: {exc}", file=sys.stderr)
        return 2
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
