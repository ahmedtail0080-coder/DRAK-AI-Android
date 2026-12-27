"""Download a prefix of the Arabic Wikipedia dump, clean it, and write corpus + manifest + provenance.

Stdlib only. Source text: Wikipedia contributors, CC BY-SA 4.0 (and GFDL); dumps are published by the
Wikimedia Foundation for reuse (https://dumps.wikimedia.org/legal.html). Nothing here is model-generated.
The dump is streamed and decompression stops once enough cleaned text exists, so the SHA-256 recorded
for the compressed input covers exactly the bytes that were consumed (a prefix of the dump part).
"""
import argparse, bz2, datetime, hashlib, html, json, os, re, sys, urllib.request
import xml.etree.ElementTree as ET

LICENSE = "CC-BY-SA-4.0"
LICENSE_NOTE = ("Wikipedia contributors; CC BY-SA 4.0 (and GFDL). Attribution + ShareAlike apply to the text; "
                "whether ShareAlike reaches trained weights is a legal question left to the owner. "
                "Article authorship: page histories on ar.wikipedia.org.")
INDEX = "https://dumps.wikimedia.org/arwiki/latest/"
PART_RE = re.compile(r'href="(arwiki-latest-pages-articles\d+\.xml-p\d+p\d+\.bz2)"')

_BLOCK_TAGS = re.compile(r"<(ref|gallery|math|syntaxhighlight|source|timeline|imagemap|score|noinclude|references)\b[^>]*?(?:/>|>.*?</\1\s*>)", re.S | re.I)
_COMMENT = re.compile(r"<!--.*?-->", re.S)
_TABLE = re.compile(r"\{\|.*?\|\}", re.S)
_TEMPLATE = re.compile(r"\{\{[^{}]*\}\}")
_CAT = re.compile(r"\[\[(?:تصنيف|Category|ملف|صورة|File|Image)\s*:[^\]]*\]\]", re.I)
_LINK2 = re.compile(r"\[\[[^\]|]*\|([^\]]*)\]\]")
_LINK1 = re.compile(r"\[\[([^\]]*)\]\]")
_EXT2 = re.compile(r"\[(?:https?:)?//\S+\s+([^\]]*)\]")
_EXT1 = re.compile(r"\[(?:https?:)?//\S+\]")
_URL = re.compile(r"https?://\S+")
_TAG = re.compile(r"<[^>]+>")
_LIST = re.compile(r"^[*#:;]+\s*")
_HEAD = re.compile(r"^=+.*=+\s*$")
_QUOTES = re.compile(r"'{2,}")
_ARABIC = re.compile(r"[\u0600-\u06FF]")
_BAD = re.compile(r"[|{}\[\]<>=_]")


def arabic_ratio(s):
    letters = [c for c in s if c.isalpha()]
    return (sum(1 for c in letters if _ARABIC.match(c)) / len(letters)) if letters else 0.0


def clean_wikitext(text, min_len=60, min_ratio=0.6):
    """Return the prose paragraphs of one article's wikitext (markup, tables, templates, refs removed)."""
    t = _COMMENT.sub("", text)
    t = _BLOCK_TAGS.sub("", t)
    t = _TABLE.sub("", t)
    for _ in range(30):
        n = _TEMPLATE.sub("", t)
        if n == t:
            break
        t = n
    t = _CAT.sub("", t)
    t = _LINK2.sub(r"\1", t)
    t = _LINK1.sub(r"\1", t)
    t = _EXT2.sub(r"\1", t)
    t = _EXT1.sub("", t)
    t = _URL.sub("", t)
    t = _TAG.sub("", t)
    t = _QUOTES.sub("", t)
    t = html.unescape(t).replace("\xa0", " ")
    out = []
    for line in t.split("\n"):
        line = line.strip()
        if not line or _HEAD.match(line):
            continue
        line = _LIST.sub("", line)
        line = re.sub(r"\s+", " ", line).strip()
        if len(line) < min_len or _BAD.search(line) or arabic_ratio(line) < min_ratio:
            continue
        out.append(line)
    return out


class _Stream:
    """File-like object: reads the compressed source, hashes exactly the bytes consumed, yields decompressed bytes."""
    def __init__(self, resp):
        self.resp, self.d, self.sha, self.consumed, self.buf, self.eof = resp, bz2.BZ2Decompressor(), hashlib.sha256(), 0, b"", False

    def read(self, n=65536):
        while len(self.buf) < n and not self.eof:
            raw = self.resp.read(1 << 16)
            if not raw:
                self.eof = True
                break
            self.sha.update(raw); self.consumed += len(raw)
            try:
                self.buf += self.d.decompress(raw)
            except EOFError:
                self.eof = True
        out, self.buf = self.buf[:n], self.buf[n:]
        return out


def _local(tag):
    return tag.rsplit("}", 1)[-1]


def _consume(url, budget, seen, f, text_sha):
    """Stream one dump part until `budget` cleaned bytes were written. Returns that part's provenance."""
    req = urllib.request.Request(url, headers={"User-Agent": "DRAK-AI-research/0.3 (training-data preparation; contact via GitHub repo ahmedtail0080-coder/DRAK-AI-Android)"})
    resp = urllib.request.urlopen(req, timeout=120)
    last_modified = resp.headers.get("Last-Modified") if hasattr(resp, "headers") else None
    stream = _Stream(resp)
    size = pages = kept = dupes = 0
    skipped = {"redirect": 0, "non_article": 0, "no_prose": 0, "disambiguation": 0}
    title, ns, redirect, body = "", "0", False, ""
    for ev, el in ET.iterparse(stream, events=("end",)):
        tag = _local(el.tag)
        if tag == "title": title = el.text or ""
        elif tag == "ns": ns = el.text or "0"
        elif tag == "redirect": redirect = True
        elif tag == "text": body = el.text or ""
        elif tag == "page":
            pages += 1
            if redirect or body.lstrip().lower().startswith(("#redirect", "#تحويل")):
                skipped["redirect"] += 1
            elif ns != "0":
                skipped["non_article"] += 1
            elif "(توضيح)" in title:
                skipped["disambiguation"] += 1
            else:
                paras = []
                for para in clean_wikitext(body):
                    h = hashlib.sha256(para.encode()).hexdigest()
                    if h in seen:
                        dupes += 1
                        continue
                    seen.add(h); paras.append(para)
                if paras:
                    kept += 1
                    chunk = "\n\n".join(paras) + "\n\n"
                    f.write(chunk); text_sha.update(chunk.encode("utf-8")); size += len(chunk.encode("utf-8"))
                else:
                    skipped["no_prose"] += 1
            title, ns, redirect, body = "", "0", False, ""
            el.clear()
            if size >= budget:
                break
    resp.close()
    return {"url": url, "server_last_modified": last_modified, "compressed_bytes_consumed": stream.consumed,
            "compressed_prefix_sha256": stream.sha.hexdigest(), "pages_seen": pages, "pages_kept": kept,
            "pages_skipped": skipped, "cleaned_text_bytes_utf8": size, "paragraph_duplicates_removed": dupes}


def build(urls, out_dir, max_bytes, retrieved_at=None):
    """`urls`: one dump-part URL or a list; each part gets an equal share of `max_bytes` so topics are not limited to the first page ids."""
    urls = [urls] if isinstance(urls, str) else list(urls)
    os.makedirs(out_dir, exist_ok=True)
    seen, text_sha, parts = set(), hashlib.sha256(), []
    corpus = os.path.join(out_dir, "corpus.txt")
    with open(corpus, "w", encoding="utf-8") as f:
        for u in urls:
            parts.append(_consume(u, max_bytes // len(urls), seen, f, text_sha))
    tot = lambda k: sum(x[k] for x in parts)
    skipped = {k: sum(x["pages_skipped"][k] for x in parts) for k in parts[0]["pages_skipped"]}
    combined = hashlib.sha256("".join(x["compressed_prefix_sha256"] for x in parts).encode()).hexdigest()
    prov = {
        "source_name": "Arabic Wikipedia (ar.wikipedia.org) database dump, prefixes of %d part file(s)" % len(parts),
        "source_url": urls[0], "source_urls": urls, "parts": parts, "dump_index": INDEX,
        "server_last_modified": parts[0]["server_last_modified"],
        "license": LICENSE, "license_url": "https://creativecommons.org/licenses/by-sa/4.0/", "license_note": LICENSE_NOTE,
        "retrieved_at_utc": retrieved_at or datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "compressed_bytes_consumed": tot("compressed_bytes_consumed"), "compressed_prefix_sha256": combined,
        "compressed_prefix_sha256_note": "SHA-256 over the concatenated per-part prefix hashes (see parts[])",
        "pages_seen": tot("pages_seen"), "pages_kept": tot("pages_kept"), "pages_skipped": skipped,
        "cleaned_text_bytes_utf8": tot("cleaned_text_bytes_utf8"), "cleaned_text_sha256": text_sha.hexdigest(),
        "paragraphs_unique": len(seen), "paragraph_duplicates_removed": tot("paragraph_duplicates_removed"),
        "cleaning": "removed comments, ref/gallery/math/etc blocks, tables, nested templates, file/category links, markup, URLs, headings, list markers; kept lines >=60 chars, >=60% Arabic letters, free of residual markup",
        "origin": "human", "model_generated_text_included": False, "private_user_data_included": False,
    }
    manifest = [{"id": "arwiki-sample", "path": os.path.abspath(corpus), "license": LICENSE, "origin": "human", "rights_training": True, "kind": "web_text"}]
    with open(os.path.join(out_dir, "manifest.json"), "w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=1)
    with open(os.path.join(out_dir, "PROVENANCE.json"), "w", encoding="utf-8") as f:
        json.dump(prov, f, ensure_ascii=False, indent=1)
    return prov


def resolve_part_urls(n=1):
    """n evenly spaced pages-articles parts (first, ..., last) so the sample spans the dump's page-id range."""
    req = urllib.request.Request(INDEX, headers={"User-Agent": "DRAK-AI-research/0.3"})
    page = urllib.request.urlopen(req, timeout=60).read().decode("utf-8", "replace")
    parts = sorted(set(PART_RE.findall(page)), key=lambda x: int(re.search(r"articles(\d+)\.", x).group(1)))
    if not parts:
        raise SystemExit("no arwiki pages-articles part found in the dump index")
    n = max(1, min(n, len(parts)))
    idx = sorted({round(i * (len(parts) - 1) / max(1, n - 1)) for i in range(n)}) if n > 1 else [0]
    return [INDEX + parts[i] for i in idx]


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("out_dir"); ap.add_argument("--max-mb", type=float, default=12.0)
    ap.add_argument("--parts", type=int, default=1, help="use prefixes of N evenly spaced dump parts"); ap.add_argument("--url", default=None, help="dump part URL (default: first arwiki pages-articles part)")
    a = ap.parse_args()
    prov = build(a.url or resolve_part_urls(a.parts), a.out_dir, int(a.max_mb * 1_000_000))
    print(json.dumps(prov, ensure_ascii=False, indent=1))
    if not 5_000_000 <= prov["cleaned_text_bytes_utf8"] <= 20_000_000:
        print("WARNING: cleaned text outside the 5-20 MB target range", file=sys.stderr)
