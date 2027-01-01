"""Tests for the automatic Egyptian voice quality metrics (text-only; no audio or ASR model needed)."""

from __future__ import annotations

import unittest

from voice_quality_metrics import (
    CER_PASS_MAX,
    CER_REVIEW_MAX,
    character_error_rate,
    duration_ratio,
    evaluate_case,
    msa_drift,
)

EGYPTIAN = "عايز اروح البيت دلوقتي"
MSA = "سوف أذهب إلى البيت الآن"


class CharacterErrorRateTest(unittest.TestCase):
    def test_identical_text_has_zero_error(self) -> None:
        self.assertEqual(character_error_rate(EGYPTIAN, EGYPTIAN), 0.0)

    def test_one_substitution_in_ten_characters_is_ten_percent(self) -> None:
        self.assertEqual(character_error_rate("abcdefghij", "abcdefghiX"), 0.1)

    def test_spaces_do_not_count_as_errors(self) -> None:
        self.assertEqual(character_error_rate("عايز اروح", "عايزاروح"), 0.0)

    def test_diacritics_are_kept_and_therefore_counted(self) -> None:
        # normalisation is dialect-preserving: diacritics are not stripped, so a diacritic
        # mismatch between the text and the ASR output is a real difference
        self.assertGreater(character_error_rate("بَيت", "بيت"), 0.0)

    def test_missing_word_is_counted(self) -> None:
        self.assertGreater(character_error_rate(EGYPTIAN, "عايز اروح البيت"), 0.0)

    def test_empty_reference_is_handled(self) -> None:
        self.assertEqual(character_error_rate("", ""), 0.0)
        self.assertEqual(character_error_rate("", "x"), 1.0)


class MsaDriftTest(unittest.TestCase):
    def test_egyptian_sentence_has_no_msa_hits(self) -> None:
        self.assertEqual(msa_drift(EGYPTIAN)["msa_hits"], [])

    def test_msa_sentence_reports_its_markers(self) -> None:
        drift = msa_drift("سوف نروح الان")
        self.assertIn("سوف", drift["msa_hits"])
        self.assertIn("الان", drift["msa_hits"])
        self.assertGreater(drift["msa_rate"], 0.0)

    def test_empty_transcript_has_zero_rate(self) -> None:
        self.assertEqual(msa_drift("")["msa_rate"], 0.0)


class DurationRatioTest(unittest.TestCase):
    def test_ratio_is_candidate_over_reference(self) -> None:
        self.assertEqual(duration_ratio(3.0, 2.0), 1.5)

    def test_zero_reference_has_no_ratio(self) -> None:
        self.assertIsNone(duration_ratio(1.0, 0.0))


class EvaluateCaseTest(unittest.TestCase):
    def test_clean_case_passes(self) -> None:
        result = evaluate_case(EGYPTIAN, EGYPTIAN, 2.0, 2.1)
        self.assertEqual(result["verdict"], "pass")
        self.assertEqual(result["reasons"], [])

    def test_msa_drift_fails_the_case_even_with_a_perfect_transcript(self) -> None:
        result = evaluate_case(MSA, MSA, 2.0, 2.0)
        self.assertEqual(result["verdict"], "fail")
        self.assertTrue(any("MSA drift" in r for r in result["reasons"]))

    def test_moderate_error_needs_review_not_failure(self) -> None:
        # four dropped letters in a 20-letter sentence give a CER of about 0.2: between the limits
        reference = "عايز اروح البيت دلوقتي"
        hypothesis = "عيز اروح البت دلوقي"
        cer = character_error_rate(reference, hypothesis)
        self.assertTrue(CER_PASS_MAX < cer <= CER_REVIEW_MAX, cer)
        self.assertEqual(evaluate_case(reference, hypothesis, 2.0, 2.0)["verdict"], "review")

    def test_large_error_fails(self) -> None:
        result = evaluate_case(EGYPTIAN, "كلام تاني خالص", 2.0, 2.0)
        self.assertEqual(result["verdict"], "fail")

    def test_duration_outside_range_fails(self) -> None:
        result = evaluate_case(EGYPTIAN, EGYPTIAN, 5.0, 2.0)
        self.assertEqual(result["verdict"], "fail")
        self.assertTrue(any("duration ratio" in r for r in result["reasons"]))

    def test_zero_reference_duration_fails(self) -> None:
        result = evaluate_case(EGYPTIAN, EGYPTIAN, 2.0, 0.0)
        self.assertEqual(result["verdict"], "fail")

    def test_thresholds_are_ordered(self) -> None:
        self.assertLess(CER_PASS_MAX, CER_REVIEW_MAX)


if __name__ == "__main__":
    unittest.main()
