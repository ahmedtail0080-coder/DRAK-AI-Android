package com.drak.ai

import com.drak.ai.voice.egyptian.EgyptianArticlePrefix
import com.drak.ai.voice.egyptian.EgyptianRunKind
import com.drak.ai.voice.egyptian.EgyptianTextRun
import com.drak.ai.voice.egyptian.EgyptianPhrase
import com.drak.ai.voice.egyptian.EgyptianTextFrontend
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.zip.GZIPInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class EgyptianFrontendStageGoldenTest {
    private fun decodeUrlBase64(value: String): String {
        val padded = value + "=".repeat((4 - value.length % 4) % 4)
        return String(Base64.getUrlDecoder().decode(padded), StandardCharsets.UTF_8)
    }

    private fun splitExactly(value: String, delimiter: Char, expectedParts: Int): List<String> {
        val result = ArrayList<String>(expectedParts)
        var cursor = 0
        repeat(expectedParts - 1) {
            val index = value.indexOf(delimiter, cursor)
            require(index >= cursor) { "Malformed golden field: " + value }
            result += value.substring(cursor, index)
            cursor = index + 1
        }
        result += value.substring(cursor)
        require(result.size == expectedParts) { "Malformed golden field: " + value }
        return result
    }

    private fun parseRuns(encoded: String): List<EgyptianTextRun> {
        if (encoded.isEmpty()) return emptyList()
        return encoded.split(",").map { encodedRun ->
            val fields = splitExactly(encodedRun, '~', 4)
            val kind = when (fields[0]) {
                "ar" -> EgyptianRunKind.ARABIC
                "en" -> EgyptianRunKind.ENGLISH
                else -> error("Unknown run kind: " + fields[0])
            }
            val article = if (fields[2] == "-" && fields[3] == "-") {
                null
            } else {
                EgyptianArticlePrefix(
                    prefix = decodeUrlBase64(fields[2]),
                    article = decodeUrlBase64(fields[3]),
                )
            }
            EgyptianTextRun(kind, decodeUrlBase64(fields[1]), article)
        }
    }

    private fun parsePhrases(encoded: String): List<Pair<EgyptianPhrase, List<EgyptianTextRun>>> {
        if (encoded.isEmpty()) return emptyList()
        return encoded.split(";").map { encodedPhrase ->
            val fields = splitExactly(encodedPhrase, '^', 3)
            val punctuation = if (fields[1] == "-") null else decodeUrlBase64(fields[1]).single()
            val phrase = EgyptianPhrase(decodeUrlBase64(fields[0]), punctuation)
            phrase to parseRuns(fields[2])
        }
    }

    @Test
    fun normalizesSplitsAndClassifiesAllThirtyReferenceSentencesExactly() {
        val resource = javaClass.classLoader?.getResourceAsStream(
            "egyptian_frontend_stages_golden.tsv.gz.b64",
        )
        assertNotNull("Missing pinned frontend-stage golden resource", resource)
        val archiveText = resource!!.bufferedReader(StandardCharsets.US_ASCII).use { it.readText().trim() }
        val archiveBytes = Base64.getDecoder().decode(archiveText)
        val rawText = GZIPInputStream(ByteArrayInputStream(archiveBytes))
            .bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        val rows = rawText.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .toList()
        assertEquals("Expected the canonical 30 sentences", 30, rows.size)

        rows.forEach { row ->
            val columns = splitExactly(row, '\t', 4)
            val caseId = columns[0]
            val original = decodeUrlBase64(columns[1])
            val expectedNormalized = decodeUrlBase64(columns[2])
            val expectedPhrases = parsePhrases(columns[3])

            assertEquals("$caseId normalization", expectedNormalized, EgyptianTextFrontend.normalize(original))
            assertEquals(
                "$caseId phrase segmentation",
                expectedPhrases.map { it.first },
                EgyptianTextFrontend.splitPhrases(original),
            )

            expectedPhrases.forEachIndexed { index, pair ->
                assertEquals(
                    "$caseId phrase $index language runs",
                    pair.second,
                    EgyptianTextFrontend.runs(pair.first.text),
                )
            }
        }
    }
}
