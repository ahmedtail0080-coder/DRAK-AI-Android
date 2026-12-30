from pathlib import Path
import tempfile
import unittest

from generate_reference_baseline import BaselineError, normalize_unicode_digits, read_corpus


class ReferenceBaselineTests(unittest.TestCase):
    def test_normalizes_arabic_indic_and_persian_digits(self):
        self.assertEqual("01234567890123456789", normalize_unicode_digits("٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹"))

    def test_preserves_ascii_digits_and_non_digit_text(self):
        self.assertEqual("iPhone 15 و GPT 4", normalize_unicode_digits("iPhone 15 و GPT 4"))

    def test_reads_the_canonical_thirty_sentence_corpus_in_order(self):
        corpus = Path(__file__).resolve().parents[2] / "docs/voice/EGYPTIAN_TTS_TEST_CORPUS.md"
        cases = read_corpus(corpus)
        self.assertEqual(30, len(cases))
        self.assertEqual("EG01", cases[0]["id"])
        self.assertEqual("EG30", cases[-1]["id"])
        self.assertIn("١٠", next(case["text"] for case in cases if case["id"] == "EG27"))

    def test_rejects_incomplete_or_reordered_corpus(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "corpus.md"
            path.write_text("| EG02 | only | wrong order |\n", encoding="utf-8")
            with self.assertRaises(BaselineError):
                read_corpus(path)


if __name__ == "__main__":
    unittest.main()
