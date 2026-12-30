package com.drak.ai

import com.drak.ai.voice.egyptian.DizioneUnknownWordG2P
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class DizioneUnknownWordG2PTest {
    @Test fun matchesAllPinnedPythonUnknownWordPredictionsWhenCiAssetsArePresent() {
        val rootValue = System.getenv("DRAK_DIZIONE_G2P_DIR")
        assumeTrue("Portable Dizione reference assets are provided only in the parity CI job", !rootValue.isNullOrBlank())
        val root = File(rootValue!!)
        val weights = File(root, "dizione-g2p-weights.f32le")
        val config = File(root, "dizione-g2p.json")
        val manifest = File(root, "DIZIONE_G2P_MANIFEST.json")
        val vectors = File(root, "DIZIONE_G2P_REFERENCE_VECTORS.json")
        assertTrue(weights.isFile)
        assertTrue(config.isFile)
        assertTrue(manifest.isFile)
        assertTrue(vectors.isFile)

        val model = DizioneUnknownWordG2P.load(weights, config, manifest)
        val reference = JSONObject(vectors.readText())
        val records = reference.getJSONArray("records")
        assertEquals(22, records.length())
        for (index in 0 until records.length()) {
            val record = records.getJSONObject(index)
            val word = record.getString("word")
            val expectedJson = record.getJSONArray("phones")
            val expected = List(expectedJson.length()) { phoneIndex -> expectedJson.getString(phoneIndex) }
            assertEquals("Dizione CMU output mismatch for '$word'", expected, model.predictCmu(word))
        }
    }

    @Test fun returnsNoPhonesForTextWithoutAnySupportedLatinLetterWhenCiAssetsArePresent() {
        val rootValue = System.getenv("DRAK_DIZIONE_G2P_DIR")
        assumeTrue(!rootValue.isNullOrBlank())
        val root = File(rootValue!!)
        val model = DizioneUnknownWordG2P.load(
            File(root, "dizione-g2p-weights.f32le"),
            File(root, "dizione-g2p.json"),
            File(root, "DIZIONE_G2P_MANIFEST.json"),
        )
        assertTrue(model.predictCmu("مرحبا ١٢٣!!!").isEmpty())
    }
}
