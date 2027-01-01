#!/usr/bin/env python3
"""Regression tests for the Python mirror of EgyptianTextFrontend.kt."""
import unittest

import frontend_parity as f


class NormalizeTests(unittest.TestCase):
    def test_unicode_digit_and_number_separator_normalization(self):
        self.assertEqual(f.normalize("السعر ١٢٫٥"), "السعر 12٫5")
        self.assertEqual(f.normalize("١٢.٥"), "12\ue0a15")
        self.assertEqual(f.normalize("۲۰۲۷"), "2027")

    def test_quote_and_punctuation_normalization(self):
        self.assertEqual(f.normalize("‘أهلاً’ & ‘Hi’"), "'أهلاً' و 'Hi'")
        self.assertEqual(f.normalize("A&B"), "A and B")

    def test_hyphen_and_english_dot(self):
        self.assertEqual(f.normalize("Wi-Fi"), "Wi Fi")
        self.assertEqual(f.normalize("example.com"), "example dot com")

    def test_kotlin_trim_and_ascii_regex_whitespace_are_distinct(self):
        self.assertEqual(f.normalize("\u00a0سلام\u00a0"), "سلام")
        # NBSP is not matched by Java Pattern's default \s, so it stays inside one run.
        runs = f.split_runs("سلام\u00a0عليكم")
        self.assertEqual(len(runs), 1)
        self.assertEqual(runs[0].text, "سلام\u00a0عليكم")

    def test_tatweel_rules(self):
        self.assertEqual(f.normalize("الـ كتاب"), "الـ كتاب")
        self.assertEqual(f.normalize("كتـاب"), "كتاب")


class PhraseAndRunTests(unittest.TestCase):
    def test_phrase_split_and_arabic_punctuation(self):
        phrases = f.split_phrases("أهلاً، عامل إيه؟ تمام!")
        self.assertEqual([(p.text, p.punctuation) for p in phrases], [
            ("أهلاً", "،"), ("عامل إيه", "؟"), ("تمام", "!")])

    def test_adjacent_same_kind_runs_merge(self):
        runs = f.split_runs("أهلاً يا صاحبي")
        self.assertEqual([(r.kind, r.text) for r in runs], [("ARABIC", "أهلاً يا صاحبي")])

    def test_english_runs_and_digits(self):
        runs = f.split_runs("افتح ChatGPT 42 وبعدين اقفل")
        self.assertEqual([(r.kind, r.text) for r in runs], [
            ("ARABIC", "افتح"), ("ENGLISH", "ChatGPT 42"), ("ARABIC", "وبعدين اقفل")])

    def test_article_before_english_is_preserved(self):
        runs = f.split_runs("والـ ChatGPT")
        self.assertEqual(len(runs), 1)
        self.assertEqual(runs[0].kind, "ENGLISH")
        self.assertEqual(runs[0].article, f.ArticlePrefix("و", "ال"))

    def test_article_before_arabic_merges(self):
        runs = f.split_runs("والـ كتاب")
        self.assertEqual([(r.kind, r.text) for r in runs], [("ARABIC", "والكتاب")])

    def test_tatweel_article_prefix_matches_kotlin_exactly(self):
        # Kotlin's second article branch is ([وف]?[بكل])ـ:
        # ب/ك/ل are required; و/ف are optional prefixes, not standalone forms.
        for token in ("بـ", "كـ", "لـ", "وبـ", "وكـ", "ولـ", "فبـ", "فكـ", "فلـ"):
            with self.subTest(token=token):
                runs = f.split_runs(token + "كتاب")
                self.assertEqual([(r.kind, r.text) for r in runs], [("ARABIC", token[0:-1] + "كتاب")])

        # Standalone وـ and فـ are not article tokens. Normalization removes
        # their non-article tatweel before run classification, matching Kotlin.
        self.assertEqual(f.normalize("مصر وـ"), "مصر و")
        self.assertEqual(f.normalize("مصر فـ"), "مصر ف")
        runs = f.split_runs("مصر وـ")
        self.assertEqual([(r.kind, r.text) for r in runs], [("ARABIC", "مصر و")])
        runs = f.split_runs("مصر فـ")
        self.assertEqual([(r.kind, r.text) for r in runs], [("ARABIC", "مصر ف")])



class IpaTokenizerTests(unittest.TestCase):
    def test_inventory_is_append_only_84(self):
        self.assertEqual(len(f.SYMBOLS), 84)
        self.assertEqual(f.SYMBOL_TO_ID["<bos>"], 1)
        self.assertEqual(f.SYMBOL_TO_ID["<eos>"], 2)

    def test_longest_match_and_stress(self):
        words = f.tokenize_ipa("ˈtʃaː ˌdʒiː")
        self.assertEqual([[p.symbol for p in w.phones] for w in words], [["tʃ", "aː"], ["dʒ", "iː"]])
        self.assertEqual([[p.stress for p in w.phones] for w in words], [[0, 1], [0, 2]])

    def test_consonant_length_is_gemination(self):
        words = f.tokenize_ipa("s̩a")
        self.assertEqual(words[0].phones[0].symbol, "s̩")
        words = f.tokenize_ipa("sːaː")
        self.assertEqual([p.symbol for p in words[0].phones], ["s", "s", "aː"])

    def test_unknown_base_keeps_combining_mark(self):
        words = f.tokenize_ipa("ɕ̩a")
        self.assertEqual(words[0].phones[0].symbol, "ɕ̩")
        self.assertEqual(words[0].phones[1].symbol, "a")

    def test_pending_stress_applies_to_next_vowel_only(self):
        words = f.tokenize_ipa("ˈbta")
        self.assertEqual([(p.symbol, p.stress) for p in words[0].phones], [("b", 0), ("t", 0), ("a", 1)])

    def test_empty_and_whitespace_ipa(self):
        self.assertEqual(f.tokenize_ipa(" \t\n\u00a0"), [])


class AssemblyTests(unittest.TestCase):
    def test_assemble_matches_checkpoint_ids_and_stress(self):
        phrases = [f.PhrasePhones(tuple(f.tokenize_ipa("ˈsalaːm")), "؟")]
        out = f.assemble(phrases)
        self.assertEqual(out.token_ids[0], 1)
        self.assertEqual(out.token_ids[-1], 2)
        self.assertEqual(len(out.token_ids), len(out.stress_ids))
        self.assertEqual(out.stress_ids[out.token_ids.index(f.SYMBOL_TO_ID["a"])], 1)
        self.assertEqual(out.token_ids[-2], f.SYMBOL_TO_ID["?"])
        self.assertFalse(out.unknown_phones)

    def test_unknown_phone_becomes_unk_and_is_reported(self):
        out = f.assemble([f.PhrasePhones((f.IpaWord((f.IpaPhone("ɕ"), f.IpaPhone("a"))),))])
        self.assertIn("ɕ", out.unknown_phones)
        self.assertEqual(out.token_ids[1], 4)

    def test_no_known_phone_fails_like_kotlin(self):
        with self.assertRaisesRegex(ValueError, "no known phoneme"):
            f.assemble([f.PhrasePhones((f.IpaWord((f.IpaPhone("ɕ"),)),))])

    def test_article_phone_generation(self):
        article = f.ArticlePrefix("و", "ال")
        phones = f.english_article_phones(article, "t", True)
        self.assertEqual([(p.symbol, p.optional) for p in phones], [
            ("w", False), ("i", False), ("t", False)])


if __name__ == "__main__":
    unittest.main()


class FrontendStageGoldenTests(unittest.TestCase):
    """Check the Python port against the checked-in 30-case upstream-generated vectors."""

    @classmethod
    def setUpClass(cls):
        import base64
        import gzip
        from pathlib import Path
        cls.resource = (Path(__file__).resolve().parents[2]
                        / "app/src/test/resources/egyptian_frontend_stages_golden.tsv.gz.b64")
        if not cls.resource.is_file():
            raise unittest.SkipTest("repository frontend-stage golden fixture is not mounted")
        raw = gzip.decompress(base64.b64decode(cls.resource.read_bytes())).decode("utf-8")
        cls.rows = [line.split("\t") for line in raw.splitlines()
                    if line and not line.startswith("#")]

    @staticmethod
    def _decode(value):
        import base64
        return base64.urlsafe_b64decode(value + "=" * (-len(value) % 4)).decode("utf-8")

    def test_all_30_normalize_split_and_run_vectors(self):
        self.assertEqual(len(self.rows), 30)
        observed_phrases = observed_runs = 0
        import base64
        def encode(value):
            return base64.urlsafe_b64encode(value.encode("utf-8")).decode("ascii").rstrip("=")

        for case_id, original_b64, normalized_b64, encoded_phrases in self.rows:
            original = self._decode(original_b64)
            expected_normalized = self._decode(normalized_b64)
            self.assertEqual(f.normalize(original), expected_normalized, case_id)
            phrases = f.split_phrases(original)
            encoded = []
            for phrase in phrases:
                runs = f.split_runs(phrase.text)
                run_values = []
                for run in runs:
                    kind = "ar" if run.kind == "ARABIC" else "en"
                    if run.article is None:
                        prefix = article = "-"
                    else:
                        prefix = encode(run.article.prefix)
                        article = encode(run.article.article)
                    run_values.append("~".join((kind, encode(run.text), prefix, article)))
                encoded.append("^".join((
                    encode(phrase.text),
                    encode(phrase.punctuation) if phrase.punctuation else "-",
                    ",".join(run_values),
                )))
                observed_phrases += 1
                observed_runs += len(runs)
            self.assertEqual(";".join(encoded), encoded_phrases, case_id)
        self.assertEqual(observed_phrases, 43)
        self.assertEqual(observed_runs, 58)


class OwnerReferenceTests(unittest.TestCase):
    """Check complete Arabic-only owner reference sentences against token IDs and stress."""

    @classmethod
    def setUpClass(cls):
        import json
        from pathlib import Path
        cls.path = (Path(__file__).resolve().parents[2]
                    / "app/src/test/resources/egyptian_owner_sentences_reference_lexicon_on.json")
        if not cls.path.is_file():
            raise unittest.SkipTest("repository owner-reference fixture is not mounted")
        cls.data = json.loads(cls.path.read_text(encoding="utf-8"))
        if not any(item.get("ipa_runs") for item in cls.data.get("sentences", [])):
            raise unittest.SkipTest("owner IPA vectors are not present in the local fixture")

    def test_arabic_only_owner_sentences_match_full_token_and_stress_fixture(self):
        from frontend_parity import PhrasePhones, assemble, tokenize_ipa
        checked = 0
        for sentence in self.data.get("sentences", []):
            phrases = f.split_phrases(sentence["text"])
            run_queue = list(sentence.get("ipa_runs", []))
            if any(run.kind != "ARABIC" for phrase in phrases for run in f.split_runs(phrase.text)):
                continue
            actual_phrases = []
            for phrase in phrases:
                runs = f.split_runs(phrase.text)
                words = []
                for _run in runs:
                    if not run_queue:
                        self.fail(f"{sentence['id']}: missing reference IPA run")
                    words.extend(tokenize_ipa(run_queue.pop(0)))
                actual_phrases.append(PhrasePhones(tuple(words), phrase.punctuation))
            self.assertFalse(run_queue, f"{sentence['id']}: unused reference IPA runs")
            output = assemble(actual_phrases)
            self.assertEqual(list(output.symbols), sentence["symbols"], sentence["id"])
            self.assertEqual(list(output.token_ids), sentence["ids"], sentence["id"])
            self.assertEqual(list(output.stress_ids), sentence["stress"], sentence["id"])
            self.assertEqual([int(value) for value in output.optional_flags], sentence["optional"], sentence["id"])
            checked += 1
        self.assertGreaterEqual(checked, 1)
