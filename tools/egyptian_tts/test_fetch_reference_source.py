import hashlib
import tempfile
import unittest
from pathlib import Path

from fetch_reference_source import (
    SourceBundleError,
    source_manifest,
    validate_source_tree,
    write_provenance,
)


class ReferenceSourceBundleTests(unittest.TestCase):
    def make_valid_tree(self, root: Path) -> None:
        files = [
            "README.md",
            "config.json",
            "code/tiny_voca_neural.py",
            "code/tiny_voca/text.py",
            "code/arz_frontend/frontend.py",
            "code/dizione/g2p.py",
            "phonemizer/dictionary.txt",
            "espeak-ng-arz.tar.gz",
        ]
        for name in files:
            path = root / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f"fixture:{name}\n", encoding="utf-8")

    def test_validates_required_pinned_source_components(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            self.make_valid_tree(root)
            validate_source_tree(root)

    def test_rejects_missing_reference_component(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            self.make_valid_tree(root)
            (root / "code/dizione/g2p.py").unlink()
            with self.assertRaisesRegex(SourceBundleError, "code/dizione"):
                validate_source_tree(root)

    def test_manifest_is_sorted_and_has_correct_sha256_and_size(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            self.make_valid_tree(root)
            (root / ".cache/huggingface/download").mkdir(parents=True)
            (root / ".cache/huggingface/download/temporary").write_text("ignored")
            records = source_manifest(root)
            names = [item["path"] for item in records]
            self.assertEqual(names, sorted(names))
            self.assertNotIn(".cache/huggingface/download/temporary", names)
            sample = root / "README.md"
            expected = hashlib.sha256(sample.read_bytes()).hexdigest()
            record = next(item for item in records if item["path"] == "README.md")
            self.assertEqual(expected, record["sha256"])
            self.assertEqual(sample.stat().st_size, record["bytes"])

    def test_writes_source_provenance_and_checksum_list(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            self.make_valid_tree(root)
            records = source_manifest(root)
            write_provenance(root, records)
            self.assertTrue((root / "SOURCE_MANIFEST.json").is_file())
            self.assertTrue((root / "SHA256SUMS.txt").is_file())
            self.assertIn(
                "608ae27657690b44f18559a44f68b743e7c5604e",
                (root / "SOURCE_INFO.txt").read_text(),
            )


if __name__ == "__main__":
    unittest.main()
