import random
import re
import unittest
from collections import Counter

from drakllm.tokenizer import BPE, SPECIALS, _SPECIAL_PATTERN, _SPLIT


def naive_reference(texts, vocab_size):
    """Original full-recount BPE retained as a small-test oracle."""
    n_merges = vocab_size - 256 - len(SPECIALS)
    if n_merges < 0:
        raise ValueError("vocab_size too small")
    words = Counter()
    for text in texts:
        for part in _SPECIAL_PATTERN.split(text):
            if part in SPECIALS:
                continue
            for word in _SPLIT.findall(part):
                words[tuple(word.encode("utf-8"))] += 1

    merges = []
    for _ in range(n_merges):
        pairs = Counter()
        for word, frequency in words.items():
            for left, right in zip(word, word[1:]):
                pairs[(left, right)] += frequency
        if not pairs:
            break
        best = max(pairs.items(), key=lambda item: (item[1], -item[0][0], -item[0][1]))[0]
        if pairs[best] < 2:
            break
        new_id = 256 + len(merges)
        merges.append(best)
        updated = {}
        for word, frequency in words.items():
            output = []
            index = 0
            while index < len(word):
                if index + 1 < len(word) and (word[index], word[index + 1]) == best:
                    output.append(new_id)
                    index += 2
                else:
                    output.append(word[index])
                    index += 1
            key = tuple(output)
            updated[key] = updated.get(key, 0) + frequency
        words = updated
    return merges


class IncrementalBPETests(unittest.TestCase):
    def test_matches_naive_reference_on_fixed_edge_cases(self):
        samples = [
            ["abab abab cdcd"] * 5,
            ["aaaaa aaaa", "aaaa aaaaa"],
            ["سلام سلام سلام عليكم عليكم", "ازيك يا صاحبي عامل ايه"],
            ["<|user|>ازيك يا دحروجة؟<|assistant|>أنا بخير.", "<|system|>اتبع التعليمات."],
            ["  leading  spaces\nmultiple\nlines", "emoji 😀 and mixed English 123"],
            ["abcabcabc", "abcabca", "ababcabc"],
            ["<|assistant|>reply <|user|>question <|assistant|>another reply"],
        ]
        for index, texts in enumerate(samples):
            with self.subTest(index=index):
                expected = naive_reference(texts, 320)
                actual = BPE.train(texts, 320).merges
                self.assertEqual(expected, actual)

    def test_matches_naive_reference_on_deterministic_random_corpora(self):
        randomizer = random.Random(20261227)
        alphabet = "abcxyz سلام عليكم دحروجة أحمد 123!?<>|"
        for case in range(100):
            texts = []
            for _ in range(randomizer.randint(1, 7)):
                pieces = [
                    "".join(randomizer.choice(alphabet) for _ in range(randomizer.randint(1, 14)))
                    for _ in range(randomizer.randint(1, 9))
                ]
                texts.append(" ".join(pieces))
            texts.extend([
                "<|user|>ازيك يا صاحبي؟<|assistant|>تمام الحمد لله.",
                "<|system|>رد باللغة العربية.<|user|>ما معنى الصدق؟",
            ])
            vocab_size = randomizer.choice((270, 280, 300, 320, 360))
            with self.subTest(case=case, vocab_size=vocab_size):
                self.assertEqual(
                    naive_reference(texts, vocab_size),
                    BPE.train(texts, vocab_size).merges,
                )

    def test_reserved_chat_markers_remain_dedicated_ids(self):
        tokenizer = BPE.train(
            ["<|user|>سؤال عربي<|assistant|>جواب عربي", "نص عربي عادي"],
            320,
        )
        encoded = tokenizer.encode("<|user|>سؤال عربي<|assistant|>جواب عربي")
        self.assertEqual(encoded[0], tokenizer.special("<|user|>"))
        assistant_id = tokenizer.special("<|assistant|>")
        self.assertIn(assistant_id, encoded)
        self.assertEqual(encoded.count(tokenizer.special("<|user|>")), 1)
        self.assertEqual(encoded.count(assistant_id), 1)
        self.assertEqual(
            tokenizer.decode(encoded),
            "سؤال عربيجواب عربي",
        )

    def test_all_special_tokens_are_reserved_and_roundtrip_safely(self):
        tokenizer = BPE.train(["abc " * 50], 300)
        text = "<pad><bos><eos><|user|><|assistant|><|system|>"
        encoded = tokenizer.encode(text)
        expected = [tokenizer.special(token) for token in SPECIALS]
        self.assertEqual(expected, encoded)
        self.assertEqual("", tokenizer.decode(encoded))

    def test_vocab_size_validation_is_unchanged(self):
        with self.assertRaises(ValueError):
            BPE.train(["Arabic"], 255)


if __name__ == "__main__":
    unittest.main()
