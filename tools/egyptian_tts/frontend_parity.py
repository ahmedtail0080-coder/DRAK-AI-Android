#!/usr/bin/env python3
"""Faithful Python mirror of the pure Kotlin Egyptian text/IPA frontend.

This module deliberately does NOT perform Arabic text-to-IPA (G2P). That is supplied by
an external, pinned pronunciation engine. It mirrors only the Kotlin stages that can be
verified locally: Unicode normalization, phrase splitting, Arabic/English run classification,
IPA phone tokenization, optional English-article phones, and ONNX token assembly.

The 84-symbol inventory is read from EgyptianSymbolInventory.kt; IDs are never hand-copied.
"""
from __future__ import annotations

from dataclasses import dataclass
import ast
from pathlib import Path
import re
import unicodedata
from typing import Sequence

KT_INVENTORY = (Path(__file__).resolve().parents[2]
                / "app/src/main/java/com/drak/ai/voice/egyptian/EgyptianSymbolInventory.kt")
HELD_DOT = "\uE0A1"
HELD_COMMA = "\uE0A2"
HELD_COLON = "\uE0A3"
ASCII_WS = re.compile(r"[ \t\n\x0b\f\r]+")
NUMBER_SEPARATOR = re.compile(r"(?<=[0-9])([.,:])(?=[0-9])")
UNICODE_DIGITS = re.compile(r"[\u0660-\u0669\u06F0-\u06F9]")
ARABIC_LETTER = re.compile(r"[ء-يٱ]")
LATIN_TOKEN = re.compile(r"^[A-Za-z][A-Za-z0-9']*$|^[0-9]+[A-Za-z][A-Za-z0-9']*$")
DIGITS_TOKEN = re.compile(r"^[0-9\uE0A1\uE0A2\uE0A3]+$")
ARTICLE_TOKEN = re.compile(r"^(?:([وف]?[بك]?|[وف]?ع)(ال|لل)ـ|([وف]?[بكل])ـ)$")
PAUSE_GROUP = re.compile(r"([،,.؟?!:;؛…]+)")
ENGLISH_DOT = re.compile(r"(?<=[A-Za-z])\.(?=[A-Za-z])")
LATIN_HYPHEN = re.compile(r"(?<=[A-Za-z0-9])-(?=[A-Za-z0-9])")
DIGIT_ARABIC_BOUNDARY = re.compile(r"(?<=[0-9])(?=[ء-ي])|(?<=[ء-ي])(?=[0-9])")
ANY_HYPHEN = re.compile(r"[ \t\n\x0b\f\r]*-[ \t\n\x0b\f\r]*")
ENGLISH_AND = re.compile(r"(?<=[A-Za-z])[ \t\n\x0b\f\r]*&[ \t\n\x0b\f\r]*(?=[A-Za-z])")
SURROUNDED_PLUS = re.compile(r"(?<=[A-Za-z0-9])[ \t\n\x0b\f\r]*\+[ \t\n\x0b\f\r]*(?=[A-Za-z0-9])")
TRAILING_DOUBLE_PLUS = re.compile(r"(?<=[A-Za-z0-9])\+\+")
TATWEEL_BEFORE_LATIN = re.compile(r"(?<!ال)(?<!لل)ـ(?![ \t\n\x0b\f\r]*[A-Za-z0-9])")
TATWEEL_SPACE = re.compile(r"ـ[ \t\n\x0b\f\r]*")
REMOVE_CHARACTERS = set('"«»“”()[]{}<>*_~\x60|/\\')


def load_symbols(path: Path = KT_INVENTORY) -> list[str]:
    source = path.read_text(encoding="utf-8")
    start_marker = "val symbols: List<String> = listOf("
    end_marker = "private val idBySymbol"
    if start_marker not in source or end_marker not in source:
        raise ValueError(f"cannot locate symbol inventory in {path}")
    block = source[source.index(start_marker):source.index(end_marker)]
    literals = re.findall(r'"((?:[^"\\]|\\.)*)"', block)
    symbols = [ast.literal_eval('"' + value + '"') for value in literals]
    expected_special = ["<pad>", "<bos>", "<eos>", "<sp>", "<unk>"]
    if len(symbols) != 84 or symbols[:5] != expected_special or len(set(symbols)) != 84:
        raise ValueError(f"invalid checkpoint inventory: count={len(symbols)}, first={symbols[:5]}")
    return symbols


SYMBOLS = load_symbols()
SYMBOL_TO_ID = {symbol: index for index, symbol in enumerate(SYMBOLS)}
PHONE_SYMBOLS = sorted(
    SYMBOLS[12:],
    key=lambda symbol: (-len(symbol), -len(symbol.encode("utf-16-le")) // 2),
)
PUNCTUATION = {',': ',', '،': ',', '.': '.', '?': '?', '؟': '?',
               '!': '!', ';': ';', '؛': ';', ':': ':', '…': '…'}
PUNCTUATION_ID = {symbol: SYMBOL_TO_ID[symbol] for symbol in (",", ".", "?", "!", ";", ":", "…")}
STRESS_MARKS = {"ˈ": 1, "ˌ": 2}
SUN_ENGLISH_ONSETS = {"t", "d", "s", "z", "n", "l", "ɹ", "ʃ", "θ", "ð"}
PREFIXES = {
    "و": ("w", "i"), "ف": ("f", "a"), "ب": ("b", "i"),
    "ك": ("k", "a"), "ع": ("ʕ", "a"), "ل": ("l", "i"),
}


@dataclass(frozen=True)
class ArticlePrefix:
    prefix: str
    article: str


@dataclass(frozen=True)
class TextRun:
    kind: str
    text: str
    article: ArticlePrefix | None = None


@dataclass(frozen=True)
class Phrase:
    text: str
    punctuation: str | None = None


@dataclass(frozen=True)
class IpaPhone:
    symbol: str
    stress: int = 0
    optional: bool = False


@dataclass(frozen=True)
class IpaWord:
    phones: tuple[IpaPhone, ...]


@dataclass(frozen=True)
class PhrasePhones:
    words: tuple[IpaWord, ...]
    punctuation: str | None = None


@dataclass(frozen=True)
class FrontendOutput:
    symbols: tuple[str, ...]
    token_ids: tuple[int, ...]
    stress_ids: tuple[int, ...]
    optional_flags: tuple[bool, ...]
    unknown_phones: tuple[str, ...]


def _java_char_whitespace(ch: str) -> bool:
    code = ord(ch)
    category = unicodedata.category(ch)
    return (category in {"Zs", "Zl", "Zp"} or code in range(0x09, 0x0E)
            or code in range(0x1C, 0x20))


def _kotlin_trim(text: str) -> str:
    start, end = 0, len(text)
    while start < end and _java_char_whitespace(text[start]):
        start += 1
    while end > start and _java_char_whitespace(text[end - 1]):
        end -= 1
    return text[start:end]


def normalize(text: str) -> str:
    text = unicodedata.normalize("NFC", text).replace("’", "'").replace("‘", "'")
    text = UNICODE_DIGITS.sub(lambda m: str(unicodedata.digit(m.group(0))), text)
    def hold_separator(match: re.Match[str]) -> str:
        return {".": HELD_DOT, ",": HELD_COMMA, ":": HELD_COLON}[match.group(1)]
    text = NUMBER_SEPARATOR.sub(hold_separator, text)
    text = TATWEEL_BEFORE_LATIN.sub("", text)
    text = TRAILING_DOUBLE_PLUS.sub(" plus plus", text)
    text = SURROUNDED_PLUS.sub(" plus ", text)
    text = ENGLISH_AND.sub(" and ", text).replace("&", " و ")
    text = "".join(" " if ch in REMOVE_CHARACTERS else ch for ch in text)
    text = LATIN_HYPHEN.sub(" ", text)
    text = ANY_HYPHEN.sub(" ", text)
    text = ENGLISH_DOT.sub(" dot ", text)
    text = DIGIT_ARABIC_BOUNDARY.sub(" ", text)
    text = TATWEEL_SPACE.sub("ـ ", text)
    return _kotlin_trim(ASCII_WS.sub(" ", text))


def split_phrases(text: str) -> list[Phrase]:
    normalized = normalize(text)
    if not normalized:
        return []
    chunks: list[str] = []
    cursor = 0
    for match in PAUSE_GROUP.finditer(normalized):
        chunks.append(normalized[cursor:match.start()])
        chunks.append(match.group(0))
        cursor = match.end()
    chunks.append(normalized[cursor:])

    result: list[Phrase] = []
    for index in range(0, len(chunks), 2):
        phrase = _kotlin_trim(chunks[index])
        punctuation_chunk = chunks[index + 1] if index + 1 < len(chunks) else ""
        punctuation = punctuation_chunk[0] if punctuation_chunk else None
        has_arabic = bool(ARABIC_LETTER.search(phrase))
        has_ascii_alnum = any(ch in "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789" for ch in phrase)
        if phrase and (has_arabic or has_ascii_alnum):
            result.append(Phrase(phrase, punctuation))
        elif punctuation is not None and result:
            previous = result[-1]
            result[-1] = Phrase(previous.text, previous.punctuation or punctuation)
    return result


def _restore_number_separators(text: str) -> str:
    return text.replace(HELD_DOT, ".").replace(HELD_COMMA, ",").replace(HELD_COLON, ":")


def split_runs(phrase: str) -> list[TextRun]:
    result: list[TextRun] = []
    normalized = normalize(phrase)
    for original_word in (word for word in ASCII_WS.split(normalized) if word):
        match = ARTICLE_TOKEN.fullmatch(original_word)
        if match:
            prefix = match.group(1) or match.group(3) or ""
            article = match.group(2) or ""
            result.append(TextRun("ARABIC", "", ArticlePrefix(prefix, article)))
            continue
        if LATIN_TOKEN.fullmatch(original_word):
            kind = "ENGLISH"
        elif DIGITS_TOKEN.fullmatch(original_word):
            previous = result[-1] if result else None
            kind = "ENGLISH" if previous and previous.kind == "ENGLISH" and previous.article is None else "ARABIC"
        elif ARABIC_LETTER.search(original_word):
            kind = "ARABIC"
        else:
            continue
        word = _restore_number_separators(original_word)
        if kind == "ENGLISH" and HELD_DOT in original_word:
            word = word.replace(".", " point ")
        last = result[-1] if result else None
        if last is not None and last.text and last.kind == kind:
            result[-1] = TextRun(kind, f"{last.text} {word}", last.article)
        else:
            pending_article = None
            if last is not None and not last.text and last.article is not None:
                pending_article = result.pop().article
            if pending_article is not None and kind != "ENGLISH":
                word = pending_article.prefix + pending_article.article + word
                result.append(TextRun(kind, word))
            else:
                result.append(TextRun(kind, word, pending_article))
    return [run for run in result if run.text]


def _combining_end(word: str, offset: int) -> int:
    end = offset
    while end < len(word) and unicodedata.category(word[end]) in {"Mn", "Mc", "Me"}:
        end += 1
    return end


def tokenize_ipa(ipa: str) -> list[IpaWord]:
    if not any(not _java_char_whitespace(ch) for ch in ipa):
        return []
    result: list[IpaWord] = []
    for word in (part for part in ASCII_WS.split(_kotlin_trim(ipa)) if part):
        phones: list[IpaPhone] = []
        pending_stress = 0
        offset = 0
        while offset < len(word):
            ch = word[offset]
            if ch in STRESS_MARKS:
                pending_stress = STRESS_MARKS[ch]
                offset += 1
                continue
            if ch == "ː":
                previous = phones[-1] if phones else None
                previous_id = SYMBOL_TO_ID.get(previous.symbol) if previous else None
                if previous is not None and previous_id is not None and 12 <= previous_id <= 43:
                    phones.append(IpaPhone(previous.symbol, stress=0, optional=previous.optional))
                offset += 1
                continue
            matched = next((symbol for symbol in PHONE_SYMBOLS if word.startswith(symbol, offset)), None)
            if matched is not None:
                base_end = offset + len(matched)
                marked_end = _combining_end(word, base_end)
                if marked_end > base_end:
                    phones.append(IpaPhone(word[offset:marked_end]))
                    offset = marked_end
                    continue
                phone_id = SYMBOL_TO_ID.get(matched)
                stress = pending_stress if phone_id is not None and 44 <= phone_id <= 83 else 0
                if phone_id is not None and 44 <= phone_id <= 83:
                    pending_stress = 0
                phones.append(IpaPhone(matched, stress=stress))
                offset = base_end
            else:
                end = _combining_end(word, offset + 1)
                phones.append(IpaPhone(word[offset:end]))
                offset = end
        if phones:
            result.append(IpaWord(tuple(phones)))
    return result


def english_article_phones(article: ArticlePrefix, first_phone: str, phrase_initial: bool) -> list[IpaPhone]:
    result: list[IpaPhone] = []
    for character in article.prefix:
        if character not in PREFIXES:
            raise ValueError(f"Unsupported Egyptian article prefix: {character}")
        result.extend(IpaPhone(symbol) for symbol in PREFIXES[character])
    if article.article == "لل":
        result.extend((IpaPhone("l"), IpaPhone("i")))
    elif article.article == "":
        return result
    elif article.article == "ال":
        if not article.prefix:
            if phrase_initial:
                result.extend((IpaPhone("ʔ", optional=True), IpaPhone("i")))
            else:
                result.append(IpaPhone("i", optional=True))
    else:
        raise ValueError(f"Unsupported Egyptian article form: {article.article}")
    result.append(IpaPhone(first_phone if first_phone in SUN_ENGLISH_ONSETS else "l"))
    return result


def assemble(phrases: Sequence[PhrasePhones]) -> FrontendOutput:
    symbols = ["<bos>"]
    token_ids = [1]
    stress_ids = [0]
    optional_flags = [False]
    unknown: list[str] = []
    has_known_phone = False

    def add(symbol: str, stress: int = 0, optional: bool = False) -> None:
        nonlocal has_known_phone
        symbol_id = SYMBOL_TO_ID.get(symbol)
        safe_id = 4 if symbol_id is None else symbol_id
        if symbol_id is None:
            unknown.append(symbol)
        if 12 <= safe_id < 84:
            has_known_phone = True
        symbols.append(symbol if symbol_id is not None else "<unk>")
        token_ids.append(safe_id)
        stress_ids.append(stress)
        optional_flags.append(optional)

    def boundary_or_punctuation(last_id: int) -> bool:
        return last_id == 1 or 5 <= last_id <= 11

    for phrase in phrases:
        for word in phrase.words:
            if not word.phones:
                continue
            if not boundary_or_punctuation(token_ids[-1]):
                add("<sp>")
            for phone in word.phones:
                if phone.stress not in (0, 1, 2):
                    raise ValueError("Stress must be 0, 1 or 2")
                add(phone.symbol, phone.stress, phone.optional)
        if phrase.punctuation and not boundary_or_punctuation(token_ids[-1]):
            add(PUNCTUATION.get(phrase.punctuation, ","))
    if not has_known_phone:
        raise ValueError("Egyptian frontend produced no known phoneme")
    add("<eos>")
    return FrontendOutput(tuple(symbols), tuple(token_ids), tuple(stress_ids), tuple(optional_flags), tuple(unknown))


def assemble_ipa_runs(runs: Sequence[tuple[str, str | None]]) -> FrontendOutput:
    phrases = [PhrasePhones(tuple(tokenize_ipa(ipa)), punctuation) for ipa, punctuation in runs]
    return assemble(phrases)
