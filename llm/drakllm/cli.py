"""python3 -m drakllm.cli fixture OUT_DIR   -> end-to-end pipeline run on a synthetic FIXTURE corpus (not language, not an assistant)."""
import json, os, sys, hashlib
import numpy as np
from .model import Config, init_params, n_params, save_checkpoint, load_checkpoint, eval_loss, sha256_file
from .tokenizer import BPE
from .train import train
from .quant import save_quantized
from . import data


def fixture_texts(n=3000):
    # deterministic pattern corpus (random windows of a cyclic token pattern): proves the loop learns structure; no natural language, no third-party data
    r = np.random.default_rng(12345)
    out = []
    for _ in range(n):
        a, L = int(r.integers(0, 35)), int(r.integers(10, 24))
        out.append(" ".join(f"k{(a + j) % 7}v{((a + j) * 3) % 5}" for j in range(L)))
    return out


def run_fixture(out, steps=300, seed=0):
    os.makedirs(out, exist_ok=True)
    manifest = [{"id": "fixture-synthetic", "license": "project-owned synthetic fixture", "license_verified": True,
                 "license_evidence": "Generated deterministically by this repository's test fixture code; contains no external or user data.",
                 "origin": "human", "rights_training": True, "kind": "synthetic_fixture"}]
    splits, rep = data.prepare(manifest, lambda s: fixture_texts())
    tok = BPE.train(splits["train"], 300)
    tok.save(os.path.join(out, "tokenizer.json"))
    enc = lambda docs: np.array([i for d in docs for i in tok.encode(d + "\n")], dtype=np.int64)
    tr, va = enc(splits["train"]), enc(splits["val"])
    cfg = Config(vocab=tok.vocab_size, d=48, n_layers=2, n_heads=4, d_ff=128, ctx=48)
    p = init_params(cfg, seed)
    l0, _ = eval_loss(p, cfg, va)
    meta = {"weights_origin": "random-init", "pretrained_weights_used": False, "scale": "fixture"}
    res, log = train(p, cfg, tr, va, steps, batch=8, lr=4e-3, seed=seed, out_dir=out, ckpt_every=steps, meta=meta)
    ck = os.path.join(out, "final.npz")
    sha = save_checkpoint(ck, p, cfg, meta)
    qsha = save_quantized(os.path.join(out, "final.int8.npz"), p, cfg, meta)
    man = {"name": "drak-llm-fixture", "version": "0.1.0-fixture", "params": n_params(p), "weights_origin": "random-init",
           "pretrained_weights_used": False, "third_party_model_outputs_used": False, "data": rep, "tokenizer_vocab": tok.vocab_size,
           "initial_val_loss": round(l0, 4), "result": res, "checkpoint_sha256": sha, "int8_sha256": qsha,
           "usable_as_assistant": False,
           "capability_suites": {k: "NOT_RUN" for k in ("arabic_chat", "egyptian_dialect", "reasoning", "summarize", "code", "refusal_safety")},
           "note": "Fixture weights prove the engine trains; they are not a language model and must never be activated in the app."}
    with open(os.path.join(out, "manifest.json"), "w", encoding="utf-8") as manifest_file:
        json.dump(man, manifest_file, indent=1, ensure_ascii=False)
    return man


def run_torch_training(argv):
    import argparse
    from .torch_engine import train_from_manifest

    parser = argparse.ArgumentParser(description="Train the private DRAK LLM from random initialization.")
    parser.add_argument("--manifest", required=True, help="JSON manifest of licensed source files")
    parser.add_argument("--out", required=True, help="Output directory for tokenizer, checkpoints, logs and model card")
    parser.add_argument("--vocab-size", type=int, default=8192)
    parser.add_argument("--d-model", type=int, default=512)
    parser.add_argument("--layers", type=int, default=8)
    parser.add_argument("--heads", type=int, default=8)
    parser.add_argument("--d-ff", type=int, default=2048)
    parser.add_argument("--context", type=int, default=1024)
    parser.add_argument("--steps", type=int, default=10000)
    parser.add_argument("--batch-size", type=int, default=4)
    parser.add_argument("--learning-rate", type=float, default=3e-4)
    parser.add_argument("--warmup-steps", type=int, default=200)
    parser.add_argument("--eval-every", type=int, default=500)
    parser.add_argument("--checkpoint-every", type=int, default=500)
    parser.add_argument("--eval-batches", type=int, default=20)
    parser.add_argument("--device", default="cuda", help="cuda, cuda:0, or cpu (CPU is for small experiments only)")
    parser.add_argument("--resume", action="store_true", help="resume only from a matching model+optimizer+RNG checkpoint")
    parser.add_argument("--stop-at", type=int, default=None, help="stop at this absolute step and preserve exact resume state")
    parser.add_argument("--seed", type=int, default=1234)
    parser.add_argument("--approve-source-id", action="append", default=[],
                        help="Explicitly approve a source ID whose origin is not human-authored")
    parser.add_argument("--allow-private-source-id", action="append", default=[],
                        help="Explicit owner approval for a private source ID; use only after rights/privacy review")
    args = parser.parse_args(argv)
    card = train_from_manifest(
        args.manifest, args.out,
        vocab_size=args.vocab_size, d_model=args.d_model, n_layers=args.layers,
        n_heads=args.heads, d_ff=args.d_ff, context=args.context, steps=args.steps,
        batch_size=args.batch_size, learning_rate=args.learning_rate,
        warmup_steps=args.warmup_steps, eval_every=args.eval_every,
        checkpoint_every=args.checkpoint_every, eval_batches=args.eval_batches,
        seed=args.seed, device_name=args.device,
        approved_source_ids=args.approve_source_id,
        allow_private_sources=args.allow_private_source_id,
        resume=args.resume,
        stop_at=args.stop_at,
    )
    if card.get("status") == "PARTIAL_RESUMABLE":
        print(json.dumps(card, ensure_ascii=False, indent=2))
        return
    print(json.dumps({
        "parameters": card["parameters"],
        "checkpoint_sha256": card["checkpoint_sha256"],
        "tokenizer_sha256": card["tokenizer_sha256"],
        "validation": card["validation"],
        "test": card["test"],
        "usable_as_assistant": card["usable_as_assistant"],
        "activation_status": card["activation_status"],
        "model_card": os.path.join(args.out, "model-card.json"),
    }, ensure_ascii=False, indent=2))


def run_torch_sft(argv):
    import argparse
    from .torch_engine import train_sft_from_manifest

    parser = argparse.ArgumentParser(
        description="Continue a random-init DRAK checkpoint with assistant-only masked dialogue loss."
    )
    parser.add_argument("--base-checkpoint", required=True, help="Verified random-init DRAK PyTorch checkpoint")
    parser.add_argument("--tokenizer", required=True, help="Exact tokenizer used by the base checkpoint")
    parser.add_argument("--manifest", required=True, help="Verified human-authored/licensed chat_jsonl source manifest")
    parser.add_argument("--out", required=True, help="Dedicated SFT output directory; never reuse pretraining output")
    parser.add_argument("--steps", type=int, default=2000)
    parser.add_argument("--batch-size", type=int, default=4)
    parser.add_argument("--learning-rate", type=float, default=5e-5)
    parser.add_argument("--warmup-steps", type=int, default=50)
    parser.add_argument("--eval-every", type=int, default=100)
    parser.add_argument("--checkpoint-every", type=int, default=100)
    parser.add_argument("--eval-batches", type=int, default=10)
    parser.add_argument("--device", default="cpu")
    parser.add_argument("--resume", action="store_true")
    parser.add_argument("--stop-at", type=int, default=None)
    parser.add_argument("--seed", type=int, default=4321)
    args = parser.parse_args(argv)
    card = train_sft_from_manifest(
        args.base_checkpoint,
        args.tokenizer,
        args.manifest,
        args.out,
        steps=args.steps,
        batch_size=args.batch_size,
        learning_rate=args.learning_rate,
        warmup_steps=args.warmup_steps,
        eval_every=args.eval_every,
        checkpoint_every=args.checkpoint_every,
        eval_batches=args.eval_batches,
        device_name=args.device,
        resume=args.resume,
        stop_at=args.stop_at,
        seed=args.seed,
    )
    if card.get("status") == "PARTIAL_RESUMABLE":
        print(json.dumps(card, ensure_ascii=False, indent=2))
        return
    print(json.dumps({
        "training_phase": card["training_phase"],
        "parameters": card["parameters"],
        "base_checkpoint_sha256": card["base_checkpoint_sha256"],
        "checkpoint_sha256": card["checkpoint_sha256"],
        "validation": card["validation"],
        "test": card["test"],
        "usable_as_assistant": card["usable_as_assistant"],
        "activation_status": card["activation_status"],
        "model_card": os.path.join(args.out, "sft-model-card.json"),
    }, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    if len(sys.argv) >= 3 and sys.argv[1] == "fixture":
        m = run_fixture(sys.argv[2])
        print(json.dumps({k: m[k] for k in ("params", "initial_val_loss", "result", "checkpoint_sha256")}, indent=1))
    elif len(sys.argv) >= 2 and sys.argv[1] == "train-torch":
        run_torch_training(sys.argv[2:])
    elif len(sys.argv) >= 2 and sys.argv[1] == "sft-torch":
        run_torch_sft(sys.argv[2:])
    else:
        print(__doc__)
