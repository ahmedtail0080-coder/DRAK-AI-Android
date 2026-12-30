import json
import tarfile
import tempfile
import unittest
from pathlib import Path

from package_espeak_data import EspeakDataPackageError, REQUIRED_FILES, package_espeak_data


class EspeakDataPackageTests(unittest.TestCase):
    def make_data(self, root: Path):
        for relative in REQUIRED_FILES:
            path = root / relative
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(("fixture:" + relative).encode("utf-8"))
        voice = root / "voices/!v/default"
        voice.parent.mkdir(parents=True, exist_ok=True)
        voice.write_text("voice-profile", encoding="utf-8")
        (root / "en_dict").write_bytes(b"must-not-be-packaged")
        (root / "fr_dict").write_bytes(b"must-not-be-packaged")

    def test_packages_only_arabic_core_and_arz_voice_data(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            source.mkdir()
            self.make_data(source)
            result = package_espeak_data(source, base / "out")
            self.assertEqual("arz", result["voice"])
            self.assertTrue(result["excluded_non_arabic_dictionaries"])
            self.assertTrue((base / "out/espeak-ng-data/arz_dict").is_file())
            self.assertFalse((base / "out/espeak-ng-data/en_dict").exists())
            self.assertFalse((base / "out/espeak-ng-data/fr_dict").exists())
            self.assertTrue((base / "out/ESPEAK_DATA_MANIFEST.json").is_file())
            self.assertTrue((base / "out/SHA256SUMS.txt").is_file())

    def test_archive_has_only_selected_paths_and_manifest_records(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            source.mkdir()
            self.make_data(source)
            package_espeak_data(source, base / "out")
            archive = base / "out/espeak-ng-arz-data.tar.gz"
            with tarfile.open(archive, "r:gz") as tar:
                names = set(tar.getnames())
            self.assertIn("espeak-ng-data/arz_dict", names)
            self.assertIn("espeak-ng-data/lang/sem/arz", names)
            self.assertIn("espeak-ng-data/voices/!v/default", names)
            self.assertNotIn("espeak-ng-data/en_dict", names)
            manifest = json.loads((base / "out/ESPEAK_DATA_MANIFEST.json").read_text())
            self.assertEqual("arz", manifest["voice"])
            self.assertEqual(manifest["file_count"], len(manifest["files"]))

    def test_rejects_missing_arz_dictionary(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            source.mkdir()
            self.make_data(source)
            (source / "arz_dict").unlink()
            with self.assertRaisesRegex(EspeakDataPackageError, "arz_dict"):
                package_espeak_data(source, base / "out")

    def test_refuses_nonempty_output_directory(self):
        with tempfile.TemporaryDirectory() as temp:
            base = Path(temp)
            source = base / "source"
            source.mkdir()
            self.make_data(source)
            out = base / "out"
            out.mkdir()
            (out / "keep.txt").write_text("keep")
            with self.assertRaisesRegex(EspeakDataPackageError, "not empty"):
                package_espeak_data(source, out)


if __name__ == "__main__":
    unittest.main()
