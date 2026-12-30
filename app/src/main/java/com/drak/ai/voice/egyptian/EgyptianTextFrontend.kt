package com.drak.ai.voice.egyptian

import java.text.Normalizer

enum class EgyptianRunKind { ARABIC, ENGLISH }

data class EgyptianArticlePrefix(val prefix: String, val article: String)
data class EgyptianTextRun(val kind: EgyptianRunKind, val text: String, val article: EgyptianArticlePrefix? = null)
data class EgyptianPhrase(val text: String, val punctuation: Char? = null)
data class EgyptianIpaPhone(val symbol: String, val stress: Int = 0, val optional: Boolean = false)
data class EgyptianIpaWord(val phones: List<EgyptianIpaPhone>)
data class EgyptianPhrasePhones(val words: List<EgyptianIpaWord>, val punctuation: Char? = null)
data class EgyptianFrontendOutput(
    val symbols: List<String>,
    val tokenIds: List<Long>,
    val stressIds: List<Long>,
    val optionalFlags: List<Boolean>,
    val unknownPhones: List<String>,
)

/**
 * Pure Kotlin primitives ported from the pinned arzcs-1 source.
 *
 * Arabic G2P still requires the matching GPL-3.0 Cairene eSpeak-NG fork.
 * English G2P still requires Dizione and its data. Contextual gender, lexicon
 * and sandhi are not implemented here yet.
 *
 * Source revision: 608ae27657690b44f18559a44f68b743e7c5604e
 * Source file: code/tiny_voca/text.py
 */
object EgyptianTextFrontend {
    private const val HELD_DOT = '\uE0A1'
    private const val HELD_COMMA = '\uE0A2'
    private const val HELD_COLON = '\uE0A3'

    private val numberSeparator = Regex("(?<=\\d)([.,:])(?=\\d)")
    private val unicodeDigits = Regex("[\\u0660-\\u0669\\u06F0-\\u06F9]")
    private val arabicLetter = Regex("[ء-يٱ]")
    private val latinToken = Regex("^[A-Za-z][A-Za-z0-9']*$|^[0-9]+[A-Za-z][A-Za-z0-9']*$")
    private val digitsToken = Regex("^[0-9\\uE0A1\\uE0A2\\uE0A3]+$")
    private val articleToken = Regex("^(?:([وف]?[بك]?|[وف]?ع)(ال|لل)ـ|([وف]?[بكل])ـ)$")
    private val pauseGroup = Regex("([،,.؟?!:;؛…]+)")
    private val whitespace = Regex("\\s+")
    private val englishDot = Regex("(?<=[A-Za-z])\\.(?=[A-Za-z])")
    private val latinHyphen = Regex("(?<=[A-Za-z0-9])-(?=[A-Za-z0-9])")
    private val digitArabicBoundary = Regex("(?<=[0-9])(?=[ء-ي])|(?<=[ء-ي])(?=[0-9])")
    private val removeCharacters = Regex("""["«»“”()\[\]{}<>*_~\x60|/\\]""")
    private val anyHyphen = Regex("\\s*-\\s*")
    private val englishAnd = Regex("(?<=[A-Za-z])\\s*&\\s*(?=[A-Za-z])")
    private val surroundedPlus = Regex("(?<=[A-Za-z0-9])\\s*\\+\\s*(?=[A-Za-z0-9])")
    private val trailingDoublePlus = Regex("(?<=[A-Za-z0-9])\\+\\+")

    private val stressMarks = mapOf("ˈ" to 1, "ˌ" to 2)
    /**
     * IPA can contain one-symbol phones made from multiple Unicode code points
     * (for example tʃ, eɪ, ɑːɹ and n̩). Match the longest checkpoint symbol first.
     */
    private val phoneSymbolsByLongestMatch = EgyptianSymbolInventory.symbols
        .drop(12)
        .sortedWith(
            compareByDescending<String> { it.codePointCount(0, it.length) }
                .thenByDescending { it.length },
        )

    private fun consumeCombiningMarks(value: String, start: Int): Int {
        var end = start
        while (end < value.length) {
            val codePoint = value.codePointAt(end)
            val type = Character.getType(codePoint)
            val isCombining = type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.COMBINING_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt()
            if (!isCombining) break
            end += Character.charCount(codePoint)
        }
        return end
    }
    private val sunEnglishOnsets = setOf("t", "d", "s", "z", "n", "l", "ɹ", "ʃ", "θ", "ð")

    private val prefixes = mapOf(
        'و' to listOf("w", "i"),
        'ف' to listOf("f", "a"),
        'ب' to listOf("b", "i"),
        'ك' to listOf("k", "a"),
        'ع' to listOf("ʕ", "a"),
        'ل' to listOf("l", "i"),
    )

    private val punctuationIds = mapOf(
        ',' to ",", '،' to ",", '.' to ".", '?' to "?", '؟' to "?",
        '!' to "!", ';' to ";", '؛' to ";", ':' to ":", '…' to "…",
    )

    fun normalize(input: String): String {
        var text = Normalizer.normalize(input, Normalizer.Form.NFC)
            .replace('’', '\'')
            .replace('‘', '\'')

        // The pinned arzcs-1 splitter accepts ASCII digits only. Convert both
        // Arabic-Indic and Eastern Arabic/Persian digits before run detection.
        text = unicodeDigits.replace(text) { match ->
            Character.digit(match.value.single(), 10).toString()
        }

        text = numberSeparator.replace(text) { match ->
            when (match.value.single()) {
                '.' -> HELD_DOT.toString()
                ',' -> HELD_COMMA.toString()
                ':' -> HELD_COLON.toString()
                else -> match.value
            }
        }
        text = Regex("(?<!ال)(?<!لل)ـ(?!\\s*[A-Za-z0-9])").replace(text, "")
        text = trailingDoublePlus.replace(text, " plus plus")
        text = surroundedPlus.replace(text, " plus ")
        text = englishAnd.replace(text, " and ").replace("&", " و ")
        text = removeCharacters.replace(text, " ")
        text = latinHyphen.replace(text, " ")
        text = anyHyphen.replace(text, " ")
        text = englishDot.replace(text, " dot ")
        text = digitArabicBoundary.replace(text, " ")
        text = Regex("ـ\\s*").replace(text, "ـ ")
        return whitespace.replace(text, " ").trim()
    }

    fun splitPhrases(input: String): List<EgyptianPhrase> {
        val text = normalize(input)
        if (text.isEmpty()) return emptyList()

        val chunks = mutableListOf<String>()
        var cursor = 0
        pauseGroup.findAll(text).forEach { match ->
            chunks += text.substring(cursor, match.range.first)
            chunks += match.value
            cursor = match.range.last + 1
        }
        chunks += text.substring(cursor)

        val result = mutableListOf<EgyptianPhrase>()
        var index = 0
        while (index < chunks.size) {
            val phrase = chunks[index].trim()
            val punctuation = chunks.getOrNull(index + 1)?.firstOrNull()
            val hasArabic = arabicLetter.containsMatchIn(phrase)
            val hasAsciiAlphanumeric = phrase.any {
                it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9'
            }
            when {
                phrase.isNotEmpty() && (hasArabic || hasAsciiAlphanumeric) ->
                    result += EgyptianPhrase(phrase, punctuation)
                punctuation != null && result.isNotEmpty() -> {
                    val last = result.last()
                    result[result.lastIndex] = last.copy(punctuation = last.punctuation ?: punctuation)
                }
            }
            index += 2
        }
        return result
    }

    fun runs(phrase: String): List<EgyptianTextRun> {
        val result = mutableListOf<EgyptianTextRun>()
        val normalizedPhrase = normalize(phrase)
        for (originalWord in normalizedPhrase.split(whitespace).filter { it.isNotEmpty() }) {
            val articleMatch = articleToken.matchEntire(originalWord)
            if (articleMatch != null) {
                val prefix = articleMatch.groupValues[1].ifEmpty { articleMatch.groupValues[3] }
                val article = articleMatch.groupValues[2]
                result += EgyptianTextRun(
                    kind = EgyptianRunKind.ARABIC,
                    text = "",
                    article = EgyptianArticlePrefix(prefix, article),
                )
                continue
            }

            val kind = when {
                latinToken.matches(originalWord) -> EgyptianRunKind.ENGLISH
                digitsToken.matches(originalWord) -> {
                    val previous = result.lastOrNull()
                    if (previous?.kind == EgyptianRunKind.ENGLISH && previous.article == null) {
                        EgyptianRunKind.ENGLISH
                    } else {
                        EgyptianRunKind.ARABIC
                    }
                }
                arabicLetter.containsMatchIn(originalWord) -> EgyptianRunKind.ARABIC
                else -> continue
            }

            var word = restoreNumberSeparators(originalWord)
            if (kind == EgyptianRunKind.ENGLISH && originalWord.contains(HELD_DOT)) {
                word = word.replace(".", " point ")
            }

            val last = result.lastOrNull()
            if (last != null && last.article == null && last.text.isNotEmpty() && last.kind == kind) {
                result[result.lastIndex] = last.copy(text = "${last.text} $word")
            } else {
                val pendingArticle = if (last != null && last.text.isEmpty() && last.article != null) {
                    result.removeAt(result.lastIndex).article
                } else null

                if (pendingArticle != null && kind != EgyptianRunKind.ENGLISH) {
                    word = pendingArticle.prefix + pendingArticle.article + word
                    result += EgyptianTextRun(kind, word)
                } else {
                    result += EgyptianTextRun(kind, word, pendingArticle)
                }
            }
        }
        return result.filter { it.text.isNotEmpty() }
    }

    private fun restoreNumberSeparators(input: String): String =
        input.replace(HELD_DOT, '.')
            .replace(HELD_COMMA, ',')
            .replace(HELD_COLON, ':')

    fun tokenizeIpa(ipa: String): List<EgyptianIpaWord> {
        if (ipa.isBlank()) return emptyList()
        val result = mutableListOf<EgyptianIpaWord>()
        for (word in whitespace.split(ipa.trim()).filter { it.isNotEmpty() }) {
            val phones = mutableListOf<EgyptianIpaPhone>()
            var pendingStress = 0
            var offset = 0

            while (offset < word.length) {
                when {
                    word.startsWith("ˈ", offset) -> {
                        pendingStress = stressMarks.getValue("ˈ")
                        offset += "ˈ".length
                        continue
                    }
                    word.startsWith("ˌ", offset) -> {
                        pendingStress = stressMarks.getValue("ˌ")
                        offset += "ˌ".length
                        continue
                    }
                    word.startsWith("ː", offset) -> {
                        // The checkpoint stores long vowels as one symbol (aː, iː, ...).
                        // A separate length mark after a consonant means gemination.
                        val previous = phones.lastOrNull()
                        val previousId = previous?.symbol?.let(EgyptianSymbolInventory::idOf)
                        if (previous != null && previousId != null &&
                            EgyptianSymbolInventory.isConsonantId(previousId)
                        ) {
                            phones += previous.copy(stress = 0)
                        }
                        offset += "ː".length
                        continue
                    }
                }

                val matched = phoneSymbolsByLongestMatch.firstOrNull { candidate ->
                    word.startsWith(candidate, offset)
                }

                if (matched != null) {
                    val baseEnd = offset + matched.length
                    val endWithMarks = consumeCombiningMarks(word, baseEnd)
                    if (endWithMarks > baseEnd) {
                        // A diacritic not present in the pinned inventory changes the
                        // phone: keep it together as one explicit unknown, not a known
                        // base phone followed by a silently detached mark.
                        phones += EgyptianIpaPhone(word.substring(offset, endWithMarks))
                        offset = endWithMarks
                        continue
                    }

                    val id = EgyptianSymbolInventory.idOf(matched)
                    val stress = if (id != null && EgyptianSymbolInventory.isVowelId(id)) {
                        pendingStress.also { pendingStress = 0 }
                    } else {
                        0
                    }
                    phones += EgyptianIpaPhone(matched, stress = stress)
                    offset = baseEnd
                } else {
                    // Preserve an unknown IPA base and any following Unicode combining
                    // marks as one item so assemble() can report one meaningful <unk>.
                    val codePoint = word.codePointAt(offset)
                    val baseEnd = offset + Character.charCount(codePoint)
                    val endWithMarks = consumeCombiningMarks(word, baseEnd)
                    phones += EgyptianIpaPhone(word.substring(offset, endWithMarks))
                    offset = endWithMarks
                }
            }

            if (phones.isNotEmpty()) result += EgyptianIpaWord(phones)
        }
        return result
    }

    fun englishArticlePhones(
        article: EgyptianArticlePrefix,
        firstPhone: String,
        phraseInitial: Boolean,
    ): List<EgyptianIpaPhone> {
        val result = mutableListOf<EgyptianIpaPhone>()
        for (character in article.prefix) {
            val phones = prefixes[character]
                ?: throw IllegalArgumentException("Unsupported Egyptian article prefix: $character")
            phones.forEach { result += EgyptianIpaPhone(it) }
        }

        when (article.article) {
            "لل" -> {
                result += EgyptianIpaPhone("l")
                result += EgyptianIpaPhone("i")
            }
            "" -> return result
            "ال" -> if (article.prefix.isEmpty()) {
                if (phraseInitial) {
                    result += EgyptianIpaPhone("ʔ", optional = true)
                    result += EgyptianIpaPhone("i")
                } else {
                    result += EgyptianIpaPhone("i", optional = true)
                }
            }
            else -> throw IllegalArgumentException("Unsupported Egyptian article form: ${article.article}")
        }
        result += EgyptianIpaPhone(if (firstPhone in sunEnglishOnsets) firstPhone else "l")
        return result
    }

    fun assemble(phrases: List<EgyptianPhrasePhones>): EgyptianFrontendOutput {
        val symbols = mutableListOf("<bos>")
        val tokenIds = mutableListOf(EgyptianSymbolInventory.BOS_ID.toLong())
        val stressIds = mutableListOf(0L)
        val optionalFlags = mutableListOf(false)
        val unknownPhones = mutableListOf<String>()
        var hasKnownPhone = false

        fun add(symbol: String, stress: Int = 0, optional: Boolean = false) {
            val id = EgyptianSymbolInventory.idOf(symbol)
            val safeId = id ?: EgyptianSymbolInventory.UNKNOWN_ID
            if (id == null) unknownPhones += symbol
            if (safeId in 12 until EgyptianSymbolInventory.VOCAB_SIZE) hasKnownPhone = true
            symbols += if (id == null) "<unk>" else symbol
            tokenIds += safeId.toLong()
            stressIds += stress.toLong()
            optionalFlags += optional
        }

        fun isBoundaryOrPunctuation(id: Long): Boolean =
            id == EgyptianSymbolInventory.BOS_ID.toLong() || id in 5L..11L

        for (phrase in phrases) {
            for (word in phrase.words) {
                if (word.phones.isEmpty()) continue
                if (!isBoundaryOrPunctuation(tokenIds.last())) add("<sp>")
                for (phone in word.phones) {
                    require(phone.stress in 0..2) { "Stress must be 0, 1 or 2" }
                    add(phone.symbol, phone.stress, phone.optional)
                }
            }
            val punctuation = phrase.punctuation
            if (punctuation != null && !isBoundaryOrPunctuation(tokenIds.last())) {
                add(punctuationIds[punctuation] ?: ",")
            }
        }

        require(hasKnownPhone) { "Egyptian frontend produced no known phoneme" }
        add("<eos>")
        return EgyptianFrontendOutput(symbols, tokenIds, stressIds, optionalFlags, unknownPhones)
    }
}
