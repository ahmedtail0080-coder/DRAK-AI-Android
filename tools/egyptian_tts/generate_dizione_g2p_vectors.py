#!/usr/bin/env python3
"""Generate pinned Dizione unknown-word G2P reference vectors."""
from __future__ import annotations
import argparse
import hashlib
import json
import sys
from pathlib import Path

DEFAULT_WORDS = (
    "novelty", "meeting", "openai", "chatgpt", "iphone", "node", "js",
    "android", "drak", "ahmed", "cairo", "voice", "generative", "assistant",
    "claude", "gemini", "offline", "arabic", "dahrooga", "dizione",
    "phonemizer", "espeak",
)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--phonemizer-dir", required=True, type=Path)
    parser.add_argument("--code-root", required=True, type=Path)
    parser.add_argument("--output", required=True, type=Path)
    parser.add_argument("--words", nargs="*", default=list(DEFAULT_WORDS))
    args = parser.parse_args(argv)
    sys.path.insert(0, str(args.code_root))
    from dizione.g2p import Model
    model = Model(args.phonemizer_dir)
    records = [{"word": word, "spellable": model.spellable(word), "phones": model.predict(word)} for word in args.words]
    payload = {
        "upstream_revision": "608ae27657690b44f18559a44f68b743e7c5604e",
        "dizione_version": "0.1.0",
        "model_parameters": model.parameters,
        "g2p_config_sha256": hashlib.sha256((args.phonemizer_dir / "g2p.json").read_bytes()).hexdigest(),
        "records": records,
        "boundary": "Unknown-word G2P outputs only; not the complete English text frontend.",
    }
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"words": len(records), "parameters": model.parameters, "output": str(args.output)}, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
