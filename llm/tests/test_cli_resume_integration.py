"""End-to-end resume checks through cli.run_text (the real training entry point)."""
import json
import os
import shutil
import tempfile
import unittest

import numpy as np

from drakllm import cli
from drakllm.model import load_checkpoint
from drakllm.train import load_state

KW = dict(vocab=300, d=16, layers=1, heads=2, dff=24, ctx=16, steps=40, batch=4)


def _write_corpus(d, n=400, name="g.txt"):
    path = os.path.join(d, name)
    with open(path, "w", encoding="utf-8") as f:
        f.write("\n\n".join(cli.fixture_texts(n)))
    return path


def _manifest(d, corpus, name="m.json"):
    path = os.path.join(d, name)
    with open(path, "w") as f:
        json.dump([{"id": "ok", "path": corpus, "license": "CC0", "origin": "human", "rights_training": True}], f)
    return path


class ResumeIntegration(unittest.TestCase):
    def setUp(self):
        self.d = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.d, True)
        self.man = _manifest(self.d, _write_corpus(self.d))

    def _run(self, out, **kw):
        a = dict(KW); a.update(kw)
        return cli.run_text(self.man, os.path.join(self.d, out), **a)

    def test_interrupted_then_resumed_equals_uninterrupted(self):
        full = self._run("full")
        part = self._run("part", stop_at=17)
        self.assertEqual(part["result"]["steps_done"], 17)
        self.assertEqual(load_state(os.path.join(self.d, "part", "resume_state.npz"))["step"], 17)
        resumed = self._run("part", resume=True)
        self.assertEqual(resumed["result"]["steps_done"], 40)
        pf, _, mf = load_checkpoint(os.path.join(self.d, "full", "latest.npz"))
        pr, _, mr = load_checkpoint(os.path.join(self.d, "part", "latest.npz"))
        self.assertEqual(set(pf), set(pr))
        for k in pf:
            self.assertTrue(np.array_equal(pf[k], pr[k]), "weights differ: " + k)
        sf = load_state(os.path.join(self.d, "full", "resume_state.npz"))
        sr = load_state(os.path.join(self.d, "part", "resume_state.npz"))
        self.assertEqual(sf["step"], sr["step"])
        self.assertEqual(sf["rng"], sr["rng"])
        for slot in ("m", "v"):
            for k in sf[slot]:
                self.assertTrue(np.array_equal(sf[slot][k], sr[slot][k]), f"optimizer {slot} differs: {k}")
        self.assertEqual(full["result"]["final_train_loss"], resumed["result"]["final_train_loss"])
        self.assertEqual(mf["training_step"], mr["training_step"])
        self.assertEqual(full["samples"], resumed["samples"])

    def test_resume_of_finished_run_is_a_noop(self):
        self._run("done")
        before, _, _ = load_checkpoint(os.path.join(self.d, "done", "latest.npz"))
        again = self._run("done", resume=True)
        self.assertEqual(again["result"]["steps_done"], 40)
        after, _, _ = load_checkpoint(os.path.join(self.d, "done", "latest.npz"))
        for k in before:
            self.assertTrue(np.array_equal(before[k], after[k]), k)

    def test_missing_optimizer_state_is_refused_not_restarted(self):
        self._run("x", stop_at=10)
        os.remove(os.path.join(self.d, "x", "resume_state.npz"))
        with self.assertRaises(SystemExit) as cm:
            self._run("x", resume=True)
        self.assertIn("resume_state.npz is missing", str(cm.exception))

    def test_checkpoint_newer_than_optimizer_state_is_refused(self):
        self._run("x", stop_at=10)
        out = os.path.join(self.d, "x")
        p, cfg, meta = load_checkpoint(os.path.join(out, "latest.npz"))
        from drakllm.model import save_checkpoint
        meta = dict(meta); meta["training_step"] = 25
        save_checkpoint(os.path.join(out, "latest.npz"), p, cfg, meta)
        for f in os.listdir(out):
            if f.startswith("ckpt_"):
                os.remove(os.path.join(out, f))
        with self.assertRaises(SystemExit) as cm:
            self._run("x", resume=True)
        self.assertIn("no checkpoint matches", str(cm.exception))

    def test_different_training_data_is_refused(self):
        self._run("x", stop_at=10)
        other = _manifest(self.d, _write_corpus(self.d, 401, "g2.txt"), "m2.json")
        with self.assertRaises(SystemExit) as cm:
            cli.run_text(other, os.path.join(self.d, "x"), resume=True, **KW)
        self.assertIn("changed", str(cm.exception))

    def test_different_model_config_is_refused(self):
        self._run("x", stop_at=10)
        with self.assertRaises(SystemExit) as cm:
            self._run("x", resume=True, d=24)
        self.assertIn("configuration differs", str(cm.exception))

    def test_different_learning_rate_is_refused(self):
        self._run("x", stop_at=10)
        with self.assertRaises(SystemExit):
            self._run("x", resume=True, lr=1e-3)


if __name__ == "__main__":
    unittest.main()
