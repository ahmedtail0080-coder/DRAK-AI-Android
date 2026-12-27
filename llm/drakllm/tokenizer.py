"""Byte-level BPE trained from the project's own corpus (no borrowed vocabulary or merges)."""
import json, re
from collections import Counter

SPECIALS = ["<pad>", "<bos>", "<eos>", "<|user|>", "<|assistant|>", "<|system|>"]
_SPECIAL_PATTERN = re.compile("(" + "|".join(re.escape(token) for token in SPECIALS) + ")")
_SPLIT = re.compile(r" ?[^\s]+|\s+", re.UNICODE)


class BPE:
    def __init__(self, merges=None):
        self.merges = [tuple(m) for m in (merges or [])]
        self.rank = {m: i for i, m in enumerate(self.merges)}
        self._cache = {}

    @property
    def vocab_size(self):
        return 256 + len(self.merges) + len(SPECIALS)

    def special(self, name):
        return 256 + len(self.merges) + SPECIALS.index(name)

    @staticmethod
    def train(texts, vocab_size):
        """Incremental byte-BPE with exact naive-trainer tie-breaking and reserved chat tokens."""
        n_merges = vocab_size - 256 - len(SPECIALS)
        if n_merges < 0:
            raise ValueError("vocab_size too small")

        # Keep exactly the original preprocessing semantics: reserved control tokens are
        # removed from the merge corpus and are emitted as dedicated IDs by encode().
        counts = Counter()
        for text in texts:
            for part in _SPECIAL_PATTERN.split(text):
                if part in SPECIALS:
                    continue
                for word in _SPLIT.findall(part):
                    counts[tuple(word.encode("utf-8"))] += 1

        # Store each unique initial byte sequence separately with its frequency.
        # Keeping separate rows (rather than repeatedly merging a dict) is equivalent:
        # pair counts are frequency-weighted and tie-breaking only depends on byte IDs.
        words = [list(word) for word in counts]
        frequencies = list(counts.values())
        pair_counts = {}
        pair_words = {}
        for index, word in enumerate(words):
            for pair in zip(word, word[1:]):
                pair_counts[pair] = pair_counts.get(pair, 0) + frequencies[index]
                pair_words.setdefault(pair, set()).add(index)

        merges = []
        for _ in range(n_merges):
            if not pair_counts:
                break
            best = max(
                pair_counts.items(),
                key=lambda item: (item[1], -item[0][0], -item[0][1]),
            )[0]
            if pair_counts[best] < 2:
                break

            new_token_id = 256 + len(merges)
            merges.append(best)

            # Only rows containing the selected pair can change. Remove their old
            # pair contributions and membership before adding the merged row's pairs.
            for index in list(pair_words.get(best, ())):
                word = words[index]
                frequency = frequencies[index]

                for pair in zip(word, word[1:]):
                    remaining = pair_counts[pair] - frequency
                    if remaining <= 0:
                        pair_counts.pop(pair, None)
                    else:
                        pair_counts[pair] = remaining
                    members = pair_words.get(pair)
                    if members is not None:
                        members.discard(index)
                        if not members:
                            pair_words.pop(pair, None)

                merged = []
                position = 0
                while position < len(word):
                    if (
                        position + 1 < len(word)
                        and word[position] == best[0]
                        and word[position + 1] == best[1]
                    ):
                        merged.append(new_token_id)
                        position += 2
                    else:
                        merged.append(word[position])
                        position += 1
                words[index] = merged

                for pair in zip(merged, merged[1:]):
                    pair_counts[pair] = pair_counts.get(pair, 0) + frequency
                    pair_words.setdefault(pair, set()).add(index)

            # Every row which contained best was updated, so the selected pair is gone.
            pair_words.pop(best, None)
            pair_counts.pop(best, None)

        return BPE(merges)

    def _word(self, w):
        if w in self._cache:
            return self._cache[w]
        ids = list(w.encode("utf-8"))
        while len(ids) > 1:
            best, bi = None, -1
            for i in range(len(ids) - 1):
                r = self.rank.get((ids[i], ids[i + 1]))
                if r is not None and (best is None or r < best):
                    best, bi = r, i
            if best is None:
                break
            ids[bi:bi + 2] = [256 + best]
        self._cache[w] = ids
        return ids

    def encode(self, text, bos=False, eos=False):
        out = [self.special("<bos>")] if bos else []
        for part in _SPECIAL_PATTERN.split(text):
            if not part:
                continue
            if part in SPECIALS:
                out.append(self.special(part))
                continue
            for w in _SPLIT.findall(part):
                out.extend(self._word(w))
        if eos:
            out.append(self.special("<eos>"))
        return out

    def _bytes(self, i):
        if i < 256:
            return bytes([i])
        j = i - 256
        if j < len(self.merges):
            a, b = self.merges[j]
            return self._bytes(a) + self._bytes(b)
        return b""  # special tokens decode to nothing

    def decode(self, ids):
        return b"".join(self._bytes(i) for i in ids).decode("utf-8", errors="replace")

    def save(self, path):
        with open(path, "w") as f:
            json.dump({"type": "byte-bpe", "merges": self.merges, "specials": SPECIALS}, f)

    @staticmethod
    def load(path):
        with open(path) as f:
            return BPE(json.load(f)["merges"])
