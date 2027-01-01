#!/usr/bin/env python3
"""Tests for the guarded IPA/token adapter. WAV fixtures are generated in temporary folders."""
import hashlib
import json
import math
import struct
import tempfile
import unittest
import wave
from pathlib import Path

from dataset_adapter import DatasetAdapterError, build_examples
from dataset_manifest import build_rows


def write_wav(path: Path, rate: int = 24000, duration: float = 0.8) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    count = int(rate * duration)
    samples = [int(8000 * math.sin(2 * math.pi * 220 * i / rate)) for i in range(count)]
    with wave.open(str(path), "wb") as handle:
        handle.setnchannels(1)
        handle.setsampwidth(2)
        handle.setframerate(rate)
        handle.writeframes(b"".join(struct.pack("<h", value) for value in samples))


class DatasetAdapterTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.audio_dir = self.root / "audio"
        self.wav = self.audio_dir / "spk01" / "clip01.wav"
        write_wav(self.wav)
        self.text = "سلام؟"
        metadata = {
            "spk01/clip01.wav": {
                "speaker_id": "spk01", "source_type": "human_recording", "text": self.text,
                "transcript_verified": "yes", "license": "private-test-license-v1",
                "consent": "private-test-consent-v1", "recording_group": "sentence-salam-question",
            }
        }
        self.manifest = build_rows(self.audio_dir, metadata)
        self.ipa_record = {
            "file": "spk01/clip01.wav",
            "text_sha256": hashlib.sha256(self.text.encode("utf-8")).hexdigest(),
            "g2p": {"engine": "test-arz-fixture", "revision": "a" * 40},
            "phrases": [{"runs": [{"text": "سلام", "ipa": "salaːm"}], "punctuation": "؟"}],
        }

    def tearDown(self):
        self.temp.cleanup()

    def test_valid_recording_produces_aligned_model_inputs(self):
        examples = build_examples(self.audio_dir, self.manifest, {self.ipa_record["file"]: self.ipa_record})
        self.assertEqual(len(examples), 1)
        row = examples[0]
        self.assertTrue(row["training_eligible"])
        self.assertEqual(row["audio_format"]["sample_rate_hz"], 24000)
        self.assertEqual(len(row["token_ids"]), len(row["stress_ids"]))
        self.assertEqual(len(row["token_ids"]), len(row["optional_flags"]))
        self.assertEqual(row["token_ids"][0], 1)
        self.assertEqual(row["token_ids"][-1], 2)

    def test_synthetic_recording_is_blocked_by_manifest_gate(self):
        synthetic_meta = {"spk01/clip01.wav": {
            "speaker_id": "spk01", "source_type": "synthetic_model_output", "text": self.text,
            "transcript_verified": "yes", "license": "private-test-license-v1",
            "consent": "private-test-consent-v1", "recording_group": "g1"}}
        rows = build_rows(self.audio_dir, synthetic_meta)
        with self.assertRaisesRegex(DatasetAdapterError, "no training-eligible"):
            build_examples(self.audio_dir, rows, {self.ipa_record["file"]: self.ipa_record})

    def test_modified_audio_hash_is_blocked(self):
        write_wav(self.wav, duration=0.9)
        with self.assertRaisesRegex(DatasetAdapterError, "SHA-256 changed"):
            build_examples(self.audio_dir, self.manifest, {self.ipa_record["file"]: self.ipa_record})

    def test_transcript_hash_mismatch_is_blocked(self):
        bad = dict(self.ipa_record, text_sha256="0" * 64)
        with self.assertRaisesRegex(DatasetAdapterError, "transcript hash"):
            build_examples(self.audio_dir, self.manifest, {bad["file"]: bad})

    def test_run_text_mismatch_is_blocked(self):
        bad = json.loads(json.dumps(self.ipa_record))
        bad["phrases"][0]["runs"][0]["text"] = "عامل"
        with self.assertRaisesRegex(DatasetAdapterError, "run text mismatch"):
            build_examples(self.audio_dir, self.manifest, {bad["file"]: bad})

    def test_english_run_is_blocked_until_dizione_adapter_exists(self):
        text = "افتح ChatGPT"
        metadata = {"spk01/clip01.wav": {
            "speaker_id": "spk01", "source_type": "human_recording", "text": text,
            "transcript_verified": "yes", "license": "lic", "consent": "consent", "recording_group": "g2"}}
        rows = build_rows(self.audio_dir, metadata)
        bad = dict(self.ipa_record, text_sha256=hashlib.sha256(text.encode()).hexdigest(),
                   phrases=[{"runs": [{"text": "افتح", "ipa": "ʔiftaħ"},
                                     {"text": "ChatGPT", "ipa": "tʃæt dʒiː piː tiː"}], "punctuation": None}])
        with self.assertRaisesRegex(DatasetAdapterError, "English runs"):
            build_examples(self.audio_dir, rows, {bad["file"]: bad})

    def test_unknown_phone_is_blocked(self):
        bad = json.loads(json.dumps(self.ipa_record))
        bad["phrases"][0]["runs"][0]["ipa"] = "ɕalaːm"
        with self.assertRaisesRegex(DatasetAdapterError, "outside checkpoint inventory"):
            build_examples(self.audio_dir, self.manifest, {bad["file"]: bad})

    def test_missing_g2p_revision_is_blocked(self):
        bad = json.loads(json.dumps(self.ipa_record))
        bad["g2p"].pop("revision")
        with self.assertRaisesRegex(DatasetAdapterError, "immutable hexadecimal revision"):
            build_examples(self.audio_dir, self.manifest, {bad["file"]: bad})

    def test_mutable_g2p_revision_is_blocked(self):
        bad = json.loads(json.dumps(self.ipa_record))
        bad["g2p"]["revision"] = "latest"
        with self.assertRaisesRegex(DatasetAdapterError, "immutable hexadecimal revision"):
            build_examples(self.audio_dir, self.manifest, {bad["file"]: bad})

    def test_evaluation_corpus_sentence_is_blocked_from_training(self):
        evaluation_text = "إزيك؟ الدنيا معاك ماشية إزاي؟"
        metadata = {"spk01/clip01.wav": {
            "speaker_id": "spk01", "source_type": "human_recording", "text": evaluation_text,
            "transcript_verified": "yes", "license": "lic", "consent": "consent", "recording_group": "eval"}}
        rows = build_rows(self.audio_dir, metadata)
        ipa = dict(self.ipa_record, text_sha256=hashlib.sha256(evaluation_text.encode("utf-8")).hexdigest())
        with self.assertRaisesRegex(DatasetAdapterError, "protected evaluation/owner"):
            build_examples(self.audio_dir, rows, {ipa["file"]: ipa})

    def test_film_dialogue_cannot_bypass_human_recording_provenance_gate(self):
        film_meta = {"spk01/clip01.wav": {
            "speaker_id": "spk01", "source_type": "licensed_film_dialogue", "text": self.text,
            "transcript_verified": "yes", "license": "film-license-v1", "consent": "performer-rights-v1",
            "recording_group": "film-clip"}}
        rows = build_rows(self.audio_dir, film_meta)
        self.assertFalse(rows[0]["training_eligible"])
        self.assertTrue(rows[0]["exclusion_reasons"])

    def test_non_24khz_audio_is_blocked(self):
        write_wav(self.wav, rate=16000)
        metadata = {"spk01/clip01.wav": {
            "speaker_id": "spk01", "source_type": "human_recording", "text": self.text,
            "transcript_verified": "yes", "license": "lic", "consent": "consent", "recording_group": "g1"}}
        rows = build_rows(self.audio_dir, metadata)
        with self.assertRaisesRegex(DatasetAdapterError, "no training-eligible"):
            build_examples(self.audio_dir, rows, {self.ipa_record["file"]: self.ipa_record})

    def test_no_eligible_rows_keeps_gate_closed(self):
        with self.assertRaisesRegex(DatasetAdapterError, "no training-eligible"):
            build_examples(self.audio_dir, [], {})

    def test_path_traversal_is_blocked(self):
        bad_row = dict(self.manifest[0], file="../outside.wav")
        bad_ipa = dict(self.ipa_record, file="../outside.wav")
        with self.assertRaisesRegex(DatasetAdapterError, "escapes audio directory"):
            build_examples(self.audio_dir, [bad_row], {bad_ipa["file"]: bad_ipa})

    def test_extra_ipa_rows_are_blocked(self):
        extra = dict(self.ipa_record, file="other.wav")
        with self.assertRaisesRegex(DatasetAdapterError, "no matching manifest"):
            build_examples(self.audio_dir, self.manifest, {
                self.ipa_record["file"]: self.ipa_record, extra["file"]: extra})

    def test_owner_evaluation_sentence_is_blocked_from_training(self):
        owner_text = "أهلاً يا أحمد، أنا دحروجة، مساعدتك الذكية. عامل إيه النهارده؟ خلينا نبدأ شغلنا ونحقق اللي بنخطط له."
        metadata = {"spk01/clip01.wav": {
            "speaker_id": "spk01", "source_type": "human_recording", "text": owner_text,
            "transcript_verified": "yes", "license": "lic", "consent": "consent", "recording_group": "owner-eval"}}
        rows = build_rows(self.audio_dir, metadata)
        ipa = dict(self.ipa_record, text_sha256=hashlib.sha256(owner_text.encode("utf-8")).hexdigest())
        with self.assertRaisesRegex(DatasetAdapterError, "protected evaluation/owner"):
            build_examples(self.audio_dir, rows, {ipa["file"]: ipa})


if __name__ == "__main__":
    unittest.main()
