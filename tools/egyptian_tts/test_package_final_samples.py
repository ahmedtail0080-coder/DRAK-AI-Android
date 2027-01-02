"""Tests for package_final_samples.py and compare_reference_renders.py (standard library + stdlib wave output)."""
from __future__ import annotations

import hashlib
import json
import struct
import tempfile
import unittest
import zipfile
from pathlib import Path

import compare_reference_renders as cmp
import package_final_samples as pfs


def write_wav(path: Path, samples: list[int], rate: int = 24000, channels: int = 1, bits: int = 16) -> None:
    body = struct.pack("<" + "h" * len(samples), *samples)
    block = channels * bits // 8
    fmt = struct.pack("<HHIIHH", 1, channels, rate, rate * block, block, bits)
    data = b"RIFF" + struct.pack("<I", 4 + 8 + len(fmt) + 8 + len(body)) + b"WAVE"
    data += b"fmt " + struct.pack("<I", len(fmt)) + fmt + b"data" + struct.pack("<I", len(body)) + body
    path.write_bytes(data)


def tone(n: int, amp: int = 8000) -> list[int]:
    import math
    return [int(amp * math.sin(2 * math.pi * 220 * i / 24000)) for i in range(n)]


class PackageTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = Path(tempfile.mkdtemp())
        self.prod = self.tmp / "production"
        self.prod.mkdir()
        self.model = self.tmp / "model.onnx"
        self.model.write_bytes(b"fake model bytes")
        self.model_sha = hashlib.sha256(self.model.read_bytes()).hexdigest()

    def _rows_and_files(self) -> list[dict]:
        good = self.prod / "dahrooga-prod-P01.wav"
        write_wav(good, tone(24000))
        good_sha = hashlib.sha256(good.read_bytes()).hexdigest()
        mismatch = self.prod / "dahrooga-prod-P02.wav"
        write_wav(mismatch, tone(24000))
        silent = self.prod / "dahrooga-prod-P05.wav"
        write_wav(silent, [0] * 24000)
        return [
            {"id": "P01", "text": "ok", "status": "ok", "wav_sha256": good_sha, "g2p_runs": []},
            {"id": "P02", "text": "hash", "status": "ok", "wav_sha256": "0" * 64, "g2p_runs": []},
            {"id": "P03", "text": "g2p", "status": "failed", "reason": "G2P عربي مصري غير متاح"},
            {"id": "P04", "text": "missing", "status": "ok", "wav_sha256": "1" * 64, "g2p_runs": []},
            {"id": "P05", "text": "silent", "status": "ok", "wav_sha256": hashlib.sha256(silent.read_bytes()).hexdigest(), "g2p_runs": []},
        ]

    def _device_manifest(self, rows: list[dict]) -> None:
        (self.prod / "dahrooga-prod-manifest.json").write_text(
            json.dumps({"sdk": 34, "model_sha256": self.model_sha, "sentences": rows}, ensure_ascii=False),
            encoding="utf-8")

    def test_only_verified_sentences_are_packaged_and_every_other_case_is_named(self) -> None:
        self._device_manifest(self._rows_and_files())
        out = self.tmp / "final"
        manifest = pfs.package(self.prod, self.model, out, self.tmp / "final.zip", required=1,
                               model_sha256=self.model_sha)
        self.assertEqual(manifest["produced"], 1)
        self.assertEqual([e["id"] for e in manifest["sentences"]], ["P01"])
        reasons = {r["id"]: r["reason"] for r in manifest["rejected"]}
        self.assertIn("G2P", reasons["P03"])
        self.assertIn("sha256 differs", reasons["P02"])
        self.assertIn("missing", reasons["P04"])
        self.assertIn("silent", reasons["P05"])

    def test_zip_contains_wavs_manifest_texts_hashes_and_honest_report(self) -> None:
        self._device_manifest(self._rows_and_files())
        zip_path = self.tmp / "final.zip"
        pfs.package(self.prod, self.model, self.tmp / "final", zip_path, required=1, model_sha256=self.model_sha)
        with zipfile.ZipFile(zip_path) as archive:
            names = set(archive.namelist())
            self.assertTrue({"P01.wav", "manifest.json", "texts.txt", "quality-report.md",
                             "model_settings.json", "SHA256SUMS.txt"} <= names)
            report = archive.read("quality-report.md").decode("utf-8")
        self.assertIn("No listening review has been performed", report)

    def test_fails_when_fewer_than_required_are_produced(self) -> None:
        self._device_manifest(self._rows_and_files())
        manifest = pfs.package(self.prod, self.model, self.tmp / "f", self.tmp / "f.zip", required=15,
                               model_sha256=self.model_sha)
        self.assertLess(manifest["produced"], manifest["required"])

    def test_wrong_format_is_rejected(self) -> None:
        bad = self.tmp / "bad.wav"
        write_wav(bad, tone(2400), rate=16000)
        with self.assertRaises(ValueError):
            pfs.read_pcm_wav(bad)

    def test_model_hash_mismatch_stops_packaging(self) -> None:
        self._device_manifest(self._rows_and_files())
        with self.assertRaises(SystemExit):
            pfs.package(self.prod, self.model, self.tmp / "x", self.tmp / "x.zip", required=1)


class CompareTest(unittest.TestCase):
    def _manifest(self, duration_samples: int = 1000, peak: float = -10.0) -> dict:
        row = {"id": "OWN01", "voice": "male", "samples": duration_samples, "finite": True,
               "peak_dbfs": peak, "rms_dbfs": -25.0}
        return {"model_sha256": "abc", "renders": [row]}

    def test_identical_manifests_have_no_problems(self) -> None:
        self.assertEqual(cmp.compare(self._manifest(), self._manifest()), [])

    def test_duration_and_level_mismatches_are_reported(self) -> None:
        problems = cmp.compare(self._manifest(), self._manifest(duration_samples=999, peak=-8.0))
        self.assertTrue(any("sample count" in p for p in problems))
        self.assertTrue(any("peak" in p for p in problems))


if __name__ == "__main__":
    unittest.main()
