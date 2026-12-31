#!/usr/bin/env python3
"""Verify and measure tiny-voca-neural-egyptian-fp32.onnx with PLACEHOLDER token ids.

This proves the graph executes and measures its limits. It does NOT produce speech: real
token/stress ids need the model's Egyptian text front end, which is not in this repository.

usage: probe_onnx.py MODEL.onnx [n_tokens]   (needs numpy and onnxruntime; Linux)
"""
import hashlib, resource, sys, time
import numpy as np
import onnxruntime as ort

EXPECTED_SHA256 = "f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64"


def main(path, n=100):
    digest = hashlib.sha256(open(path, "rb").read()).hexdigest()
    print("sha256", digest, "MATCH" if digest == EXPECTED_SHA256 else "MISMATCH")
    if digest != EXPECTED_SHA256:
        return 1
    opts = ort.SessionOptions()
    opts.intra_op_num_threads = 1
    opts.enable_cpu_mem_arena = False  # keeps peak memory far lower than the default arena
    start = time.time()
    session = ort.InferenceSession(path, opts, providers=["CPUExecutionProvider"])
    print(f"load_s {time.time() - start:.2f}")
    tokens = np.random.default_rng(0).integers(1, 60, (1, n)).astype(np.int64)
    for voice in (0, 1):
        start = time.time()
        audio, durations = session.run(None, {
            "tokens": tokens, "stress": np.zeros_like(tokens),
            "voice": np.array([voice], np.int64), "speed": np.array([1.0], np.float32)})
        took = time.time() - start
        seconds = audio.size / 24000  # 24 kHz per the public model card, not stored in the file
        print(f"voice={voice} tokens={n} audio_s={seconds:.2f} infer_s={took:.2f} "
              f"hop={audio.size / durations.sum():.0f} finite={np.isfinite(audio).all()}")
    print("peak_rss_MB", resource.getrusage(resource.RUSAGE_SELF).ru_maxrss // 1024)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1], int(sys.argv[2]) if len(sys.argv) > 2 else 100))
