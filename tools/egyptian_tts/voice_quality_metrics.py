#!/usr/bin/env python3
"""Automatic quality metrics for Egyptian TTS output, compared against human reference recordings.

Each case needs four facts: the reference text, a transcript of the audio from an ASR system chosen
by the owner, the duration of the candidate audio, and the duration of the human reference. The
metrics never judge audio by ear; a human listening test (ABX or MOS) is still required before any
release claim.

Thresholds are PROVISIONAL. They are set to catch gross failures and must be calibrated on real human
recordings before they are used as a gate. Changing a threshold is a deliberate edit to this file.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Any

from dataset_manifest import normalize_text
from recording_prompts import EGYPTIAN_MARKERS, MSA_MARKERS, words

CER_PASS_MAX = 0.15  # provisional
CER_REVIEW_MAX = 0.30  # provisional
DURATION_RATIO_MIN = 0.70  # provisional: candidate / human reference
DURATION_RATIO_MAX = 1.40  # provisional
MSA_DRIFT_MAX = 0.0  # hard rule: any MSA marker in the transcript is a failure


def character_error_rate(reference: str, hypothesis: str) -> float:
    """Levenshtein distance over characters, divided by the reference length. Both sides are normalised."""
    ref = normalize_text(reference).replace(" ", "")
    hyp = normalize_text(hypothesis).replace(" ", "")
    if not ref:
        return 0.0 if not hyp else 1.0
    previous = list(range(len(hyp) + 1))
    for i, rc in enumerate(ref, start=1):
        current = [i]
        for j, hc in enumerate(hyp, start=1):
            cost = 0 if rc == hc else 1
            current.append(min(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost))
        previous = current
    return round(previous[-1] / len(ref), 4)


def msa_drift(transcript: str) -> dict[str, Any]:
    """Count Modern Standard Arabic markers and Egyptian markers in what the ASR heard."""
    tokens = words(normalize_text(transcript))
    msa_hits = sorted({t for t in tokens if t in MSA_MARKERS})
    egy_hits = sorted({t for t in tokens if t in EGYPTIAN_MARKERS})
    total = len(tokens)
    return {
        "words": total,
        "msa_hits": msa_hits,
        "msa_rate": round(len(msa_hits) / total, 4) if total else 0.0,
        "egyptian_hits": egy_hits,
    }


def duration_ratio(candidate_s: float, reference_s: float) -> float | None:
    if reference_s <= 0:
        return None
    return round(candidate_s / reference_s, 4)


def evaluate_case(reference_text: str, asr_transcript: str, candidate_s: float, reference_s: float) -> dict[str, Any]:
    cer = character_error_rate(reference_text, asr_transcript)
    drift = msa_drift(asr_transcript)
    ratio = duration_ratio(candidate_s, reference_s)

    reasons: list[str] = []
    if drift["msa_rate"] > MSA_DRIFT_MAX:
        reasons.append(f"MSA drift: {drift['msa_hits']}")
    if cer > CER_REVIEW_MAX:
        reasons.append(f"character error rate {cer} above {CER_REVIEW_MAX}")
    if ratio is None:
        reasons.append("reference duration is zero")
    elif not DURATION_RATIO_MIN <= ratio <= DURATION_RATIO_MAX:
        reasons.append(f"duration ratio {ratio} outside [{DURATION_RATIO_MIN}, {DURATION_RATIO_MAX}]")

    # Every entry in reasons is a hard failure. Between the pass and review limits the case needs a person.
    if reasons:
        verdict = "fail"
    elif cer > CER_PASS_MAX:
        verdict = "review"
    else:
        verdict = "pass"
    return {
        "verdict": verdict,
        "reasons": reasons,
        "character_error_rate": cer,
        "duration_ratio": ratio,
        "msa": drift,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("cases", type=Path, help="JSON list of {id, reference_text, asr_transcript, candidate_s, reference_s}")
    parser.add_argument("--json", type=Path, help="write the per-case report here")
    args = parser.parse_args(argv)

    cases = json.loads(args.cases.read_text(encoding="utf-8"))
    report = []
    for case in cases:
        result = evaluate_case(case["reference_text"], case["asr_transcript"],
                               float(case["candidate_s"]), float(case["reference_s"]))
        report.append({"id": case["id"], **result})
    counts = {v: sum(1 for r in report if r["verdict"] == v) for v in ("pass", "review", "fail")}
    text = json.dumps({"counts": counts, "cases": report}, ensure_ascii=False, indent=2)
    if args.json:
        args.json.write_text(text + "\n", encoding="utf-8")
    print(text)
    return 0 if counts["fail"] == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
