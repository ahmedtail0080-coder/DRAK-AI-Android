#!/usr/bin/env python3
"""Regression check against pinned 48-run IPA phone/stress golden vectors."""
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
        case, index, ipa, vector = line.split("\t")
        yield case, int(index), ipa, vector


def decode_symbol(encoded: str) -> str:
    padding = "=" * (-len(encoded) % 4)
    return base64.urlsafe_b64decode(encoded + padding).decode("utf-8")


class GoldenStressTest(unittest.TestCase):
    @unittest.skipUnless(GOLDEN_B64.is_file(), "repository IPA golden fixture is not mounted")
    def test_golden_has_48_arabic_runs(self):
        self.assertEqual(len(list(golden_rows())), 48)

    @unittest.skipUnless(GOLDEN_B64.is_file(), "repository IPA golden fixture is not mounted")
    def test_phone_identity_word_segmentation_and_stress_match_golden(self):
        phone_count = 0
        for case, index, ipa, vector in golden_rows():
            gold_words = vector.split(";")
            actual_words = g.tokenize_ipa(ipa)
            self.assertEqual(len(gold_words), len(actual_words), (case, index))
            for gold_word, actual_word in zip(gold_words, actual_words):
                gold_phones = [item.split("@") for item in gold_word.split(",")]
                self.assertEqual(len(gold_phones), len(actual_word), (case, index, gold_word))
                for (encoded_symbol, stress), (symbol, actual_stress, is_unknown) in zip(gold_phones, actual_word):
                    expected_symbol = decode_symbol(encoded_symbol)
                    self.assertFalse(is_unknown, (case, index, expected_symbol, symbol))
                    self.assertEqual(expected_symbol, symbol, (case, index, expected_symbol, symbol))
                    self.assertEqual(int(stress), actual_stress, (case, index, expected_symbol, symbol))
                    phone_count += 1
        self.assertEqual(phone_count, 1080)

    @unittest.skipUnless(GOLDEN_B64.is_file(), "repository IPA golden fixture is not mounted")
    def test_secondary_stress_maps_to_2_on_vowel_parity_only(self):
        output = g.tokenize_ipa("ʔˌahlan")
        vowel_stress = [stress for symbol, stress, unknown in
                        (phone for word in output for phone in word)
                        if not unknown and g.ID[symbol] >= 44]
        self.assertIn(2, vowel_stress)
        self.assertEqual(vowel_stress.count(2), 1)


if __name__ == "__main__":
    unittest.main()
