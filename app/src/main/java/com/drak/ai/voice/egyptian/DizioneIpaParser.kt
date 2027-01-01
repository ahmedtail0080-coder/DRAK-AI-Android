package com.drak.ai.voice.egyptian

/**
 * Parses one pinned Dizione dictionary pronunciation into the model's exact phone/stress form.
 *
 * Dizione lexicon values are already IPA phones, separated by ASCII spaces. Primary/secondary
 * stress markers are attached to the following vowel (for example: "b ˈaʊ t").
 * All 59 Dizione phones are present in the append-only Egyptian model inventory.
 *
 * This parser does not normalize text, resolve homographs, derive inflections or apply sentence
 * stress/linking rules. It only parses one already-selected lexical pronunciation.
 *
 * Source revision: 608ae27657690b44f18559a44f68b743e7c5604e
 */
object DizioneIpaParser {
    fun parseWord(pronunciation: String): EgyptianIpaWord {
        val tokens = pronunciation.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        require(tokens.isNotEmpty()) { "Dizione pronunciation must not be empty" }

        val phones = ArrayList<EgyptianIpaPhone>(tokens.size)
        for ((index, token) in tokens.withIndex()) {
            val stress: Int
            val symbol: String
            when {
                token.startsWith("ˈ") -> {
                    stress = 1
                    symbol = token.substring(1)
                }
                token.startsWith("ˌ") -> {
                    stress = 2
                    symbol = token.substring(1)
                }
                else -> {
                    stress = 0
                    symbol = token
                }
            }
            require(symbol.isNotEmpty()) {
                "Dizione pronunciation has a stress marker without a phone at token $index"
            }
            val id = EgyptianSymbolInventory.idOf(symbol)
                ?: throw IllegalArgumentException("Dizione phone '$symbol' is not in the model inventory")
            require(EgyptianSymbolInventory.isPhoneId(id)) {
                "Dizione token '$symbol' is not a model phone"
            }
            require(stress == 0 || EgyptianSymbolInventory.isVowelId(id)) {
                "Dizione stress marker is attached to consonant '$symbol'"
            }
            phones += EgyptianIpaPhone(symbol = symbol, stress = stress)
        }
        return EgyptianIpaWord(phones)
    }
}
