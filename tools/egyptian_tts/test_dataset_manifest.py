from __future__ import annotations

import csv
import json
import tempfile
import unittest
from pathlib import Path

from dataset_manifest import build_rows, load_metadata, normalize_text
from test_dataset_wav import tone, write_pcm

from dataset_wav import analyze_wav

HEADER = ["file", "speaker_id", "source_type", "text", "transcript_verified", "license", "consent", "recording_group"]


def pass_report(path: Path) -> dict:
    return analyze_wav(path)


class ManifestTests(unittest.TestCase):
    def setUp(self) -> None:
        self._dir = tempfile.TemporaryDirectory()
        self.root = Path(self._dir.name)
        self.audio = self.root / "audio"
        self.audio.mkdir()

    def tearDown(self) -> None:
        self._dir.cleanup()

    def _wav(self, name: str, seed: float = 0.3) -> Path:
        path = self.audio / name
        write_pcm(path, tone(1.2, amplitude=seed, freq=180.0 + 37 * seed))
        return path

    def _metadata(self, rows: list[dict]) -> Path:
        path = self.root / "metadata.csv"
        with path.open("w", encoding="utf-8", newline="") as handle:
            writer = csv.DictWriter(handle, fieldnames=HEADER)
            writer.writeheader()
            for row in rows:
                writer.writerow({k: row.get(k, "") for k in HEADER})
        return path

    def _build(self, rows: list[dict]) -> list[dict]:
        return build_rows(self.audio, load_metadata(self._metadata(rows)))

    def _good(self, name: str, **overrides) -> dict:
        base = {
            "file": name, "speaker_id": "spk-01", "source_type": "human_recording",
            "text": "إزيك النهارده؟", "transcript_verified": "yes",
            "license": "CC-BY-4.0", "consent": "consent-2027-01-01-001",
        }
        base.update(overrides)
        return base

    def test_normalization_keeps_dialect_and_removes_only_invisible_noise(self) -> None:
        raw = "إِزَّيّ\u200b ال\u0640نهارده؟  ده\tكويس"
        normalized = normalize_text(raw)
        self.assertNotIn("\u200b", normalized)
        self.assertNotIn("\u0640", normalized)
        self.assertIn("إِزَّيّ", normalized)  # diacritics kept
        self.assertIn("النهارده؟", normalized)  # Egyptian spelling kept
        self.assertEqual(normalized, "إِزَّيّ النهارده؟ ده كويس")

    def test_human_verified_recording_is_training_eligible(self) -> None:
        self._wav("a.wav")
        rows = self._build([self._good("a.wav")])
        self.assertTrue(rows[0]["training_eligible"], rows[0]["exclusion_reasons"])
        self.assertEqual(rows[0]["text_raw"], "إزيك النهارده؟")
        self.assertEqual(rows[0]["normalization"], "dialect-preserving-v1")

    def test_synthetic_model_output_is_never_eligible(self) -> None:
        self._wav("synthetic.wav")
        rows = self._build([self._good("synthetic.wav", source_type="synthetic_model_output")])
        self.assertFalse(rows[0]["training_eligible"])
        self.assertTrue(any("synthetic_model_output" in r for r in rows[0]["exclusion_reasons"]))

    def test_unverified_transcript_is_excluded(self) -> None:
        self._wav("b.wav")
        rows = self._build([self._good("b.wav", transcript_verified="no")])
        self.assertFalse(rows[0]["training_eligible"])
        self.assertEqual(rows[0]["transcript_status"], "unverified_text")

    def test_missing_transcript_and_licence_and_consent_are_each_reported(self) -> None:
        self._wav("c.wav")
        rows = self._build([self._good("c.wav", text="", license="", consent="")])
        reasons = " | ".join(rows[0]["exclusion_reasons"])
        self.assertFalse(rows[0]["training_eligible"])
        self.assertIn("transcript is missing", reasons)
        self.assertIn("license missing", reasons)
        self.assertIn("consent reference missing", reasons)

    def test_file_without_metadata_row_is_excluded(self) -> None:
        self._wav("orphan.wav")
        rows = build_rows(self.audio, {})
        self.assertFalse(rows[0]["training_eligible"])
        self.assertIn("no metadata row", rows[0]["exclusion_reasons"])

    def test_failing_validator_verdict_excludes_even_a_human_recording(self) -> None:
        silent = self.audio / "quiet.wav"
        write_pcm(silent, [0] * 24000)
        rows = self._build([self._good("quiet.wav")])
        self.assertFalse(rows[0]["training_eligible"])
        self.assertIn("validator verdict is reject", rows[0]["exclusion_reasons"])

    def test_byte_identical_duplicate_is_excluded(self) -> None:
        first = self._wav("first.wav")
        (self.audio / "second.wav").write_bytes(first.read_bytes())
        rows = {r["file"]: r for r in self._build([self._good("first.wav"), self._good("second.wav", speaker_id="spk-02")])}
        self.assertTrue(rows["first.wav"]["training_eligible"])
        self.assertFalse(rows["second.wav"]["training_eligible"])
        self.assertEqual(rows["second.wav"]["duplicate_of"], "first.wav")

    def test_metadata_listing_a_missing_file_is_an_error(self) -> None:
        self._wav("present.wav")
        with self.assertRaises(ValueError):
            self._build([self._good("absent.wav")])

    def test_metadata_without_required_columns_is_an_error(self) -> None:
        path = self.root / "bad.csv"
        path.write_text("file,speaker_id\na.wav,spk\n", encoding="utf-8")
        with self.assertRaises(ValueError):
            load_metadata(path)

    def test_manifest_rows_are_json_serialisable(self) -> None:
        self._wav("d.wav")
        rows = self._build([self._good("d.wav")])
        json.dumps(rows, ensure_ascii=False)


if __name__ == "__main__":
    unittest.main()
