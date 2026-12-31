#!/usr/bin/env python3
"""Run the pinned Python reference frontend and the pinned ONNX model on the three owner sentences.

For each sentence and each lexicon mode this writes:
  - the reference symbols, token IDs, stress IDs and optional flags from tiny_voca.text.phonemize();
  - the IPA runs produced by the reference frontend (split_phrases / runs / _egyptian);
  - two 24 kHz mono PCM16 WAV files, voice 0 = male and voice 1 = female, rendered by the
    pinned tiny-voca-neural-egyptian-fp32.onnx model.

Nothing is guessed. Any frontend error, unknown symbol, token/stress length mismatch,
silent waveform or model SHA mismatch fails the run. The guillemets «» around the owner
text are quotation marks, not speech, so they are not sent to the frontend.

usage: owner_sentences_reference.py --reference-root DIR --model FILE --out-dir DIR --lexicon on|off
Environment (set by the caller, as in the CI reference job): ARZ_ESPEAK_ROOT, ESPEAK_DATA_PATH, DIZIONE_DATA.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import sys
import wave
from pathlib import Path

import numpy as np
import onnxruntime as ort

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import generate_arabic_ipa_golden as golden  # noqa: E402  (pinned loader; sets ARZ_LEXICON=on, skips paradigm dump)
import generate_reference_baseline as baseline  # noqa: E402  (pinned loader used for lexicon=off)

MODEL_SHA256 = "f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64"
MODEL_REVISION = "608ae27657690b44f18559a44f68b743e7c5604e"
SAMPLE_RATE = 24000
VOICES = (("male", 0), ("female", 1))
SENTENCES = [
    ("OWN01", "أهلاً يا أحمد، أنا دحروجة، مساعدتك الذكية. عامل إيه النهارده؟ خلينا نبدأ شغلنا ونحقق اللي بنخطط له."),
    ("OWN02", "أنا دلوقتي بقدر أتكلم معاك بالمصري، وأفهم كلامك، وأرد عليك بطريقة طبيعية."),
    ("OWN03", "Let's work together. يلا نكمل تطوير DRAK AI خطوة بخطوة."),
]


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def load_frontend(reference_root: Path, lexicon: str):
    if lexicon == "on":
        return golden.load_reference_module(reference_root)
    os.environ["ARZ_LEXICON"] = "off"
    return baseline.load_reference_text_module(reference_root)


def frontend_record(frontend, text: str) -> dict:
    result = frontend.phonemize(text)
    symbols = list(result.symbols)
    ids = [int(v) for v in result.ids]
    stress = [int(v) for v in result.stress]
    optional = [int(v) for v in result.optional]
    if len({len(symbols), len(ids), len(stress), len(optional)}) != 1:
        raise RuntimeError("symbol/ID/stress/optional vectors have different lengths")
    if symbols[0] != "<bos>" or symbols[-1] != "<eos>":
        raise RuntimeError("missing BOS/EOS boundaries")
    if not all(0 <= i <= 83 for i in ids):
        raise RuntimeError("token ID outside the 84-symbol inventory")
    if not set(stress) <= {0, 1, 2}:
        raise RuntimeError("stress value outside {0,1,2}")

    phrases = frontend.split_phrases(text)
    arabic_runs = [run for phrase, _p in phrases for kind, run, _a in frontend.runs(phrase) if kind == "ar"]
    ipa_runs = frontend._egyptian(arabic_runs, None, text) if arabic_runs else []
    return {
        "symbols": symbols, "ids": ids, "stress": stress, "optional": optional,
        "ipa_runs": list(ipa_runs), "arabic_run_count": len(arabic_runs),
    }


def write_wav(path: Path, samples: np.ndarray) -> None:
    pcm = (np.clip(samples, -1.0, 1.0) * 32767.0).astype("<i2")
    with wave.open(str(path), "wb") as out:
        out.setnchannels(1)
        out.setsampwidth(2)
        out.setframerate(SAMPLE_RATE)
        out.writeframes(pcm.tobytes())


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--reference-root", required=True, type=Path)
    parser.add_argument("--model", required=True, type=Path)
    parser.add_argument("--out-dir", required=True, type=Path)
    parser.add_argument("--lexicon", required=True, choices=["on", "off"])
    args = parser.parse_args()

    model_sha = sha256(args.model)
    if model_sha != MODEL_SHA256:
        raise SystemExit(f"model SHA-256 mismatch: {model_sha}")

    args.out_dir.mkdir(parents=True, exist_ok=True)
    frontend = load_frontend(args.reference_root.resolve(strict=True), args.lexicon)

    opts = ort.SessionOptions()
    opts.intra_op_num_threads = 1
    opts.inter_op_num_threads = 1
    opts.enable_cpu_mem_arena = False
    session = ort.InferenceSession(str(args.model), sess_options=opts, providers=["CPUExecutionProvider"])

    report = {
        "model_sha256": model_sha,
        "model_revision": MODEL_REVISION,
        "lexicon_mode": args.lexicon,
        "frontend_fingerprint": frontend.frontend_fingerprint(),
        "frontend_runtime": frontend.frontend_runtime(),
        "sample_rate_hz": SAMPLE_RATE,
        "sentences": [],
    }
    for sid, text in SENTENCES:
        rec = frontend_record(frontend, text)
        entry = {"id": sid, "text": text, **rec, "audio": {}}
        for name, voice in VOICES:
            audio, _durations = session.run(None, {
                "tokens": np.array([rec["ids"]], dtype=np.int64),
                "stress": np.array([rec["stress"]], dtype=np.int64),
                "voice": np.array([voice], dtype=np.int64),
                "speed": np.array([1.0], dtype=np.float32),
            })
            samples = audio.reshape(-1).astype(np.float32)
            if not np.isfinite(samples).all():
                raise RuntimeError(f"{sid}/{name}: non-finite waveform")
            peak = float(np.abs(samples).max()) if samples.size else 0.0
            if peak <= 1e-3:
                raise RuntimeError(f"{sid}/{name}: silent waveform (peak={peak})")
            wav = args.out_dir / f"{sid}_{args.lexicon}_{name}.wav"
            write_wav(wav, samples)
            entry["audio"][name] = {
                "file": wav.name,
                "wav_sha256": sha256(wav),
                "samples": int(samples.size),
                "seconds": round(samples.size / SAMPLE_RATE, 3),
                "peak": round(peak, 4),
                "rms": round(float(np.sqrt((samples ** 2).mean())), 4),
            }
        report["sentences"].append(entry)

    out = args.out_dir / f"owner_sentences_lexicon_{args.lexicon}.json"
    out.write_text(json.dumps(report, ensure_ascii=False, indent=1), encoding="utf-8")
    summary = {
        "lexicon_mode": args.lexicon,
        "report": out.name,
        "sentences": [
            {"id": s["id"], "tokens": len(s["ids"]), "arabic_runs": s["arabic_run_count"],
             "seconds": {k: v["seconds"] for k, v in s["audio"].items()}}
            for s in report["sentences"]
        ],
    }
    print(json.dumps(summary, ensure_ascii=False, indent=1))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
