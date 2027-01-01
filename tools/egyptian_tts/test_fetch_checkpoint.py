import hashlib
import tempfile
import unittest
from pathlib import Path

from fetch_checkpoint import (
    CHECKPOINT_NAME,
    MODEL_REPOSITORY,
    MODEL_REVISION,
    CheckpointError,
    fetch_checkpoint,
)


class CheckpointFetchTests(unittest.TestCase):
    def test_download_is_pinned_to_repo_revision_and_filename_and_verified(self):
        payload = b"x" * (1024 * 1024)
        expected = hashlib.sha256(payload).hexdigest()
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            cached = root / "cached.pt"
            cached.write_bytes(payload)
            output = root / "output" / CHECKPOINT_NAME
            calls = []

            def fake_download(**kwargs):
                calls.append(kwargs)
                return str(cached)

            result = fetch_checkpoint(
                output, fake_download, expected_sha256=expected, min_bytes=1024, max_bytes=2 * 1024 * 1024
            )
            self.assertEqual(calls, [{
                "repo_id": MODEL_REPOSITORY, "filename": CHECKPOINT_NAME,
                "repo_type": "model", "revision": MODEL_REVISION,
            }])
            self.assertEqual(output.read_bytes(), payload)
            self.assertEqual(result["sha256"], expected)
            self.assertTrue((output.parent / "CHECKPOINT_INFO.json").is_file())
            self.assertFalse(output.with_name(output.name + ".partial").exists())

    def test_wrong_sha256_is_rejected_and_partial_is_removed(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            cached = root / "cached.pt"
            cached.write_bytes(b"x" * 1024)
            output = root / "out" / CHECKPOINT_NAME
            with self.assertRaisesRegex(CheckpointError, "SHA-256 mismatch"):
                fetch_checkpoint(
                    output, lambda **kwargs: str(cached), expected_sha256="0" * 64,
                    min_bytes=512, max_bytes=2048
                )
            self.assertFalse(output.exists())

    def test_oversize_and_undersize_files_are_rejected(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            cached = root / "cached.pt"
            cached.write_bytes(b"tiny")
            with self.assertRaisesRegex(CheckpointError, "size outside bounds"):
                fetch_checkpoint(
                    root / "out.pt", lambda **kwargs: str(cached), expected_sha256="0" * 64,
                    min_bytes=512, max_bytes=2048
                )

    def test_missing_download_file_is_rejected(self):
        with tempfile.TemporaryDirectory() as temp:
            with self.assertRaisesRegex(CheckpointError, "regular file"):
                fetch_checkpoint(
                    Path(temp) / "out.pt", lambda **kwargs: Path(temp) / "missing.pt",
                    expected_sha256="0" * 64, min_bytes=512, max_bytes=2048
                )

    def test_hugging_face_failure_is_reported_as_checkpoint_error(self):
        with tempfile.TemporaryDirectory() as temp:
            def fail(**kwargs):
                raise OSError("offline")
            with self.assertRaisesRegex(CheckpointError, "download failed"):
                fetch_checkpoint(Path(temp) / "out.pt", fail)

    def test_existing_output_is_never_overwritten(self):
        with tempfile.TemporaryDirectory() as temp:
            output = Path(temp) / "out.pt"
            output.write_bytes(b"keep")
            with self.assertRaisesRegex(CheckpointError, "refusing to overwrite"):
                fetch_checkpoint(output, lambda **kwargs: self.fail("must not download"))


if __name__ == "__main__":
    unittest.main()
