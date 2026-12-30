import unittest

from generate_arabic_ipa_golden import encode_ipa_words, encode_symbol


class ArabicIpaGoldenEncoderTests(unittest.TestCase):
    def test_preserves_word_boundaries_phone_symbols_and_stress(self):
        self.assertEqual(
            "ypQ@0,YcuQ@1,dA@0;aQ@2",
            encode_ipa_words([
                [("ʔ", 0, 0), ("aː", 1, 0), ("t", 0, 0)],
                [("i", 2, 0)],
            ]),
        )

    def test_empty_words_encode_to_empty_text(self):
        self.assertEqual("", encode_ipa_words([]))

    def test_ipa_symbols_use_padding_free_urlsafe_base64(self):
        value = encode_symbol("ɑːɹ")
        self.assertNotIn("=", value)
        self.assertNotIn("+", value)
        self.assertNotIn("/", value)


if __name__ == "__main__":
    unittest.main()
