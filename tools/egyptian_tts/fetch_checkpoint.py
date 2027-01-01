#!/usr/bin/env python3
"""Fetch and verify the published Egyptian PyTorch checkpoint at its immutable revision.

The checkpoint is never committed to Git. This script verifies the downloaded bytes against
the publisher's SHA-256 and writes them atomically into a fresh CI workspace directory.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import sys
from typing import Any

MODEL_REPOSITORY = "oddadmix/tiny-voca-neural-egyptian-code-switching"
MODEL_REVISION = "608ae27657690b44f18559a44f68b743e7c5604e"
CHECKPOINT_NAME = "tiny-voca-neural-egyptian-code-switching.pt"
CHECKPOINT_SHA256 = "a4bafd7ed91476f49c7a348668913ab3985b4f7e845a131ac31cee5dac825344"
CHECKPOINT_XET_HASH = "26ff0df96c81713a90d5a0f10652b7e880eb2c4206ade48b2bd98d64f7b615fe"
MIN_BYTES = 1 * 1024 * 1024
MAX_BYTES = 64 * 1024 * 1024


class CheckpointError(RuntimeError):
    """Raised when the pinned checkpoint cannot be retrieved or verified."""


def hash_file(path: Path) -> tuple[int, str]:
    size = 0
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            size += len(chunk)
            digest.update(chunk)
    return size, digest.hexdigest()


def fetch_checkpoint(
    output: Path,
    hf_download: Any,
    *,
    expected_sha256: str = CHECKPOINT_SHA256,
    min_bytes: int = MIN_BYTES,
    max_bytes: int = MAX_BYTES,
) -> dict[str, Any]:
    output = Path(output)
    if output.exists():
        raise CheckpointError(f"refusing to overwrite existing checkpoint path: {output}")
    if len(expected_sha256) != 64 or any(ch not in "0123456789abcdef" for ch in expected_sha256):
        raise CheckpointError("expected checkpoint SHA-256 must be 64 lowercase hexadecimal characters")
    if min_bytes <= 0 or max_bytes < min_bytes:
        raise CheckpointError("invalid checkpoint size bounds")

    try:
        downloaded = hf_download(
            repo_id=MODEL_REPOSITORY,
            filename=CHECKPOINT_NAME,
            repo_type="model",
            revision=MODEL_REVISION,
        )
    except Exception as exc:
        raise CheckpointError(f"Hugging Face checkpoint download failed: {type(exc).__name__}: {exc}") from exc

    source = Path(downloaded)
    if not source.is_file():
        raise CheckpointError(f"download helper did not return a regular file: {source}")
    size, digest = hash_file(source)
    if not min_bytes <= size <= max_bytes:
        raise CheckpointError(f"checkpoint size outside bounds: {size} bytes (expected {min_bytes}..{max_bytes})")
    if digest != expected_sha256:
        raise CheckpointError(
            f"checkpoint SHA-256 mismatch: expected {expected_sha256}, received {digest}"
        )

    output.parent.mkdir(parents=True, exist_ok=True)
    temporary = output.with_name(output.name + ".partial")
    if temporary.exists():
        temporary.unlink()
    try:
        with source.open("rb") as src, temporary.open("xb") as dst:
            shutil.copyfileobj(src, dst, length=1024 * 1024)
            dst.flush()
            os.fsync(dst.fileno())
        copied_size, copied_digest = hash_file(temporary)
        if copied_size != size or copied_digest != expected_sha256:
            raise CheckpointError("checkpoint changed while copying into the CI workspace")
        os.replace(temporary, output)
    except Exception:
        temporary.unlink(missing_ok=True)
        raise

    record = {
        "repository": MODEL_REPOSITORY,
        "revision": MODEL_REVISION,
        "filename": CHECKPOINT_NAME,
        "bytes": size,
        "sha256": digest,
        "xet_hash": CHECKPOINT_XET_HASH,
        "license": "Apache-2.0 (checkpoint and Python model code; eSpeak source is separately GPL-3.0)",
        "storage": "CI workspace only; never commit weights to Git",
    }
    info_path = output.parent / "CHECKPOINT_INFO.json"
    info_path.write_text(json.dumps(record, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return record


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True, help="fresh path for the verified .pt file")
    args = parser.parse_args(argv)
    try:
        from huggingface_hub import hf_hub_download
    except ImportError:
        print("ERROR: install the pinned dependency: huggingface_hub==2.8.0", file=sys.stderr)
        return 2
    try:
        result = fetch_checkpoint(args.output, hf_hub_download)
    except Exception as exc:
        print(f"ERROR: {type(exc).__name__}: {exc}", file=sys.stderr)
        return 2
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
