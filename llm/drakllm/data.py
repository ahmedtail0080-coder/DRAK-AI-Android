"""Training-data pipeline. Refuses unlicensed/model-generated sources, redacts secrets/PII, dedupes, splits deterministically.

Synthetic pattern fixtures are accepted only in explicit fixture mode and are never
mislabelled as human-authored language data.
"""
import hashlib
import re
import unicodedata

OK_ORIGINS = {"human"}
REDACTIONS = [
    (re.compile(r"[\w.+-]+@[\w-]+\.[\w.-]+"), "<EMAIL>"),
    (re.compile(r"\b(?:sk|pk|ghp|gho|github_pat|AKIA|xox[bap])[-_A-Za-z0-9]{12,}"), "<SECRET>"),
    (re.compile(r"(?i)bearer\s+[A-Za-z0-9._-]{16,}"), "<SECRET>"),
    (re.compile(r"\b[A-Fa-f0-9]{32,}\b"), "<SECRET>"),
    (re.compile(r"(?<!\d)(?:\+?\d[\d\s-]{8,}\d)(?!\d)"), "<PHONE>"),
]


def check_source(s, approvals=(), allow_synthetic_fixtures=False):
    """Return None when usable; otherwise return a refusal reason.

    Production sources must be human-authored, explicitly licensed, and grant
    training rights. Synthetic fixtures are allowed only through the isolated
    fixture path; they are not natural-language training data.
    """
    lic = (s.get("license") or "").strip().lower()
    if lic in ("", "unknown", "unlicensed"):
        return "license missing or unknown"
    if not s.get("rights_training", False):
        return "no training rights"

    # Private material is rejected before origin checks so the user gets the
    # specific privacy reason. Fixture mode must never bypass this protection.
    if s.get("kind") in ("user_chat", "device_file") and s["id"] not in approvals:
        return "private user data needs explicit owner approval"

    origin = s.get("origin", "unknown")
    is_fixture = (
        allow_synthetic_fixtures
        and origin == "synthetic_fixture"
        and s.get("kind") == "synthetic_fixture"
    )
    if origin not in OK_ORIGINS and s.get("id") not in approvals and not is_fixture:
        return f"origin '{origin}' (model-generated/unknown/fixture) needs explicit owner approval"
    return None


def redact(t):
    for rx, rep in REDACTIONS:
        t = rx.sub(rep, t)
    return t


def normalize(t):
    t = unicodedata.normalize("NFC", t).replace("\u0640", "")
    return re.sub(r"[ \t]+", " ", t).strip()


def split_of(doc_hash, val=0.02, test=0.02):
    x = int(doc_hash[:8], 16) / 0xFFFFFFFF
    return "test" if x < test else "val" if x < test + val else "train"


def prepare(manifest, read, approvals=(), val=0.02, test=0.02, allow_synthetic_fixtures=False):
    """Return (splits, report). The fixture bypass must never be used for production data."""
    splits = {"train": [], "val": [], "test": []}
    seen, rep = set(), {"sources": {}, "rejected": {}}
    for s in manifest:
        why = check_source(s, approvals, allow_synthetic_fixtures)
        if why:
            rep["rejected"][s["id"]] = why
            continue
        st = {"docs": 0, "duplicates": 0, "redactions": 0}
        for doc in read(s):
            d = normalize(doc)
            if not d:
                continue
            h = hashlib.sha256(d.encode()).hexdigest()
            if h in seen:
                st["duplicates"] += 1
                continue
            seen.add(h)
            r = redact(d)
            st["redactions"] += int(r != d)
            splits[split_of(h, val, test)].append(r)
            st["docs"] += 1
        rep["sources"][s["id"]] = st
    rep["counts"] = {k: len(v) for k, v in splits.items()}
    return splits, rep
