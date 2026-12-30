from __future__ import annotations

import hashlib
import tempfile
import unittest
from pathlib import Path

from verify_model_asset import (
    EXPECTED_SHA256,
    MODEL_REVISION,
    MODEL_URL,
    AssetVerificationError,
    download_and_verify,
    verify_existing,
)


class FakeResponse:
    def __init__(self, body: bytes, status: int = 200, declared_length: int | None = None):
        self._body = body
        self._offset = 0
        self._status = status
        self.headers = {}
        if declared_length is not None:
            self.headers["Content-Length"] = str(declared_length)

    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc_value, traceback):
        return False

    def getcode(self):
        return self._status

    def read(self, size: int = -1) -> bytes:
        if self._offset >= len(self._body):
            return b""
        if size < 0:
            size = len(self._body) - self._offset
        chunk = self._body[self._offset : self._offset + size]
        self._offset += len(chunk)
        return chunk


class EgyptianModelAssetTests(unittest.TestCase):
    def test_model_pin_uses_an_immutable_revision_and_sha256(self):
        self.assertIn(f"/resolve/{MODEL_REVISION}/", MODEL_URL)
        self.assertNotIn("/resolve/main/", MODEL_URL)
        self.assertEqual(64, len(EXPECTED_SHA256))
        self.assertEqual(EXPECTED_SHA256, EXPECTED_SHA256.lower())

    def test_download_verifies_and_atomically_replaces_destination(self):
        body = b"verified-model-bytes"
        digest = hashlib.sha256(body).hexdigest()
        response = FakeResponse(body, declared_length=len(body))
        with tempfile.TemporaryDirectory() as folder:
            destination = Path(folder) / "model.onnx"
            destination.write_bytes(b"old-valid-or-invalid-file")
            result = download_and_verify(
                MODEL_URL,
                destination,
                expected_sha256=digest,
                opener=lambda request, timeout: response,
            )
            self.assertEqual(body, destination.read_bytes())
            self.assertEqual(len(body), result["bytes"])
            self.assertEqual(digest, result["sha256"])
            self.assertTrue(result["verified"])
            self.assertEqual(MODEL_REVISION, result["source_revision"])
            self.assertEqual([], list(Path(folder).glob("*.part")))

    def test_bad_digest_preserves_old_destination_and_removes_partial_file(self):
        body = b"wrong-model-bytes"
        response = FakeResponse(body)
        with tempfile.TemporaryDirectory() as folder:
            destination = Path(folder) / "model.onnx"
            destination.write_bytes(b"keep-me")
            with self.assertRaisesRegex(AssetVerificationError, "SHA-256 mismatch"):
                download_and_verify(
                    MODEL_URL,
                    destination,
                    expected_sha256="0" * 64,
                    opener=lambda request, timeout: response,
                )
            self.assertEqual(b"keep-me", destination.read_bytes())
            self.assertEqual([], list(Path(folder).glob("*.part")))

    def test_download_size_limit_is_enforced_for_actual_stream(self):
        response = FakeResponse(b"four")
        with tempfile.TemporaryDirectory() as folder:
            destination = Path(folder) / "model.onnx"
            with self.assertRaisesRegex(AssetVerificationError, "safety limit"):
                download_and_verify(
                    MODEL_URL,
                    destination,
                    expected_sha256=hashlib.sha256(b"four").hexdigest(),
                    max_bytes=3,
                    opener=lambda request, timeout: response,
                )
            self.assertFalse(destination.exists())
            self.assertEqual([], list(Path(folder).glob("*.part")))

    def test_declared_oversize_is_rejected_before_writing(self):
        response = FakeResponse(b"", declared_length=101)
        with tempfile.TemporaryDirectory() as folder:
            destination = Path(folder) / "model.onnx"
            with self.assertRaisesRegex(AssetVerificationError, "server declared"):
                download_and_verify(
                    MODEL_URL,
                    destination,
                    expected_sha256="0" * 64,
                    max_bytes=100,
                    opener=lambda request, timeout: response,
                )
            self.assertFalse(destination.exists())

    def test_non_success_http_status_is_rejected(self):
        response = FakeResponse(b"not found", status=404)
        with tempfile.TemporaryDirectory() as folder:
            destination = Path(folder) / "model.onnx"
            with self.assertRaisesRegex(AssetVerificationError, "HTTP 404"):
                download_and_verify(
                    MODEL_URL,
                    destination,
                    expected_sha256="0" * 64,
                    opener=lambda request, timeout: response,
                )
            self.assertFalse(destination.exists())

    def test_empty_download_is_rejected(self):
        response = FakeResponse(b"")
        with tempfile.TemporaryDirectory() as folder:
            destination = Path(folder) / "model.onnx"
            with self.assertRaisesRegex(AssetVerificationError, "empty"):
                download_and_verify(
                    MODEL_URL,
                    destination,
                    expected_sha256=hashlib.sha256(b"").hexdigest(),
                    opener=lambda request, timeout: response,
                )
            self.assertFalse(destination.exists())

    def test_existing_asset_verification_checks_digest(self):
        body = b"existing-model"
        digest = hashlib.sha256(body).hexdigest()
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "model.onnx"
            path.write_bytes(body)
            result = verify_existing(path, expected_sha256=digest)
            self.assertEqual(len(body), result["bytes"])
            self.assertEqual(digest, result["sha256"])
            with self.assertRaisesRegex(AssetVerificationError, "SHA-256 mismatch"):
                verify_existing(path, expected_sha256="0" * 64)

    def test_non_https_url_is_rejected(self):
        with tempfile.TemporaryDirectory() as folder:
            with self.assertRaisesRegex(ValueError, "HTTPS"):
                download_and_verify(
                    "http://example.test/model.onnx",
                    Path(folder) / "model.onnx",
                    expected_sha256="0" * 64,
                    opener=lambda request, timeout: self.fail("network must not be opened"),
                )


if __name__ == "__main__":
    unittest.main()
