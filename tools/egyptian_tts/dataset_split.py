#!/usr/bin/env python3
"""Split eligible manifest rows into train / val / test without leaking similar recordings.

Each row is placed by a hash of its split key, so the same key always lands in the same split, with no
randomness and no dependence on file order. Keys:

- ``speaker`` (default): all recordings of one speaker stay together. Held-out speakers test generalisation.
- ``text``: all recordings of one normalised transcript stay together, so a sentence never appears in two splits.

Only ``training_eligible`` rows are split. The leakage check reports any speaker, text group, or audio
hash that appears in more than one split, whatever key was chosen.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import sys
from collections import defaultdict
from pathlib import Path
from typing import Any

SPLIT_RATIOS = (("train", 0.8), ("val", 0.1), ("test", 0.1))
DEFAULT_SALT = "drak-egyptian-split-v1"


def assign_split(key: str, salt: str = DEFAULT_SALT) -> str:
    digest = hashlib.sha256(f"{salt}\x00{key}".encode("utf-8")).hexdigest()
    position = int(digest[:12], 16) / float(16 ** 12)
    cumulative = 0.0
    for name, ratio in SPLIT_RATIOS:
        cumulative += ratio
        if position < cumulative:
            return name
    return SPLIT_RATIOS[-1][0]


def split_rows(rows: list[dict[str, Any]], by: str = "speaker", salt: str = DEFAULT_SALT) -> dict[str, list[dict[str, Any]]]:
    if by not in {"speaker", "text"}:
        raise ValueError("by must be 'speaker' or 'text'")
    splits: dict[str, list[dict[str, Any]]] = {name: [] for name, _ in SPLIT_RATIOS}
    for row in rows:
        if not row.get("training_eligible"):
            continue
        key = row["speaker_id"] if by == "speaker" else row["group_id"]
        splits[assign_split(key, salt)].append(row)
    return splits


def leakage(splits: dict[str, list[dict[str, Any]]]) -> dict[str, dict[str, list[str]]]:
    """For each attribute, map value -> splits it appears in, keeping only values in more than one split."""
    report: dict[str, dict[str, list[str]]] = {}
    for attribute in ("speaker_id", "group_id", "sha256"):
        where: dict[str, set[str]] = defaultdict(set)
        for name, rows in splits.items():
            for row in rows:
                where[row[attribute]].add(name)
        shared = {value: sorted(names) for value, names in where.items() if len(names) > 1}
        if shared:
            report[attribute] = shared
    return report


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--manifest", required=True, type=Path)
    parser.add_argument("--out-dir", required=True, type=Path)
    parser.add_argument("--by", choices=("speaker", "text"), default="speaker")
    args = parser.parse_args(argv)

    rows = [json.loads(line) for line in args.manifest.read_text(encoding="utf-8").splitlines() if line.strip()]
    splits = split_rows(rows, by=args.by)
    overlaps = leakage(splits)
    args.out_dir.mkdir(parents=True, exist_ok=True)
    for name, items in splits.items():
        with (args.out_dir / f"{name}.jsonl").open("w", encoding="utf-8") as handle:
            for item in items:
                handle.write(json.dumps(item, ensure_ascii=False) + "\n")
    summary = {
        "by": args.by,
        "salt": DEFAULT_SALT,
        "eligible": {name: len(items) for name, items in splits.items()},
        "excluded": sum(1 for r in rows if not r.get("training_eligible")),
        "leakage": overlaps,
    }
    (args.out_dir / "split_report.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(summary, ensure_ascii=False))
    return 1 if overlaps.get("speaker_id") or overlaps.get("sha256") or (args.by == "text" and overlaps.get("group_id")) else 0


if __name__ == "__main__":
    sys.exit(main())
