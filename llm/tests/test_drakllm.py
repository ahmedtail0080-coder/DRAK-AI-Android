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

    def test_chat_control_markers_use_reserved_token_ids(self):
        tok = BPE.train(["<|user|>السلام\n<|assistant|>أهلاً بك"], 300)
        ids = tok.encode("<|user|>السلام\n<|assistant|>أهلاً بك")
        self.assertEqual(ids[0], tok.special("<|user|>"))
        self.assertIn(tok.special("<|assistant|>"), ids)
        self.assertEqual(tok.decode(ids), "السلام\nأهلاً بك")

    def test_deterministic_and_specials(self):
        a = BPE.train(["abab abab cdcd"] * 3, 270); b = BPE.train(["abab abab cdcd"] * 3, 270)
        self.assertEqual(a.merges, b.merges)
        self.assertEqual(a.decode([a.special("<bos>")] + a.encode("ab")), "ab")
        self.assertEqual(a.encode("x", bos=True)[0], a.special("<bos>"))


class Data(unittest.TestCase):
    def test_refuses_unlicensed_modelgenerated_private(self):
        src = [dict(id="a", license="", license_verified=False, license_evidence="", rights_training=True, origin="human"),
               dict(id="b", license="CC0", license_verified=True, license_evidence="reviewed licence URL", rights_training=False, origin="human"),
               dict(id="c", license="CC0", license_verified=True, license_evidence="reviewed licence URL", rights_training=True, origin="model_generated"),
               dict(id="d", license="owner", license_verified=True, license_evidence="owner rights declaration", rights_training=True, origin="human", kind="user_chat"),
               dict(id="e", license="CC0", license_verified=True, license_evidence="https://example.invalid/licence-proof", rights_training=True, origin="human")]
        sp, rep = data.prepare(src, lambda s: ["نص مسموح " + s["id"]])
        self.assertEqual(set(rep["rejected"]), {"a", "b", "c", "d"}); self.assertEqual(list(rep["sources"]), ["e"])
        sp2, rep2 = data.prepare(src, lambda s: ["x " + s["id"]], approvals={"c", "d"})
        self.assertEqual(set(rep2["rejected"]), {"a", "b"})  # only with explicit approval


    def test_requires_owner_verified_licence_and_evidence(self):
        unverified = dict(id="unverified", license="CC0", rights_training=True, origin="human")
        missing_evidence = dict(id="missing-evidence", license="CC0", license_verified=True, license_evidence="", rights_training=True, origin="human")
        approved = dict(id="approved", license="CC0", license_verified=True, license_evidence="licence reviewed by owner", rights_training=True, origin="human")
        splits, report = data.prepare([unverified, missing_evidence, approved], lambda s: ["document " + s["id"]])
        self.assertEqual(set(report["rejected"]), {"unverified", "missing-evidence"})
        self.assertEqual(list(report["sources"]), ["approved"])
        self.assertTrue(any("not verified" in reason for reason in report["rejected"].values()))

    def test_redaction_dedupe_split(self):
        docs = ["mail me ahmed@example.com or +20 100 123 4567 key sk-abcdefghijklmnop1234", "same", "same", "  same "]
        sp, rep = data.prepare([dict(id="s", license="CC0", license_verified=True, license_evidence="https://example.invalid/licence-proof", rights_training=True, origin="human")], lambda s: docs, val=0.0, test=0.0)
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


if __name__ == "__main__":
    unittest.main()
