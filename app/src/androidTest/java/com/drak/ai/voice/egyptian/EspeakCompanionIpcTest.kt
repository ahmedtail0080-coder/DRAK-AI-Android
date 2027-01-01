package com.drak.ai.voice.egyptian

import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.pm.PackageManager
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancel
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import com.drak.ai.voice.SpeakerStatus
import com.drak.ai.voice.ReplySpeaker
import com.drak.ai.orb.CoreController
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real Arabic G2P through the separate eSpeak companion process (com.drak.ai.espeak), on the device under test.
 * The companion must be installed first (CI installs it). A missing companion FAILS this test; it never skips.
 *
 * Checks, against the pinned reference outputs:
 *  1. every owner Arabic run: companion raw eSpeak IPA + Kotlin post-processing == reference run IPA;
 *  2. OWN01 and OWN02 through the full Egyptian pipeline with the companion as G2P: token IDs and stress IDs == reference.
 */
@RunWith(AndroidJUnit4::class)
class EspeakCompanionIpcTest {
    @Test
    fun companionPackageIsVisibleAndSignedWithTheSameCertificate() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val info = context.packageManager.getPackageInfo(EspeakCompanionClient.PACKAGE, 0)
        assertNotNull("companion package must be query-visible", info)
        assertEquals(
            PackageManager.SIGNATURE_MATCH,
            context.packageManager.checkSignatures(context.packageName, EspeakCompanionClient.PACKAGE),
        )
    }

    private lateinit var client: EspeakCompanionClient

    @Before
    fun connect() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        client = EspeakCompanionClient(context)
        assertTrue("companion ${EspeakCompanionClient.PACKAGE} must be installed and ready", client.connect())
    }

    @After
    fun disconnect() {
        if (::client.isInitialized) client.disconnect()
    }

    @Test
    fun companionRawIpaPlusPostprocessMatchesReferenceForEveryOwnerRun() {
        val rows = readAsset("egyptian_espeak_raw_vs_reference.json").getJSONArray("rows")
        assertEquals(10, rows.length())
        val failures = ArrayList<String>()
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            val run = row.getString("run")
            val raw = client.phonemize(run)
            assertNotNull("companion returned no IPA for '$run'", raw)
            val got = EgyptianArabicPostprocess.runArabic(run, raw!!)
            if (got != row.getString("ref")) failures += "'$run' got='$got' want='${row.getString("ref")}'"
        }
        assertTrue("mismatches on device: $failures", failures.isEmpty())
    }

    @Test
    fun defaultReplySpeakerRouteSpeaksEgyptianThroughTheRealAppSeam() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val modelFile = EgyptianModelStore.modelFileFor(context)
        modelFile.parentFile?.mkdirs()
        instrumentation.context.assets.open(MODEL_ASSET).use { input ->
            modelFile.outputStream().use { output -> input.copyTo(output) }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val core = CoreController(scope)
        val speaker = withContext(Dispatchers.Main) { ReplySpeaker(context, core) }
        try {
            withTimeout(30_000) {
                while (speaker.status.value is SpeakerStatus.Starting) delay(50)
            }
            assertEquals("default route must select the gated Egyptian engine", SpeakerStatus.Ready, speaker.status.value)
            assertTrue("default route did not identify Egyptian speech: ${speaker.voiceNote.value}", speaker.voiceNote.value.contains("مصري"))

            val fixture = readAsset("egyptian_owner_sentences_reference_lexicon_on.json")
            val own01 = sentence(fixture.getJSONArray("sentences"), "OWN01")
            val queued = withContext(Dispatchers.Main) { speaker.speak(own01.getString("text")) }
            assertTrue("ReplySpeaker refused the Egyptian owner sentence", queued)

            val started = withTimeoutOrNull(15_000) {
                while (!speaker.speaking.value) delay(25)
                true
            } ?: false
            assertTrue("ReplySpeaker never entered SPEAKING", started)

            val finished = withTimeoutOrNull(120_000) {
                while (speaker.speaking.value) delay(50)
                true
            } ?: false
            assertTrue("ReplySpeaker did not finish the utterance", finished)
            assertTrue("Egyptian route reported a runtime failure: ${speaker.voiceNote.value}", !speaker.voiceNote.value.startsWith("تعذّر النطق"))
        } finally {
            withContext(Dispatchers.Main) { speaker.stop(); speaker.shutdown() }
            modelFile.delete()
            scope.cancel()
        }
    }

    @Test
    fun own01ThroughTheEgyptianPipelineGivesReferenceTokens() {
        val fixture = readAsset("egyptian_owner_sentences_reference_lexicon_on.json")
        val own01 = sentence(fixture.getJSONArray("sentences"), "OWN01")
        val result = EgyptianSpeechPipeline.prepare(own01.getString("text"), CompanionArabicG2p(client))
        val ready = result as? EgyptianPipelineResult.Ready
        assertTrue("OWN01 must be Ready with the companion G2P, got $result", ready != null)
        assertEquals("token ids", longs(own01.getJSONArray("ids")), ready!!.output.tokenIds)
        assertEquals("stress ids", longs(own01.getJSONArray("stress")), ready.output.stressIds)
    }

    @Test
    fun own02ThroughTheEgyptianPipelineGivesReferenceTokens() {
        val fixture = readAsset("egyptian_owner_sentences_reference_lexicon_on.json")
        val own02 = sentence(fixture.getJSONArray("sentences"), "OWN02")
        val result = EgyptianSpeechPipeline.prepare(own02.getString("text"), CompanionArabicG2p(client))
        val ready = result as? EgyptianPipelineResult.Ready
        assertTrue("OWN02 must be Ready with the companion G2P, got $result", ready != null)
        assertEquals("token ids", longs(own02.getJSONArray("ids")), ready!!.output.tokenIds)
        assertEquals("stress ids", longs(own02.getJSONArray("stress")), ready.output.stressIds)
    }

    private fun readAsset(name: String): JSONObject {
        val context = InstrumentationRegistry.getInstrumentation().context
        return JSONObject(context.assets.open(name).bufferedReader(Charsets.UTF_8).readText())
    }

    private fun sentence(array: JSONArray, id: String): JSONObject =
        (0 until array.length()).map { array.getJSONObject(it) }.first { it.getString("id") == id }

    private fun longs(array: JSONArray): List<Long> = (0 until array.length()).map { array.getLong(it) }
    private companion object {
        const val MODEL_ASSET = "tiny-voca-neural-egyptian-fp32.onnx"
    }

}
