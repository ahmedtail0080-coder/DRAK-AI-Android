#!/usr/bin/env python3
"""Regression check: golden_ipa_to_onnx.tokenize_ipa() against the pinned golden.

The golden (app/src/test/resources/egyptian_arabic_ipa_golden.tsv.gz.b64, pinned upstream
revision 608ae27657690b44f18559a44f68b743e7c5604e) lists, per IPA word, one entry per phone
as `phone@stress`. This test checks the word count, the phone count per word and the
per-phone stress of our tokenizer against it. It does NOT check phone identity: the golden
uses its own phone labels (for example `ypQ`), not the 84-symbol inventory.

Secondary stress (ˌ -> 2) does not occur in the golden, so that mapping is only checked
for parity with the Kotlin port, not against the reference.

Run: python3 -I -m unittest tools/egyptian_tts/test_golden_stress.py
"""
import base64
import gzip
import importlib.util
import pathlib
import unittest

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[1]
GOLDEN_B64 = ROOT / "app/src/test/resources/egyptian_arabic_ipa_golden.tsv.gz.b64"

_spec = importlib.util.spec_from_file_location("golden_ipa_to_onnx", HERE / "golden_ipa_to_onnx.py")
g = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(g)


def golden_rows():
    text = gzip.decompress(base64.b64decode(GOLDEN_B64.read_bytes())).decode("utf-8")
    for line in text.splitlines():
        if not line or line.startswith("#"):
            continue
        case, idx, ipa, vec = line.split("\t")
        yield case, int(idx), ipa, vec


class GoldenStressTest(unittest.TestCase):
    def test_golden_has_48_arabic_runs(self):
        self.assertEqual(len(list(golden_rows())), 48)

    def test_word_and_phone_segmentation_and_primary_stress_match_golden(self):
        phones = 0
        for case, idx, ipa, vec in golden_rows():
            gold_words = vec.split(";")
            mine = g.tokenize_ipa(ipa)
            self.assertEqual(len(gold_words), len(mine), (case, idx))
            for gw, mw in zip(gold_words, mine):
                gp = [p.split("@") for p in gw.split(",")]
                self.assertEqual(len(gp), len(mw), (case, idx, gw))
                for (ph, st), (sym, mst, unk) in zip(gp, mw):
                    self.assertFalse(unk, (case, idx, ph, sym))
                    self.assertEqual(int(st), mst, (case, idx, ph, sym))
                    phones += 1
        self.assertEqual(phones, 1080)

    def test_secondary_stress_maps_to_2_on_vowel_parity_only(self):
        out = g.tokenize_ipa("ʔˌahlan")
        vowel_stress = [st for sym, st, unk in (e for w in out for e in w)
                        if not unk and g.ID[sym] >= 44]
        self.assertIn(2, vowel_stress)
        self.assertEqual(vowel_stress.count(2), 1)


if __name__ == "__main__":
    unittest.main()
