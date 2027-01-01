#!/usr/bin/env python3
"""Create a checksum-verified, data-only Dizione bundle for the future Kotlin port."""
import argparse
import hashlib
import json
import re
import zipfile
from pathlib import Path, PurePosixPath

REPO = "oddadmix/tiny-voca-neural-egyptian-code-switching"
REVISION = "608ae27657690b44f18559a44f68b743e7c5604e"
DATA = ("abbreviations.txt", "chat.txt", "endings.txt", "exceptions.txt",
        "function_words.txt", "homograph_fixes.txt", "homograph_rules.txt",
        "letters.txt", "phrases.txt", "units.txt")
RUNTIME = {
    "phonemizer/lexicon.tsv": "dizione/lexicon.tsv",
    "phonemizer/align.json": "dizione/align.json",
    "phonemizer/g2p.json": "dizione/g2p.json",
    "phonemizer/g2p.npz": "dizione/g2p.npz",
    "phonemizer/homographs.json": "dizione/homographs.json",
    "phonemizer/lexicon.json": "dizione/lexicon.json",
    "phonemizer/sources.json": "dizione/sources.json",
}
LICENSES = {
    "code/dizione/LICENSE": "licenses/LICENSE.dizione-Apache-2.0",
    "phonemizer/LICENSE.cmudict": "licenses/LICENSE.cmudict-BSD-style",
    "phonemizer/LICENSE.homograph-data": "licenses/LICENSE.homograph-data-Apache-2.0",
}

def digest(data):
    return hashlib.sha256(data).hexdigest()

def build(root):
    meta = json.loads((root / "SOURCE_MANIFEST.json").read_text())
    if (meta.get("repository"), meta.get("revision")) != (REPO, REVISION):
        raise ValueError("Unexpected pinned Dizione source identity")
    manifest_hashes = {x["path"]: x["sha256"] for x in meta["files"]}
    sums = {}
    for line in (root / "SHA256SUMS.txt").read_text().splitlines():
        if line.strip():
            sha, name = line.split(None, 1)
            sums[name.strip()] = sha
    def take(source):
        p = PurePosixPath(source)
        if p.is_absolute() or ".." in p.parts:
            raise ValueError("Unsafe path")
        f = root.joinpath(*p.parts)
        if f.is_symlink() or not f.is_file():
            raise ValueError("Missing or unsafe source: " + source)
        data = f.read_bytes()
        if digest(data) != manifest_hashes.get(source) or digest(data) != sums.get(source):
            raise ValueError("SHA-256 mismatch: " + source)
        return data
    init = take("code/dizione/__init__.py").decode()
    version = re.search(r'^__version__\s*=\s*["\']([^"\']+)', init, re.M)
    frontend = re.search(r"^VERSION\s*=\s*(\d+)", init, re.M)
    if not version or not frontend:
        raise ValueError("Pinned Dizione version metadata missing")
    files = {dst: take(src) for src, dst in RUNTIME.items()}
    files.update({f"dizione/data/{n}": take(f"code/dizione/data/{n}") for n in DATA})
    files.update({dst: take(src) for src, dst in LICENSES.items()})
    lex = json.loads(files["dizione/lexicon.json"])
    g2p = json.loads(files["dizione/g2p.json"])
    if lex.get("words") != 124926 or g2p.get("parameters") != 458682:
        raise ValueError("Pinned lexicon/G2P contract mismatch")
    items = [{"path": n, "bytes": len(b), "sha256": digest(b)}
             for n, b in sorted(files.items())]
    result = {
        "schema": "drak-dizione-android-assets-v1",
        "model_repository": REPO, "model_revision": REVISION,
        "dizione_version": version.group(1), "frontend_version": int(frontend.group(1)),
        "lexicon_words": lex["words"], "unknown_word_g2p_parameters": g2p["parameters"],
        "runtime_asset_bytes": sum(x["bytes"] for x in items),
        "runtime_asset_count": len(items), "assets": items,
        "limitations": [
            "Data only: no Python runtime or Android/Kotlin phonemizer is included.",
            "Do not enable English speech until the Android port matches pinned Dizione conformance outputs.",
            "CMU phones require the matching spelling alignment and CMU-to-inventory conversion.",
        ],
        "licenses": [
            {"file": "licenses/LICENSE.dizione-Apache-2.0", "license": "Apache-2.0"},
            {"file": "licenses/LICENSE.cmudict-BSD-style", "license": "BSD-style"},
            {"file": "licenses/LICENSE.homograph-data-Apache-2.0", "license": "Apache-2.0"},
        ],
    }
    return result, files

def package(root, out):
    manifest, files = build(root)
    out.mkdir(parents=True, exist_ok=True)
    m = (json.dumps(manifest, ensure_ascii=False, sort_keys=True, indent=2) + "\n").encode()
    entries = {**files, "DIZIONE_ANDROID_ASSET_MANIFEST.json": m}
    archive = out / "dizione-english-runtime-assets.zip"
    with zipfile.ZipFile(archive, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for name, data in sorted(entries.items()):
            info = zipfile.ZipInfo(name, (1980, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            info.external_attr = 0o100644 << 16
            z.writestr(info, data, compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
    with zipfile.ZipFile(archive) as z:
        if z.testzip() or set(z.namelist()) != set(entries):
            raise ValueError("Archive integrity/file-set mismatch")
        if json.loads(z.read("DIZIONE_ANDROID_ASSET_MANIFEST.json")) != manifest:
            raise ValueError("Embedded manifest mismatch")
        for name, data in files.items():
            if digest(z.read(name)) != digest(data):
                raise ValueError("Packaged hash mismatch: " + name)
    (out / "DIZIONE_ANDROID_ASSET_MANIFEST.json").write_bytes(m)
    return {"archive": str(archive), "bytes": archive.stat().st_size,
            "sha256": digest(archive.read_bytes()), "asset_count": len(files),
            "asset_bytes": manifest["runtime_asset_bytes"], "lexicon_words": lex["words"] if False else manifest["lexicon_words"]}

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--reference-root", required=True, type=Path)
    p.add_argument("--output-dir", required=True, type=Path)
    a = p.parse_args()
    print(json.dumps(package(a.reference_root, a.output_dir), indent=2))
if __name__ == "__main__":
    main()
