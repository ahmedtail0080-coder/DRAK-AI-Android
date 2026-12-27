"""Prepare a bounded Arabic text sample from the University of Gothenburg Arabic E-Book Corpus.

Dataset record: https://researchdata.se/en/catalogue/dataset/2024-145/1
DOI: https://doi.org/10.5878/7rbh-gy93
Official catalogue records CC BY 4.0. Only the plain-text archive is read; metadata/HTML are excluded.
"""
from __future__ import annotations

import argparse
import datetime
import hashlib
import io
import json
import os
import re
import urllib.request
import zipfile
from pathlib import Path
from typing import Iterable

SOURCE_URL = "https://api.researchdata.se/dataset/2024-145/1/file/data/corpus-txt.zip"
CATALOG_URL = "https://researchdata.se/en/catalogue/dataset/2024-145/1"
DOI = "https://doi.org/10.5878/7rbh-gy93"
LICENSE = "CC-BY-4.0"
LICENSE_EVIDENCE = (
    "Researchdata.se catalogue for dataset 2024-145 version 1; it explicitly lists "
    "Creative Commons Attribution 4.0 International (CC BY 4.0): " + CATALOG_URL
)
MIN_PARAGRAPH_CHARS = 80
MIN_ARABIC_LETTER_RATIO = 0.60
SELECTION_SEED = "drak-arabic-ebooks-v2-20261227"
_ALLOWED_SUFFIXES = {".txt", ".text", ".utf8"}
_CONTROL = re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f]")
_MULTI_SPACE = re.compile(r"[ \t]+")


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def download_archive(url: str, destination: Path, max_download_bytes: int = 800 * 1024 * 1024) -> dict:
    """Download to a temporary file, enforcing a size cap and atomically replacing the destination."""
    destination.parent.mkdir(parents=True, exist_ok=True)
    temporary = destination.with_suffix(destination.suffix + ".part")
    request = urllib.request.Request(
        url,
        headers={"User-Agent": "DRAK-AI-research/1.0 (Arabic corpus preparation; source attribution preserved)"},
    )
    digest = hashlib.sha256()
    byte_count = 0
    try:
        with urllib.request.urlopen(request, timeout=180) as response, temporary.open("wb") as output:
            announced = response.headers.get("Content-Length")
            if announced and int(announced) > max_download_bytes:
                raise ValueError(f"archive exceeds the {max_download_bytes}-byte download limit")
            while True:
                chunk = response.read(1024 * 1024)
                if not chunk:
                    break
                byte_count += len(chunk)
                if byte_count > max_download_bytes:
                    raise ValueError(f"archive exceeds the {max_download_bytes}-byte download limit")
                digest.update(chunk)
                output.write(chunk)
            output.flush()
            os.fsync(output.fileno())
        os.replace(temporary, destination)
    except Exception:
        temporary.unlink(missing_ok=True)
        raise
    return {"url": url, "bytes": byte_count, "sha256": digest.hexdigest()}


def _paragraphs(stream: io.TextIOBase) -> Iterable[str]:
    """Yield paragraphs while keeping only one book/paragraph in memory."""
    parts: list[str] = []
    for raw_line in stream:
        line = _CONTROL.sub("", raw_line).replace("\ufeff", "").strip()
        if not line:
            if parts:
                joined = _MULTI_SPACE.sub(" ", " ".join(parts)).strip()
                if len(joined) >= MIN_PARAGRAPH_CHARS:
                    yield joined
                parts.clear()
            continue
        parts.append(line)
        # Some source text files have no blank separators; bound line aggregation.
        if sum(len(x) for x in parts) >= 20_000:
            joined = _MULTI_SPACE.sub(" ", " ".join(parts)).strip()
            if len(joined) >= MIN_PARAGRAPH_CHARS:
                yield joined
            parts.clear()
    if parts:
        joined = _MULTI_SPACE.sub(" ", " ".join(parts)).strip()
        if len(joined) >= MIN_PARAGRAPH_CHARS:
            yield joined


def prepare_corpus(
    archive_path: Path,
    output_dir: Path,
    *,
    max_text_bytes: int = 20_000_000,
    max_books: int = 500,
) -> dict:
    if max_text_bytes < 100_000 or max_books < 1:
        raise ValueError("max_text_bytes must be >=100 KB and max_books must be positive")
    if not archive_path.is_file():
        raise FileNotFoundError(f"corpus archive not found: {archive_path}")
    output_dir.mkdir(parents=True, exist_ok=True)
    corpus_path = output_dir / "corpus.txt"
    selected: list[str] = []
    paragraphs = 0
    written_bytes = 0
    seen: set[str] = set()
    duplicate_count = 0
    low_arabic_count = 0
    books_seen = 0
    archive_members: list[str] = []
    limit_reached = False

    with zipfile.ZipFile(archive_path, "r") as archive:
        members = sorted(
            (
                info for info in archive.infolist()
                if not info.is_dir() and Path(info.filename).suffix.lower() in _ALLOWED_SUFFIXES
            ),
            # Deterministic hash order samples across the full catalogue rather than
            # systematically taking the first alphabetical books/genres only.
            key=lambda info: (
                hashlib.sha256((SELECTION_SEED + "\\0" + info.filename).encode("utf-8")).hexdigest(),
                info.filename.casefold(),
            ),
        )
        if not members:
            raise ValueError("text archive contains no .txt/.text/.utf8 files")
        for info in members[:max_books]:
            books_seen += 1
            archive_members.append(info.filename)
            with archive.open(info, "r") as binary, io.TextIOWrapper(binary, encoding="utf-8", errors="replace") as text:
                for paragraph in _paragraphs(text):
                    letters = [char for char in paragraph if char.isalpha()]
                    arabic_letters = sum(1 for char in letters if "\\u0600" <= char <= "\\u06ff")
                    arabic_ratio = arabic_letters / max(1, len(letters))
                    if arabic_ratio < MIN_ARABIC_LETTER_RATIO:
                        low_arabic_count += 1
                        continue
                    key = hashlib.sha256(paragraph.encode("utf-8")).hexdigest()
                    if key in seen:
                        duplicate_count += 1
                        continue
                    encoded = (paragraph + "\n").encode("utf-8")
                    if written_bytes + len(encoded) > max_text_bytes:
                        limit_reached = True
                        break
                    seen.add(key)
                    selected.append(paragraph)
                    written_bytes += len(encoded)
                    paragraphs += 1
                if limit_reached or written_bytes >= max_text_bytes:
                    break

    if paragraphs < 100 or written_bytes < 100_000:
        raise RuntimeError(
            f"prepared corpus is too small ({paragraphs} paragraphs, {written_bytes} bytes); "
            "verify the archive layout and encoding"
        )

    corpus_digest = hashlib.sha256()
    with corpus_path.open("w", encoding="utf-8", newline="\n") as output:
        for paragraph in selected:
            line = paragraph + "\n"
            output.write(line)
            corpus_digest.update(line.encode("utf-8"))
    archive_sha = sha256_file(archive_path)
    provenance = {
        "dataset_name": "The Arabic E-Book Corpus",
        "provider": "Språkbanken / University of Gothenburg, distributed through the Swedish National Data Service",
        "catalogue_url": CATALOG_URL,
        "doi": DOI,
        "source_archive_url": SOURCE_URL,
        "license": LICENSE,
        "license_url": "https://creativecommons.org/licenses/by/4.0/",
        "license_evidence": LICENSE_EVIDENCE,
        "citation": "Hallberg, A. (2025). An 81-million-word multi-genre corpus of Arabic books. Data in Brief, 60, 111456. https://doi.org/10.1016/j.dib.2025.111456",
        "catalogue_size": {"books": 1745, "words": 80_500_000},
        "archive_sha256": archive_sha,
        "archive_bytes": archive_path.stat().st_size,
        "selected_members": archive_members,
        "books_read": books_seen,
        "unique_paragraphs": paragraphs,
        "duplicate_paragraphs_removed": duplicate_count,
        "paragraphs_rejected_below_arabic_ratio": low_arabic_count,
        "minimum_arabic_letter_ratio": MIN_ARABIC_LETTER_RATIO,
        "cleaned_text_bytes": written_bytes,
        "cleaned_text_sha256": corpus_digest.hexdigest(),
        "selection": f"deterministic SHA-256 pseudo-random order (seed={SELECTION_SEED}) across up to {max_books} plain-text members, up to {max_text_bytes} UTF-8 bytes; paragraphs >= {MIN_PARAGRAPH_CHARS} chars and >= {MIN_ARABIC_LETTER_RATIO:.0%} Arabic letters; metadata.tsv, HTML, and non-text members excluded",
        "selection_seed": SELECTION_SEED,
        "data_sensitivity_note": (
            "The catalogue indicates the full dataset metadata contains names of copyright holders "
            "such as authors/translators and public figures. This preparation excludes metadata files "
            "and uses only the open text files; the text itself may still mention authors or public figures. "
            "No personal user data or private conversations are included."
        ),
        "prepared_at_utc": datetime.datetime.now(datetime.timezone.utc).isoformat(),
    }
    manifest = {
        "sources": [{
            "id": "arabic-ebooks-cc-by-4-v1",
            "path": str(corpus_path.resolve()),
            "license": LICENSE,
            "license_verified": True,
            "license_evidence": LICENSE_EVIDENCE,
            "rights_training": True,
            "origin": "human",
            "kind": "licensed_public_text",
        }]
    }
    (output_dir / "PROVENANCE.json").write_text(
        json.dumps(provenance, ensure_ascii=False, indent=2), encoding="utf-8",
    )
    (output_dir / "manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8",
    )
    return provenance


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", required=True, help="Output directory for source archive and prepared corpus")
    parser.add_argument("--max-mb", type=float, default=20.0)
    parser.add_argument("--max-books", type=int, default=500)
    parser.add_argument("--archive", default=None, help="Use an existing local archive instead of downloading")
    args = parser.parse_args()
    output = Path(args.out)
    archive = Path(args.archive) if args.archive else output / "arabic-ebooks-corpus-txt.zip"
    download = None
    if not args.archive:
        download = download_archive(SOURCE_URL, archive)
    report = prepare_corpus(
        archive, output / "prepared",
        max_text_bytes=int(args.max_mb * 1_000_000),
        max_books=args.max_books,
    )
    report["download"] = download
    (output / "prepared" / "PROVENANCE.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8",
    )
    print(json.dumps(report, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
