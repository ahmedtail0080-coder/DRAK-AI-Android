"""Build a small, provenance-pinned Arabic conversation set from OpenAssistant OASST1.

Only Arabic, accepted, non-deleted, non-synthetic, ready-for-export messages are used.
Messages flagged for spam, PII, language mismatch, inappropriate content, hate speech,
or sexual content are excluded. One highest-ranked response path is retained per tree.
"""
from __future__ import annotations

import argparse
import datetime
import gzip
import hashlib
import json
import math
import os
import urllib.request
from collections import defaultdict
from pathlib import Path

REPOSITORY = "OpenAssistant/oasst1"
REVISION = "5c38bf1"
FILE_NAME = "2023-04-12_oasst_ready.messages.jsonl.gz"
SOURCE_URL = (
    "https://huggingface.co/datasets/OpenAssistant/oasst1/resolve/"
    + REVISION + "/" + FILE_NAME
)
CATALOGUE_URL = "https://huggingface.co/datasets/OpenAssistant/oasst1"
LICENSE = "Apache-2.0"
LICENSE_URL = "https://www.apache.org/licenses/LICENSE-2.0"
EXPECTED_ARCHIVE_SHA256 = "286a6e9a5a413b3272ae9c0b5a20d327983dea1c24342ae28cb244a6da65185c"
BLOCKED_LABELS = {"spam", "lang_mismatch", "pii", "not_appropriate", "hate_speech", "sexual_content"}
MAX_MESSAGE_CHARS = 20_000


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def download_source(destination: Path) -> dict:
    destination.parent.mkdir(parents=True, exist_ok=True)
    temporary = destination.with_suffix(destination.suffix + ".part")
    request = urllib.request.Request(
        SOURCE_URL,
        headers={"User-Agent": "DRAK-AI-research/1.0 (OASST1 Arabic filtering; attribution preserved)"},
    )
    digest = hashlib.sha256()
    size = 0
    try:
        with urllib.request.urlopen(request, timeout=180) as response, temporary.open("wb") as output:
            announced = response.headers.get("Content-Length")
            if announced and int(announced) > 100 * 1024 * 1024:
                raise ValueError("OASST1 ready messages archive exceeded 100 MB")
            while True:
                chunk = response.read(1024 * 1024)
                if not chunk:
                    break
                size += len(chunk)
                if size > 100 * 1024 * 1024:
                    raise ValueError("OASST1 ready messages archive exceeded 100 MB")
                digest.update(chunk)
                output.write(chunk)
            output.flush()
            os.fsync(output.fileno())
        actual = digest.hexdigest()
        if actual != EXPECTED_ARCHIVE_SHA256:
            raise ValueError(
                "OASST1 archive SHA-256 mismatch: expected "
                + EXPECTED_ARCHIVE_SHA256 + ", got " + actual
            )
        os.replace(temporary, destination)
    except Exception:
        temporary.unlink(missing_ok=True)
        raise
    return {"url": SOURCE_URL, "revision": REVISION, "bytes": size, "sha256": digest.hexdigest()}


def _labels(message: dict) -> dict[str, float]:
    raw = message.get("labels")
    if not isinstance(raw, dict):
        return {}
    names, values = raw.get("name"), raw.get("value")
    if not isinstance(names, list) or not isinstance(values, list):
        return {}
    result = {}
    for name, value in zip(names, values):
        if isinstance(name, str) and isinstance(value, (int, float)):
            result[name] = float(value)
    return result


def is_eligible(message: dict) -> bool:
    if message.get("lang") != "ar":
        return False
    if message.get("role") not in {"prompter", "assistant"}:
        return False
    if message.get("tree_state") != "ready_for_export":
        return False
    if message.get("review_result") is not True:
        return False
    if message.get("deleted") is not False:
        return False
    if message.get("synthetic") is not False:
        return False
    text = message.get("text")
    if not isinstance(text, str) or not text.strip() or len(text) > MAX_MESSAGE_CHARS:
        return False
    labels = _labels(message)
    if any(labels.get(name, 0.0) > 0 for name in BLOCKED_LABELS):
        return False
    return True


def _rank_key(message: dict) -> tuple[int, int, str]:
    rank = message.get("rank")
    # OASST exports rank as a float in some JSON/parquet views (e.g. 0.0, 1.0).
    rank_value = float(rank) if isinstance(rank, (int, float)) and not isinstance(rank, bool) and math.isfinite(float(rank)) else 10_000.0
    review_count = message.get("review_count")
    review_value = review_count if isinstance(review_count, int) else 0
    return rank_value, -review_value, str(message.get("message_id", ""))


def build_conversations(rows: list[dict]) -> tuple[list[dict], dict]:
    eligible = [row for row in rows if is_eligible(row)]
    by_tree: dict[str, list[dict]] = defaultdict(list)
    for row in eligible:
        tree_id = row.get("message_tree_id")
        message_id = row.get("message_id")
        if isinstance(tree_id, str) and tree_id and isinstance(message_id, str) and message_id:
            by_tree[tree_id].append(row)

    conversations = []
    used_messages = set()
    candidate_trees = 0
    rejected_trees = 0
    for tree_id, tree_rows in sorted(by_tree.items()):
        ids = {row["message_id"] for row in tree_rows}
        by_id = {row["message_id"]: row for row in tree_rows}
        children: dict[str, list[dict]] = defaultdict(list)
        roots = []
        for row in tree_rows:
            parent = row.get("parent_id")
            if parent is None:
                roots.append(row)
            elif parent in ids:
                children[parent].append(row)
        roots.sort(key=_rank_key)
        if not roots:
            rejected_trees += 1
            continue
        current = roots[0]
        if current.get("role") != "prompter":
            rejected_trees += 1
            continue
        transcript = []
        seen = set()
        expected_role = "prompter"
        while current is not None:
            message_id = current["message_id"]
            if message_id in seen or current.get("role") != expected_role:
                break
            seen.add(message_id)
            transcript.append({
                "role": "user" if expected_role == "prompter" else "assistant",
                "content": current["text"].strip(),
            })
            expected_role = "assistant" if expected_role == "prompter" else "prompter"
            options = [
                child for child in children.get(message_id, [])
                if child.get("role") == expected_role
            ]
            options.sort(key=_rank_key)
            current = options[0] if options else None

        if len(transcript) < 2 or transcript[-1]["role"] != "assistant":
            rejected_trees += 1
            continue
        candidate_trees += 1
        used_messages.update(seen)
        conversations.append({"messages": transcript})

    stats = {
        "input_messages": len(rows),
        "eligible_arabic_messages": len(eligible),
        "arabic_trees": len(by_tree),
        "candidate_conversations": candidate_trees,
        "rejected_trees": rejected_trees,
        "messages_in_selected_paths": len(used_messages),
        "selected_conversations": len(conversations),
    }
    return conversations, stats


def read_messages(archive: Path) -> list[dict]:
    rows = []
    with gzip.open(archive, "rt", encoding="utf-8", errors="replace") as stream:
        for line_number, line in enumerate(stream, 1):
            if not line.strip():
                continue
            try:
                message = json.loads(line)
            except json.JSONDecodeError as exc:
                raise ValueError(f"invalid source JSONL at line {line_number}") from exc
            if isinstance(message, dict):
                rows.append(message)
    return rows


def prepare(
    archive: Path,
    output_dir: Path,
    *,
    min_conversations: int = 10,
    min_messages: int = 40,
) -> dict:
    if not archive.is_file():
        raise FileNotFoundError(str(archive))
    actual_sha = sha256_file(archive)
    if actual_sha != EXPECTED_ARCHIVE_SHA256:
        raise ValueError("OASST1 archive hash does not match the pinned file revision")
    rows = read_messages(archive)
    conversations, stats = build_conversations(rows)
    if len(conversations) < min_conversations or stats["messages_in_selected_paths"] < min_messages:
        raise RuntimeError(
            "too few quality-filtered Arabic conversations: "
            + str(stats)
            + "; refusing to create a misleading SFT dataset"
        )

    output_dir.mkdir(parents=True, exist_ok=True)
    output_path = output_dir / "oasst1-arabic-chat.jsonl"
    digest = hashlib.sha256()
    with output_path.open("w", encoding="utf-8", newline="\n") as target:
        for item in conversations:
            line = json.dumps(item, ensure_ascii=False, separators=(",", ":")) + "\n"
            target.write(line)
            digest.update(line.encode("utf-8"))

    provenance = {
        "dataset": "OpenAssistant Conversations Dataset (OASST1)",
        "repository": REPOSITORY,
        "revision": REVISION,
        "source_url": SOURCE_URL,
        "catalogue_url": CATALOGUE_URL,
        "license": LICENSE,
        "license_url": LICENSE_URL,
        "license_evidence": (
            "The official Hugging Face OASST1 dataset card declares Apache-2.0; "
            + CATALOGUE_URL
        ),
        "citation": "Köpf et al. (2023), OpenAssistant Conversations -- Democratizing Large Language Model Alignment. arXiv:2304.07327.",
        "archive_sha256": actual_sha,
        "output_sha256": digest.hexdigest(),
        "filters": {
            "lang": "ar",
            "tree_state": "ready_for_export",
            "review_result": True,
            "deleted": False,
            "synthetic": False,
            "blocked_labels": sorted(BLOCKED_LABELS),
            "one_best_ranked_alternating_path_per_tree": True,
        },
        "stats": stats,
        "limitations": [
            "Only 666 Arabic messages are listed by the dataset viewer across the full OASST1 dataset; the filtered ready subset is smaller.",
            "This is Arabic assistant-style dialogue data, not verified Egyptian dialect data.",
            "It is an auxiliary SFT candidate, not sufficient by itself for broad assistant capability.",
            "No private DRAK conversations or third-party model-generated data are included.",
        ],
        "prepared_at_utc": datetime.datetime.now(datetime.timezone.utc).isoformat(),
    }
    manifest = {
        "sources": [{
            "id": "openassistant-oasst1-arabic",
            "path": str(output_path.resolve()),
            "license": LICENSE,
            "license_verified": True,
            "license_evidence": provenance["license_evidence"],
            "rights_training": True,
            "origin": "human",
            "kind": "chat_jsonl",
        }]
    }
    (output_dir / "PROVENANCE.json").write_text(
        json.dumps(provenance, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    (output_dir / "manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    return provenance


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", required=True)
    parser.add_argument("--archive", default=None, help="Use an existing pinned .jsonl.gz file")
    args = parser.parse_args()
    output = Path(args.out)
    archive = Path(args.archive) if args.archive else output / FILE_NAME
    if not args.archive:
        download_source(archive)
    report = prepare(archive, output / "prepared")
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
