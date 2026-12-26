"""Byte-level BPE trained from the project's own corpus (no borrowed vocabulary or merges)."""
import json, re
from collections import Counter

SPECIALS = ["<pad>", "<bos>", "<eos>", "<|user|>", "<|assistant|>", "<|system|>"]
_SPECIAL_PATTERN = re.compile("(" + "|".join(re.escape(token) for token in SPECIALS) + ")")
_SPLIT = re.compile(r" ?[^\s]+|\s+", re.UNICODE)


def escape_control_tokens(text: str) -> str:
    """Keep user/dataset text from injecting tokenizer control-token IDs."""
    for token in SPECIALS:
        text = text.replace(token, token.replace("<", "&lt;").replace(">", "&gt;"))
    return text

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
        n_merges = vocab_size - 256 - len(SPECIALS)
        if n_merges < 0:
            raise ValueError("vocab_size too small")
        words = Counter()
        for t in texts:
            for part in _SPECIAL_PATTERN.split(t):
                if part in SPECIALS:
                    continue  # reserved control tokens never become ordinary BPE byte merges
                for w in _SPLIT.findall(part):
                    words[tuple(w.encode("utf-8"))] += 1
        words = {k: v for k, v in words.items()}
        merges = []
        for i in range(n_merges):
            pairs = Counter()
            for w, c in words.items():
                for a, b in zip(w, w[1:]):
                    pairs[(a, b)] += c
            if not pairs:
                break
            best = max(pairs.items(), key=lambda kv: (kv[1], -kv[0][0], -kv[0][1]))[0]
            if pairs[best] < 2:
                break
            new = 256 + len(merges)
            merges.append(best)
            nw = {}
            for w, c in words.items():
                out, j = [], 0
                while j < len(w):
                    if j + 1 < len(w) and (w[j], w[j + 1]) == best:
                        out.append(new); j += 2
                    else:
                        out.append(w[j]); j += 1
                nw[tuple(out)] = nw.get(tuple(out), 0) + c
            words = nw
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
