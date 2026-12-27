"""Evaluation helpers: weight integrity, held-out loss, next-token accuracy, before/after generation, reproducibility.

None of these metrics measure reasoning or instruction following; they only describe the language-model fit.
"""
import numpy as np
from .model import eval_loss, forward, generate


def weights_finite(p):
    """(ok, bad_names): every tensor must be finite (no NaN/Inf)."""
    bad = [k for k, v in p.items() if not np.all(np.isfinite(v))]
    return (not bad), bad


def next_token_accuracy(p, cfg, tokens, batch=8, max_batches=50):
    """Top-1 and top-5 next-token accuracy on non-overlapping windows."""
    T = cfg.ctx
    n = (len(tokens) - 1) // T
    if n <= 0:
        raise ValueError("not enough tokens for one window")
    hit1 = hit5 = cnt = 0
    for b in range(0, min(n, batch * max_batches), batch):
        idx = range(b, min(n, b + batch, batch * max_batches))
        x = np.stack([tokens[i * T:(i + 1) * T] for i in idx])
        y = np.stack([tokens[i * T + 1:(i + 1) * T + 1] for i in idx])
        lg = forward(p, cfg, x)
        top5 = np.argpartition(-lg, 5, axis=-1)[..., :5]
        hit5 += int((top5 == y[..., None]).any(-1).sum())
        hit1 += int((lg.argmax(-1) == y).sum())
        cnt += y.size
    return {"top1": hit1 / cnt, "top5": hit5 / cnt, "tokens": cnt}


def evaluate(p, cfg, tokens, batch=8, max_batches=50):
    ok, bad = weights_finite(p)
    loss, ppl = eval_loss(p, cfg, tokens, batch, max_batches)
    r = {"weights_finite": ok, "non_finite_tensors": bad, "loss": loss, "perplexity": ppl}
    r.update(next_token_accuracy(p, cfg, tokens, batch, max_batches))
    return r


def sample(p, cfg, tok, prompts, n=60, seed=1, temperature=0.8):
    return [tok.decode(generate(p, cfg, tok.encode(pr, bos=True), n, temperature=temperature, seed=seed)) for pr in prompts]


def reproducible(p, cfg, tok, prompt, n=20, seed=3):
    """Same weights + same seed must give the same text (evaluation reproducibility)."""
    return sample(p, cfg, tok, [prompt], n, seed) == sample(p, cfg, tok, [prompt], n, seed)
