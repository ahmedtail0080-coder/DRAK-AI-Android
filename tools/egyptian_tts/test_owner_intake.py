"""Tests for owner_intake.py. Fixtures are synthetic test signals, not speech, and live in temp folders."""
from __future__ import annotations

import csv
import json
import math
import re
import shutil
import struct
import subprocess
import tempfile
import unittest
import wave
from pathlib import Path

import owner_intake as oi
from recording_prompts import compare_key, excluded_sentences, load as load_prompts

PROMPTS = oi.PROMPTS_CSV
PROMPT_ROWS = load_prompts(PROMPTS)
FFMPEG = shutil.which("ffmpeg") is not None


def write_sine_wav(path: Path, rate: int = 24000, seconds: float = 1.0, freq: float = 220.0,
                   channels: int = 1) -> None:
    frames = int(rate * seconds)
    with wave.open(str(path), "wb") as handle:
        handle.setnchannels(channels)
        handle.setsampwidth(2)
        handle.setframerate(rate)
        data = bytearray()
        for i in range(frames):
            value = int(0.2 * 32767 * math.sin(2 * math.pi * freq * i / rate))
            data += struct.pack("<h", value) * channels
        handle.writeframes(bytes(data))


def intake_row(oid: str = "B1-01", **overrides: str) -> dict[str, str]:
    row = {"opaque_id": oid, "speaker_id": "SPK001", "source_type": "human_recording", "prompt_id": "",
           "text": "", "transcript_verified": "no", "transcript_verifier": "", "license": "", "consent": "",
           "recording_group": "B1"}
    row.update(overrides)
    return row


class MetadataChecksTest(unittest.TestCase):
    def problems(self, rows):
        return oi.check_intake_rows(rows, prompts={r["prompt_id"]: r["text"] for r in PROMPT_ROWS},
                                    excluded={compare_key(t) for t in excluded_sentences().values()})

    def test_blank_unverified_row_has_no_metadata_problem_it_is_only_blocked_by_the_gate(self) -> None:
        self.assertEqual(self.problems([intake_row()]), {})

    def test_speaker_name_instead_of_opaque_code_is_refused(self) -> None:
        self.assertIn("speaker_id", str(self.problems([intake_row(speaker_id="Ahmed")])))

    def test_malformed_opaque_id_is_refused(self) -> None:
        self.assertIn("malformed", str(self.problems([intake_row(oid="my name!")])))

    def test_duplicate_opaque_id_is_refused(self) -> None:
        result = self.problems([intake_row("B1-01"), intake_row("B1-01")])
        self.assertIn("duplicate opaque_id", str(result))

    def test_unknown_source_type_is_refused(self) -> None:
        self.assertIn("unknown source_type", str(self.problems([intake_row(source_type="studio_master")])))

    def test_verified_transcript_without_a_named_verifier_is_refused(self) -> None:
        result = self.problems([intake_row(transcript_verified="yes", text=PROMPT_ROWS[0]["text"],
                                           prompt_id=PROMPT_ROWS[0]["prompt_id"])])
        self.assertIn("without a named verifier", str(result))

    def test_unknown_prompt_id_is_refused(self) -> None:
        self.assertIn("not in the recording kit", str(self.problems([intake_row(prompt_id="NOPE999")])))

    def test_wrong_transcript_for_the_assigned_prompt_is_refused(self) -> None:
        a, b = PROMPT_ROWS[0], PROMPT_ROWS[1]
        self.assertNotEqual(compare_key(a["text"]), compare_key(b["text"]))
        result = self.problems([intake_row(prompt_id=a["prompt_id"], text=b["text"], transcript_verified="no")])
        self.assertIn("does not match the prompt", str(result))

    def test_evaluation_sentence_is_refused_as_training_text(self) -> None:
        eval_text = next(iter(excluded_sentences().values()))
        self.assertIn("evaluation or owner test sentence", str(self.problems([intake_row(text=eval_text)])))

    def test_intake_csv_missing_a_column_is_refused(self) -> None:
        tmp = Path(tempfile.mkdtemp())
        try:
            path = tmp / "intake.csv"
            path.write_text("opaque_id,speaker_id\nB1-01,SPK001\n", encoding="utf-8")
            with self.assertRaises(oi.IntakeError):
                oi.read_intake(path)
        finally:
            shutil.rmtree(tmp)


class GateIntegrationTest(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.root = Path(self._tmp.name)
        self.wav = self.root / "wav"
        self.wav.mkdir()

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def test_unverified_duplicate_and_unlicensed_rows_are_all_blocked_with_reasons(self) -> None:
        write_sine_wav(self.wav / "B1-01.wav")
        shutil.copy(self.wav / "B1-01.wav", self.wav / "B1-02.wav")
        write_sine_wav(self.wav / "B1-03.wav", freq=330.0)
        rows = [intake_row("B1-01"), intake_row("B1-02"), intake_row("B1-03")]
        names = {r["opaque_id"]: f"{r['opaque_id']}.wav" for r in rows}
        gate = oi.build_gate(self.wav, rows, names)
        self.assertEqual(gate["total"], 3)
        self.assertEqual(gate["eligible_count"], 0)
        self.assertEqual(gate["adapter_state"], "closed")
        self.assertIn("no training-eligible", gate["adapter_message"])
        reasons = " ".join(gate["reason_counts"])
        self.assertIn("transcript", reasons)
        self.assertIn("license", reasons)
        self.assertIn("consent", reasons)
        self.assertIn("duplicate", " ".join(
            r for row in gate["manifest"] for r in row.get("exclusion_reasons", [])))

    def test_fully_specified_human_row_passes_the_gate(self) -> None:
        # Proves the gate is not simply closed. The owner's real values must still come from the owner.
        write_sine_wav(self.wav / "B1-01.wav")
        rows = [intake_row("B1-01", transcript_verified="yes", transcript_verifier="NATIVE-R1",
                           text="عايز أروح البيت", license="LICENCE-FROM-OWNER", consent="CONSENT-FROM-OWNER")]
        gate = oi.build_gate(self.wav, rows, {"B1-01": "B1-01.wav"})
        self.assertEqual(gate["manifest"][0]["exclusion_reasons"], [])
        self.assertEqual(gate["eligible_count"], 1)

    def test_unattributed_speaker_is_refused_even_when_everything_else_passes(self) -> None:
        write_sine_wav(self.wav / "B1-01.wav")
        rows = [intake_row("B1-01", speaker_id="SPK000", transcript_verified="yes",
                           transcript_verifier="NATIVE-R1", text="عايز أروح البيت",
                           license="LICENCE-FROM-OWNER", consent="CONSENT-FROM-OWNER")]
        gate = oi.build_gate(self.wav, rows, {"B1-01": "B1-01.wav"})
        self.assertEqual(gate["eligible_count"], 0)
        self.assertTrue(any("speaker not attributed" in r for r in gate["manifest"][0]["exclusion_reasons"]))

    def test_unknown_provenance_is_refused_for_training(self) -> None:
        write_sine_wav(self.wav / "B1-01.wav")
        rows = [intake_row("B1-01", source_type="unknown", transcript_verified="yes",
                           transcript_verifier="NATIVE-R1", text="عايز أروح البيت",
                           license="", consent="")]
        gate = oi.build_gate(self.wav, rows, {"B1-01": "B1-01.wav"})
        self.assertEqual(gate["eligible_count"], 0)
        self.assertTrue(gate["manifest"][0]["exclusion_reasons"])

    def test_missing_wav_for_an_intake_row_is_refused(self) -> None:
        with self.assertRaises(oi.IntakeError):
            oi.to_metadata([intake_row("B1-09")], {})

    def test_public_summary_has_no_hashes_file_names_or_transcripts(self) -> None:
        write_sine_wav(self.wav / "B1-01.wav")
        rows = [intake_row("B1-01", text="عايز أروح البيت")]
        gate = oi.build_gate(self.wav, rows, {"B1-01": "B1-01.wav"})
        technical = {"count": 1, "container": "mp3", "validator_pass": 1, "stereo_identical": True}
        text = json.dumps(oi.public_summary(gate, technical, oi.check_intake_rows(rows)), ensure_ascii=False)
        self.assertIsNone(re.search(r"[0-9a-f]{64}", text))
        self.assertNotIn(".wav", text)
        self.assertNotIn("عايز", text)
        self.assertNotIn("Ahmed", text)

    def test_duplicate_check_flags_gain_shifted_copy_and_not_independent_audio(self) -> None:
        import numpy as np

        rng = np.random.default_rng(7)
        base = np.convolve(rng.standard_normal(24000), np.ones(60) / 60, mode="same")
        base = base / np.max(np.abs(base)) * 0.5
        copy = np.concatenate([np.zeros(120), base * 0.3])[:24000] + rng.standard_normal(24000) * 1e-4
        other = np.convolve(rng.standard_normal(24000), np.ones(25) / 25, mode="same")
        other = other / np.max(np.abs(other)) * 0.5

        def save(name: str, signal) -> Path:
            path = self.wav / name
            with wave.open(str(path), "wb") as handle:
                handle.setnchannels(1)
                handle.setsampwidth(2)
                handle.setframerate(24000)
                handle.writeframes((np.clip(signal, -1, 1) * 32767).astype("<i2").tobytes())
            return path

        paths = {"B1-01": save("a.wav", base), "B1-02": save("b.wav", copy), "B1-03": save("c.wav", other)}
        pairs = {(p["a"], p["b"]): p for p in oi.duplicate_report(paths)}
        self.assertGreater(pairs[("B1-01", "B1-02")]["score"], 0.95)
        self.assertTrue(pairs[("B1-01", "B1-02")]["duplicate"])
        self.assertLess(pairs[("B1-01", "B1-03")]["score"], 0.5)
        self.assertFalse(pairs[("B1-01", "B1-03")]["duplicate"])

    def test_stereo_and_container_come_from_the_probe_not_assumptions(self) -> None:
        probe_report = {"files": [
            {"codec": "mp3", "stereo": {"max_left_right_difference": 0, "identical": True}},
            {"codec": "mp3", "stereo": {"max_left_right_difference": 7, "identical": False}},
        ]}
        facts = oi.technical_from_probe(probe_report)
        self.assertEqual(facts, {"container": "mp3", "stereo_identical": False})
        self.assertEqual(oi.technical_from_probe({"files": [{"codec": "mp3"}]}),
                         {"container": "mp3", "stereo_identical": None})
        self.assertEqual(oi.technical_from_probe({"files": []}),
                         {"container": "unknown", "stereo_identical": None})


@unittest.skipUnless(FFMPEG, "ffmpeg not installed")
class FfmpegWorkflowTest(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.root = Path(self._tmp.name)

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def stereo_identical_mp3(self) -> Path:
        wav = self.root / "src.wav"
        write_sine_wav(wav, rate=48000, channels=2)
        mp3 = self.root / "src.mp3"
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", str(wav), "-b:a", "320k", str(mp3)], check=True)
        return mp3

    def test_probe_and_stereo_identity_on_a_dual_mono_mp3(self) -> None:
        mp3 = self.stereo_identical_mp3()
        facts = oi.probe(mp3)
        self.assertEqual(facts["channels"], 2)
        self.assertEqual(facts["sample_rate_hz"], 48000)
        stereo = oi.stereo_channels_identical(mp3)
        self.assertTrue(stereo["identical"], stereo)

    def test_conversion_makes_the_training_format_and_never_overwrites(self) -> None:
        mp3 = self.stereo_identical_mp3()
        dst = self.root / "out" / "B1-01.wav"
        command = oi.convert(mp3, dst)
        self.assertIn("pan=mono|c0=c0", command)
        analysis = __import__("dataset_wav").analyze_wav(dst)
        self.assertEqual((analysis["sample_rate_hz"], analysis["channels"], analysis["bits"]), (24000, 1, 16))
        with self.assertRaises(oi.IntakeError):
            oi.convert(mp3, dst)

    def test_source_file_is_not_modified_by_conversion(self) -> None:
        mp3 = self.stereo_identical_mp3()
        before = mp3.read_bytes()
        oi.convert(mp3, self.root / "out.wav")
        self.assertEqual(mp3.read_bytes(), before)


if __name__ == "__main__":
    unittest.main()
