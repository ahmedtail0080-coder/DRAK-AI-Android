package com.drak.ai.voice.egyptian

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Parity of the Kotlin word-level Arabic post-processing against the pinned reference code.
 *
 * Input: raw eSpeak-NG `arz` IPA per owner run, produced by the pinned fork binary in CI (job 164324886079,
 * commit b1afc99, tools/egyptian_tts/espeak_raw_compare.py). Expected: the reference runs in
 * egyptian_owner_sentences_reference_lexicon_on.json (ipa_runs), which the reference pipeline produced.
 *
 * Scope: only the owner sentences. Not covered: contextual lexicon/gender/homograph handling, construct state,
 * numerals, walla, epenthesis, and the English Dizione path. Passing here is parity on these 10 runs only.
 */
class EgyptianArabicPostprocessTest {
    private val rows: List<JSONObject> by lazy {
        val raw = javaClass.classLoader!!.getResourceAsStream("egyptian_espeak_raw_vs_reference.json")!!
            .bufferedReader(Charsets.UTF_8).readText()
        val array = JSONObject(raw).getJSONArray("rows")
        (0 until array.length()).map { array.getJSONObject(it) }
    }

    @Test
    fun everyOwnerRunMatchesTheReferenceExactly() {
        assertEquals(10, rows.size)
        val mismatches = rows.filter { row ->
            EgyptianArabicPostprocess.runArabic(row.getString("run"), row.getString("raw")) != row.getString("ref")
        }.map { row ->
            val got = EgyptianArabicPostprocess.runArabic(row.getString("run"), row.getString("raw"))
            "run='${row.getString("run")}' got='$got' want='${row.getString("ref")}'"
        }
        assertTrue("mismatches: $mismatches", mismatches.isEmpty())
    }

    @Test
    fun emphaticMarkIsRemovedAndGlottalIsWrittenForVowelInitialWords() {
        // reference (owner run "وأرد عليك بطريقة طبيعية"): raw "tˤɑbeʕˈejjɑ" -> "tɑbeʕˈejjɑ"
        assertEquals("tɑbeʕˈejjɑ", EgyptianArabicPostprocess.runArabic("طبيعية", "tˤɑbeʕˈejjɑ"))
        // reference (owner run "أنا دحروجة"): raw "ˈana" -> "ʔˈana"
        assertEquals("ʔˈana", EgyptianArabicPostprocess.runArabic("أنا", "ˈana"))
    }

    @Test
    fun articleConsonantBranchDropsGlottalOfHamzatAlWasl() {
        // reference: "مساعدتك الذكية" -> "musaʕdˈitak izzakˈijja" (no ʔ after the consonant-final word)
        assertEquals(
            "musaʕdˈitak izzakˈijja",
            EgyptianArabicPostprocess.runArabic("مساعدتك الذكية", "musaʕdˈitak ʔizzakˈijja"),
        )
    }

    @Test
    fun wordCountMismatchIsRejectedNotGuessed() {
        var threw = false
        try {
            EgyptianArabicPostprocess.runArabic("أنا دحروجة", "ʔˈana")
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue("a text/eSpeak word-count mismatch must throw", threw)
    }
}
