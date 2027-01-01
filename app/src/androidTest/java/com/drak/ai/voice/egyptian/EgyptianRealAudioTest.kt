package com.drak.ai.voice.egyptian

import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.voice.TtsEvents
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Real audio on the device under test: OWN01 text -> eSpeak companion (separate process) -> Kotlin
 * post-processing -> Egyptian frontend -> ONNX model -> PCM.
 *
 * Checks the waveform itself, not only that a call returned: finite samples, no clipping, not silent,
 * not constant, and length/peak/RMS close to the pinned reference WAV statistics in the fixture
 * (male voice, same model). The WAV is written to app-private storage first, then exported only by this
 * instrumented CI test as a temporary MediaStore Downloads item for artifact collection. Passing these checks proves the sound is non-silent and close to the
 * reference. It does NOT prove it sounds good: that needs a human to listen.
 * The companion must be installed; a missing companion FAILS the test. Nothing here skips.
 */
@RunWith(AndroidJUnit4::class)
class EgyptianRealAudioTest {
    private lateinit var client: EspeakCompanionClient
    private lateinit var modelFile: File

    private val noEvents = object : TtsEvents {
        override fun onStart(id: String?) {}
        override fun onRange(id: String?) {}
        override fun onDone(id: String?) {}
        override fun onError(id: String?) {}
        override fun onStop(id: String?) {}
    }

    @Before
    fun setUp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val assets = instrumentation.context.assets
        assertTrue("androidTest model asset missing", runCatching { assets.open(MODEL_ASSET).use { } }.isSuccess)
        modelFile = File(instrumentation.targetContext.cacheDir, MODEL_ASSET)
        assets.open(MODEL_ASSET).use { input -> modelFile.outputStream().use { input.copyTo(it) } }
        client = EspeakCompanionClient(instrumentation.targetContext)
        assertTrue("companion ${EspeakCompanionClient.PACKAGE} must be installed and ready", client.connect())
    }

    @After
    fun tearDown() {
        if (::client.isInitialized) client.disconnect()
        if (::modelFile.isInitialized) modelFile.delete()
    }

    @Test
    fun own01ThroughCompanionSynthesizesNonSilentAudioCloseToReference() {
        val ref = own01Reference()
        val engine = EgyptianTtsEngine({ modelFile }, CompanionArabicG2p(client), noEvents)
        try {
            val result = engine.synthesize(ref.text, modelFile)
            val ready = result as? EgyptianSynthesis.Ready
            assertTrue("OWN01 synthesis failed: $result", ready != null)
            val samples = ready!!.samples

            // Write the WAV before asserting, so a failing check still leaves audio to listen to.
            val targetContext = InstrumentationRegistry.getInstrumentation().targetContext
            val exportWav = File(targetContext.filesDir, WAV_NAME)
            writeWav(exportWav, samples, ready.sampleRateHz)
            exportWavForCi(exportWav)
            assertTrue("exported WAV is empty", exportWav.isFile && exportWav.length() > 44L)
            android.util.Log.i(
                "DrakEgyptianTts",
                "WAV_TEST_PATH=${exportWav.absolutePath} bytes=${exportWav.length()}",
            )

            assertEquals("sample rate", 24_000, ready.sampleRateHz)
            assertTrue("no samples", samples.isNotEmpty())
            assertTrue("non-finite sample (NaN/Inf)", samples.all { it.isFinite() })

            var peak = 0f
            var sumSq = 0.0
            val distinct = HashSet<Float>()
            for (x in samples) {
                val a = abs(x)
                if (a > peak) peak = a
                sumSq += x.toDouble() * x
                distinct.add(x)
            }
            val rms = sqrt(sumSq / samples.size)

            assertTrue("clipping: peak=$peak", peak < 1.0f)
            assertTrue("silent or near-silent: peak=$peak", peak > 0.05f)
            assertTrue("silent or near-silent: rms=$rms", rms > 0.01)
            assertTrue("constant or degenerate output: ${distinct.size} distinct values", distinct.size > 1000)

            val n = samples.size.toDouble()
            assertTrue(
                "length ${samples.size} vs reference ${ref.samples}",
                abs(n - ref.samples) <= ref.samples * 0.01,
            )
            assertTrue("peak $peak vs reference ${ref.peak}", abs(peak - ref.peak) <= ref.peak * 0.10)
            assertTrue("rms $rms vs reference ${ref.rms}", abs(rms - ref.rms) <= ref.rms * 0.10)
        } finally {
            engine.shutdown()
        }
    }

    @Test
    fun speakWithCompanionG2pReportsStartThenDoneThroughAudioTrack() {
        val ref = own01Reference()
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
        assertTrue("engine must be ready", EgyptianTtsEngine.isReady(modelFile, CompanionArabicG2p(client)))
        val engine = EgyptianTtsEngine({ modelFile }, CompanionArabicG2p(client), events)
        try {
            assertTrue("speak() must accept OWN01", engine.speak(ref.text, 1.0f, "own01-companion"))
            assertTrue("playback did not start", started.await(60, TimeUnit.SECONDS))
            assertTrue("playback did not finish", done.await(120, TimeUnit.SECONDS))
            assertNull("playback reported ${failure.get()}", failure.get())
        } finally {
            engine.shutdown()
        }
    }

    /**
     * Gradle removes the target app after connectedDebugAndroidTest. Export this synthetic CI-only
     * review sample through MediaStore Downloads so it survives that teardown. No app manifest
     * storage permission is added; API 27 uses the instrumentation shell permission identity only.
     */
    private fun exportWavForCi(source: File) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val resolver = context.contentResolver
        val downloadsPath = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            WAV_NAME,
        )
        val needsLegacyShellIdentity = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
        if (needsLegacyShellIdentity) instrumentation.uiAutomation.adoptShellPermissionIdentity()

        var exportedUri: Uri? = null
        try {
            val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                resolver.delete(
                    collection,
                    "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
                    arrayOf(WAV_NAME, Environment.DIRECTORY_DOWNLOADS + "/"),
                )
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, WAV_NAME)
                    put(MediaStore.MediaColumns.MIME_TYPE, "audio/wav")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                resolver.insert(collection, values)
                    ?: error("MediaStore could not create the CI WAV item")
            } else {
                downloadsPath.parentFile?.mkdirs()
                val collection = MediaStore.Files.getContentUri("external")
                resolver.delete(
                    collection,
                    "${MediaStore.MediaColumns.DATA} = ?",
                    arrayOf(downloadsPath.absolutePath),
                )
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DATA, downloadsPath.absolutePath)
                    put(MediaStore.MediaColumns.DISPLAY_NAME, WAV_NAME)
                    put(MediaStore.MediaColumns.MIME_TYPE, "audio/wav")
                }
                resolver.insert(collection, values)
                    ?: error("MediaStore could not create the API 27 CI WAV item")
            }
            exportedUri = uri

            resolver.openOutputStream(uri, "w")?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            } ?: error("MediaStore returned no output stream for the CI WAV")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                check(resolver.update(uri, ready, null, null) == 1) {
                    "MediaStore could not publish the CI WAV item"
                }
            }

            val header = resolver.openInputStream(uri)?.use { input ->
                ByteArray(4).also { bytes ->
                    var offset = 0
                    while (offset < bytes.size) {
                        val count = input.read(bytes, offset, bytes.size - offset)
                        check(count > 0) { "CI WAV ended before the RIFF header" }
                        offset += count
                    }
                }
            } ?: error("MediaStore returned no input stream for the CI WAV")
            assertTrue("MediaStore WAV must begin with RIFF", header.contentEquals(byteArrayOf(0x52, 0x49, 0x46, 0x46)))
            android.util.Log.i(
                "DrakEgyptianTts",
                "WAV_MEDIASTORE_EXPORT=OK uri=$uri bytes=${source.length()} path=${downloadsPath.absolutePath}",
            )
        } catch (failure: Throwable) {
            exportedUri?.let { resolver.delete(it, null, null) }
            throw failure
        } finally {
            if (needsLegacyShellIdentity) instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }
    private data class Reference(val text: String, val samples: Int, val peak: Float, val rms: Double)

    private fun own01Reference(): Reference {
        val context = InstrumentationRegistry.getInstrumentation().context
        val fixture = JSONObject(context.assets.open(FIXTURE_ASSET).bufferedReader(Charsets.UTF_8).readText())
        val sentence = sentences(fixture.getJSONArray("sentences")).first { it.getString("id") == "OWN01" }
        val male = sentence.getJSONObject("audio").getJSONObject("male")
        return Reference(
            text = sentence.getString("text"),
            samples = male.getInt("samples"),
            peak = male.getDouble("peak").toFloat(),
            rms = male.getDouble("rms"),
        )
    }

    private fun sentences(array: JSONArray): List<JSONObject> = (0 until array.length()).map { array.getJSONObject(it) }

    /** 16-bit PCM mono WAV. Samples are clamped to [-1, 1]. */
    private fun writeWav(file: File, samples: FloatArray, sampleRate: Int) {
        val dataBytes = samples.size * 2
        val buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray()).putInt(36 + dataBytes).put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(sampleRate).putInt(sampleRate * 2).putShort(2).putShort(16)
        buf.put("data".toByteArray()).putInt(dataBytes)
        for (x in samples) buf.putShort((x.coerceIn(-1f, 1f) * 32767f).toInt().toShort())
        file.writeBytes(buf.array())
    }

    private companion object {
        const val MODEL_ASSET = "tiny-voca-neural-egyptian-fp32.onnx"
        const val FIXTURE_ASSET = "egyptian_owner_sentences_reference_lexicon_on.json"
        const val WAV_NAME = "dahrooga-own01-male-companion.wav"
    }
}
