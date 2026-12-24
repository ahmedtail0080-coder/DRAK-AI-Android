"""Decoder-only Transformer with hand-written backprop (RMSNorm, RoPE, causal multi-head attention, GELU MLP, tied output head)."""
from __future__ import annotations
import hashlib, json, os
from dataclasses import dataclass, asdict
import numpy as np


@dataclass
class Config:
    vocab: int
    d: int = 64
    n_layers: int = 2
    n_heads: int = 4
    d_ff: int = 192
    ctx: int = 64
    eps: float = 1e-5
    rope_base: float = 10000.0

    def check(self):
        assert self.d % self.n_heads == 0 and (self.d // self.n_heads) % 2 == 0, "head dim must be even"


def init_params(cfg: Config, seed: int = 0, dtype=np.float64):
    """Random initial weights (the ONLY source of weights: no pretrained checkpoint is ever loaded)."""
    cfg.check()
    r = np.random.default_rng(seed)
    std = 0.02
    p = {"emb": r.normal(0, std, (cfg.vocab, cfg.d))}
    for l in range(cfg.n_layers):
        p[f"l{l}.g1"] = np.ones(cfg.d)
        for n in ("wq", "wk", "wv"):
            p[f"l{l}.{n}"] = r.normal(0, std, (cfg.d, cfg.d))
        p[f"l{l}.wo"] = r.normal(0, std / np.sqrt(2 * cfg.n_layers), (cfg.d, cfg.d))
        p[f"l{l}.g2"] = np.ones(cfg.d)
        p[f"l{l}.w1"] = r.normal(0, std, (cfg.d, cfg.d_ff))
        p[f"l{l}.w2"] = r.normal(0, std / np.sqrt(2 * cfg.n_layers), (cfg.d_ff, cfg.d))
    p["gf"] = np.ones(cfg.d)
    return {k: v.astype(dtype) for k, v in p.items()}


def n_params(p):
    return int(sum(v.size for v in p.values()))


def _rms_fwd(x, g, eps):
    r = np.sqrt((x * x).mean(-1, keepdims=True) + eps)
    n = x / r
    return n * g, (n, r, g)


def _rms_bwd(dy, c):
    n, r, g = c
    dg = (dy * n).reshape(-1, n.shape[-1]).sum(0)
    dn = dy * g
    dx = (dn - n * (dn * n).mean(-1, keepdims=True)) / r
    return dx, dg


def _rope_tables(T, dh, base):
    inv = base ** (-np.arange(0, dh, 2) / dh)
    ang = np.outer(np.arange(T), inv)
    return np.cos(ang), np.sin(ang)


def _rope(x, cos, sin):
    h = x.shape[-1] // 2
    x1, x2 = x[..., :h], x[..., h:]
    return np.concatenate([x1 * cos - x2 * sin, x2 * cos + x1 * sin], -1)


def _rope_bwd(dy, cos, sin):
    h = dy.shape[-1] // 2
    d1, d2 = dy[..., :h], dy[..., h:]
    return np.concatenate([d1 * cos + d2 * sin, -d1 * sin + d2 * cos], -1)


_C = np.sqrt(2.0 / np.pi)


def _gelu(a):
    return 0.5 * a * (1 + np.tanh(_C * (a + 0.044715 * a ** 3)))


def _gelu_grad(a):
    t = np.tanh(_C * (a + 0.044715 * a ** 3))
    return 0.5 * (1 + t) + 0.5 * a * (1 - t * t) * _C * (1 + 3 * 0.044715 * a * a)


def _softmax(s):
    s = s - s.max(-1, keepdims=True)
    e = np.exp(s)
    return e / e.sum(-1, keepdims=True)


def forward(p, cfg: Config, ids, keep=False):
    """ids: (B,T) int array. Returns logits (B,T,V) and, if keep, the cache needed for backward."""
    B, T = ids.shape
    assert T <= cfg.ctx, "sequence longer than the context window"
    H, dh = cfg.n_heads, cfg.d // cfg.n_heads
    cos, sin = _rope_tables(T, dh, cfg.rope_base)
    mask = np.triu(np.full((T, T), -1e30), 1)
    h = p["emb"][ids]
    layers = []
    for l in range(cfg.n_layers):
        n1, c1 = _rms_fwd(h, p[f"l{l}.g1"], cfg.eps)
        sp = lambda w: (n1 @ w).reshape(B, T, H, dh).transpose(0, 2, 1, 3)
        q, k, v = sp(p[f"l{l}.wq"]), sp(p[f"l{l}.wk"]), sp(p[f"l{l}.wv"])
        q, k = _rope(q, cos, sin), _rope(k, cos, sin)
        P = _softmax(q @ k.transpose(0, 1, 3, 2) / np.sqrt(dh) + mask)
        om = (P @ v).transpose(0, 2, 1, 3).reshape(B, T, cfg.d)
        h2 = h + om @ p[f"l{l}.wo"]
        n2, c2 = _rms_fwd(h2, p[f"l{l}.g2"], cfg.eps)
        a = n2 @ p[f"l{l}.w1"]
        gl = _gelu(a)
        h3 = h2 + gl @ p[f"l{l}.w2"]
        if keep:
            layers.append((n1, c1, q, k, v, P, om, n2, c2, a, gl))
        h = h3
    nf, cf = _rms_fwd(h, p["gf"], cfg.eps)
    logits = nf @ p["emb"].T
    return (logits, (ids, layers, nf, cf, cos, sin)) if keep else logits


def loss_and_grads(p, cfg: Config, x, y):
    """Mean cross-entropy of next-token prediction and gradients for every parameter."""
    B, T = x.shape
    H, dh = cfg.n_heads, cfg.d // cfg.n_heads
    logits, (ids, layers, nf, cf, cos, sin) = forward(p, cfg, x, keep=True)
    pr = _softmax(logits)
    N = B * T
    loss = float(-np.log(pr.reshape(N, -1)[np.arange(N), y.reshape(-1)] + 1e-300).mean())
    dl = pr.copy().reshape(N, -1)
    dl[np.arange(N), y.reshape(-1)] -= 1
    dl = (dl / N).reshape(B, T, -1)
    g = {k: np.zeros_like(v) for k, v in p.items()}
    g["emb"] += dl.reshape(N, -1).T @ nf.reshape(N, -1)
    dh_, g["gf"] = _rms_bwd(dl @ p["emb"], cf)
    for l in reversed(range(cfg.n_layers)):
        n1, c1, q, k, v, P, om, n2, c2, a, gl = layers[l]
        dh3 = dh_
        g[f"l{l}.w2"] += gl.reshape(N, -1).T @ dh3.reshape(N, -1)
        da = (dh3 @ p[f"l{l}.w2"].T) * _gelu_grad(a)
        g[f"l{l}.w1"] += n2.reshape(N, -1).T @ da.reshape(N, -1)
        dh2, g2 = _rms_bwd(da @ p[f"l{l}.w1"].T, c2)
        g[f"l{l}.g2"] += g2
        dh2 = dh2 + dh3
        g[f"l{l}.wo"] += om.reshape(N, -1).T @ dh2.reshape(N, -1)
        do = (dh2 @ p[f"l{l}.wo"].T).reshape(B, T, H, dh).transpose(0, 2, 1, 3)
        dP = do @ v.transpose(0, 1, 3, 2)
        dv = P.transpose(0, 1, 3, 2) @ do
        ds = P * (dP - (dP * P).sum(-1, keepdims=True)) / np.sqrt(dh)
        dq = _rope_bwd(ds @ k, cos, sin)
        dk = _rope_bwd(ds.transpose(0, 1, 3, 2) @ q, cos, sin)
        mg = lambda t: t.transpose(0, 2, 1, 3).reshape(B, T, cfg.d)
        dqm, dkm, dvm = mg(dq), mg(dk), mg(dv)
        n1f = n1.reshape(N, -1).T
        g[f"l{l}.wq"] += n1f @ dqm.reshape(N, -1)
        g[f"l{l}.wk"] += n1f @ dkm.reshape(N, -1)
        g[f"l{l}.wv"] += n1f @ dvm.reshape(N, -1)
        dn1 = dqm @ p[f"l{l}.wq"].T + dkm @ p[f"l{l}.wk"].T + dvm @ p[f"l{l}.wv"].T
        dh1, g1 = _rms_bwd(dn1, c1)
        g[f"l{l}.g1"] += g1
        dh_ = dh2 + dh1
    np.add.at(g["emb"], ids, dh_)
    return loss, g


def eval_loss(p, cfg, tokens, batch=8, max_batches=50):
    """Mean next-token cross-entropy over non-overlapping windows. Returns (loss, perplexity)."""
    T = cfg.ctx
    n = (len(tokens) - 1) // T
    if n <= 0:
        raise ValueError("not enough tokens for one window")
    tot, cnt = 0.0, 0
    for b in range(0, min(n, batch * max_batches), batch):
        idx = range(b, min(n, b + batch, batch * max_batches))
        x = np.stack([tokens[i * T:(i + 1) * T] for i in idx])
        y = np.stack([tokens[i * T + 1:(i + 1) * T + 1] for i in idx])
        lg = forward(p, cfg, x)
        pr = _softmax(lg)
        tot += float(-np.log(pr[np.arange(x.shape[0])[:, None], np.arange(T)[None], y] + 1e-300).sum())
        cnt += x.size
    l = tot / cnt
    return l, float(np.exp(l))


def generate(p, cfg, prompt_ids, n, temperature=0.8, top_k=20, seed=0, stop_id=None):
    """Autoregressive sampling (no KV cache: recomputes the window; fine for fixtures, slow for real sizes)."""
    r = np.random.default_rng(seed)
    out = list(prompt_ids)
    for _ in range(n):
        w = np.array(out[-cfg.ctx:])[None]
        lg = forward(p, cfg, w)[0, -1]
        if temperature <= 0:
            nxt = int(lg.argmax())
        else:
            lg = lg / temperature
            if top_k and top_k < len(lg):
                kth = np.partition(lg, -top_k)[-top_k]
                lg = np.where(lg < kth, -1e30, lg)
            pr = _softmax(lg[None])[0]
            nxt = int(r.choice(len(pr), p=pr))
        out.append(nxt)
        if stop_id is not None and nxt == stop_id:
            break
    return out


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for c in iter(lambda: f.read(1 << 20), b""):
            h.update(c)
    return h.hexdigest()


def save_checkpoint(path, p, cfg, meta=None):
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    tmp = path + ".tmp"
    with open(tmp, "wb") as f:
        np.savez(f, __config__=np.frombuffer(json.dumps(asdict(cfg)).encode(), dtype=np.uint8),
                 __meta__=np.frombuffer(json.dumps(meta or {}).encode(), dtype=np.uint8), **p)
    os.replace(tmp, path)  # atomic
    return sha256_file(path)


def load_checkpoint(path):
    z = np.load(path)
    cfg = Config(**json.loads(bytes(z["__config__"]).decode()))
    meta = json.loads(bytes(z["__meta__"]).decode())
    return {k: z[k] for k in z.files if not k.startswith("__")}, cfg, meta
