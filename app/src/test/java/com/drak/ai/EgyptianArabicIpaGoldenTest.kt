package com.drak.ai

import com.drak.ai.voice.egyptian.EgyptianIpaPhone
import com.drak.ai.voice.egyptian.EgyptianIpaWord
import com.drak.ai.voice.egyptian.EgyptianSymbolInventory
import com.drak.ai.voice.egyptian.EgyptianTextFrontend
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.GZIPInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class EgyptianArabicIpaGoldenTest {
    private fun decodeUrlBase64(value: String): String {
        val padded = value + "=".repeat((4 - value.length % 4) % 4)
        return String(Base64.getUrlDecoder().decode(padded), StandardCharsets.UTF_8)
    }

    private fun parseExpectedWords(encoded: String): List<EgyptianIpaWord> {
        if (encoded.isEmpty()) return emptyList()
        return encoded.split(";").map { encodedWord ->
            val phones = encodedWord.split(",").map { encodedPhone ->
                val marker = encodedPhone.lastIndexOf("@")
                require(marker > 0) { "Malformed IPA golden phone: $encodedPhone" }
                val symbol = decodeUrlBase64(encodedPhone.substring(0, marker))
                val stress = encodedPhone.substring(marker + 1).toInt()
                assertNotNull("Reference phone is missing from the checkpoint inventory: $symbol",
                    EgyptianSymbolInventory.idOf(symbol))
                EgyptianIpaPhone(symbol = symbol, stress = stress, optional = false)
            }
            EgyptianIpaWord(phones)
        }
    }

    @Test
    fun tokenizesAllPinnedArabicReferenceRunsExactly() {
        val resource = javaClass.classLoader?.getResourceAsStream("egyptian_arabic_ipa_golden.tsv.gz.b64")
        assertNotNull("Missing pinned Arabic IPA golden resource", resource)

        val encodedArchive = resource!!.bufferedReader(StandardCharsets.US_ASCII).use { it.readText().trim() }
        val compressedBytes = Base64.getDecoder().decode(encodedArchive)
        val fixtureText = GZIPInputStream(ByteArrayInputStream(compressedBytes))
            .bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        val rows = fixtureText.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .toList()

        assertEquals("Expected all 48 Arabic runs from the 30-sentence corpus", 48, rows.size)
        assertEquals(30, rows.map { it.substringBefore('\t') }.distinct().size)

        rows.forEach { row ->
            val columns = row.split('\t')
            assertEquals("Expected four columns in each IPA golden row", 4, columns.size)
            val caseId = columns[0]
            val runIndex = columns[1]
            val ipa = columns[2]
            val expected = parseExpectedWords(columns[3])
            val actual = EgyptianTextFrontend.tokenizeIpa(ipa)
            assertEquals("$caseId Arabic run $runIndex: IPA phone/stress tokenization", expected, actual)
        }
    }
}
