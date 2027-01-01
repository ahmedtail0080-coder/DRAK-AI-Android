import hashlib
import json
import tempfile
import unittest
from pathlib import Path
import package_dizione_android_assets as p

class BundleTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name) / "src"
        self.root.mkdir()
        files = {
            "code/dizione/__init__.py": b'__version__ = "0.1.0"\nVERSION = 4\n',
            "phonemizer/lexicon.tsv": b"hello\tHH AH0 L OW1\n",
            "phonemizer/align.json": b'{"align": true}\n',
            "phonemizer/g2p.json": b'{"parameters":458682}\n',
            "phonemizer/g2p.npz": b"weights",
            "phonemizer/homographs.json": b'{"words":{}}\n',
            "phonemizer/lexicon.json": b'{"words":124926}\n',
            "phonemizer/sources.json": b'{"source":"pinned"}\n',
            "code/dizione/LICENSE": b"Apache license",
            "phonemizer/LICENSE.cmudict": b"BSD notice",
            "phonemizer/LICENSE.homograph-data": b"Apache data",
        }
        for n in p.DATA:
            files[f"code/dizione/data/{n}"] = f"# {n}\n".encode()
        entries, checks = [], []
        for n, b in files.items():
            f = self.root / n
            f.parent.mkdir(parents=True, exist_ok=True)
            f.write_bytes(b)
            sha = hashlib.sha256(b).hexdigest()
            entries.append({"path": n, "sha256": sha})
            checks.append(f"{sha}  {n}")
        (self.root / "SOURCE_MANIFEST.json").write_text(json.dumps({
            "repository": p.REPO, "revision": p.REVISION, "files": entries}))
        (self.root / "SHA256SUMS.txt").write_text("\n".join(checks))
    def tearDown(self):
        self.tmp.cleanup()
    def test_build_is_complete_and_licensed(self):
        m, files = p.build(self.root)
        self.assertEqual(m["runtime_asset_count"], 20)
        self.assertEqual(m["lexicon_words"], 124926)
        self.assertIn("dizione/g2p.npz", files)
        self.assertIn("licenses/LICENSE.cmudict-BSD-style", files)
        self.assertIn("no Python runtime", m["limitations"][0])
    def test_archive_is_reproducible_and_contains_no_python(self):
        a = p.package(self.root, Path(self.tmp.name) / "a")
        b = p.package(self.root, Path(self.tmp.name) / "b")
        self.assertEqual(a["sha256"], b["sha256"])
        import zipfile
        with zipfile.ZipFile(a["archive"]) as z:
            self.assertFalse(any(n.endswith((".py", ".pyc")) for n in z.namelist()))
            self.assertIsNone(z.testzip())
    def test_modified_file_is_rejected(self):
        f = self.root / "phonemizer/lexicon.tsv"
        f.write_bytes(f.read_bytes() + b"bad")
        with self.assertRaisesRegex(ValueError, "SHA-256 mismatch"):
            p.build(self.root)
    def test_missing_file_is_rejected(self):
        (self.root / "phonemizer/g2p.npz").unlink()
        with self.assertRaisesRegex(ValueError, "Missing or unsafe source"):
            p.build(self.root)
    def test_wrong_revision_is_rejected(self):
        x = json.loads((self.root / "SOURCE_MANIFEST.json").read_text())
        x["revision"] = "main"
        (self.root / "SOURCE_MANIFEST.json").write_text(json.dumps(x))
        with self.assertRaisesRegex(ValueError, "Unexpected pinned"):
            p.build(self.root)
    def test_wrong_g2p_contract_is_rejected(self):
        f = self.root / "phonemizer/g2p.json"
        f.write_text('{"parameters":3}')
        meta = json.loads((self.root / "SOURCE_MANIFEST.json").read_text())
        sums = (self.root / "SHA256SUMS.txt").read_text()
        old = next(x["sha256"] for x in meta["files"] if x["path"] == "phonemizer/g2p.json")
        new = hashlib.sha256(f.read_bytes()).hexdigest()
        for x in meta["files"]:
            if x["path"] == "phonemizer/g2p.json":
                x["sha256"] = new
        (self.root / "SOURCE_MANIFEST.json").write_text(json.dumps(meta))
        (self.root / "SHA256SUMS.txt").write_text(sums.replace(old, new))
        with self.assertRaisesRegex(ValueError, "contract mismatch"):
            p.build(self.root)

if __name__ == "__main__":
    unittest.main()
