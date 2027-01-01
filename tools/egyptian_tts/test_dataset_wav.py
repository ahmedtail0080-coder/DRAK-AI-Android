from __future__ import annotations

import array
import math
import struct
import tempfile
import unittest
import wave
from pathlib import Path

from dataset_wav import analyze_wav, sha256_file


def write_pcm(path: Path, samples, rate: int = 24000, channels: int = 1, width: int = 2) -> None:
    with wave.open(str(path), "wb") as out:
        out.setnchannels(channels)
        out.setsampwidth(width)
        out.setframerate(rate)
        if width == 2:
            data = array.array("h", samples).tobytes()
        else:
            data = bytes(((s >> 8) + 128) & 0xFF for s in samples)
        out.writeframes(data)


def tone(seconds: float, amplitude: float = 0.3, rate: int = 24000, freq: float = 220.0) -> list[int]:
    n = int(seconds * rate)
    return [int(amplitude * 32767 * math.sin(2 * math.pi * freq * i / rate)) for i in range(n)]


class AnalyzeWavTests(unittest.TestCase):
    def setUp(self) -> None:
        self._dir = tempfile.TemporaryDirectory()
        self.dir = Path(self._dir.name)

    def tearDown(self) -> None:
        self._dir.cleanup()

    def _analyze(self, name: str, samples, **kwargs) -> dict:
        path = self.dir / name
        write_pcm(path, samples, **kwargs)
        return analyze_wav(path)

    def test_clean_tone_passes_and_reports_facts(self) -> None:
        report = self._analyze("ok.wav", tone(1.5))
        self.assertEqual(report["verdict"], "pass", report)
        self.assertEqual(report["sample_rate_hz"], 24000)
        self.assertEqual(report["channels"], 1)
        self.assertEqual(report["bits"], 16)
        self.assertAlmostEqual(report["duration_s"], 1.5, places=3)
        self.assertEqual(report["clipped_samples"], 0)
        self.assertEqual(report["click_steps"], 0)
        self.assertEqual(len(report["sha256"]), 64)

    def test_all_zero_is_rejected_as_silent(self) -> None:
        report = self._analyze("silent.wav", [0] * 24000)
        self.assertEqual(report["verdict"], "reject")
        self.assertTrue(any("silent" in r for r in report["reject_reasons"]))

    def test_full_scale_square_wave_is_rejected_as_clipped(self) -> None:
        square = [32767 if (i // 60) % 2 else -32768 for i in range(24000)]
        report = self._analyze("clipped.wav", square)
        self.assertEqual(report["verdict"], "reject")
        self.assertTrue(any("clipped" in r for r in report["reject_reasons"]))

    def test_eight_bit_file_is_rejected(self) -> None:
        report = self._analyze("eight.wav", tone(0.6), width=1)
        self.assertEqual(report["verdict"], "reject")
        self.assertTrue(any("16-bit" in r for r in report["reject_reasons"]))

    def test_stereo_needs_review(self) -> None:
        stereo = [v for s in tone(1.0) for v in (s, s)]
        report = self._analyze("stereo.wav", stereo, channels=2)
        self.assertEqual(report["verdict"], "review")
        self.assertTrue(any("downmix" in r for r in report["review_reasons"]))

    def test_truncated_data_chunk_is_rejected(self) -> None:
        path = self.dir / "truncated.wav"
        write_pcm(path, tone(1.0))
        data = path.read_bytes()
        path.write_bytes(data[: len(data) // 2])
        report = analyze_wav(path)
        self.assertEqual(report["verdict"], "reject")
        self.assertTrue(any("truncated" in r or "unreadable" in r for r in report["reject_reasons"]))

    def test_non_wav_file_is_rejected_without_raising(self) -> None:
        path = self.dir / "notes.wav"
        path.write_bytes(b"this is not audio at all")
        report = analyze_wav(path)
        self.assertEqual(report["verdict"], "reject")
        self.assertTrue(any("unreadable" in r for r in report["reject_reasons"]))

    def test_too_short_is_rejected(self) -> None:
        report = self._analyze("short.wav", tone(0.2))
        self.assertEqual(report["verdict"], "reject")
        self.assertTrue(any("shorter" in r for r in report["reject_reasons"]))

    def test_low_sample_rate_is_rejected_and_other_rates_need_resampling(self) -> None:
        self.assertEqual(self._analyze("r8k.wav", tone(1.0, rate=8000), rate=8000)["verdict"], "reject")
        report = self._analyze("r16k.wav", tone(1.0, rate=16000), rate=16000)
        self.assertEqual(report["verdict"], "review")
        self.assertTrue(any("resample" in r for r in report["review_reasons"]))

    def test_injected_click_needs_review(self) -> None:
        samples = tone(1.0, amplitude=0.2)
        samples[12000] = 32767
        report = self._analyze("click.wav", samples)
        self.assertGreater(report["click_steps"], 0)
        self.assertEqual(report["verdict"], "review")

    def test_long_leading_silence_needs_review(self) -> None:
        report = self._analyze("lead.wav", [0] * 36000 + tone(1.0))
        self.assertGreaterEqual(report["leading_silence_ms"], 1500)
        self.assertEqual(report["verdict"], "review")
        self.assertTrue(any("silence" in r for r in report["review_reasons"]))

    def test_large_dc_offset_needs_review(self) -> None:
        offset = [int(v * 0.3 + 0.2 * 32767) for v in tone(1.0, amplitude=0.1)]
        report = self._analyze("dc.wav", offset)
        self.assertTrue(any("DC" in r for r in report["review_reasons"]), report)

    def test_analysis_never_modifies_the_input(self) -> None:
        path = self.dir / "keep.wav"
        write_pcm(path, tone(0.8))
        before = sha256_file(path)
        analyze_wav(path)
        self.assertEqual(before, sha256_file(path))


if __name__ == "__main__":
    unittest.main()
