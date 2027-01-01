package com.drak.ai.voice.egyptian

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class DizioneLexiconTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun fixture(text: String): File =
        File(temporaryFolder.root, "lexicon.tsv").apply { writeText(text, Charsets.UTF_8) }

    @Test
    fun findsFirstMiddleAndLastRowsWithoutLoadingTheWholeFile() {
        val file = fixture(
            "'cause\tK AH0 Z\n" +
                "about\tAH0 B AW1 T\n" +
                "hello\tHH AH0 L OW1\n" +
                "world\tW ER1 L D\n" +
                "zebra\tZ IY1 B R AH0\n",
        )
        DizioneLexicon.open(file).use { lexicon ->
            assertEquals("K AH0 Z", lexicon.lookup("'cause"))
            assertEquals("HH AH0 L OW1", lexicon.lookup("hello"))
            assertEquals("Z IY1 B R AH0", lexicon.lookup("zebra"))
        }
    }

    @Test
    fun knownWordLookupReturnsParsedModelPhonesAndStress() {
        val file = fixture("hello\\th ə l ˈoʊ\\nworld\\tw ɜː l d\\n")
        DizioneLexicon.open(file).use { lexicon ->
            assertEquals(
                listOf(
                    EgyptianIpaPhone("h"),
                    EgyptianIpaPhone("ə"),
                    EgyptianIpaPhone("l"),
                    EgyptianIpaPhone("oʊ", 1),
                ),
                lexicon.lookupIpaWord("HELLO")?.phones,
            )
        }
    }

    @Test
    fun lookupIsCaseInsensitiveAndPreservesUtf8PhoneSymbols() {
        val file = fixture("hello\t h ˈɛ l oʊ\nworld\tw ɜː l d\n")
        DizioneLexicon.open(file).use { lexicon ->
            assertEquals(" h ˈɛ l oʊ", lexicon.lookup("HELLO"))
            assertEquals("w ɜː l d", lexicon.lookup("World"))
        }
    }

    @Test
    fun handlesCrLfRowsAndMissingWords() {
        val file = fixture("alpha\tAE1 L F AH0\r\nomega\tOW0 M EY1 G AH0\r\n")
        DizioneLexicon.open(file).use { lexicon ->
            assertEquals("AE1 L F AH0", lexicon.lookup("alpha"))
            assertNull(lexicon.lookup("middle"))
            assertEquals("OW0 M EY1 G AH0", lexicon.lookup("omega"))
        }
    }

    @Test
    fun rejectsBlankOrMultiWordLookups() {
        DizioneLexicon.open(fixture("hello\tHH AH0 L OW1\n")).use { lexicon ->
            assertThrows(IllegalArgumentException::class.java) { lexicon.lookup("") }
            assertThrows(IllegalArgumentException::class.java) { lexicon.lookup("hello world") }
        }
    }

    @Test
    fun rejectsMalformedRowsInsteadOfReturningGuessedData() {
        val file = fixture("broken-row-without-a-tab\n")
        DizioneLexicon.open(file).use { lexicon ->
            assertThrows(IOException::class.java) { lexicon.lookup("broken-row-without-a-tab") }
        }
    }

    @Test
    fun closeIsIdempotentAndFurtherLookupsFail() {
        val lexicon = DizioneLexicon.open(fixture("hello\tHH AH0 L OW1\n"))
        lexicon.close()
        lexicon.close()
        assertThrows(IllegalStateException::class.java) { lexicon.lookup("hello") }
    }
}
