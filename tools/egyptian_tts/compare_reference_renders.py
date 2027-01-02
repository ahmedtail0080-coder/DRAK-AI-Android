#!/usr/bin/env python3
"""Compare two render manifests (x86 reference vs ARM64 host render) of the same pinned model.

Same model, same token IDs: durations must match exactly; peak and RMS may differ only by float noise.
Exit 1 on any mismatch. This is a host-architecture check, not an Android install test.
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Any

PEAK_TOL_DB = 0.5
RMS_TOL_DB = 0.5


def compare(reference: dict[str, Any], candidate: dict[str, Any]) -> list[str]:
    problems = []
    if reference.get("model_sha256") != candidate.get("model_sha256"):
        problems.append("model_sha256 differs between manifests")
    ref = {(r["id"], r["voice"]): r for r in reference["renders"]}
    cand = {(r["id"], r["voice"]): r for r in candidate["renders"]}
    if set(ref) != set(cand):
        problems.append(f"render set differs: {sorted(set(ref) ^ set(cand))}")
    for key in sorted(set(ref) & set(cand)):
        r, c = ref[key], cand[key]
        if not c.get("finite", False):
            problems.append(f"{key}: non-finite output")
        if r["samples"] != c["samples"]:
            problems.append(f"{key}: sample count {c['samples']} != {r['samples']}")
        if abs(r["peak_dbfs"] - c["peak_dbfs"]) > PEAK_TOL_DB:
            problems.append(f"{key}: peak {c['peak_dbfs']} vs {r['peak_dbfs']} dBFS")
        if abs(r["rms_dbfs"] - c["rms_dbfs"]) > RMS_TOL_DB:
            problems.append(f"{key}: rms {c['rms_dbfs']} vs {r['rms_dbfs']} dBFS")
    return problems


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--x86", type=Path, required=True)
    parser.add_argument("--arm64", type=Path, required=True)
    args = parser.parse_args(argv)
    problems = compare(json.loads(args.x86.read_text(encoding="utf-8")),
                       json.loads(args.arm64.read_text(encoding="utf-8")))
    print(json.dumps({"problems": problems, "renders": len(json.loads(args.arm64.read_text())["renders"])}))
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
