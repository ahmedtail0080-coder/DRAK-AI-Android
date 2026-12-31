#!/usr/bin/env python3
"""Turn reference IPA (from the pinned frontend golden) into ONNX inputs and WAV.

Python port of EgyptianTextFrontend.tokenizeIpa() and assemble() in
app/src/main/java/com/drak/ai/voice/egyptian/. The 84-symbol inventory is parsed from
EgyptianSymbolInventory.kt so no ID is typed by hand. Nothing here guesses an ID: an
unknown phone is reported and the run fails.

usage: golden_ipa_to_onnx.py MODEL.onnx GOLDEN.tsv CASE_ID OUT_DIR
"""
import re, sys, json, pathlib
# numpy / onnxruntime / scipy are imported inside main() so that the tokenizer (and
# test_golden_stress.py) run on a plain Python 3 with the standard library only.

KT = pathlib.Path(__file__).resolve().parents[2] / "app/src/main/java/com/drak/ai/voice/egyptian/EgyptianSymbolInventory.kt"
SAMPLE_RATE = 24000  # pinned model config (per the upstream card); recorded, not read from the ONNX file
PUNCT = {",": 5, ".": 6, "?": 7, "!": 8, ";": 9, ":": 10, "…": 11}


def load_symbols():
    body = KT.read_text(encoding="utf-8")
    block = body[body.index("val symbols: List<String> = listOf(") : body.index("private val idBySymbol")]
    syms = [s for s in re.findall(r'"((?:[^"\\]|\\.)*)"', block)]
    assert len(syms) == 84, len(syms)
    assert syms[:5] == ["<pad>", "<bos>", "<eos>", "<sp>", "<unk>"], syms[:5]
    return syms


SYMS = load_symbols()
ID = {s: i for i, s in enumerate(SYMS)}
LONGEST = sorted([s for s in SYMS if not s.startswith("<")], key=len, reverse=True)
COMBINING = re.compile(r"[\u0300-\u036f\u0483-\u0489\u0610-\u061a\u064b-\u065f\u0670]")


def tokenize_ipa(ipa):
    """Returns words as lists of (symbol_or_unknown, stress, is_unknown)."""
    words = []
    for word in ipa.split():
        phones, pending, i = [], 0, 0
        while i < len(word):
            if word.startswith("ˈ", i): pending, i = 1, i + 1; continue
            if word.startswith("ˌ", i): pending, i = 2, i + 1; continue
            if word.startswith("ː", i):
                prev = phones[-1] if phones else None
                if prev and prev[0] in ID and 12 <= ID[prev[0]] <= 43:
                    phones.append((prev[0], 0, False))  # gemination
                i += 1; continue
            m = next((c for c in LONGEST if word.startswith(c, i)), None)
            if m is not None:
                end = i + len(m)
                marks = end
                while marks < len(word) and COMBINING.match(word[marks]): marks += 1
                if marks > end:
                    phones.append((word[i:marks], 0, True)); i = marks; continue
                stress = pending if 44 <= ID[m] <= 83 else 0
                if 44 <= ID[m] <= 83: pending = 0
                phones.append((m, stress, False)); i = end
            else:
                phones.append((word[i], 0, True)); i += 1
        if phones: words.append(phones)
    return words


def assemble(runs):
    """runs: list of (ipa, punctuation_after or None). Mirrors assemble() in the Kotlin frontend."""
    ids, stress, unk = [1], [0], []
    def add(sym, st=0):
        if sym in ID:
            ids.append(ID[sym])
        else:
            unk.append(sym); ids.append(4)
        stress.append(st)
    for ipa, punct in runs:
        for word in tokenize_ipa(ipa):
            if ids[-1] not in (1,) and not (5 <= ids[-1] <= 11): add("<sp>")
            for sym, st, _ in word:
                add(sym, st)
        if punct and not (5 <= ids[-1] <= 11):
            ids.append(PUNCT[punct]); stress.append(0)
    ids.append(2); stress.append(0)
    return ids, stress, unk


def golden_runs(tsv, case):
    rows = [l.rstrip("\n").split("\t") for l in open(tsv, encoding="utf-8") if l.startswith(case + "\t")]
    rows.sort(key=lambda r: int(r[1]))
    return [r[2] for r in rows]


def main(model, tsv, case, out):
    import numpy as np
    import onnxruntime as ort
    from scipy.io import wavfile
    out = pathlib.Path(out); out.mkdir(parents=True, exist_ok=True)
    runs = golden_runs(tsv, case)
    assert runs, f"no golden rows for {case}"
    # The golden splits runs at phrase boundaries; a comma is the only punctuation the corpus line carries.
    ids, st, unk = assemble([(r, "," if i < len(runs) - 1 else None) for i, r in enumerate(runs)])
    report = {"case": case, "ipa_runs": runs, "tokens": len(ids), "stress_values": len(st),
              "unknown_phones": unk, "token_ids": ids, "stress_ids": st}
    assert not unk, f"unknown phones: {unk}"
    assert len(ids) == len(st), "token/stress length mismatch"
    assert set(st) <= {0, 1, 2}
    sess = ort.InferenceSession(model, providers=["CPUExecutionProvider"])
    for name, voice in (("male", 0), ("female", 1)):
        audio, dur = sess.run(None, {
            "tokens": np.array([ids], np.int64), "stress": np.array([st], np.int64),
            "voice": np.array([voice], np.int64), "speed": np.array([1.0], np.float32)})
        a = audio.reshape(-1).astype(np.float32)
        assert np.isfinite(a).all() and np.abs(a).max() > 1e-3, "silent or non-finite output"
        pcm = (np.clip(a, -1, 1) * 32767).astype(np.int16)
        path = out / f"{case}_{name}.wav"
        wavfile.write(path, SAMPLE_RATE, pcm)
        report[name] = {"file": str(path), "seconds": round(len(pcm) / SAMPLE_RATE, 3),
                        "peak": round(float(np.abs(a).max()), 4), "rms": round(float(np.sqrt((a ** 2).mean())), 4)}
    (out / f"{case}_report.json").write_text(json.dumps(report, ensure_ascii=False, indent=1), encoding="utf-8")
    print(json.dumps({k: v for k, v in report.items() if k not in ("token_ids", "stress_ids")}, ensure_ascii=False, indent=1))


if __name__ == "__main__":
    main(*sys.argv[1:5])
