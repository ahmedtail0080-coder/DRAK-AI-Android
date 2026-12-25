"""AdamW trainer with warmup+cosine schedule, gradient clipping, atomic checkpoints and a JSONL training log."""
import json, math, os, time
import numpy as np
from .model import loss_and_grads, eval_loss, save_checkpoint


def batches(tokens, cfg, B, rng):
    """Yield random next-token windows, including the final mathematically valid start."""
    T = cfg.ctx
    if B <= 0:
        raise ValueError("batch size must be positive")
    # A start index i is valid when i + T is still a target token index.
    # np.random.Generator.integers has an exclusive upper bound, hence L - T.
    hi = len(tokens) - T
    if hi <= 0:
        raise ValueError("corpus must contain at least ctx+1 tokens")
    while True:
        s = rng.integers(0, hi, B)
        yield (
            np.stack([tokens[i:i + T] for i in s]),
            np.stack([tokens[i + 1:i + T + 1] for i in s]),
        )


def lr_at(step, steps, lr, warm):
    if steps <= 0 or not 0 <= step < steps:
        raise ValueError("step must be inside a positive training schedule")
    if lr <= 0:
        raise ValueError("learning rate must be positive")
    if not 0 <= warm <= steps:
        raise ValueError("warmup steps must be between zero and total steps")
    if warm and step < warm:
        return lr * (step + 1) / warm
    pr = (step - warm) / max(1, steps - warm)
    return lr * (0.1 + 0.9 * 0.5 * (1 + math.cos(math.pi * pr)))


def train(p, cfg, train_tokens, val_tokens, steps, batch=8, lr=3e-3, warm=20, wd=0.01, clip=1.0, seed=0,
          out_dir=None, ckpt_every=0, log_every=10, meta=None):
    """Train in-place. A supplied output directory is created before opening its log."""
    if steps <= 0:
        raise ValueError("training steps must be positive")
    if batch <= 0:
        raise ValueError("batch size must be positive")
    if log_every <= 0:
        raise ValueError("log_every must be positive")
    if ckpt_every < 0:
        raise ValueError("ckpt_every cannot be negative")
    if warm < 0 or warm > steps:
        raise ValueError("warmup steps must be between zero and total steps")
    if lr <= 0:
        raise ValueError("learning rate must be positive")
    if wd < 0:
        raise ValueError("weight decay cannot be negative")
    if clip <= 0:
        raise ValueError("gradient clipping threshold must be positive")

    rng = np.random.default_rng(seed)
    it = batches(train_tokens, cfg, batch, rng)
    m = {k: np.zeros_like(v) for k, v in p.items()}
    v2 = {k: np.zeros_like(v) for k, v in p.items()}
    log, t0 = [], time.time()
    logf = None
    if out_dir:
        os.makedirs(out_dir, exist_ok=True)
        logf = open(os.path.join(out_dir, "train_log.jsonl"), "w", encoding="utf-8")
    try:
        for step in range(steps):
            x, y = next(it)
            loss, g = loss_and_grads(p, cfg, x, y)
            gn = math.sqrt(sum(float((a * a).sum()) for a in g.values()))
            sc = min(1.0, clip / (gn + 1e-12))
            a = lr_at(step, steps, lr, warm)
            b1, b2 = 0.9, 0.95
            for k in p:
                gk = g[k] * sc
                m[k] = b1 * m[k] + (1 - b1) * gk
                v2[k] = b2 * v2[k] + (1 - b2) * gk * gk
                upd = (m[k] / (1 - b1 ** (step + 1))) / (np.sqrt(v2[k] / (1 - b2 ** (step + 1))) + 1e-8)
                if p[k].ndim == 2 and k != "emb":
                    p[k] -= a * wd * p[k]
                p[k] -= a * upd
            if step % log_every == 0 or step == steps - 1:
                rec = {"step": step, "loss": round(loss, 5), "lr": a, "grad_norm": round(gn, 4), "t": round(time.time() - t0, 1)}
                log.append(rec)
                if logf:
                    logf.write(json.dumps(rec) + "\n")
                    logf.flush()
            if out_dir and ckpt_every and (step + 1) % ckpt_every == 0:
                from .model import save_checkpoint
                save_checkpoint(os.path.join(out_dir, f"ckpt_{step + 1:07d}.npz"), p, cfg, meta)
        res = {"final_train_loss": log[-1]["loss"], "steps": steps}
        if val_tokens is not None and len(val_tokens) > cfg.ctx + 1:
            vl, pp = eval_loss(p, cfg, val_tokens)
            res.update(val_loss=round(vl, 5), val_perplexity=round(pp, 4))
        return res, log
    finally:
        if logf:
            logf.close()
