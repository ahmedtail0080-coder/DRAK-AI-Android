#!/usr/bin/env python3
"""Generate exact pinned Dizione sentence-level conformance vectors."""
import argparse
import json
import os
import sys
from pathlib import Path

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--corpus", type=Path, required=True)
    p.add_argument("--reference-root", type=Path, required=True)
    p.add_argument("--output", type=Path, required=True)
    a = p.parse_args()
    source, data = a.reference_root / "code", a.reference_root / "phonemizer"
    if not (source / "dizione" / "__init__.py").is_file():
        raise SystemExit("Pinned Dizione source is missing")
    if not (data / "lexicon.tsv").is_file() or not (data / "g2p.npz").is_file():
        raise SystemExit("Pinned Dizione runtime data is missing")
    os.environ["DIZIONE_DATA"] = str(data)
    sys.path.insert(0, str(source))
    import dizione
    rows = [s.strip() for s in a.corpus.read_text(encoding="utf-8").splitlines()
            if s.strip() and not s.lstrip().startswith("#")]
    vectors = []
    for i, sentence in enumerate(rows, 1):
        result = dizione.phonemize(sentence)
        vectors.append({"id": f"EN{i:03d}", "text": sentence,
                        "phones": str(result).split(),
                        "unknown_words": list(result.unknown)})
    report = {"schema": "drak-dizione-sentence-golden-v1",
              "repository": "oddadmix/tiny-voca-neural-egyptian-code-switching",
              "revision": "608ae27657690b44f18559a44f68b743e7c5604e",
              "dizione_version": dizione.__version__,
              "frontend_version": dizione.VERSION,
              "vector_count": len(vectors),
              "unknown_word_vectors": sum(bool(x["unknown_words"]) for x in vectors),
              "vectors": vectors}
    a.output.parent.mkdir(parents=True, exist_ok=True)
    a.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({k: report[k] for k in
                      ("schema", "dizione_version", "frontend_version",
                       "vector_count", "unknown_word_vectors")}, indent=2))

if __name__ == "__main__":
    main()
