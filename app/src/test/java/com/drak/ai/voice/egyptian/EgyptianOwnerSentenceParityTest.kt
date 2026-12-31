package com.drak.ai.voice.egyptian

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Kotlin frontend parity against the pinned Python reference, for the owner-approved sentences.
 *
 * The fixture is the CI output of tools/egyptian_tts/owner_sentences_reference.py (lexicon on):
 * reference symbols, token IDs, stress IDs and Arabic IPA runs from tiny_voca.text.phonemize().
 * The Kotlin side only receives the reference IPA for each Arabic run, in order, through
 * [EgyptianArabicG2p]. It never invents IPA.
 */
class EgyptianOwnerSentenceParityTest {
    private val reference: JSONObject by lazy {
        val stream = javaClass.classLoader!!.getResourceAsStream("egyptian_owner_sentences_reference_lexicon_on.json")
            ?: error("reference fixture missing")
        JSONObject(stream.bufferedReader(Charsets.UTF_8).readText())
    }

    private class ReferenceIpaG2p(private val runsIpa: List<String>) : EgyptianArabicG2p {
        private var next = 0
        override fun arabicRunToIpa(run: String): String? = runsIpa.getOrNull(next++)
    }

    private fun sentence(id: String): JSONObject {
        val array = reference.getJSONArray("sentences")
        return (0 until array.length()).map { array.getJSONObject(it) }.first { it.getString("id") == id }
    }

    private fun strings(array: JSONArray): List<String> = (0 until array.length()).map { array.getString(it) }
    private fun longs(array: JSONArray): List<Long> = (0 until array.length()).map { array.getLong(it) }

    private fun assertMatchesReference(id: String) {
        val s = sentence(id)
        val ready = EgyptianSpeechPipeline.prepare(
            s.getString("text"),
            ReferenceIpaG2p(strings(s.getJSONArray("ipa_runs"))),
        ) as? EgyptianPipelineResult.Ready ?: error("$id: pipeline did not produce tokens")
        assertEquals("$id symbols", strings(s.getJSONArray("symbols")), ready.output.symbols)
        assertEquals("$id token ids", longs(s.getJSONArray("ids")), ready.output.tokenIds)
        assertEquals("$id stress ids", longs(s.getJSONArray("stress")), ready.output.stressIds)
        assertTrue("$id unknown phones", ready.output.unknownPhones.isEmpty())
    }

    @Test
    fun egyptianSentenceOneMatchesPinnedReferenceTokensAndStress() = assertMatchesReference("OWN01")

    @Test
    fun egyptianSentenceTwoMatchesPinnedReferenceTokensAndStress() = assertMatchesReference("OWN02")

    @Test
    fun codeSwitchSentenceIsReportedUnsupportedUntilEnglishPathIsPorted() {
        val s = sentence("OWN03")
        val result = EgyptianSpeechPipeline.prepare(
            s.getString("text"),
            ReferenceIpaG2p(strings(s.getJSONArray("ipa_runs"))),
        )
        assertTrue("expected Unsupported, got $result", result is EgyptianPipelineResult.Unsupported)
    }

    @Test
    fun withoutArabicG2pNothingIsSynthesizedAndNothingIsGuessed() {
        val result = EgyptianSpeechPipeline.prepare(sentence("OWN01").getString("text"), NoArabicG2p)
        assertTrue("expected Unsupported, got $result", result is EgyptianPipelineResult.Unsupported)
    }
}
