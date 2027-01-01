"""Tests for the Egyptian recording kit: the prompt CSV, the templates and the instructions."""

from __future__ import annotations

import csv
import json
import unittest
from pathlib import Path

import dataset_manifest
from recording_prompts import COLUMNS, check, length_class, load, word_count

REPO = Path(__file__).resolve().parents[2]
KIT = REPO / "docs/voice/recording-kit"
PROMPTS = KIT / "egyptian_recording_prompts.csv"
MANIFEST_TEMPLATE = KIT / "recording_manifest_template.csv"
SPEAKER_TEMPLATE = KIT / "speaker_metadata_template.json"
CONSENT_TEMPLATE = KIT / "consent_and_license_template.md"
INSTRUCTIONS = KIT / "recording_instructions.md"

EGYPTIAN_SENTENCE = "عايز اروح البيت دلوقتي"  # 4 words, colloquial, no MSA marker


def make_row(pid: str = "T001", text: str = EGYPTIAN_SENTENCE, **overrides: str) -> dict[str, str]:
    count = word_count(text)
    row = {
        "prompt_id": pid,
        "category": "conversation",
        "length_class": length_class(count),
        "word_count": str(count),
        "text": text,
        "emotion": "neutral",
        "prosody_focus": "statement",
        "speaker_gender_form": "neutral",
        "target_letters": "",
        "contains_latin": "no",
        "notes": "",
    }
    row.update(overrides)
    return row


def row_errors(rows: list[dict[str, str]], pid: str, excluded: dict[str, str] | None = None) -> list[str]:
    """Only the errors that belong to one row; coverage minimums are ignored."""
    result = check(rows, excluded={} if excluded is None else excluded)
    return [e for e in result["errors"] if e.startswith(f"{pid}:")]


class RealPromptFileTest(unittest.TestCase):
    def test_committed_prompt_file_has_no_errors(self) -> None:
        rows = load(PROMPTS)
        result = check(rows)
        self.assertEqual(result["errors"], [], "the committed prompt file must pass every hard check")
        self.assertTrue(result["ok"])

    def test_committed_prompt_file_is_large_enough_for_a_first_session(self) -> None:
        self.assertGreaterEqual(len(load(PROMPTS)), 250)

    def test_committed_prompt_file_has_every_required_column(self) -> None:
        with PROMPTS.open(encoding="utf-8", newline="") as handle:
            header = next(csv.reader(handle))
        self.assertEqual(header, COLUMNS)

    def test_no_prompt_is_an_evaluation_or_owner_sentence(self) -> None:
        # check() compares against the evaluation corpus and the owner fixture; any overlap is an error.
        overlap = [e for e in check(load(PROMPTS))["errors"] if "evaluation/test sentence" in e]
        self.assertEqual(overlap, [])


class PromptRuleTest(unittest.TestCase):
    def test_valid_egyptian_row_has_no_row_errors(self) -> None:
        self.assertEqual(row_errors([make_row()], "T001"), [])

    def test_duplicate_prompt_id_is_an_error(self) -> None:
        rows = [make_row("T001", "عايز اروح البيت دلوقتي"), make_row("T001", "ايه اللي حصل امبارح")]
        errors = check(rows, excluded={})["errors"]
        self.assertTrue(any("duplicate prompt_id T001" in e for e in errors))

    def test_modern_standard_arabic_marker_is_rejected(self) -> None:
        errors = row_errors([make_row(text="سوف نروح البيت الان")], "T001")
        self.assertTrue(any("Modern Standard Arabic" in e for e in errors), errors)

    def test_sentence_over_eighteen_words_is_rejected(self) -> None:
        long_text = " ".join(["كلمة"] * 19)
        errors = row_errors([make_row(text=long_text, word_count="19", length_class="long")], "T001")
        self.assertTrue(any("longer than one recording take" in e for e in errors), errors)

    def test_wrong_word_count_is_rejected(self) -> None:
        errors = row_errors([make_row(word_count="9")], "T001")
        self.assertTrue(any("does not match text" in e for e in errors), errors)

    def test_latin_flag_must_match_text(self) -> None:
        errors = row_errors([make_row(text="عايز اروح WhatsApp دلوقتي", contains_latin="no")], "T001")
        self.assertTrue(any("contains_latin is no" in e for e in errors), errors)

    def test_phonetic_row_must_contain_its_target_letter(self) -> None:
        row = make_row(category="phonetic", target_letters="ث")
        errors = row_errors([row], "T001")
        self.assertTrue(any("do not occur in the sentence" in e for e in errors), errors)

    def test_phonetic_row_without_target_letters_is_rejected(self) -> None:
        errors = row_errors([make_row(category="phonetic", target_letters="")], "T001")
        self.assertTrue(any("phonetic row needs target_letters" in e for e in errors), errors)

    def test_unknown_emotion_is_rejected(self) -> None:
        errors = row_errors([make_row(emotion="angry")], "T001")
        self.assertTrue(any("unknown emotion" in e for e in errors), errors)

    def test_gendered_row_must_be_m_or_f(self) -> None:
        row = make_row(category="gendered_first_person", speaker_gender_form="neutral")
        errors = row_errors([row], "T001")
        self.assertTrue(any("gendered rows must be m or f" in e for e in errors), errors)

    def test_non_gendered_row_cannot_carry_a_gender_form(self) -> None:
        errors = row_errors([make_row(speaker_gender_form="m")], "T001")
        self.assertTrue(any("only gendered rows may carry" in e for e in errors), errors)

    def test_gender_pair_needs_one_m_and_one_f(self) -> None:
        rows = [
            make_row("G01", "انا تعبان النهارده", category="gendered_first_person",
                     speaker_gender_form="m", notes="pair GEN-P1"),
            make_row("G02", "انا تعبانة النهارده", category="gendered_first_person",
                     speaker_gender_form="m", notes="pair GEN-P1"),
        ]
        errors = check(rows, excluded={})["errors"]
        self.assertTrue(any("GEN-P1" in e and "one m and one f" in e for e in errors), errors)

    def test_identical_text_to_evaluation_sentence_is_rejected(self) -> None:
        errors = row_errors([make_row()], "T001", excluded={"EG01": EGYPTIAN_SENTENCE})
        self.assertTrue(any("identical to evaluation/test sentence EG01" in e for e in errors), errors)

    def test_same_text_twice_is_rejected(self) -> None:
        rows = [make_row("T001"), make_row("T002")]
        errors = check(rows, excluded={})["errors"]
        self.assertTrue(any(e.startswith("T002:") and "same text as T001" in e for e in errors), errors)

    def test_missing_column_makes_the_file_unreadable(self) -> None:
        bad = KIT.parent / "_missing_column_probe.csv"
        try:
            bad.write_text("prompt_id,text\nT001,عايز اروح\n", encoding="utf-8")
            with self.assertRaises(ValueError):
                load(bad)
        finally:
            bad.unlink(missing_ok=True)


class ManifestTemplateTest(unittest.TestCase):
    def test_template_header_contains_every_training_gate_column(self) -> None:
        with MANIFEST_TEMPLATE.open(encoding="utf-8", newline="") as handle:
            header = next(csv.reader(handle))
        required = {"file", "speaker_id", "source_type", "text", "transcript_verified",
                    "license", "consent", "recording_group"}
        self.assertTrue(required <= set(header), required - set(header))

    def test_template_is_accepted_by_the_manifest_loader(self) -> None:
        self.assertEqual(dataset_manifest.load_metadata(MANIFEST_TEMPLATE), {})

    def test_template_has_no_data_rows(self) -> None:
        lines = [line for line in MANIFEST_TEMPLATE.read_text(encoding="utf-8").splitlines() if line.strip()]
        self.assertEqual(len(lines), 1, "the template must contain only the header")


class SpeakerTemplateTest(unittest.TestCase):
    def test_speaker_template_is_valid_json_with_required_fields(self) -> None:
        data = json.loads(SPEAKER_TEMPLATE.read_text(encoding="utf-8"))
        for key in ("speaker_id", "gender_form", "consent_ref", "license", "transcript_verifier",
                    "native_egyptian_arabic_speaker", "is_adult_confirmed"):
            self.assertIn(key, data)

    def test_speaker_template_ships_with_no_personal_data(self) -> None:
        data = json.loads(SPEAKER_TEMPLATE.read_text(encoding="utf-8"))
        self.assertFalse(data["is_adult_confirmed"])
        self.assertEqual(data["speaker_id"], "")
        self.assertEqual(data["consent_ref"], "")
        self.assertEqual(data["license"], "")

    def test_speaker_template_allowed_values_are_the_gate_values(self) -> None:
        data = json.loads(SPEAKER_TEMPLATE.read_text(encoding="utf-8"))
        self.assertEqual(data["gender_form_allowed_values"], ["m", "f"])


class ConsentTemplateTest(unittest.TestCase):
    def test_consent_template_has_every_required_section(self) -> None:
        text = CONSENT_TEMPLATE.read_text(encoding="utf-8")
        for heading in ("## 1. Parties", "## 3. Purpose", "## 5. Licence", "## 6. Privacy and storage",
                        "## 8. Withdrawal and deletion", "## 11. Signatures", "## 12. Checklist"):
            self.assertIn(heading, text)

    def test_consent_template_states_it_is_not_legal_advice_and_needs_review(self) -> None:
        text = CONSENT_TEMPLATE.read_text(encoding="utf-8")
        self.assertIn("Not legal advice", text)
        self.assertIn("reviewed by a qualified lawyer", text)

    def test_consent_template_blocks_synthetic_audio_as_human_data(self) -> None:
        text = CONSENT_TEMPLATE.read_text(encoding="utf-8")
        self.assertIn("Synthetic model output is never eligible", text)


class InstructionsTest(unittest.TestCase):
    def test_instructions_state_the_validator_recording_specs(self) -> None:
        text = INSTRUCTIONS.read_text(encoding="utf-8")
        self.assertIn("16-bit PCM WAV, mono, 24,000 Hz", text)
        self.assertIn("24-bit", text)
        self.assertIn("compressed audio", text)

    def test_instructions_forbid_effects_and_msa_rewrites(self) -> None:
        text = INSTRUCTIONS.read_text(encoding="utf-8")
        self.assertIn("Do not apply noise reduction", text)
        self.assertIn("Do not change the words to Modern Standard Arabic", text)

    def test_instructions_name_the_file_naming_pattern(self) -> None:
        self.assertIn("<speaker_id>_<prompt_id>_t<take>.wav", INSTRUCTIONS.read_text(encoding="utf-8"))

    def test_instructions_point_to_the_real_cli_arguments(self) -> None:
        text = INSTRUCTIONS.read_text(encoding="utf-8")
        self.assertIn("--audio-dir", text)
        self.assertIn("--metadata", text)
        self.assertIn("--out", text)


if __name__ == "__main__":
    unittest.main()
