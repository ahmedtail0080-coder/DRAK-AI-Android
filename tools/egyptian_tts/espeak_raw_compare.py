#!/usr/bin/env python3
"""Compare raw eSpeak-NG arz output against the pinned reference frontend's IPA runs.

Purpose: decide whether the on-device Arabic G2P can be the pinned eSpeak-NG arz voice alone,
or whether the reference frontend applies Python-side processing that must be ported to Kotlin.

For each owner sentence it:
  1. splits the text with the pinned reference frontend (split_phrases / runs),
  2. runs the pinned espeak-ng binary (voice arz, IPA output) on each Arabic run text,
  3. compares the raw eSpeak IPA with the reference `ipa_runs` (which the reference produces
     through its `_egyptian` pipeline).

It writes a JSON report and exits non-zero only on a harness error; mismatches are reported, not hidden.
No audio is produced here. Requires the CI reference job environment:
  ARZ_ESPEAK_ROOT, ESPEAK_DATA_PATH, and the reference source at --reference-root.
"""
from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import owner_sentences_reference as owner  # noqa: E402

def espeak_raw(binary: Path, text: str) -> str:
    env = dict(os.environ)
    result = subprocess.run(
        [str(binary), "-v", "arz", "-q", "--ipa", text],
        capture_output=True, text=True, env=env, check=False,
    )
    if result.returncode != 0:
        raise RuntimeError(f"espeak-ng failed rc={result.returncode}: {result.stderr.strip()[:300]}")
    return " ".join(result.stdout.split())


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--reference-root", required=True, type=Path)
    parser.add_argument("--espeak-binary", required=True, type=Path)
    parser.add_argument("--out", required=True, type=Path)
    args = parser.parse_args(argv)

    frontend = owner.load_frontend(args.reference_root.resolve(strict=True), "on")
    report = {"espeak_binary": str(args.espeak_binary), "sentences": []}
    exact = total = 0
    for sid, text in owner.SENTENCES:
        phrases = frontend.split_phrases(text)
        arabic_runs = [run for phrase, _p in phrases for kind, run, _a in frontend.runs(phrase) if kind == "ar"]
        reference_ipa = list(frontend._egyptian(arabic_runs, None, text)) if arabic_runs else []
        rows = []
        for run, ref in zip(arabic_runs, reference_ipa):
            raw = espeak_raw(args.espeak_binary, run)
            total += 1
            same = raw == " ".join(ref.split())
            exact += int(same)
            rows.append({"run": run, "reference_ipa": ref, "espeak_raw_ipa": raw, "equal": same})
        report["sentences"].append({"id": sid, "runs": len(arabic_runs), "ref_runs": len(reference_ipa), "rows": rows})
        for row in rows:
            print(f"{sid} equal={row['equal']}\n  run : {row['run']}\n  ref : {row['reference_ipa']}\n  raw : {row['espeak_raw_ipa']}", flush=True)
    report["exact_runs"] = exact
    report["total_runs"] = total
    args.out.write_text(json.dumps(report, ensure_ascii=False, indent=1), encoding="utf-8")
    print(f"ESPEAK_RAW_VS_REFERENCE exact={exact} total={total}", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
