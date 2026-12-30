import unittest
import numpy as np
from types import SimpleNamespace

from smoke_infer_onnx import run_smoke


class FakeSession:
    def __init__(self, fail_voice=None):
        self.fail_voice = fail_voice
        self.seen_voices = []

    def get_inputs(self):
        return [
            SimpleNamespace(name="tokens", type="tensor(int64)"),
            SimpleNamespace(name="stress", type="tensor(int64)"),
            SimpleNamespace(name="voice", type="tensor(int64)"),
            SimpleNamespace(name="speed", type="tensor(float)"),
        ]

    def get_outputs(self):
        return [
            SimpleNamespace(name="audio", type="tensor(float)"),
            SimpleNamespace(name="durations", type="tensor(int64)"),
        ]

    def run(self, names, feeds):
        voice = int(feeds["voice"][0])
        self.seen_voices.append(voice)
        if self.fail_voice == voice:
            return (
                np.asarray([[np.nan]], dtype=np.float32),
                np.asarray([[1, 1, 1, 1]], dtype=np.int64),
            )
        return (
            np.asarray([[0.1, -0.1, 0.2]], dtype=np.float32),
            np.asarray([[0, 5, 9, 34]], dtype=np.int64),
        )


class OnnxSmokeTests(unittest.TestCase):
    def test_runs_both_checkpoint_voices_and_records_shapes(self):
        session = FakeSession()
        result = run_smoke(session, np)
        self.assertEqual([0, 1], session.seen_voices)
        self.assertEqual([0, 1], [voice["voice_id"] for voice in result["voices"]])
        self.assertEqual([1, 3], result["voices"][0]["audio_shape"])
        self.assertTrue(result["inference_executed"])

    def test_rejects_non_finite_waveform(self):
        with self.assertRaisesRegex(RuntimeError, "non-finite"):
            run_smoke(FakeSession(fail_voice=0), np)

    def test_rejects_negative_durations(self):
        class BadDurationSession(FakeSession):
            def run(self, names, feeds):
                return (
                    np.asarray([[0.1]], dtype=np.float32),
                    np.asarray([[0, -1, 0, 0]], dtype=np.int64),
                )

        with self.assertRaisesRegex(RuntimeError, "negative token duration"):
            run_smoke(BadDurationSession(), np)


if __name__ == "__main__":
    unittest.main()
