"""Per-row symmetric int8 weight quantization (storage/transfer format; inference dequantizes to float)."""
import numpy as np
from .model import save_checkpoint


def quantize(p):
    q = {}
    for k, v in p.items():
        if v.ndim == 2:
            s = np.maximum(np.abs(v).max(1, keepdims=True), 1e-12) / 127.0
            q[k + ".q"] = np.round(v / s).astype(np.int8)
            q[k + ".s"] = s.astype(np.float32)
        else:
            q[k] = v.astype(np.float32)
    return q


def dequantize(q):
    p = {}
    for k, v in q.items():
        if k.endswith(".q"):
            b = k[:-2]
            p[b] = v.astype(np.float64) * q[b + ".s"].astype(np.float64)
        elif not k.endswith(".s"):
            p[k] = v.astype(np.float64)
    return p


def save_quantized(path, p, cfg, meta=None):
    return save_checkpoint(path, quantize(p), cfg, dict(meta or {}, format="int8-per-row"))
