import json
import tempfile
import unittest
from pathlib import Path

try:
    import torch
except ImportError:
    torch = None

from drakllm import torch_engine


@unittest.skipIf(torch is None, "PyTorch CPU backend is not installed in this test job")
class ExactResumeIntegrationTests(unittest.TestCase):
    def _dataset(self, root: Path):
        corpus = root / "arabic.txt"
        # Many distinct human-written fixture sentences ensure deterministic train/val/test splits.
        corpus.write_text(
            "\n".join(
                f"هذا نص عربي تجريبي رقم {i} يشرح المعرفة واللغة والتاريخ والعلوم بطريقة مفهومة ومفيدة للمتعلم."
                for i in range(160)
            ),
            encoding="utf-8",
        )
        manifest = root / "manifest.json"
        manifest.write_text(json.dumps({
            "sources": [{
                "id": "project-owned-resume-fixture",
                "path": "arabic.txt",
                "license": "project-owned-test-fixture",
                "license_verified": True,
                "license_evidence": "Deterministic synthetic engineering fixture created inside this test; not training data for any release.",
                "rights_training": True,
                "origin": "human",
                "kind": "synthetic_fixture",
            }]
        }, ensure_ascii=False), encoding="utf-8")
        return manifest

    def _train(self, manifest: Path, output: Path, *, resume=False, stop_at=None, learning_rate=1e-3):
        return torch_engine.train_from_manifest(
            str(manifest), str(output),
            vocab_size=270,
            d_model=16,
            n_layers=1,
            n_heads=2,
            d_ff=32,
            context=8,
            steps=4,
            batch_size=1,
            learning_rate=learning_rate,
            warmup_steps=1,
            weight_decay=0.0,
            grad_clip=1.0,
            eval_every=2,
            checkpoint_every=2,
            eval_batches=1,
            seed=31,
            device_name="cpu",
            resume=resume,
            stop_at=stop_at,
        )

    def test_split_run_resumes_bit_for_bit_to_the_same_best_weights(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            manifest = self._dataset(root)
            uninterrupted = root / "uninterrupted"
            resumed = root / "resumed"

            full_card = self._train(manifest, uninterrupted)
            partial = self._train(manifest, resumed, stop_at=2)
            self.assertEqual("PARTIAL_RESUMABLE", partial["status"])
            saved = torch.load(resumed / "resume.pt", map_location="cpu", weights_only=True)
            self.assertEqual(2, saved["completed_step"])

            final_card = self._train(manifest, resumed, resume=True)
            self.assertEqual(4, final_card["training"]["finished_step"])
            self.assertFalse(final_card["usable_as_assistant"])

            full = torch.load(uninterrupted / "drak-llm-from-scratch.pt", map_location="cpu", weights_only=True)
            split = torch.load(resumed / "drak-llm-from-scratch.pt", map_location="cpu", weights_only=True)
            self.assertEqual(full["step"], split["step"])
            self.assertEqual(set(full["model_state"]), set(split["model_state"]))
            for name in full["model_state"]:
                self.assertTrue(torch.equal(full["model_state"][name], split["model_state"][name]), name)
            final_resume = torch.load(resumed / "resume.pt", map_location="cpu", weights_only=True)
            self.assertEqual(4, final_resume["completed_step"])

    def test_resume_refuses_changed_training_settings(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            manifest = self._dataset(root)
            output = root / "resume-mismatch"
            partial = self._train(manifest, output, stop_at=2)
            self.assertEqual("PARTIAL_RESUMABLE", partial["status"])
            with self.assertRaisesRegex(RuntimeError, "training settings changed"):
                self._train(manifest, output, resume=True, learning_rate=2e-3)


if __name__ == "__main__":
    unittest.main()
