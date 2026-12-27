import json, os, shutil, tempfile, unittest
import numpy as np
from drakllm import cli, evaluate as ev
from drakllm.model import Config, init_params


class EvalTests(unittest.TestCase):
    def test_finite_check_detects_nan_and_inf(self):
        cfg = Config(vocab=300, d=8, n_layers=1, n_heads=2, d_ff=16, ctx=8)
        p = init_params(cfg, 1)
        self.assertEqual(ev.weights_finite(p), (True, []))
        k = sorted(p)[0]; p[k] = p[k].copy(); p[k].flat[0] = np.nan
        ok, bad = ev.weights_finite(p)
        self.assertFalse(ok); self.assertEqual(bad, [k])

    def test_untrained_model_is_near_chance_and_accuracy_in_range(self):
        cfg = Config(vocab=300, d=8, n_layers=1, n_heads=2, d_ff=16, ctx=8)
        toks = np.random.default_rng(0).integers(0, 300, 400)
        r = ev.evaluate(init_params(cfg, 1), cfg, toks)
        self.assertTrue(r["weights_finite"])
        self.assertLess(abs(r["loss"] - np.log(300)), 0.5)
        self.assertTrue(0 <= r["top1"] <= r["top5"] <= 1)

    def test_run_text_reports_before_after_and_evaluation(self):
        d = tempfile.mkdtemp(); self.addCleanup(shutil.rmtree, d, True)
        g = os.path.join(d, "g.txt"); open(g, "w", encoding="utf-8").write("\n\n".join(cli.fixture_texts(400)))
        m = os.path.join(d, "m.json")
        json.dump([{"id": "ok", "path": g, "license": "CC0", "origin": "human", "rights_training": True}], open(m, "w"))
        r = cli.run_text(m, os.path.join(d, "o"), vocab=300, d=16, layers=1, heads=2, dff=24, ctx=16, steps=40, batch=4)
        self.assertEqual(len(r["samples_before_training"]), 3)
        self.assertNotEqual(r["samples_before_training"], r["samples"])
        e = r["evaluation"]
        self.assertTrue(e["val"]["weights_finite"]); self.assertTrue(e["reproducible_generation"])
        # resume keeps the original "before" samples
        r2 = cli.run_text(m, os.path.join(d, "o"), vocab=300, d=16, layers=1, heads=2, dff=24, ctx=16, steps=40, batch=4, resume=True)
        self.assertEqual(r2["samples_before_training"], r["samples_before_training"])


if __name__ == "__main__":
    unittest.main()
