package com.drak.ai.voice.egyptian

import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.voice.TtsEvents
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Production path on new Egyptian sentences: text -> companion eSpeak G2P -> Kotlin frontend -> ONNX -> WAV.
 *
 * Unlike the OWN01/OWN02 tests, these sentences are not in any fixture. Each Arabic run's G2P result is
 * recorded (null = the companion failed), and a sentence counts as produced only when it yields finite,
 * non-silent audio. Failures are recorded with their reason and are never replaced by a fallback.
 *
 * Outputs (API 29+ only, MediaStore Downloads): dahrooga-prod-P01.wav .. P15.wav and dahrooga-prod-manifest.json.
 * On API 27 the G2P, ONNX and waveform checks still run; the files are not exported.
 */
@RunWith(AndroidJUnit4::class)
class ProductionSentencesCiTest {
    private lateinit var modelFile: File
    private lateinit var client: EspeakCompanionClient

    private val noEvents = object : TtsEvents {
        override fun onStart(id: String?) {}
        override fun onRange(id: String?) {}
        override fun onDone(id: String?) {}
        override fun onError(id: String?) {}
        override fun onStop(id: String?) {}
    }

    private class RecordingG2p(private val inner: EgyptianArabicG2p) : EgyptianArabicG2p {
        val calls = mutableListOf<Pair<String, String?>>()
        override fun arabicRunToIpa(run: String): String? {
            val ipa = inner.arabicRunToIpa(run)
            calls += run to ipa
            return ipa
        }
    }

    @Before
    fun setUp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val assets = instrumentation.context.assets
        assertTrue("androidTest model asset missing", runCatching { assets.open(MODEL_ASSET).use { } }.isSuccess)
        modelFile = File(instrumentation.targetContext.filesDir, MODEL_ASSET)
        assets.open(MODEL_ASSET).use { input -> modelFile.outputStream().use { input.copyTo(it) } }
        client = EspeakCompanionClient(instrumentation.targetContext)
        assertTrue("companion ${EspeakCompanionClient.PACKAGE} must be installed and ready", client.connect())
    }

    @After
    fun tearDown() {
        client.disconnect()
    }

    @Test
    fun newEgyptianSentencesThroughProductionG2pAndOnnxProduceAudio() {
        val outDir = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "prod-out")
        outDir.mkdirs()
        val results = mutableListOf<JSONObject>()

        SENTENCES.forEachIndexed { index, text ->
            val id = "P%02d".format(index + 1)
            val g2p = RecordingG2p(CompanionArabicG2p(client))
            val engine = EgyptianTtsEngine({ modelFile }, g2p, noEvents)
            val entry = JSONObject().put("id", id).put("text", text)

            val synthesis = try {
                engine.synthesize(text, modelFile)
            } catch (t: Throwable) {
                EgyptianSynthesis.Failed("exception ${t.javaClass.simpleName}: ${t.message}")
            }
            entry.put(
                "g2p_runs",
                JSONArray(g2p.calls.map { (run, ipa) ->
                    JSONObject().put("run", run).put("ipa", ipa ?: JSONObject.NULL)
                }),
            )

            var wavFile: File? = null
            when (synthesis) {
                is EgyptianSynthesis.Ready -> {
                    val stats = measure(synthesis.samples)
                    val silent = stats.peak < MIN_PEAK || stats.durationS < MIN_DURATION_S
                    if (silent) {
                        entry.put("status", "failed").put("reason", "silent or too short: peak=${stats.peak} duration=${stats.durationS}")
                    } else {
                        val wav = File(outDir, "$id.wav")
                        writeWav(wav, synthesis.samples, synthesis.sampleRateHz)
                        wavFile = wav
                        entry.put("status", "ok")
                            .put("sample_rate_hz", synthesis.sampleRateHz)
                            .put("samples", stats.samples)
                            .put("duration_s", stats.durationS)
                            .put("peak", stats.peak)
                            .put("rms", stats.rms)
                            .put("clipped_samples", stats.clipped)
                            .put("wav_bytes", wav.length())
                            .put("wav_sha256", sha256(wav))
                    }
                }
                is EgyptianSynthesis.Failed -> entry.put("status", "failed").put("reason", synthesis.reason)
            }
            results += entry
            Log.i("DrakEgyptianTts", "PROD_SENTENCE id=$id status=${entry.getString("status")} reason=${entry.optString("reason")}")

            wavFile?.let { exportToDownloads(it, "dahrooga-prod-$id.wav", "audio/wav") }
        }

        val manifest = JSONObject()
            .put("sdk", Build.VERSION.SDK_INT)
            .put("model_sha256", sha256(modelFile))
            .put("sentences", JSONArray(results))
        val manifestFile = File(outDir, "manifest.json")
        manifestFile.writeText(manifest.toString(2), Charsets.UTF_8)
        exportToDownloads(manifestFile, "dahrooga-prod-manifest.json", "application/json")

        val failed = results.filter { it.getString("status") != "ok" }
        assertTrue(
            "production sentences not produced: " + failed.joinToString("; ") { "${it.getString("id")}: ${it.optString("reason")}" },
            failed.isEmpty(),
        )
        assertEquals(SENTENCES.size, results.count { it.getString("status") == "ok" })
    }

    private data class Stats(val samples: Int, val durationS: Double, val peak: Float, val rms: Double, val clipped: Int)

    private fun measure(samples: FloatArray): Stats {
        var peak = 0f
        var sumSq = 0.0
        var clipped = 0
        for (x in samples) {
            val a = kotlin.math.abs(x)
            if (a > peak) peak = a
            if (a >= 0.999f) clipped++
            sumSq += x.toDouble() * x.toDouble()
        }
        val rms = if (samples.isEmpty()) 0.0 else sqrt(sumSq / samples.size)
        return Stats(samples.size, samples.size / SAMPLE_RATE.toDouble(), peak, rms, clipped)
    }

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

    private fun sha256(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n <= 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** MediaStore Downloads export (API 29+). Throws on failure so a missing export cannot pass silently. */
    private fun exportToDownloads(source: File, name: String, mime: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val resolver = InstrumentationRegistry.getInstrumentation().targetContext.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        resolver.delete(
            collection,
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
            arrayOf(name, Environment.DIRECTORY_DOWNLOADS + "/"),
        )
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: error("MediaStore could not create $name")
        try {
            resolver.openOutputStream(uri, "w")?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            } ?: error("MediaStore returned no output stream for $name")
            val published = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            check(resolver.update(uri, published, null, null) == 1) { "MediaStore could not publish $name" }
            Log.i("DrakEgyptianTts", "PROD_EXPORT=OK name=$name bytes=${source.length()}")
        } catch (failure: Throwable) {
            resolver.delete(uri, null, null)
            throw failure
        }
    }

    private companion object {
        const val MODEL_ASSET = "tiny-voca-neural-egyptian-fp32.onnx"
        const val SAMPLE_RATE = 24_000
        const val MIN_PEAK = 0.01f
        const val MIN_DURATION_S = 0.5

        /** New Egyptian sentences, not used in any earlier fixture or test. */
        val SENTENCES = listOf(
            "أهلاً يا أحمد، عامل إيه النهارده؟",
            "أنا دحروجة، موجودة معاك وسمعاك.",
            "تعالى نكمل شغلنا ونشوف وصلنا لفين.",
            "بص، عندي فكرة ممكن تطور المشروع بشكل كبير.",
            "متقلقش، أنا هشرح لك الموضوع خطوة بخطوة.",
            "صباح الخير، نورت البيت.",
            "إنت فين دلوقتي؟ اتأخرت كتير.",
            "مش عارف أقولك إيه، الموضوع غريب شوية.",
            "ممكن تفتحلي الملف ده من فضلك؟",
            "يوم الخميس تلاتاشر يناير سنة ألفين وسبعة وعشرين، الساعة تلاتة العصر.",
            "لا، مش كده خالص! استنى شوية، خليني أفكر.",
            "ليه بتزعق كده؟ اهدى وقولي المشكلة إيه.",
            "ياه، ده خبر حلو جدًا! مبروك يا صاحبي!",
            "أنا آسف جدًا على التأخير، والله ما كان قصدي.",
            "ماشي يا باشا، هنعمل كده بكرة الصبح، وبلاش قلق، كل حاجة هتبقى تمام.",
        )
    }
}
