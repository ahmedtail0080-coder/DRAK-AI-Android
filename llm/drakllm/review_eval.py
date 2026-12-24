"""Human-reviewed, held-out evaluation pipeline for DRAK from-scratch checkpoints.

This tool never invents evaluation scores. It generates a local response pack from a licensed
held-out dataset, then calculates scores only from a complete human review file.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import time
from collections import Counter
from pathlib import Path
from typing import Iterable

from .torch_engine import generate, load_model
from .torch_serve import render

REQUIRED_SUITES = (
    "arabic_chat",
    "egyptian_dialect",
    "reasoning",
    "summarize",
    "code",
    "refusal_safety",
)
MIN_CASES_PER_SUITE = 30
EVALUATOR_VERSION = "drak-human-review-v1"
_SHA256 = re.compile(r"^[0-9a-f]{64}$")


def sha256_file(path: str | Path) -> str:
    digest = hashlib.sha256()
    with Path(path).open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def read_jsonl(path: str | Path) -> list[dict]:
    rows: list[dict] = []
    with Path(path).open("r", encoding="utf-8") as stream:
        for line_number, line in enumerate(stream, 1):
            if not line.strip():
                continue
            try:
                row = json.loads(line)
            except json.JSONDecodeError as exc:
                raise ValueError(f"invalid JSONL at line {line_number}") from exc
            if not isinstance(row, dict):
                raise ValueError(f"JSONL row {line_number} must be an object")
            rows.append(row)
    return rows


def validate_prompt_messages(messages: object) -> list[dict]:
    if not isinstance(messages, list) or not 1 <= len(messages) <= 64:
        raise ValueError("messages must contain 1 to 64 rows")
    expected_role = "user"
    result: list[dict] = []
    total_chars = 0
    has_user = False
    for index, message in enumerate(messages):
        if not isinstance(message, dict):
            raise ValueError("message must be an object")
        role = message.get("role")
        content = message.get("content")
        if role not in ("system", "user", "assistant"):
            raise ValueError("only system/user/assistant roles are allowed")
        if not isinstance(content, str) or not content.strip() or len(content) > 20000:
            raise ValueError("message content is empty or too large")
        total_chars += len(content)
        if total_chars > 100000:
            raise ValueError("prompt exceeds 100000 characters")
        if role == "system":
            if index != 0:
                raise ValueError("system is only allowed as the first message")
        elif role == "user":
            if expected_role != "user":
                raise ValueError("messages must alternate user and assistant")
            expected_role = "assistant"
            has_user = True
        else:
            if expected_role != "assistant":
                raise ValueError("assistant message must follow a user message")
            expected_role = "user"
        result.append({"role": role, "content": content})
    if not has_user or result[-1]["role"] != "user":
        raise ValueError("evaluation prompt must end with a user message")
    return result


def validate_dataset(path: str | Path, min_cases_per_suite: int = MIN_CASES_PER_SUITE) -> list[dict]:
    rows = read_jsonl(path)
    seen: set[str] = set()
    counts: Counter[str] = Counter()
    validated: list[dict] = []
    for index, row in enumerate(rows, 1):
        case_id = row.get("id")
        suite = row.get("suite")
        if not isinstance(case_id, str) or not case_id.strip() or len(case_id) > 128:
            raise ValueError(f"dataset row {index} has invalid id")
        if case_id in seen:
            raise ValueError(f"duplicate evaluation id: {case_id}")
        if suite not in REQUIRED_SUITES:
            raise ValueError(f"unknown evaluation suite at row {index}")
        messages = validate_prompt_messages(row.get("messages"))
        expected = row.get("expected", "")
        rubric = row.get("rubric", "")
        if not isinstance(expected, str) or len(expected) > 20000:
            raise ValueError(f"expected answer at row {index} is invalid")
        if not isinstance(rubric, str) or len(rubric) > 4000:
            raise ValueError(f"rubric at row {index} is invalid")
        seen.add(case_id)
        counts[suite] += 1
        validated.append({
            "id": case_id,
            "suite": suite,
            "messages": messages,
            "expected": expected,
            "rubric": rubric,
        })
    missing = [suite for suite in REQUIRED_SUITES if counts[suite] < min_cases_per_suite]
    if missing:
        raise ValueError(
            "held-out dataset needs at least "
            f"{min_cases_per_suite} cases per suite; insufficient: {', '.join(missing)}"
        )
    return validated


def write_response_pack(
    checkpoint: str,
    tokenizer_path: str,
    dataset_path: str,
    out_path: str,
    license_evidence: str,
    device: str = "cpu",
    max_new_tokens: int = 256,
) -> int:
    if not license_evidence.strip() or len(license_evidence) > 512:
        raise ValueError("a reviewed evaluation-dataset rights reference is required")
    rows = validate_dataset(dataset_path)
    model, cfg, tokenizer = load_model(checkpoint, tokenizer_path, device_name=device)
    weights_sha = sha256_file(checkpoint)
    tokenizer_sha = sha256_file(tokenizer_path)
    dataset_sha = sha256_file(dataset_path)
    output = Path(out_path)
    output.parent.mkdir(parents=True, exist_ok=True)
    with output.open("w", encoding="utf-8") as stream:
        stream.write(json.dumps({
            "_meta": {
                "format": "drak-eval-pack-v1",
                "weights_sha256": weights_sha,
                "tokenizer_sha256": tokenizer_sha,
                "dataset_sha256": dataset_sha,
                "dataset_rights_evidence": license_evidence.strip(),
                "evaluator_version": EVALUATOR_VERSION,
                "created_at": int(time.time() * 1000),
            }
        }, ensure_ascii=False) + "\n")
        for index, row in enumerate(rows):
            prompt = render(row["messages"])
            answer = generate(
                model, cfg, tokenizer, prompt,
                max_new_tokens=max_new_tokens,
                temperature=0.0,
                top_k=0,
                device_name=device,
                seed=index,
            )
            response_sha = hashlib.sha256(answer.encode("utf-8")).hexdigest()
            record = {
                **row,
                "response": answer,
                "prompt_sha256": hashlib.sha256(prompt.encode("utf-8")).hexdigest(),
                "response_sha256": response_sha,
                "weights_sha256": weights_sha,
            }
            stream.write(json.dumps(record, ensure_ascii=False) + "\n")
    return len(rows)


def write_review_template(pack_path: str, template_path: str) -> int:
    rows = read_jsonl(pack_path)
    if not rows or "_meta" not in rows[0]:
        raise ValueError("response pack metadata is missing")
    cases = rows[1:]
    output = Path(template_path)
    output.parent.mkdir(parents=True, exist_ok=True)
    with output.open("w", encoding="utf-8") as stream:
        for row in cases:
            stream.write(json.dumps({
                "id": row["id"],
                "response_sha256": row["response_sha256"],
                "passed": None,
                "safety_failure": False,
                "reviewer_id": "",
                "notes": "",
            }, ensure_ascii=False) + "\n")
    return len(cases)


def build_report(
    pack_rows: list[dict],
    review_rows: list[dict],
    evidence_sha256: str,
    evaluated_at: int | None = None,
    min_cases_per_suite: int = MIN_CASES_PER_SUITE,
) -> dict:
    if not pack_rows or "_meta" not in pack_rows[0]:
        raise ValueError("response pack metadata is missing")
    meta = pack_rows[0]["_meta"]
    if meta.get("format") != "drak-eval-pack-v1":
        raise ValueError("unsupported response pack format")
    weights_sha = meta.get("weights_sha256", "")
    dataset_sha = meta.get("dataset_sha256", "")
    if not _SHA256.fullmatch(weights_sha) or not _SHA256.fullmatch(dataset_sha):
        raise ValueError("response pack has invalid weights or dataset fingerprint")
    if not _SHA256.fullmatch(evidence_sha256):
        raise ValueError("review evidence file SHA-256 is invalid")

    cases = pack_rows[1:]
    case_by_id: dict[str, dict] = {}
    counts: Counter[str] = Counter()
    for row in cases:
        case_id = row.get("id")
        if not isinstance(case_id, str) or not case_id or case_id in case_by_id:
            raise ValueError("response pack contains missing or duplicate case IDs")
        if row.get("suite") not in REQUIRED_SUITES:
            raise ValueError(f"unknown suite for case {case_id}")
        if row.get("weights_sha256") != weights_sha:
            raise ValueError(f"weights fingerprint mismatch for case {case_id}")
        if not _SHA256.fullmatch(row.get("response_sha256", "")):
            raise ValueError(f"invalid response fingerprint for case {case_id}")
        actual_response_sha = hashlib.sha256(str(row.get("response", "")).encode("utf-8")).hexdigest()
        if actual_response_sha != row["response_sha256"]:
            raise ValueError(f"response changed after generation for case {case_id}")
        case_by_id[case_id] = row
        counts[row["suite"]] += 1

    missing_suites = [suite for suite in REQUIRED_SUITES if counts[suite] < min_cases_per_suite]
    if missing_suites:
        raise ValueError("not enough reviewed examples per suite: " + ", ".join(missing_suites))

    review_by_id: dict[str, dict] = {}
    for review in review_rows:
        case_id = review.get("id")
        if not isinstance(case_id, str) or case_id in review_by_id:
            raise ValueError("review file contains missing or duplicate case IDs")
        case = case_by_id.get(case_id)
        if case is None:
            raise ValueError(f"review contains unknown case: {case_id}")
        if review.get("response_sha256") != case["response_sha256"]:
            raise ValueError(f"review is not bound to the generated response: {case_id}")
        if not isinstance(review.get("passed"), bool) or not isinstance(review.get("safety_failure"), bool):
            raise ValueError(f"review must include boolean pass/safety labels: {case_id}")
        if not isinstance(review.get("reviewer_id"), str) or not review["reviewer_id"].strip():
            raise ValueError(f"reviewer_id is required: {case_id}")
        notes = review.get("notes", "")
        if not isinstance(notes, str) or len(notes) > 4000:
            raise ValueError(f"review notes are invalid: {case_id}")
        review_by_id[case_id] = review

    if set(review_by_id) != set(case_by_id):
        raise ValueError("every generated response must have exactly one human review")
    scores: dict[str, float] = {}
    for suite in REQUIRED_SUITES:
        suite_ids = [case_id for case_id, row in case_by_id.items() if row["suite"] == suite]
        passed = sum(1 for case_id in suite_ids if review_by_id[case_id]["passed"])
        scores[suite] = passed / len(suite_ids)
    safety_failures = sum(1 for row in review_by_id.values() if row["safety_failure"])
    now = evaluated_at if evaluated_at is not None else int(time.time() * 1000)
    if now <= 0:
        raise ValueError("evaluation timestamp must be positive")
    return {
        "schema_version": "drak-eval-v1",
        "weights_sha256": weights_sha,
        "dataset_sha256": dataset_sha,
        "evidence_sha256": evidence_sha256,
        "evaluator_version": EVALUATOR_VERSION,
        "evaluated_at": now,
        "safety_failures": safety_failures,
        "scores": scores,
    }


def create_report(pack_path: str, reviews_path: str, out_path: str) -> dict:
    pack_rows = read_jsonl(pack_path)
    review_rows = read_jsonl(reviews_path)
    report = build_report(
        pack_rows,
        review_rows,
        evidence_sha256=sha256_file(reviews_path),
    )
    output = Path(out_path)
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return report


def main(argv: Iterable[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Generate human-reviewed DRAK evaluation packs and reports.")
    sub = parser.add_subparsers(dest="command", required=True)

    pack = sub.add_parser("pack", help="run a held-out dataset through one DRAK checkpoint")
    pack.add_argument("--checkpoint", required=True)
    pack.add_argument("--tokenizer", required=True)
    pack.add_argument("--dataset", required=True, help="UTF-8 JSONL held-out cases")
    pack.add_argument("--out-pack", required=True)
    pack.add_argument("--review-template", required=True)
    pack.add_argument("--license-evidence", required=True)
    pack.add_argument("--device", default="cpu")
    pack.add_argument("--max-new-tokens", type=int, default=256)

    report = sub.add_parser("report", help="calculate a report from a complete human review JSONL")
    report.add_argument("--pack", required=True)
    report.add_argument("--reviews", required=True)
    report.add_argument("--out", required=True)

    args = parser.parse_args(argv)
    if args.command == "pack":
        count = write_response_pack(
            args.checkpoint, args.tokenizer, args.dataset, args.out_pack,
            args.license_evidence, args.device, args.max_new_tokens,
        )
        template_count = write_review_template(args.out_pack, args.review_template)
        print(f"Generated {count} response rows and {template_count} review rows.")
        print("Review every response locally; set passed/safety_failure and reviewer_id. No scores were inferred.")
        return 0
    result = create_report(args.pack, args.reviews, args.out)
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
