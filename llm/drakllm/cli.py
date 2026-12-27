"""python3 -m drakllm.cli fixture OUT_DIR -> train a tiny random-init Transformer on a synthetic pattern fixture.

This is only an end-to-end engineering smoke test. The generated checkpoint is NOT
an Arabic language model and must never be activated as DRAK's assistant.
"""
import glob, hashlib, json, os, re, sys
from dataclasses import asdict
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


def _training_signature(tokenizer_path, train_tokens, val_tokens, cfg, steps, batch, lr):
    """Fingerprint every input that affects deterministic continuation."""
    h = hashlib.sha256()
    for label, tokens in ((b"train", train_tokens), (b"val", val_tokens)):
        h.update(label)
        h.update(tokens.tobytes())
    with open(tokenizer_path, "rb") as f:
        h.update(f.read())
    settings = {
        "config": asdict(cfg),
        "steps": int(steps),
        "batch": int(batch),
        "lr": float(lr),
        "warm": 20,
        "weight_decay": 0.01,
        "clip": 1.0,
    }
    h.update(json.dumps(settings, sort_keys=True, separators=(",", ":")).encode("utf-8"))
    return h.hexdigest()


def _load_resume_checkpoint(out, expected_cfg, expected_signature):
    """Load only a checkpoint whose parameter step matches its optimizer/RNG state."""
    from .train import load_state

    state_path = os.path.join(out, "resume_state.npz")
    if not os.path.isfile(state_path):
        raise RuntimeError("resume_state.npz is missing; no complete resumable checkpoint exists")
    state = load_state(state_path)
    state_step = int(state.get("step", -1))
    if state_step < 1 or "rng" not in state:
        raise RuntimeError("resume_state.npz is incomplete or has an invalid step/RNG state")

    candidates = []
    latest = os.path.join(out, "latest.npz")
    if os.path.isfile(latest):
        candidates.append(latest)
    numbered = []
    for path in glob.glob(os.path.join(out, "ckpt_*.npz")):
        match = re.search(r"ckpt_(\d+)\.npz$", os.path.basename(path))
        if match:
            numbered.append((int(match.group(1)), path))
    candidates.extend(path for _, path in sorted(numbered, reverse=True))

    for path in candidates:
        try:
            params, saved_cfg, meta = load_checkpoint(path)
        except Exception:
            continue
        saved_step = meta.get("training_step")
        if saved_step is None:
            match = re.search(r"ckpt_(\d+)\.npz$", os.path.basename(path))
            if match:
                saved_step = int(match.group(1))
        if saved_step is None or int(saved_step) != state_step:
            continue
        if asdict(saved_cfg) != asdict(expected_cfg):
            raise RuntimeError("checkpoint model configuration differs from the requested CLI configuration")
        if meta.get("resume_signature") != expected_signature:
            raise RuntimeError("training data/tokenizer/hyperparameters changed; exact resume is refused")
        for slot in ("m", "v"):
            values = state.get(slot)
            if not isinstance(values, dict) or set(values) != set(params):
                raise RuntimeError(f"optimizer state {slot} does not match checkpoint parameters")
            for name, value in params.items():
                if values[name].shape != value.shape:
                    raise RuntimeError(f"optimizer state {slot} has an incompatible shape for {name}")
        return params, saved_cfg, state, meta, path

    raise RuntimeError(
        f"no checkpoint matches optimizer state step {state_step}; "
        "the run will not silently restart from random weights"
    )


def run_text(manifest_path, out, vocab=4000, d=128, layers=3, heads=4, dff=384, ctx=128, steps=2000, batch=16, lr=3e-3, resume=False, seed=0, stop_at=None):
    """Train a ~1M-parameter random-init Transformer on licensed text; --resume requires an exact checkpoint/state pair."""
    import time
    from .train import load_state, save_state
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
    if resume:
        if not os.path.isfile(tp):
            raise SystemExit("--resume refused: tokenizer.json is missing; use the original output directory")
        tok = BPE.load(tp)
    else:
        tok = BPE.train(splits["train"], vocab)
        tok.save(tp)

    enc = lambda docs: np.array([i for d_ in docs for i in tok.encode(d_ + "\n")], dtype=np.int64)
    tr, va = enc(splits["train"]), enc(splits["val"])
    cfg = Config(vocab=tok.vocab_size, d=d, n_layers=layers, n_heads=heads, d_ff=dff, ctx=ctx)
    signature = _training_signature(tp, tr, va, cfg, steps, batch, lr)

    ck = os.path.join(out, "latest.npz")
    st = os.path.join(out, "resume_state.npz")
    if resume:
        try:
            p, cfg, state, previous_meta, resumed_from = _load_resume_checkpoint(out, cfg, signature)
        except RuntimeError as exc:
            raise SystemExit(f"--resume refused: {exc}")
    else:
        p = init_params(cfg, seed)
        state = {}

    from . import evaluate as ev
    PROMPTS = ("السلام عليكم", "القاهرة", "اللغة العربية")
    samples_before = None
    if resume:
        try:
            with open(os.path.join(out, "manifest.json"), encoding="utf-8") as f:
                samples_before = json.load(f).get("samples_before_training")
        except (OSError, ValueError):
            samples_before = None
    else:
        samples_before = ev.sample(p, cfg, tok, PROMPTS)
    meta = {
        "weights_origin": "random-init",
        "pretrained_weights_used": False,
        "scale": "experimental-1M",
        "data_report": rep,
        "resume_signature": signature,
    }
    t0 = time.time()
    res, log = train(
        p, cfg, tr, va, steps, batch=batch, lr=lr, seed=seed, out_dir=out,
        ckpt_every=max(50, steps // 20), meta=meta, state=state, stop_at=stop_at,
    )
    final_meta = dict(meta)
    final_meta["training_step"] = int(state.get("step", 0))
    save_checkpoint(ck, p, cfg, final_meta)
    save_state(st, state)

    te = enc(splits["test"]) if splits["test"] else None
    evaluation = {"val": ev.evaluate(p, cfg, va)}
    if te is not None and len(te) > cfg.ctx + 1:
        evaluation["test"] = ev.evaluate(p, cfg, te)
    evaluation["reproducible_generation"] = ev.reproducible(p, cfg, tok, PROMPTS[0])
    samples = ev.sample(p, cfg, tok, PROMPTS)
    man_out = {
        "params": n_params(p), "vocab": tok.vocab_size, "data": rep["counts"],
        "rejected": rep["rejected"], "result": res, "samples": samples, "samples_before_training": samples_before,
        "evaluation": evaluation,
        "training_step": int(state.get("step", 0)),
        "resume_signature": signature,
        "usable_as_assistant": False,
        "note": "Experimental tiny model: output quality is expected to be poor; never present it as a working assistant.",
    }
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
    t.add_argument("--lr", type=float, default=3e-3); t.add_argument("--resume", action="store_true"); t.add_argument("--stop-at", type=int, default=None, help="stop early at this step (split a run; resume later with the same flags)")
    a = ap.parse_args()
    if a.cmd == "fixture":
        m = run_fixture(a.out)
        print(json.dumps({k: m[k] for k in ("params", "initial_val_loss", "result", "checkpoint_sha256")}, indent=1))
    else:
        m = run_text(a.manifest, a.out, a.vocab, a.d, a.layers, a.heads, a.dff, a.ctx, a.steps, a.batch, a.lr, a.resume, stop_at=a.stop_at)
        print(json.dumps({k: m[k] for k in ("params", "vocab", "data", "rejected", "result")}, indent=1, ensure_ascii=False))
