#!/usr/bin/env python3
"""Fetch and verify the pinned Egyptian Tiny-Voca ONNX asset.

This is a developer-side acquisition/inspection tool. It does not add model
weights to the APK, execute synthesis, or replace the unfinished text frontend.
Only the immutable upstream revision recorded in the manifest is used by the
CLI. The download is written to a temporary sibling file and atomically moved
into place only after its SHA-256 digest has matched the pinned value.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import tempfile
import urllib.request
from pathlib import Path
from typing import Any

MODEL_REPOSITORY = "oddadmix/tiny-voca-neural-egyptian-code-switching"
MODEL_REVISION = "608ae27657690b44f18559a44f68b743e7c5604e"
MODEL_FILENAME = "tiny-voca-neural-egyptian-fp32.onnx"
MODEL_URL = (
    "https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/"
    "resolve/608ae27657690b44f18559a44f68b743e7c5604e/"
    "tiny-voca-neural-egyptian-fp32.onnx"
)
EXPECTED_SHA256 = "f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64"
MAX_DOWNLOAD_BYTES = 40 * 1024 * 1024
CHUNK_SIZE = 1024 * 1024
DEFAULT_OUTPUT = Path("build/egyptian-tts") / MODEL_FILENAME


class AssetVerificationError(RuntimeError):
    """Raised when the downloaded or existing model does not match its pin."""


def _check_digest_string(expected_sha256: str) -> str:
    digest = expected_sha256.strip().lower()
    if len(digest) != 64 or any(ch not in "0123456789abcdef" for ch in digest):
        raise ValueError("expected_sha256 must be exactly 64 hexadecimal characters")
    return digest


def sha256_file(path: Path, *, max_bytes: int = MAX_DOWNLOAD_BYTES) -> tuple[int, str]:
    """Return (size, SHA-256) while enforcing a strict file-size ceiling."""
    total = 0
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        while True:
            chunk = stream.read(CHUNK_SIZE)
            if not chunk:
                break
            total += len(chunk)
            if total > max_bytes:
                raise AssetVerificationError(
                    f"model exceeds the {max_bytes}-byte safety limit"
                )
            digest.update(chunk)
    if total == 0:
        raise AssetVerificationError("model file is empty")
    return total, digest.hexdigest()


def verify_existing(
    path: Path,
    *,
    expected_sha256: str = EXPECTED_SHA256,
    max_bytes: int = MAX_DOWNLOAD_BYTES,
) -> dict[str, Any]:
    """Verify a previously downloaded file without changing it."""
    expected = _check_digest_string(expected_sha256)
    if not path.is_file():
        raise AssetVerificationError(f"model file does not exist: {path}")
    size, actual = sha256_file(path, max_bytes=max_bytes)
    if actual != expected:
        raise AssetVerificationError(
            f"SHA-256 mismatch: expected {expected}, got {actual}"
        )
    return {"path": str(path), "bytes": size, "sha256": actual, "verified": True}


def download_and_verify(
    url: str,
    destination: Path,
    *,
    expected_sha256: str = EXPECTED_SHA256,
    max_bytes: int = MAX_DOWNLOAD_BYTES,
    timeout_seconds: int = 90,
    opener: Any | None = None,
) -> dict[str, Any]:
    """Stream an HTTPS asset, verify it, then atomically replace destination.

    The opener is injectable for deterministic unit tests. Production CLI calls
    use urllib.request.urlopen and only the immutable URL above.
    """
    expected = _check_digest_string(expected_sha256)
    if max_bytes <= 0:
        raise ValueError("max_bytes must be positive")
    if not url.lower().startswith("https://"):
        raise ValueError("model download URL must use HTTPS")

    destination = Path(destination)
    destination.parent.mkdir(parents=True, exist_ok=True)
    request = urllib.request.Request(
        url,
        headers={
            "User-Agent": "DRAK-AI-Egyptian-TTS-AssetVerifier/1.0",
            "Accept": "application/octet-stream",
        },
    )
    open_url = opener or urllib.request.urlopen
    temp_path: Path | None = None
    digest = hashlib.sha256()
    total = 0

    try:
        with open_url(request, timeout=timeout_seconds) as response:
            status = response.getcode()
            if status is not None and status != 200:
                raise AssetVerificationError(f"model server returned HTTP {status}")

            headers = getattr(response, "headers", {})
            content_length = headers.get("Content-Length") if headers else None
            if content_length:
                try:
                    declared_size = int(content_length)
                except (TypeError, ValueError):
                    declared_size = None
                if declared_size is not None and declared_size > max_bytes:
                    raise AssetVerificationError(
                        f"server declared {declared_size} bytes; limit is {max_bytes}"
                    )

            file_descriptor, temp_name = tempfile.mkstemp(
                prefix=f".{destination.name}.",
                suffix=".part",
                dir=str(destination.parent),
            )
            temp_path = Path(temp_name)
            with os.fdopen(file_descriptor, "wb") as output:
                while True:
                    chunk = response.read(CHUNK_SIZE)
                    if not chunk:
                        break
                    total += len(chunk)
                    if total > max_bytes:
                        raise AssetVerificationError(
                            f"download exceeded the {max_bytes}-byte safety limit"
                        )
                    digest.update(chunk)
                    output.write(chunk)
                output.flush()
                os.fsync(output.fileno())

        if total == 0:
            raise AssetVerificationError("downloaded model is empty")

        actual = digest.hexdigest()
        if actual != expected:
            raise AssetVerificationError(
                f"SHA-256 mismatch: expected {expected}, got {actual}"
            )

        os.replace(temp_path, destination)
        temp_path = None
        return {
            "path": str(destination),
            "bytes": total,
            "sha256": actual,
            "verified": True,
            "source_revision": MODEL_REVISION if url == MODEL_URL else "custom-test-url",
        }
    finally:
        if temp_path is not None:
            try:
                temp_path.unlink(missing_ok=True)
            except OSError:
                pass


def inspect_onnx_contract(path: Path) -> dict[str, Any]:
    """Load ONNX metadata with Python ONNX Runtime and validate tensor names.

    This only opens the graph and inspects metadata; it does not synthesize audio.
    Install the optional package with pip install onnxruntime to use it.
    """
    try:
        import onnxruntime as ort  # type: ignore[import-not-found]
    except ImportError as exc:
        raise RuntimeError(
            "ONNX inspection requires the optional Python package: pip install onnxruntime"
        ) from exc

    options = ort.SessionOptions()
    options.intra_op_num_threads = 1
    session = ort.InferenceSession(
        str(path), sess_options=options, providers=["CPUExecutionProvider"]
    )
    inputs = {item.name: item for item in session.get_inputs()}
    outputs = {item.name: item for item in session.get_outputs()}

    expected_inputs = {
        "tokens": ("tensor(int64)", 2),
        "stress": ("tensor(int64)", 2),
        "voice": ("tensor(int64)", 1),
        "speed": ("tensor(float)", 1),
    }
    expected_outputs = {
        "audio": ("tensor(float)", 2),
        "durations": ("tensor(int64)", 2),
    }

    def check_contract(
        actual: dict[str, Any], expected: dict[str, tuple[str, int]], kind: str
    ) -> None:
        missing = sorted(set(expected) - set(actual))
        unexpected = sorted(set(actual) - set(expected))
        if missing or unexpected:
            raise AssetVerificationError(
                f"unexpected ONNX {kind} names: missing={missing}, unexpected={unexpected}"
            )
        for name, (expected_type, expected_rank) in expected.items():
            item = actual[name]
            if item.type != expected_type or len(item.shape) != expected_rank:
                raise AssetVerificationError(
                    f"ONNX {kind} {name!r} has type/shape {item.type}/{item.shape}; "
                    f"expected {expected_type} with rank {expected_rank}"
                )

    check_contract(inputs, expected_inputs, "input")
    check_contract(outputs, expected_outputs, "output")
    return {
        "inputs": {
            name: {"type": item.type, "shape": item.shape}
            for name, item in inputs.items()
        },
        "outputs": {
            name: {"type": item.type, "shape": item.shape}
            for name, item in outputs.items()
        },
        "provider": "CPUExecutionProvider",
        "inference_executed": False,
    }


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument(
        "--verify-existing",
        type=Path,
        metavar="PATH",
        help="verify an existing ONNX file without downloading it",
    )
    parser.add_argument(
        "--output",
        type=Path,
        default=DEFAULT_OUTPUT,
        help=f"download destination (default: {DEFAULT_OUTPUT})",
    )
    parser.add_argument(
        "--inspect-onnx",
        action="store_true",
        help="also inspect graph input/output metadata using optional Python ONNX Runtime",
    )
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    try:
        if args.verify_existing is not None:
            result = verify_existing(args.verify_existing)
            model_path = args.verify_existing
        else:
            result = download_and_verify(MODEL_URL, args.output)
            model_path = args.output
        if args.inspect_onnx:
            result["onnx_contract"] = inspect_onnx_contract(model_path)
        print(json.dumps(result, ensure_ascii=False, indent=2))
        return 0
    except (AssetVerificationError, OSError, ValueError, RuntimeError) as exc:
        print(f"ERROR: {exc}")
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
