import json, os, sys, tempfile, threading, unittest, urllib.request, urllib.error
sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import numpy as np
from drakllm.model import *
from drakllm.tokenizer import BPE
from drakllm import data, quant, cli, serve


class Grad(unittest.TestCase):
    def test_backprop_matches_finite_differences(self):
        cfg = Config(vocab=11, d=8, n_layers=2, n_heads=2, d_ff=12, ctx=6)
        p = init_params(cfg, 1); r = np.random.default_rng(2)
        for k in p: p[k] = p[k] + r.normal(0, 0.1, p[k].shape)
        x = r.integers(0, 11, (3, 6)); y = r.integers(0, 11, (3, 6))
        _, g = loss_and_grads(p, cfg, x, y)
        for k in p:
            for _ in range(3):
                idx = tuple(r.integers(0, s) for s in p[k].shape); e = 1e-6; o = p[k][idx]
                p[k][idx] = o + e; a, _ = loss_and_grads(p, cfg, x, y); p[k][idx] = o - e; b, _ = loss_and_grads(p, cfg, x, y); p[k][idx] = o
                num = (a - b) / (2 * e)
                self.assertLess(abs(num - g[k][idx]), 1e-6 + 1e-4 * abs(num), k)

    def test_causality(self):
        cfg = Config(vocab=9, d=8, n_layers=1, n_heads=2, d_ff=8, ctx=5); p = init_params(cfg, 3)
        a = np.array([[1, 2, 3, 4, 5]]); b = a.copy(); b[0, 4] = 8
        self.assertTrue(np.allclose(forward(p, cfg, a)[0, :4], forward(p, cfg, b)[0, :4]))

    def test_context_limit_enforced(self):
        cfg = Config(vocab=9, d=8, n_layers=1, n_heads=2, d_ff=8, ctx=4); p = init_params(cfg)
        with self.assertRaises(AssertionError): forward(p, cfg, np.zeros((1, 5), dtype=int))


class Tok(unittest.TestCase):
    def test_roundtrip_arabic_and_unicode(self):
        t = BPE.train(["السلام عليكم ورحمة الله " * 5, "ازيك يا صاحبي عامل ايه " * 5], 320)
        for s in ["السلام عليكم", "ازيك يا صاحبي؟ 😀 test 123", "  مسافات   متعددة\nسطر"]:
            self.assertEqual(t.decode(t.encode(s)), s)
        self.assertLess(len(t.encode("السلام عليكم")), len("السلام عليكم".encode()))

    def test_deterministic_and_specials(self):
        a = BPE.train(["abab abab cdcd"] * 3, 270); b = BPE.train(["abab abab cdcd"] * 3, 270)
        self.assertEqual(a.merges, b.merges)
        self.assertEqual(a.decode([a.special("<bos>")] + a.encode("ab")), "ab")
        self.assertEqual(a.encode("x", bos=True)[0], a.special("<bos>"))


class Data(unittest.TestCase):
    def test_refuses_unlicensed_modelgenerated_private(self):
        src = [dict(id="a", license="", rights_training=True, origin="human"),
               dict(id="b", license="CC0", rights_training=False, origin="human"),
               dict(id="c", license="CC0", rights_training=True, origin="model_generated"),
               dict(id="d", license="owner", rights_training=True, origin="human", kind="user_chat"),
               dict(id="e", license="CC0", rights_training=True, origin="human")]
        sp, rep = data.prepare(src, lambda s: ["نص مسموح " + s["id"]])
        self.assertEqual(set(rep["rejected"]), {"a", "b", "c", "d"}); self.assertEqual(list(rep["sources"]), ["e"])
        sp2, rep2 = data.prepare(src, lambda s: ["x " + s["id"]], approvals={"c", "d"})
        self.assertEqual(set(rep2["rejected"]), {"a", "b"})  # only with explicit approval

    def test_redaction_dedupe_split(self):
        docs = ["mail me ahmed@example.com or +20 100 123 4567 key sk-abcdefghijklmnop1234", "same", "same", "  same "]
        sp, rep = data.prepare([dict(id="s", license="CC0", rights_training=True, origin="human")], lambda s: docs, val=0.0, test=0.0)
        allt = sum(sp.values(), [])
        j = " ".join(allt)
        for bad in ("ahmed@example.com", "4567", "sk-abcdef"): self.assertNotIn(bad, j)
        self.assertEqual(rep["sources"]["s"]["duplicates"], 2)
        self.assertEqual(data.split_of("00000000"), data.split_of("00000000"))


class Pipeline(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.dir = tempfile.mkdtemp(); cls.m = cli.run_fixture(cls.dir, steps=250)

    def test_training_learns_structure(self):
        m = self.m
        self.assertLess(m["result"]["val_loss"], 0.35 * m["initial_val_loss"])
        self.assertFalse(m["pretrained_weights_used"]); self.assertFalse(m["usable_as_assistant"])
        self.assertTrue(all(v == "NOT_RUN" for v in m["capability_suites"].values()))
        self.assertEqual(m["data"]["rejected"], {})

    def test_checkpoint_roundtrip_and_hash(self):
        p, cfg, meta = load_checkpoint(os.path.join(self.dir, "final.npz"))
        self.assertEqual(sha256_file(os.path.join(self.dir, "final.npz")), self.m["checkpoint_sha256"])
        self.assertEqual(meta["weights_origin"], "random-init")
        x = np.arange(10)[None] % cfg.vocab
        self.assertEqual(forward(p, cfg, x).shape, (1, 10, cfg.vocab))

    def test_int8_close_to_float(self):
        p, cfg, _ = load_checkpoint(os.path.join(self.dir, "final.npz"))
        q = dequantize = quant.dequantize(quant.quantize(p))
        tok = BPE.load(os.path.join(self.dir, "tokenizer.json"))
        va = np.array(tok.encode(" ".join(cli.fixture_texts(40))), dtype=np.int64)
        lf, _ = eval_loss(p, cfg, va); lq, _ = eval_loss(q, cfg, va)
        self.assertLess(abs(lq - lf), 0.05 * max(lf, 1e-3) + 0.02)
        self.assertLess(os.path.getsize(os.path.join(self.dir, "final.int8.npz")), 0.5 * os.path.getsize(os.path.join(self.dir, "final.npz")))

    def test_server_openai_shape_auth_and_errors(self):
        p, cfg, _ = load_checkpoint(os.path.join(self.dir, "final.npz")); tok = BPE.load(os.path.join(self.dir, "tokenizer.json"))
        from http.server import ThreadingHTTPServer
        s = ThreadingHTTPServer(("127.0.0.1", 0), serve.make_handler(p, cfg, tok, api_token="t0k"))
        threading.Thread(target=s.serve_forever, daemon=True).start(); base = f"http://127.0.0.1:{s.server_address[1]}"
        def post(body, tok_="t0k"):
            rq = urllib.request.Request(base + "/v1/chat/completions", json.dumps(body).encode(), {"Authorization": "Bearer " + tok_, "Content-Type": "application/json"})
            return urllib.request.urlopen(rq)
        try:
            r = json.load(post({"messages": [{"role": "user", "content": "k1v3"}], "max_tokens": 5}))
            self.assertEqual(r["model"], "drak-llm"); self.assertEqual(r["choices"][0]["message"]["role"], "assistant")
            for bad, code in (({"messages": []}, 400), ({"nope": 1}, 400)):
                with self.assertRaises(urllib.error.HTTPError) as c: post(bad)
                self.assertEqual(c.exception.code, code)
            with self.assertRaises(urllib.error.HTTPError) as c: post({"messages": [{"role": "user", "content": "x"}]}, "wrong")
            self.assertEqual(c.exception.code, 401)
        finally:
            s.shutdown(); s.server_close()


class TrainingEdges(unittest.TestCase):
    def setUp(self):
        self.cfg = Config(vocab=8, d=4, n_layers=1, n_heads=1, d_ff=8, ctx=4)

    def test_batcher_accepts_exactly_one_next_token_window(self):
        from drakllm.train import batches
        tokens = np.arange(5, dtype=np.int64)
        x, y = next(batches(tokens, self.cfg, 1, np.random.default_rng(0)))
        np.testing.assert_array_equal(x, [[0, 1, 2, 3]])
        np.testing.assert_array_equal(y, [[1, 2, 3, 4]])

    def test_batcher_can_sample_the_last_valid_start(self):
        from drakllm.train import batches

        class LastStart:
            def integers(self, low, high, size):
                self.bounds = (low, high, size)
                return np.full(size, high - 1, dtype=np.int64)

        rng = LastStart()
        x, y = next(batches(np.arange(6, dtype=np.int64), self.cfg, 1, rng))
        self.assertEqual((0, 2, 1), rng.bounds)
        np.testing.assert_array_equal(x, [[1, 2, 3, 4]])
        np.testing.assert_array_equal(y, [[2, 3, 4, 5]])

    def test_batcher_rejects_corpus_without_next_token_target(self):
        from drakllm.train import batches
        with self.assertRaisesRegex(ValueError, "ctx\\+1"):
            next(batches(np.arange(4), self.cfg, 1, np.random.default_rng(0)))

    def test_train_creates_new_log_directory_and_closes_log(self):
        from drakllm.train import train
        from pathlib import Path
        with tempfile.TemporaryDirectory() as root:
            out = os.path.join(root, "new-run")
            params = init_params(self.cfg, seed=3)
            result, log = train(
                params, self.cfg, np.arange(12, dtype=np.int64) % self.cfg.vocab,
                None, steps=1, batch=1, lr=1e-3, warm=0, log_every=1, out_dir=out,
            )
            self.assertEqual(1, result["steps"])
            self.assertEqual(1, len(log))
            self.assertTrue(Path(out, "train_log.jsonl").is_file())
            with open(Path(out, "train_log.jsonl"), encoding="utf-8") as f:
                self.assertEqual(1, len(f.readlines()))

    def test_schedule_rejects_invalid_warmup_and_zero_steps(self):
        from drakllm.train import lr_at
        with self.assertRaises(ValueError):
            lr_at(0, 0, 1e-3, 0)
        with self.assertRaises(ValueError):
            lr_at(0, 2, 1e-3, 3)


class ResumeAndTextRun(unittest.TestCase):
    def _setup(self):
        texts = cli.fixture_texts(300)
        tok = BPE.train(texts, 280)
        ids = np.array([i for d in texts for i in tok.encode(d + "\n")], dtype=np.int64)
        cfg = Config(vocab=tok.vocab_size, d=16, n_layers=1, n_heads=2, d_ff=24, ctx=16)
        return cfg, ids

    def test_resume_is_bit_identical_to_an_uninterrupted_run(self):
        from drakllm.train import train, save_state, load_state
        cfg, ids = self._setup()
        full = init_params(cfg, 3); train(full, cfg, ids, None, 24, batch=4, seed=7)
        part = init_params(cfg, 3); st = {}
        train(part, cfg, ids, None, 24, batch=4, seed=7, state=st, stop_at=10)
        path = os.path.join(tempfile.mkdtemp(), "s.npz"); save_state(path, st)
        train(part, cfg, ids, None, 24, batch=4, seed=7, state=load_state(path))
        for k in full: self.assertTrue(np.array_equal(full[k], part[k]), k)

    def test_train_text_runs_only_on_licensed_sources_and_reports_rejections(self):
        d = tempfile.mkdtemp()
        good, bad = os.path.join(d, "g.txt"), os.path.join(d, "b.txt")
        open(good, "w", encoding="utf-8").write("\n\n".join(cli.fixture_texts(400)))
        open(bad, "w", encoding="utf-8").write("secret model generated text\n\n" * 50)
        man = os.path.join(d, "m.json")
        json.dump([{"id": "ok", "path": good, "license": "CC0", "origin": "human", "rights_training": True},
                   {"id": "llm", "path": bad, "license": "CC0", "origin": "model_generated", "rights_training": True}], open(man, "w"))
        m = cli.run_text(man, os.path.join(d, "out"), vocab=300, d=16, layers=1, heads=2, dff=24, ctx=16, steps=30, batch=4)
        self.assertIn("llm", m["rejected"]); self.assertFalse(m["usable_as_assistant"])
        self.assertEqual(m["result"]["steps_done"], 30)
        self.assertTrue(os.path.exists(os.path.join(d, "out", "resume_state.npz")))
        with self.assertRaises(SystemExit):  # a different step budget changes the LR schedule: exact resume is refused
            cli.run_text(man, os.path.join(d, "out"), vocab=300, d=16, layers=1, heads=2, dff=24, ctx=16, steps=40, batch=4, resume=True)


if __name__ == "__main__":
    unittest.main()
