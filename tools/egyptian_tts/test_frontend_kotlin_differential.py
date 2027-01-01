"""Differential test: frontend_parity.py against the REAL Kotlin frontend (kotlin_oracle.py).

The Kotlin code is compiled from app/src/main and run unmodified. Every comparison is exact.
Skips with a printed reason when no Kotlin compiler is found on the machine.
"""
from __future__ import annotations

import random
import unittest

import frontend_parity as P
from kotlin_oracle import KotlinError, KotlinFrontend

ORACLE_REASON = KotlinFrontend.unavailable_reason()

MSG_EMPTY = "النص فارغ"
MSG_NO_G2P = "G2P عربي مصري غير متاح في هذا البناء"
MSG_ENGLISH = "النطق الإنجليزي (Dizione) غير مربوط بعد بمسار Android"
MSG_UNKNOWN = "فونيمات غير معروفة: "
# Guards added upstream in EgyptianSpeechPipeline.prepare (a5f99e8). Mirrored exactly.
MSG_NO_PHRASES = "النص لا يحتوي كلمات قابلة للنطق"
MSG_EMPTY_IPA_WORD = "G2P العربي لم ينتج نطقًا للكلمة"
MSG_NO_KNOWN_PHONE = "G2P العربي لم ينتج فونيمًا موجودًا في قاموس النموذج"
MSG_NO_PHONES_IN_PHRASE = "لم يتم استخراج فونيمات من الجملة"

EGYPTIAN_WORDS = ["عايز", "أروح", "البيت", "دلوقتي", "ازاي", "كده", "إيه", "ليه", "بتاعي", "فين", "شغل", "مصر",
                  "النهارده", "بيقولوا", "ما", "مش", "قوي", "حاجة", "الحمدلله", "يلا", "ده", "دي", "ثلاثة", "ظهر",
                  "ضيف", "طيب", "صباح", "خالص", "ثاني", "ذهب", "قاعد"]
ARABIC_CHARS = [chr(c) for c in range(0x0621, 0x064B)]
HARAKAT = [chr(c) for c in range(0x064B, 0x0653)]
SPECIAL = ["\u0640", "\u0671", "\u200b", "\u200c", "\u200d", "\ufeff", "\u200e", "\u00a0", "\u2007", "\u202f",
           "\u3000", "\u0085", "\x1c", "\ue0a1", "\ue0a2", "\ue0a3", "\u0300", "\u0303", "\u0329", "\U0001F600",
           "\u02c8", "\u02cc"]
PUNCT = ["'", "\u2019", "\u2018", "-", "&", "+", ".", ",", ":", "?", "!", ";", "\u060c", "\u061f", "\u061b",
         "\u2026", "\u00ab", "\u00bb", "\u201c", "\u201d", "(", ")", "[", "]", "{", "}", "<", ">", "*", "_", "~",
         "`", "|", "/", "\\", '"']
LATIN = list("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ") + list("0123456789")
ALPHABET = ARABIC_CHARS + HARAKAT + SPECIAL + PUNCT + LATIN + [" ", " ", " ", "\t", "\n"]
IPA_PIECES = [
    "ʔ", "a", "ʕ", "aː", "b", "i", "iː", "k", "ˈ", "ˌ", "ː", "n", "m", "s", "ɡ", "ɑ", "ɪ", "ə", "ɐ", "ɚ",
    "ɹ", "ʃ", "θ", "ð", "ŋ", "ɛ", "æ", "ʊ", "ɔ", "ɜː", "eɪ", "aɪ", "tʃ", "dʒ", "n̩", "ħ", "ɣ", "ʒ", "q",
    "x", "Q", "é", "\u0303", "\u0329", "\U0001F600", " ", " ", "\t", "\u00a0", ",", "ɾ", "ʌ",
]
PREF = ["", "و", "ف", "ب", "ك", "ع", "ل", "وب", "فب", "وك", "ول", "وع", "فع", "x"]
ART = ["ال", "لل", "ـ"]


def random_text(rng: random.Random) -> str:
    parts = []
    for _ in range(rng.randint(0, 10)):
        r = rng.random()
        if r < 0.3:
            parts.append(rng.choice(EGYPTIAN_WORDS))
        elif r < 0.55:  # standalone article token, then a word completes it
            parts.append(rng.choice(PREF) + rng.choice(ART) + "ـ" if rng.random() < 0.5
                         else rng.choice(["بـ", "وـ", "فـ", "كـ", "لـ", "والـ", "بالـ", "للـ", "ولـ", "فالـ"]))
        else:
            parts.append("".join(rng.choice(ALPHABET) for _ in range(rng.randint(1, 4))))
        parts.append(rng.choice([" ", " ", "", "  ", "\u00a0", "\n"]))
    return "".join(parts)


def random_ipa(rng: random.Random) -> str:
    return "".join(rng.choice(IPA_PIECES) for _ in range(rng.randint(0, 12)))


def py_prepare(text: str, ipa_runs: list[str]):
    """The Kotlin pipeline, written against frontend_parity's primitives. One G2P call per Arabic run."""
    if all(P._java_char_whitespace(c) for c in text):
        return ("unsupported", MSG_EMPTY)
    queue = list(ipa_runs)
    split = P.split_phrases(text)
    if not split:
        return ("unsupported", MSG_NO_PHRASES)
    phrases = []
    for phrase in split:
        words: list = []
        for run in P.split_runs(phrase.text):
            if run.kind == "ARABIC":
                if not queue:
                    return ("unsupported", MSG_NO_G2P)
                ipa_words = P.tokenize_ipa(queue.pop(0))
                if not ipa_words:
                    return ("unsupported", MSG_EMPTY_IPA_WORD)
                has_known = any(
                    P.SYMBOL_TO_ID.get(phone.symbol) is not None
                    and 12 <= P.SYMBOL_TO_ID[phone.symbol] < len(P.SYMBOLS)
                    for word in ipa_words for phone in word.phones
                )
                if not has_known:
                    return ("unsupported", MSG_NO_KNOWN_PHONE)
                words.extend(ipa_words)
            else:
                return ("unsupported", MSG_ENGLISH)
        if not words:
            return ("unsupported", MSG_NO_PHONES_IN_PHRASE)
        phrases.append(P.PhrasePhones(tuple(words), phrase.punctuation))
    out = P.assemble(phrases)  # may raise ValueError, like the Kotlin require()
    if out.unknown_phones:
        return ("unsupported", MSG_UNKNOWN + " ".join(out.unknown_phones))
    return ("ready", list(out.symbols), list(out.token_ids), list(out.stress_ids), list(out.optional_flags),
            list(out.unknown_phones))


def py_words(ipa: str):
    return [[(p.symbol, p.stress) for p in w.phones] for w in P.tokenize_ipa(ipa)]


def py_runs(text: str):
    return [(("ar" if r.kind == "ARABIC" else "en"), r.text,
             (r.article.prefix, r.article.article) if r.article else None) for r in P.split_runs(text)]


def py_split(text: str):
    return [(p.text, p.punctuation) for p in P.split_phrases(text)]


def kotlin_or_error(fn):
    try:
        return fn()
    except KotlinError as exc:
        return ("KOTLIN_ERROR", exc.kind)


def python_or_error(fn):
    try:
        return fn()
    except ValueError:
        return ("KOTLIN_ERROR", "IllegalArgumentException")


@unittest.skipIf(ORACLE_REASON is not None, f"Kotlin oracle unavailable: {ORACLE_REASON}")
class FrontendAgainstKotlinTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.k = KotlinFrontend()

    @classmethod
    def tearDownClass(cls) -> None:
        cls.k.close()

    def check(self, label, kotlin, python) -> None:
        self.assertEqual(kotlin, python, f"{label}\n  kotlin: {kotlin!r}\n  python: {python!r}")

    def test_inventory_ids_match_kotlin_for_every_phone(self) -> None:
        for symbol in P.SYMBOLS[12:]:
            self.check(f"ipa {symbol}", self.k.tokenize_ipa(symbol), py_words(symbol))

    def test_random_texts_match_kotlin_in_normalize_split_and_runs(self) -> None:
        rng = random.Random(20270101)
        for i in range(2000):
            text = random_text(rng)
            self.check(f"#{i} normalize {text!r}", self.k.normalize(text), P.normalize(text))
            kotlin_split = self.k.split_phrases(text)
            self.check(f"#{i} split {text!r}", kotlin_split, py_split(text))
            for phrase, _ in kotlin_split:
                self.check(f"#{i} runs {phrase!r}", self.k.runs(phrase), py_runs(phrase))

    def test_random_ipa_matches_kotlin(self) -> None:
        rng = random.Random(7331)
        for i in range(2000):
            ipa = random_ipa(rng)
            self.check(f"#{i} ipa {ipa!r}", self.k.tokenize_ipa(ipa), py_words(ipa))

    def test_random_pipeline_matches_kotlin_including_errors(self) -> None:
        rng = random.Random(424242)
        for i in range(1200):
            text = random_text(rng)
            runs = [random_ipa(rng) for _ in range(rng.randint(0, 5))]
            kotlin = kotlin_or_error(lambda: self.k.prepare(text, runs))
            python = python_or_error(lambda: py_prepare(text, runs))
            self.check(f"#{i} prepare {text!r} {runs!r}", kotlin, python)


if __name__ == "__main__":
    unittest.main()
