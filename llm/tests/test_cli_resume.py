import os
import tempfile
import unittest

import numpy as np

from drakllm.cli import _load_resume_checkpoint
from drakllm.model import Config, init_params, save_checkpoint
from drakllm.train import save_state


class CliResumeTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.out = self.temp.name
        self.cfg = Config(vocab=300, d=8, n_layers=1, n_heads=2, d_ff=16, ctx=8)
        self.params = init_params(self.cfg, seed=7)
        zeros = {name: np.zeros_like(value) for name, value in self.params.items()}
        self.state = {
            "m": zeros,
            "v": {name: value.copy() for name, value in zeros.items()},
            "step": 10,
            "rng": np.random.default_rng(11).bit_generator.state,
        }

    def tearDown(self):
        self.temp.cleanup()

    def write_checkpoint(self, step, name=None, signature="same"):
        path = os.path.join(self.out, name or f"ckpt_{step:07d}.npz")
        meta = {"training_step": step, "resume_signature": signature}
        save_checkpoint(path, self.params, self.cfg, meta)
        return path

    def test_selects_checkpoint_matching_state_not_newer_orphan(self):
        older = self.write_checkpoint(10)
        self.write_checkpoint(20)
        save_state(os.path.join(self.out, "resume_state.npz"), self.state)

        params, cfg, state, meta, path = _load_resume_checkpoint(self.out, self.cfg, "same")

        self.assertEqual(path, older)
        self.assertEqual(state["step"], 10)
        self.assertEqual(meta["training_step"], 10)
        self.assertEqual(set(params), set(self.params))
        self.assertEqual(cfg, self.cfg)

    def test_refuses_checkpoint_and_optimizer_state_with_different_steps(self):
        self.write_checkpoint(20)
        save_state(os.path.join(self.out, "resume_state.npz"), self.state)
        with self.assertRaisesRegex(RuntimeError, "no checkpoint matches"):
            _load_resume_checkpoint(self.out, self.cfg, "same")

    def test_refuses_changed_data_or_training_settings(self):
        self.write_checkpoint(10, signature="old-run")
        save_state(os.path.join(self.out, "resume_state.npz"), self.state)
        with self.assertRaisesRegex(RuntimeError, "training data/tokenizer/hyperparameters changed"):
            _load_resume_checkpoint(self.out, self.cfg, "new-run")

    def test_refuses_missing_optimizer_state_instead_of_restarting(self):
        self.write_checkpoint(10)
        with self.assertRaisesRegex(RuntimeError, "resume_state.npz is missing"):
            _load_resume_checkpoint(self.out, self.cfg, "same")


if __name__ == "__main__":
    unittest.main()
