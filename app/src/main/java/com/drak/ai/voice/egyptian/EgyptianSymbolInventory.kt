package com.drak.ai.voice.egyptian

/**
 * Append-only token inventory for oddadmix/tiny-voca-neural-egyptian-code-switching.
 *
 * Source revision: 608ae27657690b44f18559a44f68b743e7c5604e
 * Source: code/tiny_voca/text.py (SYMBOLS, SYMBOL_TO_ID)
 *
 * Do not reorder, remove, normalize or merge entries. The trained checkpoint and
 * published ONNX graph use these exact numeric IDs.
 */
object EgyptianSymbolInventory {
    const val VOCAB_SIZE = 84

    const val PAD_ID = 0
    const val BOS_ID = 1
    const val EOS_ID = 2
    const val SPACE_ID = 3
    const val UNKNOWN_ID = 4

    val symbols: List<String> = listOf(
        // Special tokens (0..4)
        "<pad>", "<bos>", "<eos>", "<sp>", "<unk>",
        // Punctuation (5..11)
        ",", ".", "?", "!", ";", ":", "…",
        // Unique consonants (12..43): Arabic list first, then English-only phones
        "b", "t", "d", "k", "ɡ", "q", "ʔ", "f", "v", "p", "s", "z",
        "ʃ", "ʒ", "x", "ɣ", "ħ", "ʕ", "h", "m", "n", "l", "r", "w",
        "j", "θ", "ð", "ŋ", "ɹ", "tʃ", "dʒ", "ɾ",
        // Unique vowels/diphthongs (44..83): Arabic list first, then English-only phones
        "a", "aː", "i", "iː", "u", "uː", "e", "eː", "o", "oː", "ɑ", "ɑː",
        "ə", "ɐ", "ɚ", "ᵻ", "ɪ", "ɛ", "æ", "ʌ", "ɔ", "ɔː", "ʊ", "ɜː",
        "eɪ", "aɪ", "ɔɪ", "oʊ", "aʊ", "iə", "ɑːɹ", "ɔːɹ", "oːɹ", "ɪɹ",
        "ɛɹ", "ʊɹ", "aɪɚ", "aɪə", "əl", "n̩",
    )

    private val idBySymbol: Map<String, Int> = symbols.withIndex().associate { it.value to it.index }

    init {
        check(symbols.size == VOCAB_SIZE) {
            "Egyptian token inventory changed: expected $VOCAB_SIZE symbols, found ${symbols.size}"
        }
        check(idBySymbol.size == VOCAB_SIZE) { "Egyptian token inventory contains duplicate symbols" }
        check(symbols[PAD_ID] == "<pad>" && symbols[BOS_ID] == "<bos>" &&
            symbols[EOS_ID] == "<eos>" && symbols[SPACE_ID] == "<sp>" &&
            symbols[UNKNOWN_ID] == "<unk>") {
            "Egyptian special-token IDs no longer match the checkpoint"
        }
    }

    /** Returns the checkpoint token ID, or null when the IPA symbol is not in the model inventory. */
    fun idOf(symbol: String): Int? = idBySymbol[symbol]

    /** Returns the exact symbol represented by an ID, or null for an out-of-range ID. */
    fun symbolOf(id: Int): String? = symbols.getOrNull(id)

    /** Phones are IDs 12..83; unknown is a special token but is treated as a phone by the reference. */
    fun isPhoneId(id: Int): Boolean = id == UNKNOWN_ID || id in 12 until VOCAB_SIZE

    /** Consonant phones occupy the pinned checkpoint range 12..43. */
    fun isConsonantId(id: Int): Boolean = id in 12..43

    /** Vowels, diphthongs and r-coloured vowels occupy the pinned range 44..83. */
    fun isVowelId(id: Int): Boolean = id in 44 until VOCAB_SIZE
}
