"""Tests for render_reference_samples.py. Measurement and WAV writing run on synthetic signals.
The model test runs only when DRAK_ONNX_MODEL points to the pinned model (hash is checked)."""
from __future__ import annotations

import json
import os
import tempfile
import unittest
import wave
from pathlib import Path

import render_reference_samples as rr


class MeasureTest(unittest.TestCase):
    def test_sine_with_silence_gap_is_measured_and_finite(self) -> None:
        import numpy as np

        sr = rr.SAMPLE_RATE_HZ
        tone = 0.3 * np.sin(2 * np.pi * 220 * np.arange(sr) / sr)
        gap = np.zeros(sr // 2)  # 0.5 s internal silence
        x = np.concatenate([np.zeros(sr // 10), tone, gap, tone, np.zeros(sr // 5)])
        m = rr.measure(x)
        self.assertTrue(m["finite"])
        self.assertEqual(m["clipped_samples"], 0)
        self.assertAlmostEqual(m["longest_internal_silence_s"], 0.5, delta=0.05)
        self.assertGreaterEqual(m["lead_silence_s"], 0.08)
        self.assertGreaterEqual(m["trail_silence_s"], 0.18)

    def test_nan_is_reported_as_not_finite(self) -> None:
        import numpy as np

        x = np.zeros(2400, dtype=np.float32)
        x[10] = np.nan
        self.assertFalse(rr.measure(x)["finite"])

    def test_wav_is_24khz_mono_16bit_and_clipped_to_range(self) -> None:
        import numpy as np

        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "t.wav"
            rr.write_wav(path, np.array([0.0, 2.0, -2.0, 0.5], dtype=np.float32))
            with wave.open(str(path), "rb") as handle:
                self.assertEqual((handle.getnchannels(), handle.getsampwidth(), handle.getframerate()),
                                 (1, 2, 24000))
                frames = handle.readframes(4)
        values = np.frombuffer(frames, dtype="<i2")
        self.assertEqual(values.tolist(), [0, 32767, -32767, 16383])

    def test_fixture_loader_selects_only_supported_sentences_and_checks_alignment(self) -> None:
        items = rr.load_fixture()
        self.assertEqual([i["id"] for i in items], ["OWN01", "OWN02"])
        for item in items:
            self.assertEqual(len(item["ids"]), len(item["stress"]))


@unittest.skipUnless(os.environ.get("DRAK_ONNX_MODEL"), "set DRAK_ONNX_MODEL to the pinned model")
class ModelRenderTest(unittest.TestCase):
    def test_pinned_model_renders_finite_audio_for_reference_sentences(self) -> None:
        model = Path(os.environ["DRAK_ONNX_MODEL"])
        self.assertEqual(rr.sha256_file(model), rr.EXPECTED_SHA256)
        with tempfile.TemporaryDirectory() as tmp:
            manifest = rr.render(model, Path(tmp) / "wav", Path(tmp) / "m.json")
            self.assertEqual(len(manifest["renders"]), 4)
            for row in manifest["renders"]:
                self.assertTrue(row["finite"])
                self.assertEqual(row["clipped_samples"], 0)
                self.assertGreater(row["duration_s"], 1.0)


if __name__ == "__main__":
    unittest.main()
