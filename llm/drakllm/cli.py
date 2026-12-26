"""python3 -m drakllm.cli fixture OUT_DIR -> train a tiny random-init Transformer on a synthetic pattern fixture.

This is only an end-to-end engineering smoke test. The generated checkpoint is NOT
an Arabic language model and must never be activated as DRAK's assistant.
"""
import json, os, sys
import numpy as np
from .model import Config, init_params, n_params, save_checkpoint, load_checkpoint, eval_loss, generate
from .tokenizer import BPE
from .train import train
from .quant import save_quantized
from . import data


def fixture_texts(n=3000):
    # Deterministic non-linguistic sequences. They prove that optimization learns
    # a simple pattern; they are not Arabic, dialogue, or production training data.
    r = np.random.default_rng(12345)
    out = []
    for _ in range(n):
        a, length = int(r.integers(0, 35)), int(r.integers(10, 24))
        out.append(" ".join(f"k{(a + j) % 7}v{((a + j) * 3) % 5}" for j in range(length)))
    return out


def run_fixture(out, steps=300, seed=0):
    os.makedirs(out, exist_ok=True)
    manifest = [{
        "id": "fixture-synthetic",
        "license": "project-owned synthetic test fixture",
        "origin": "synthetic_fixture",
        "rights_training": True,
        "kind": "synthetic_fixture",
        "description": "Procedurally generated symbol patterns; not natural language.",
    }]
    splits, rep = data.prepare(
        manifest,
        lambda source: fixture_texts(),
        allow_synthetic_fixtures=True,
    )
    if rep["rejected"] or not splits["train"] or not splits["val"]:
        raise RuntimeError(f"fixture data policy/split failed: {rep}")

    tok = BPE.train(splits["train"], 300)
    tok.save(os.path.join(out, "tokenizer.json"))
    encode = lambda docs: np.array([i for doc in docs for i in tok.encode(doc + "\n")], dtype=np.int64)
    train_tokens, val_tokens = encode(splits["train"]), encode(splits["val"])

    cfg = Config(vocab=tok.vocab_size, d=48, n_layers=2, n_heads=4, d_ff=128, ctx=48)
    params = init_params(cfg, seed)
    initial_val_loss, _ = eval_loss(params, cfg, val_tokens)
    meta = {
        "model": "DRAK-LLM-fixture",
        "weights_origin": "random-init",
        "pretrained_weights_used": False,
        "corpus_kind": "synthetic-pattern-fixture",
        "usable_as_assistant": False,
    }
    result, log = train(
        params, cfg, train_tokens, val_tokens, steps,
        batch=8, lr=4e-3, seed=seed, out_dir=out, ckpt_every=steps, meta=meta,
    )
    checkpoint = os.path.join(out, "final.npz")
    checkpoint_sha = save_checkpoint(checkpoint, params, cfg, meta)
    quant_sha = save_quantized(os.path.join(out, "final.int8.npz"), params, cfg, meta)

    report = {
        "name": "DRAK-LLM-fixture",
        "version": "0.1.0-fixture",
        "parameters": n_params(params),
        "weights_origin": "random-init",
        "pretrained_weights_used": False,
        "third_party_model_outputs_used": False,
        "corpus_kind": "synthetic-pattern-fixture-not-natural-language",
        "data": rep,
        "tokenizer_vocab": tok.vocab_size,
        "initial_val_loss": round(initial_val_loss, 6),
        "result": result,
        "checkpoint_sha256": checkpoint_sha,
        "int8_sha256": quant_sha,
        "training_steps": len(log) and result["steps"] or 0,
        "usable_as_assistant": False,
        "capability_suites": {
            key: "NOT_RUN"
            for key in (
                "arabic_chat", "egyptian_dialect", "reasoning",
                "summarize", "code", "refusal_safety",
            )
        },
        "note": (
            "Engineering smoke test only: a tiny random-init Transformer learned "
            "synthetic symbol patterns. It is NOT a language model, not an Arabic "
            "model, and must never be registered or activated in the app."
        ),
    }
    with open(os.path.join(out, "manifest.json"), "w", encoding="utf-8") as f:
        json.dump(report, f, ensure_ascii=False, indent=2)
    return report


def run_text(manifest_path, out, vocab=4000, d=128, layers=3, heads=4, dff=384, ctx=128, steps=2000, batch=16, lr=3e-3, resume=False, seed=0):
    """Train a ~1M-parameter byte-BPE Transformer from random weights on the owner's LICENSED text files.
    manifest: JSON list of {id, path, license, origin, rights_training, ...}; sources failing drakllm.data rules are refused and reported."""
    import time
    from .train import load_state
    os.makedirs(out, exist_ok=True)
    with open(manifest_path, encoding="utf-8") as f:
        man = json.load(f)
    def read(s):
        with open(s["path"], encoding="utf-8") as f:
            for para in f.read().split("\n\n"):
                yield para
    splits, rep = data.prepare(man, read)
    if not splits["train"]:
        raise SystemExit("no usable training text: " + json.dumps(rep["rejected"], ensure_ascii=False))
    tp = os.path.join(out, "tokenizer.json")
    if resume and os.path.exists(tp):
        tok = BPE.load(tp)
    else:
        tok = BPE.train(splits["train"], vocab); tok.save(tp)
    enc = lambda docs: np.array([i for d_ in docs for i in tok.encode(d_ + "\n")], dtype=np.int64)
    tr, va = enc(splits["train"]), enc(splits["val"])
    cfg = Config(vocab=tok.vocab_size, d=d, n_layers=layers, n_heads=heads, d_ff=dff, ctx=ctx)
    ck, st = os.path.join(out, "latest.npz"), os.path.join(out, "resume_state.npz")
    state = {}
    if resume and os.path.exists(ck) and os.path.exists(st):
        p, cfg, _ = load_checkpoint(ck); state = load_state(st)
    else:
        p = init_params(cfg, seed)
    meta = {"weights_origin": "random-init", "pretrained_weights_used": False, "scale": "experimental-1M", "data_report": rep}
    t0 = time.time()
    res, log = train(p, cfg, tr, va, steps, batch=batch, lr=lr, seed=seed, out_dir=out, ckpt_every=max(50, steps // 20), meta=meta, state=state)
    save_checkpoint(ck, p, cfg, meta)
    from .train import save_state
    save_state(st, state)
    samples = []
    for pr in ("السلام عليكم", "القاهرة"):
        ids = generate(p, cfg, tok.encode(pr, bos=True), 60, temperature=0.8, seed=1)
        samples.append(tok.decode(ids))
    man_out = {"params": n_params(p), "vocab": tok.vocab_size, "data": rep["counts"], "rejected": rep["rejected"], "result": res,
               "samples": samples, "usable_as_assistant": False,
               "note": "Experimental tiny model: output quality is expected to be poor; never present it as a working assistant."}
    with open(os.path.join(out, "manifest.json"), "w", encoding="utf-8") as f:
        json.dump(man_out, f, indent=1, ensure_ascii=False)
    return man_out


if __name__ == "__main__":
    import argparse
    ap = argparse.ArgumentParser(prog="drakllm.cli", description=__doc__)
    sub = ap.add_subparsers(dest="cmd", required=True)
    f = sub.add_parser("fixture"); f.add_argument("out")
    t = sub.add_parser("train-text", help="train the ~1M-parameter experiment on licensed text listed in a manifest")
    t.add_argument("manifest"); t.add_argument("out")
    for k, d_ in (("vocab", 4000), ("d", 128), ("layers", 3), ("heads", 4), ("dff", 384), ("ctx", 128), ("steps", 2000), ("batch", 16)):
        t.add_argument("--" + k, type=int, default=d_)
    t.add_argument("--lr", type=float, default=3e-3); t.add_argument("--resume", action="store_true")
    a = ap.parse_args()
    if a.cmd == "fixture":
        m = run_fixture(a.out)
        print(json.dumps({k: m[k] for k in ("params", "initial_val_loss", "result", "checkpoint_sha256")}, indent=1))
    else:
        m = run_text(a.manifest, a.out, a.vocab, a.d, a.layers, a.heads, a.dff, a.ctx, a.steps, a.batch, a.lr, a.resume)
        print(json.dumps({k: m[k] for k in ("params", "vocab", "data", "rejected", "result")}, indent=1, ensure_ascii=False))
