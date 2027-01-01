#!/usr/bin/env python3
"""Turn reference IPA into ONNX inputs and WAV using the verified frontend mirror.

This file preserves the historical CLI and function signatures used by existing tests.
It does not perform Arabic text-to-IPA (G2P): callers must provide pinned IPA runs.
"""
from __future__ import annotations

import json
import pathlib
import sys

import frontend_parity as _frontend

KT = _frontend.KT_INVENTORY
SAMPLE_RATE = 24000
SYMS = _frontend.SYMBOLS
ID = _frontend.SYMBOL_TO_ID
PUNCT = _frontend.PUNCTUATION_ID
LONGEST = _frontend.PHONE_SYMBOLS


def load_symbols():
    """Return the checkpoint inventory, read dynamically from Kotlin source."""
    return list(_frontend.load_symbols())


def tokenize_ipa(ipa):
    """Legacy shape: words of (symbol, stress, is_unknown) tuples."""
    return [
        [(phone.symbol, phone.stress, phone.symbol not in ID) for phone in word.phones]
        for word in _frontend.tokenize_ipa(ipa)
    ]


def assemble(runs):
    """Legacy shape: token IDs, stress IDs, unknown phone symbols."""
    output = _frontend.assemble_ipa_runs(runs)
    return list(output.token_ids), list(output.stress_ids), list(output.unknown_phones)


def golden_runs(tsv, case):
    rows = [line.rstrip("\n").split("\t") for line in open(tsv, encoding="utf-8")
            if line.startswith(case + "\t")]
    rows.sort(key=lambda row: int(row[1]))
    return [row[2] for row in rows]


def main(model, tsv, case, out):
    import numpy as np
    import onnxruntime as ort
    from scipy.io import wavfile

    out = pathlib.Path(out)
    out.mkdir(parents=True, exist_ok=True)
    runs = golden_runs(tsv, case)
    assert runs, f"no golden rows for {case}"
    token_ids, stress_ids, unknown = assemble([
        (run, "," if index < len(runs) - 1 else None)
        for index, run in enumerate(runs)
    ])
    report = {
        "case": case, "ipa_runs": runs, "tokens": len(token_ids),
        "stress_values": len(stress_ids), "unknown_phones": unknown,
        "token_ids": token_ids, "stress_ids": stress_ids,
    }
    assert not unknown, f"unknown phones: {unknown}"
    assert len(token_ids) == len(stress_ids), "token/stress length mismatch"
    assert set(stress_ids) <= {0, 1, 2}
    session = ort.InferenceSession(model, providers=["CPUExecutionProvider"])
    for name, voice in (("male", 0), ("female", 1)):
        audio, durations = session.run(None, {
            "tokens": np.asarray([token_ids], dtype=np.int64),
            "stress": np.asarray([stress_ids], dtype=np.int64),
            "voice": np.asarray([voice], dtype=np.int64),
            "speed": np.asarray([1.0], dtype=np.float32),
        })
        audio = audio.reshape(-1).astype(np.float32)
        assert np.isfinite(audio).all() and np.abs(audio).max() > 1e-3, "silent or non-finite output"
        pcm = (np.clip(audio, -1, 1) * 32767).astype(np.int16)
        path = out / f"{case}_{name}.wav"
        wavfile.write(path, SAMPLE_RATE, pcm)
        report[name] = {
            "file": str(path), "seconds": round(len(pcm) / SAMPLE_RATE, 3),
            "peak": round(float(np.abs(audio).max()), 4),
            "rms": round(float(np.sqrt((audio ** 2).mean())), 4),
        }
        assert np.all(durations >= 0), "negative predicted duration"
    (out / f"{case}_report.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=1), encoding="utf-8"
    )
    print(json.dumps({key: value for key, value in report.items()
                      if key not in ("token_ids", "stress_ids")}, ensure_ascii=False, indent=1))


if __name__ == "__main__":
    main(*sys.argv[1:5])
