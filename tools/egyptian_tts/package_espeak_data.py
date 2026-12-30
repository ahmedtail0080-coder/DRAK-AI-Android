#!/usr/bin/env python3
"""Package the minimal pinned Cairene eSpeak data required by DRAK's arz JNI bridge."""
from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import shutil
import tarfile
from pathlib import Path
from typing import Any

MODEL_REVISION = "608ae27657690b44f18559a44f68b743e7c5604e"
DATA_DIRECTORY_NAME = "espeak-ng-data"
REQUIRED_FILES = (
    "phondata", "phondata-manifest", "phonindex", "phontab", "intonations",
    "ar_dict", "arz_dict", "lang/sem/ar", "lang/sem/arz",
)
VOICE_DIRECTORY = "voices/!v"


class EspeakDataPackageError(RuntimeError):
    """Raised when the minimal Arabic eSpeak data source is incomplete."""


def sha256_file(path: Path) -> tuple[int, str]:
    digest = hashlib.sha256()
    size = 0
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            size += len(chunk)
            digest.update(chunk)
    return size, digest.hexdigest()


def _manifest_records(root: Path) -> list[dict[str, Any]]:
    records = []
    for path in sorted(root.rglob("*")):
        if path.is_file():
            size, digest = sha256_file(path)
            records.append({"path": path.relative_to(root).as_posix(), "bytes": size, "sha256": digest})
    return records


def _write_deterministic_tar_gz(root: Path, destination: Path) -> None:
    files = sorted(path for path in root.rglob("*") if path.is_file())
    with destination.open("wb") as raw:
        with gzip.GzipFile(filename="", mode="wb", fileobj=raw, mtime=0) as compressed:
            with tarfile.open(fileobj=compressed, mode="w") as archive:
                for path in files:
                    relative = path.relative_to(root.parent).as_posix()
                    info = archive.gettarinfo(str(path), arcname=relative)
                    info.uid = 0
                    info.gid = 0
                    info.uname = ""
                    info.gname = ""
                    info.mtime = 0
                    with path.open("rb") as stream:
                        archive.addfile(info, stream)


def package_espeak_data(data_dir: Path, output_dir: Path) -> dict[str, Any]:
    source = Path(data_dir).resolve(strict=True)
    if not source.is_dir():
        raise EspeakDataPackageError(f"eSpeak data source is not a directory: {source}")
    missing = [relative for relative in REQUIRED_FILES if not (source / relative).is_file()]
    if missing:
        raise EspeakDataPackageError("missing required eSpeak data files: " + ", ".join(missing))
    voices = source / VOICE_DIRECTORY
    if not voices.is_dir() or not any(item.is_file() for item in voices.iterdir()):
        raise EspeakDataPackageError(f"required voice profile directory is missing or empty: {VOICE_DIRECTORY}")

    output = Path(output_dir)
    if output.exists() and any(output.iterdir()):
        raise EspeakDataPackageError(f"output directory is not empty: {output}")
    output.mkdir(parents=True, exist_ok=True)
    data_root = output / DATA_DIRECTORY_NAME
    data_root.mkdir()
    for relative in REQUIRED_FILES:
        destination = data_root / relative
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(source / relative, destination)
    shutil.copytree(voices, data_root / VOICE_DIRECTORY)

    records = _manifest_records(data_root)
    manifest = {
        "schema_version": 1,
        "upstream_repository": "oddadmix/tiny-voca-neural-egyptian-code-switching",
        "upstream_revision": MODEL_REVISION,
        "engine": "eSpeak-NG Cairene Arabic voice arz",
        "voice": "arz",
        "data_directory": DATA_DIRECTORY_NAME,
        "required_files": list(REQUIRED_FILES),
        "included_voice_profile_directory": VOICE_DIRECTORY,
        "excluded": ["all non-Arabic compiled dictionaries", "MBROLA voice data", "non-Arabic language dictionaries"],
        "english_handling": "Dizione is responsible for English runs; eSpeak receives Arabic-only runs.",
        "uncompressed_bytes": sum(record["bytes"] for record in records),
        "file_count": len(records),
        "files": records,
    }
    (output / "ESPEAK_DATA_MANIFEST.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    archive_path = output / "espeak-ng-arz-data.tar.gz"
    _write_deterministic_tar_gz(data_root, archive_path)
    archive_size, archive_digest = sha256_file(archive_path)
    (output / "SHA256SUMS.txt").write_text(
        f"{archive_digest}  {archive_path.name}\n", encoding="ascii"
    )
    return {
        "data_directory": str(data_root),
        "archive": str(archive_path),
        "archive_bytes": archive_size,
        "archive_sha256": archive_digest,
        "uncompressed_bytes": manifest["uncompressed_bytes"],
        "file_count": manifest["file_count"],
        "voice": "arz",
        "excluded_non_arabic_dictionaries": True,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--data-dir", required=True, type=Path)
    parser.add_argument("--output-dir", required=True, type=Path)
    args = parser.parse_args(argv)
    result = package_espeak_data(args.data_dir, args.output_dir)
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
