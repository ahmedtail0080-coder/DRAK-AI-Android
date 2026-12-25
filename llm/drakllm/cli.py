"""python3 -m drakllm.cli fixture OUT_DIR -> train a tiny random-init Transformer on a synthetic pattern fixture.

This is only an end-to-end engineering smoke test. The generated checkpoint is NOT
an Arabic language model and must never be activated as DRAK's assistant.
"""
import json, os, sys
import numpy as np
from .model import Config, init_params, n_params, save_checkpoint, eval_loss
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
    encode = lambda docs: np.array([i for doc in docs for i in tok.encode(doc + "\\n")], dtype=np.int64)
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


if __name__ == "__main__":
    if len(sys.argv) >= 3 and sys.argv[1] == "fixture":
        manifest = run_fixture(sys.argv[2])
        print(json.dumps({
            "parameters": manifest["parameters"],
            "initial_val_loss": manifest["initial_val_loss"],
            "result": manifest["result"],
            "checkpoint_sha256": manifest["checkpoint_sha256"],
            "usable_as_assistant": manifest["usable_as_assistant"],
        }, ensure_ascii=False, indent=2))
    else:
        print(__doc__)
