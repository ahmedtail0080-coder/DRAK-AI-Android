package com.drak.ai.voice.egyptian

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.voice.TtsEvents
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Real playback path on the device under test: pinned reference IPA (from the CI reference run) ->
 * Kotlin frontend -> ONNX model -> AudioTrack -> onStart/onDone events.
 *
 * Only the Arabic IPA stage is supplied from the reference fixture; tokens are built by the Kotlin
 * frontend and checked against the fixture by EgyptianOwnerSentenceParityTest on the JVM.
 * The model and the fixture are test-only assets; neither is in the APK.
 * This proves the audio path on the device. It does not prove that the sound is intelligible.
 */
@RunWith(AndroidJUnit4::class)
class EgyptianTtsEngineInstrumentedTest {
    private class FixtureIpaG2p(private val runs: List<String>) : EgyptianArabicG2p {
        private var next = 0
        override fun arabicRunToIpa(run: String): String? = runs.getOrNull(next++)
    }

    @Test
    fun ownSentenceOnePlaysThroughAudioTrackAndReportsStartAndDone() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val assets = instrumentation.context.assets
        // Fail, never skip: CI adds the verified model to androidTest assets before this runs.
        assertTrue("androidTest model asset missing", runCatching { assets.open(MODEL_ASSET).use { } }.isSuccess)

        val modelFile = File(instrumentation.targetContext.cacheDir, MODEL_ASSET)
        assets.open(MODEL_ASSET).use { input -> modelFile.outputStream().use { input.copyTo(it) } }

        val fixture = JSONObject(assets.open(FIXTURE_ASSET).bufferedReader(Charsets.UTF_8).readText())
        val sentence = (0 until fixture.getJSONArray("sentences").length())
            .map { fixture.getJSONArray("sentences").getJSONObject(it) }
            .first { it.getString("id") == "OWN01" }
        val runs = strings(sentence.getJSONArray("ipa_runs"))

        val started = CountDownLatch(1)
        val done = CountDownLatch(1)
        val failure = AtomicReference<String?>(null)
        val events = object : TtsEvents {
            override fun onStart(id: String?) { started.countDown() }
            override fun onRange(id: String?) {}
            override fun onDone(id: String?) { done.countDown() }
            override fun onError(id: String?) { failure.set("onError($id)"); done.countDown(); started.countDown() }
            override fun onStop(id: String?) { failure.set("onStop($id)"); done.countDown(); started.countDown() }
        }

        val engine = EgyptianTtsEngine({ modelFile }, FixtureIpaG2p(runs), events)
        try {
            assertTrue("engine must report ready with a real G2P and the model", EgyptianTtsEngine.isReady(modelFile, FixtureIpaG2p(runs)))
            assertTrue("speak() must accept the utterance", engine.speak(sentence.getString("text"), 1.0f, "owner-own01"))
            assertTrue("playback did not start", started.await(60, TimeUnit.SECONDS))
            assertTrue("playback did not finish", done.await(120, TimeUnit.SECONDS))
            assertNull("playback reported ${failure.get()}", failure.get())
        } finally {
            engine.shutdown()
            modelFile.delete()
        }
    }

    @Test
    fun withoutRealArabicG2pTheEngineNeverClaimsEgyptianAndNeverSpeaks() {
        val modelFile = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "absent-model.onnx")
        assertEquals(false, EgyptianTtsEngine.isReady(modelFile, NoArabicG2p))
        val events = object : TtsEvents {
            override fun onStart(id: String?) { error("must not start") }
            override fun onRange(id: String?) {}
            override fun onDone(id: String?) { error("must not finish") }
            override fun onError(id: String?) {}
            override fun onStop(id: String?) {}
        }
        val engine = EgyptianTtsEngine({ modelFile }, NoArabicG2p, events)
        try {
            assertEquals(false, engine.speak("أهلا", 1.0f, "no-g2p"))
        } finally {
            engine.shutdown()
        }
    }

    private fun strings(array: JSONArray): List<String> = (0 until array.length()).map { array.getString(it) }

    private companion object {
        const val MODEL_ASSET = "tiny-voca-neural-egyptian-fp32.onnx"
        const val FIXTURE_ASSET = "egyptian_owner_sentences_reference_lexicon_on.json"
    }
}
