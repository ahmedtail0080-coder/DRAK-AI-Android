package com.drak.ai.voice.egyptian

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DizioneIpaParserTest {
    @Test
    fun parsesPinnedDictionaryPhonesAndPrimaryStress() {
        val word = DizioneIpaParser.parseWord("b ˈaʊ t")
        assertEquals(
            listOf(
                EgyptianIpaPhone("b", 0),
                EgyptianIpaPhone("aʊ", 1),
                EgyptianIpaPhone("t", 0),
            ),
            word.phones,
        )
    }

    @Test
    fun preservesSecondaryStressAndRColouredVowels() {
        val word = DizioneIpaParser.parseWord("ˌɑːɹ k ɪ t ˈɛ k tʃ ɚ")
        assertEquals(2, word.phones.first().stress)
        assertEquals("ɑːɹ", word.phones.first().symbol)
        assertEquals(1, word.phones[4].stress)
        assertEquals("tʃ", word.phones[6].symbol)
        assertEquals("ɚ", word.phones.last().symbol)
    }

    @Test
    fun everyParsedPhoneHasAnExactModelTokenId() {
        val pronunciation = "θ ð ʃ ʒ ŋ ɹ tʃ dʒ ɾ ə ɐ ɚ ᵻ ɪ iː ɛ æ ʌ ɑː ɔ ɔː ʊ ɜː eɪ aɪ ɔɪ oʊ aʊ iə ɑːɹ ɔːɹ oːɹ ɪɹ ɛɹ ʊɹ aɪɚ aɪə əl n̩"
        val word = DizioneIpaParser.parseWord(pronunciation)
        assertEquals(pronunciation.split(" ").size, word.phones.size)
        word.phones.forEach { phone ->
            assertEquals(true, EgyptianSymbolInventory.idOf(phone.symbol) != null)
        }
    }

    @Test
    fun rejectsStressOnConsonants() {
        assertThrows(IllegalArgumentException::class.java) {
            DizioneIpaParser.parseWord("ˈb a")
        }
    }

    @Test
    fun rejectsUnknownSymbolsAndBareStressMarks() {
        assertThrows(IllegalArgumentException::class.java) {
            DizioneIpaParser.parseWord("xylophone")
        }
        assertThrows(IllegalArgumentException::class.java) {
            DizioneIpaParser.parseWord("b ˈ t")
        }
    }

    @Test
    fun rejectsEmptyPronunciation() {
        assertThrows(IllegalArgumentException::class.java) {
            DizioneIpaParser.parseWord("  ")
        }
    }
}
