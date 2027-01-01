#!/usr/bin/env python3
"""Validate and fill the Egyptian recording prompt set (stdlib only).

The prompt file is the script speakers read while recording. It is checked against the rules that make
it useful for an Egyptian voice, and against the evaluation and test sentences, which must never be
recorded as training material.

Commands:

    python3 recording_prompts.py check docs/voice/recording-kit/egyptian_recording_prompts.csv [--json out.json]
    python3 recording_prompts.py fill  docs/voice/recording-kit/egyptian_recording_prompts.csv

``check`` exits 1 when any hard rule fails. ``fill`` writes ``word_count`` and ``length_class`` from the text.

Egyptian-marker and MSA-marker lists are heuristics. An MSA marker is a hard error. A missing Egyptian
marker is only a warning: imperatives and clitics such as "افتحلي" are colloquial without a listed word.
Every sentence still needs a native speaker's review before it is recorded.
"""

from __future__ import annotations

import argparse
import csv
import json
import re
import string
import sys
from collections import Counter
from pathlib import Path
from typing import Any

from dataset_manifest import normalize_text

REPO = Path(__file__).resolve().parents[2]
EVAL_CORPUS = REPO / "docs/voice/EGYPTIAN_TTS_TEST_CORPUS.md"
OWNER_FIXTURE = REPO / "app/src/test/resources/egyptian_owner_sentences_reference_lexicon_on.json"

COLUMNS = [
    "prompt_id", "category", "length_class", "word_count", "text", "emotion",
    "prosody_focus", "speaker_gender_form", "target_letters", "contains_latin", "notes",
]
CATEGORIES = {
    "greeting", "question", "short_answer", "conversation", "assistant_request",
    "phonetic", "prosody", "emotion", "gendered_first_person", "code_switching",
}
EMOTIONS = {"neutral", "joy", "surprise", "sadness", "question"}
PROSODY = {"statement", "question", "command", "list", "pause", "stress"}
GENDER_FORMS = {"m", "f", "neutral"}
MIN_WORDS_FOR_EGYPTIAN_MARKER = 4
MAX_WORDS = 18

# Heuristic lists, compared after normalisation (diacritics, tatweel and alef/ya/ta-marbuta variants removed).
EGYPTIAN_MARKERS = {
    "ده", "دي", "دول", "مش", "عايز", "عايزه", "عاوز", "ازاي", "كده", "دلوقتي", "النهارده",
    "امبارح", "بكره", "اوي", "فين", "ايه", "ليه", "امتي", "بتاع", "بتاعي", "بتاعه", "معلش",
    "يلا", "ايوه", "اهو", "خالص", "ماشي", "عشان", "علشان", "كمان", "بقي", "برضه", "بردو",
    "اللي", "بقالي", "احنا", "انتو", "مفيش", "بص", "طب", "اهي", "فاكر", "مكنش", "مكنتش",
    "ماتقلقش", "انت", "انتي", "اتفضل", "متزعلش", "حاجه", "ازاي", "بيقول", "عايزين", "جنبي",
    "بعدين", "كويس", "خلاص", "ماهو", "زي", "جدعان", "ظبط", "ظبطت", "ثواني",
}
# Egyptian present-tense and future prefixes (بيعمل، بتفرج، هتكلم، هشوف). Words that merely start the same way are excluded.
EGYPTIAN_PREFIX = re.compile(r"^(بي|بت|بن|هت|هش|هي|هن)[ا-ي]{2,}$")
PREFIX_EXCEPTIONS = {"بيت", "بيوت", "بيض", "بنت", "بنات", "بين", "بيع", "بيان", "بيئه", "بنك", "بنود", "بنفس", "هيئه", "هيا", "هيه"}
MSA_MARKERS = {
    "سوف", "لماذا", "الان", "اذ", "اذا", "هولاء", "هذا", "هذه", "ذلك", "التي", "الذي",
    "كيف", "ليس", "نحن", "انتم", "ماذا", "يجب", "اريد", "ايضا", "لذلك", "لذا",
}
ARABIC_LETTERS = [
    "ا", "ب", "ت", "ث", "ج", "ح", "خ", "د", "ذ", "ر", "ز", "س", "ش", "ص", "ض", "ط", "ظ", "ع",
    "غ", "ف", "ق", "ك", "ل", "م", "ن", "ه", "و", "ي",
]
EMPHATICS = ["ص", "ض", "ط", "ظ"]
MIN_LETTER_OCCURRENCES = 12
MIN_EMPHATIC_OCCURRENCES = 15
MIN_BY_CATEGORY = {
    "greeting": 10, "question": 20, "short_answer": 15, "conversation": 30, "assistant_request": 20,
    "phonetic": 25, "prosody": 20, "emotion": 24, "gendered_first_person": 12, "code_switching": 10,
}
MIN_BY_EMOTION = {"joy": 6, "surprise": 6, "sadness": 6, "question": 20, "neutral": 40}
MIN_BY_LENGTH = {"short": 40, "medium": 80, "long": 30}

PUNCT = set(string.punctuation) | set("،؟!.؛:…«»-–—٪")
DIACRITICS = re.compile("[\u0610-\u061A\u064B-\u065F\u0670\u06D6-\u06ED\u0640]")
ALEF_VARIANTS = str.maketrans({"أ": "ا", "إ": "ا", "آ": "ا", "ٱ": "ا", "ى": "ي", "ة": "ه", "ؤ": "و", "ئ": "ي"})
LATIN = re.compile(r"[A-Za-z]")


def match_form(token: str) -> str:
    """Comparison form of one word: no punctuation, diacritics or tatweel; unified alef, ya and ta-marbuta."""
    token = DIACRITICS.sub("", token)
    token = "".join(ch for ch in token if ch not in PUNCT)
    return token.translate(ALEF_VARIANTS).lower()


def _has_egyptian_prefix(form: str) -> bool:
    """Present or future verb with a prefix, optionally after the conjunction و or ف (وبتفرج، فبيعمل)."""
    for candidate in (form, form[1:] if form[:1] in {"و", "ف"} else ""):
        if candidate and EGYPTIAN_PREFIX.match(candidate) and candidate not in PREFIX_EXCEPTIONS:
            return True
    return False


def words(text: str) -> list[str]:
    cleaned = "".join(" " if ch in PUNCT else ch for ch in text)
    return [w for w in cleaned.split() if DIACRITICS.sub("", w).strip("ـ")]


def word_count(text: str) -> int:
    return len(words(text))


def length_class(count: int) -> str:
    if count <= 4:
        return "short"
    if count <= 9:
        return "medium"
    return "long"


def compare_key(text: str) -> str:
    return " ".join(match_form(w) for w in words(text))


def letter_counts(texts: list[str]) -> Counter[str]:
    counts: Counter[str] = Counter()
    for text in texts:
        for ch in match_form("".join(words(text))):
            if ch in ARABIC_LETTERS:
                counts[ch] += 1
    return counts


def excluded_sentences() -> dict[str, str]:
    """Sentences that must not be recorded as training prompts: evaluation and owner test sentences."""
    found: dict[str, str] = {}
    if EVAL_CORPUS.exists():
        for line in EVAL_CORPUS.read_text(encoding="utf-8").splitlines():
            match = re.match(r"^\|\s*(EG\d{2})\s*\|[^|]*\|\s*(.+?)\s*\|\s*$", line)
            if match:
                found[match.group(1)] = match.group(2)
    if OWNER_FIXTURE.exists():
        data = json.loads(OWNER_FIXTURE.read_text(encoding="utf-8"))
        for sentence in data.get("sentences", []):
            found[sentence["id"]] = sentence["text"]
    return found


def load(path: Path) -> list[dict[str, str]]:
    with path.open("r", encoding="utf-8", newline="") as handle:
        reader = csv.DictReader(handle)
        missing = set(COLUMNS) - set(reader.fieldnames or [])
        if missing:
            raise ValueError(f"prompt file is missing columns: {sorted(missing)}")
        return [dict(row) for row in reader]


def check(rows: list[dict[str, str]], excluded: dict[str, str] | None = None) -> dict[str, Any]:
    errors: list[str] = []
    warnings: list[str] = []
    excluded = excluded_sentences() if excluded is None else excluded
    excluded_keys = {compare_key(text): ident for ident, text in excluded.items()}

    ids = Counter(r["prompt_id"] for r in rows)
    for ident, count in ids.items():
        if count > 1:
            errors.append(f"duplicate prompt_id {ident}")
    seen_text: dict[str, str] = {}
    pairs: dict[str, set[str]] = {}

    for row in rows:
        pid = row["prompt_id"]
        text = row["text"].strip()
        if not text:
            errors.append(f"{pid}: empty text")
            continue
        if row["category"] not in CATEGORIES:
            errors.append(f"{pid}: unknown category '{row['category']}'")
        if row["emotion"] not in EMOTIONS:
            errors.append(f"{pid}: unknown emotion '{row['emotion']}'")
        if row["prosody_focus"] not in PROSODY:
            errors.append(f"{pid}: unknown prosody_focus '{row['prosody_focus']}'")
        if row["speaker_gender_form"] not in GENDER_FORMS:
            errors.append(f"{pid}: unknown speaker_gender_form '{row['speaker_gender_form']}'")
        if row["category"] == "gendered_first_person" and row["speaker_gender_form"] not in {"m", "f"}:
            errors.append(f"{pid}: gendered rows must be m or f")
        if row["category"] != "gendered_first_person" and row["speaker_gender_form"] != "neutral":
            errors.append(f"{pid}: only gendered rows may carry an m/f form")

        count = word_count(text)
        if count > MAX_WORDS:
            errors.append(f"{pid}: {count} words, longer than one recording take allows ({MAX_WORDS})")
        if row["word_count"] and row["word_count"] != str(count):
            errors.append(f"{pid}: word_count {row['word_count']} does not match text ({count})")
        if row["length_class"] and row["length_class"] != length_class(count):
            errors.append(f"{pid}: length_class {row['length_class']} does not match {count} words")

        has_latin = bool(LATIN.search(text))
        if (row["contains_latin"] == "yes") != has_latin:
            errors.append(f"{pid}: contains_latin is {row['contains_latin']} but text has Latin={has_latin}")

        forms = {match_form(w) for w in words(text)}
        msa_hits = sorted(forms & MSA_MARKERS)
        if msa_hits:
            errors.append(f"{pid}: Modern Standard Arabic marker(s) {msa_hits}; rewrite in Egyptian")
        egy_hits = forms & EGYPTIAN_MARKERS
        egy_hits |= {f for f in forms if _has_egyptian_prefix(f)}
        if row["category"] != "greeting" and count >= MIN_WORDS_FOR_EGYPTIAN_MARKER and not egy_hits:
            warnings.append(f"{pid}: no Egyptian marker found; a native speaker must confirm it is colloquial")

        key = compare_key(text)
        if key in seen_text:
            errors.append(f"{pid}: same text as {seen_text[key]}")
        seen_text[key] = pid
        if key in excluded_keys:
            errors.append(f"{pid}: identical to evaluation/test sentence {excluded_keys[key]}; must not be recorded")

        if row["category"] == "phonetic":
            targets = [t for t in row["target_letters"].split() if t]
            if not targets:
                errors.append(f"{pid}: phonetic row needs target_letters")
            missing = [t for t in targets if t not in set(match_form("".join(words(text))))]
            if missing:
                errors.append(f"{pid}: target letters {missing} do not occur in the sentence")

        if row["category"] == "gendered_first_person":
            group = row["notes"].strip()
            if not group.startswith("pair "):
                errors.append(f"{pid}: gendered row needs notes 'pair <id>'")
            else:
                pairs.setdefault(group, set()).add(row["speaker_gender_form"])

    for group, forms in pairs.items():
        if forms != {"m", "f"}:
            errors.append(f"{group}: needs exactly one m and one f form, found {sorted(forms)}")

    texts = [r["text"] for r in rows]
    by_category = Counter(r["category"] for r in rows)
    by_emotion = Counter(r["emotion"] for r in rows)
    by_length = Counter(length_class(word_count(t)) for t in texts)
    letters = letter_counts(texts)
    coverage = {
        "rows": len(rows),
        "by_category": dict(by_category),
        "by_emotion": dict(by_emotion),
        "by_length": dict(by_length),
        "letters": {ch: letters.get(ch, 0) for ch in ARABIC_LETTERS},
        "emphatics": {ch: letters.get(ch, 0) for ch in EMPHATICS},
        "gendered_pairs": len(pairs),
        "latin_rows": sum(1 for r in rows if r["contains_latin"] == "yes"),
    }
    for cat, minimum in MIN_BY_CATEGORY.items():
        if by_category.get(cat, 0) < minimum:
            errors.append(f"category {cat}: {by_category.get(cat, 0)} rows, need at least {minimum}")
    for emo, minimum in MIN_BY_EMOTION.items():
        if by_emotion.get(emo, 0) < minimum:
            errors.append(f"emotion {emo}: {by_emotion.get(emo, 0)} rows, need at least {minimum}")
    for cls, minimum in MIN_BY_LENGTH.items():
        if by_length.get(cls, 0) < minimum:
            errors.append(f"length {cls}: {by_length.get(cls, 0)} rows, need at least {minimum}")
    for ch in ARABIC_LETTERS:
        if letters.get(ch, 0) < MIN_LETTER_OCCURRENCES:
            errors.append(f"letter {ch}: {letters.get(ch, 0)} occurrences, need at least {MIN_LETTER_OCCURRENCES}")
    for ch in EMPHATICS:
        if letters.get(ch, 0) < MIN_EMPHATIC_OCCURRENCES:
            errors.append(f"emphatic {ch}: {letters.get(ch, 0)} occurrences, need at least {MIN_EMPHATIC_OCCURRENCES}")
    if not any(r["prosody_focus"] == "question" for r in rows):
        errors.append("no question-intonation rows")
    return {"errors": errors, "warnings": warnings, "coverage": coverage, "ok": not errors}


def fill(path: Path) -> None:
    rows = load(path)
    for row in rows:
        count = word_count(row["text"])
        row["word_count"] = str(count)
        row["length_class"] = length_class(count)
    with path.open("w", encoding="utf-8", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=COLUMNS)
        writer.writeheader()
        writer.writerows(rows)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    sub = parser.add_subparsers(dest="command", required=True)
    p_check = sub.add_parser("check")
    p_check.add_argument("path", type=Path)
    p_check.add_argument("--json", type=Path)
    p_fill = sub.add_parser("fill")
    p_fill.add_argument("path", type=Path)
    args = parser.parse_args(argv)

    if args.command == "fill":
        fill(args.path)
        print("filled word_count and length_class")
        return 0
    result = check(load(args.path))
    text = json.dumps(result, ensure_ascii=False, indent=2)
    if args.json:
        args.json.write_text(text + "\n", encoding="utf-8")
    print(json.dumps({"ok": result["ok"], "errors": len(result["errors"]), "rows": result["coverage"]["rows"]}))
    for error in result["errors"]:
        print("ERROR", error)
    return 0 if result["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
