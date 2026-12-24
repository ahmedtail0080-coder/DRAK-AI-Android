"""Training-data pipeline. Refuses unlicensed or model-generated sources, redacts secrets/PII, dedupes, splits deterministically."""
import hashlib, json, re, unicodedata

OK_ORIGINS = {"human"}
REDACTIONS = [
    (re.compile(r"[\w.+-]+@[\w-]+\.[\w.-]+"), "<EMAIL>"),
    (re.compile(r"\b(?:sk|pk|ghp|gho|github_pat|AKIA|xox[bap])[-_A-Za-z0-9]{12,}"), "<SECRET>"),
    (re.compile(r"(?i)bearer\s+[A-Za-z0-9._-]{16,}"), "<SECRET>"),
    (re.compile(r"\b[A-Fa-f0-9]{32,}\b"), "<SECRET>"),
    (re.compile(r"(?<!\d)(?:\+?\d[\d\s-]{8,}\d)(?!\d)"), "<PHONE>"),
]


def check_source(s, approvals=()):
    """Returns None if the source may be used for training, otherwise the refusal reason."""
    lic = (s.get("license") or "").strip().lower()
    if lic in ("", "unknown", "unlicensed"):
        return "license missing or unknown"
    if s.get("license_verified") is not True:
        return "owner has not verified the licence terms for this source"
    evidence = s.get("license_evidence")
    if not isinstance(evidence, str) or not evidence.strip() or len(evidence) > 1000:
        return "license evidence/reference is missing or invalid"
    if not s.get("rights_training", False):
        return "no training rights"
    origin = s.get("origin", "unknown")
    if origin not in OK_ORIGINS and s["id"] not in approvals:
        return f"origin '{origin}' (model-generated/unknown) needs explicit owner approval"
    if s.get("kind") in ("user_chat", "device_file") and s["id"] not in approvals:
        return "private user data needs explicit owner approval"
    return None


def redact(t):
    for rx, rep in REDACTIONS:
        t = rx.sub(rep, t)
    return t


def normalize(t):
    t = unicodedata.normalize("NFC", t).replace("\u0640", "")  # drop tatweel
    return re.sub(r"[ \t]+", " ", t).strip()


def split_of(doc_hash, val=0.02, test=0.02):
    x = int(doc_hash[:8], 16) / 0xFFFFFFFF
    return "test" if x < test else "val" if x < test + val else "train"


def prepare(manifest, read, approvals=(), val=0.02, test=0.02):
    """manifest: list of source dicts. read(source)->iterable of documents (str). Returns (splits, report)."""
    splits = {"train": [], "val": [], "test": []}
    seen, rep = set(), {"sources": {}, "rejected": {}}
    for s in manifest:
        why = check_source(s, approvals)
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
