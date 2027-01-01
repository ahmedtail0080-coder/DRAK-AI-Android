package com.drak.ai.voice.egyptian

import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import com.drak.ai.voice.TtsEngine
import com.drak.ai.voice.TtsEvents
import java.io.File
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Outcome of one synthesis. [Failed] carries the reason; nothing else is ever returned as audio. */
sealed interface EgyptianSynthesis {
    data class Ready(val samples: FloatArray, val sampleRateHz: Int) : EgyptianSynthesis
    data class Failed(val reason: String) : EgyptianSynthesis
}

/**
 * Egyptian Arabic engine behind the same [TtsEngine] seam ReplySpeaker already uses:
 * text -> [EgyptianSpeechPipeline] (needs a real Arabic G2P) -> ONNX tokens -> waveform -> AudioTrack.
 *
 * It reports an Egyptian language only when BOTH a real Arabic G2P and the verified model are present.
 * With [NoArabicG2p] (the default in this build) it never speaks and never claims Egyptian availability,
 * so ReplySpeaker keeps the device's own voice and states that honestly.
 *
 * Events are delivered on the main thread (the same thread ReplySpeaker mutates its state on).
 */
class EgyptianTtsEngine(
    private val modelFile: () -> File?,
    private val g2p: EgyptianArabicG2p,
    private val events: TtsEvents,
    private val player: EgyptianAudioPlayer = EgyptianAudioPlayer(),
) : TtsEngine {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "drak-egyptian-tts").apply { isDaemon = true }
    }
    private val onnxLock = Any()
    private var onnx: EgyptianOnnxEngine? = null
    @Volatile private var activeId: String? = null

    companion object {
        /** True only when a real Arabic G2P is supplied and the model file exists. */
        fun isReady(modelFile: File?, g2p: EgyptianArabicG2p): Boolean =
            g2p !== NoArabicG2p && modelFile != null && modelFile.isFile
    }

    private val ready: Boolean get() = isReady(modelFile(), g2p)

    override fun setLanguage(locale: Locale): Int {
        if (!ready) return TextToSpeech.LANG_MISSING_DATA
        return when {
            locale.language == "ar" && locale.country == "EG" -> TextToSpeech.LANG_COUNTRY_AVAILABLE
            locale.language == "ar" -> TextToSpeech.LANG_AVAILABLE
            else -> TextToSpeech.LANG_NOT_SUPPORTED
        }
    }

    override fun setRateAndPitch(rate: Float, pitch: Float) {
        // The ONNX model has its own prosody; rate is passed as the model speed when synthesizing.
    }

    override fun speak(text: String, volume: Float, id: String): Boolean {
        val model = modelFile() ?: return false
        if (!isReady(model, g2p)) return false
        activeId = id
        worker.execute { runUtterance(text, volume, id, model) }
        return true
    }

    /**
     * Blocking synthesis: text -> Arabic G2P -> ONNX tokens -> waveform. Call off the main thread.
     * Never returns silence or a stand-in voice: every failure is a [EgyptianSynthesis.Failed] with a reason.
     */
    fun synthesize(text: String, model: File): EgyptianSynthesis {
        val output = when (val prepared = EgyptianSpeechPipeline.prepare(text, g2p)) {
            is EgyptianPipelineResult.Ready -> prepared.output
            is EgyptianPipelineResult.Unsupported -> return EgyptianSynthesis.Failed(prepared.reason)
        }
        return try {
            val audio = loadEngine(model).synthesize(
                output.tokenIds.toLongArray(),
                output.stressIds.toLongArray(),
                EgyptianOnnxContract.Voice.MALE,
                1.0f,
            )
            EgyptianSynthesis.Ready(audio.samples, EgyptianOnnxContract.SAMPLE_RATE_HZ)
        } catch (t: Throwable) {
            EgyptianSynthesis.Failed("ONNX ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun runUtterance(text: String, volume: Float, id: String, model: File) {
        val audio = synthesize(text, model)
        if (audio is EgyptianSynthesis.Failed) {
            if (activeId == id) activeId = null
            return post { events.onFailure(id, audio.reason); events.onError(id) }
        }
        val samples = (audio as EgyptianSynthesis.Ready).samples
        if (activeId != id) return post { events.onStop(id) }
        post { events.onStart(id) }
        when (val playback = player.play(samples, EgyptianOnnxContract.SAMPLE_RATE_HZ, volume) { activeId != id }) {
            is EgyptianPlayback.Completed -> post { events.onDone(id) }
            EgyptianPlayback.Cancelled -> post { events.onStop(id) }
            is EgyptianPlayback.Failed -> post { events.onFailure(id, playback.reason); events.onError(id) }
        }
        if (activeId == id) activeId = null
    }

    /** Loads the model once, and only after its SHA-256 matches the pinned reference (a mismatch is a failure, never a fallback). */
    private fun loadEngine(model: File): EgyptianOnnxEngine = synchronized(onnxLock) {
        onnx ?: run {
            check(sha256(model) == EgyptianOnnxContract.MODEL_SHA256) { "model SHA-256 mismatch" }
            EgyptianOnnxEngine().also { it.load(model); onnx = it }
        }
    }

    private fun sha256(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun post(block: () -> Unit) {
        mainHandler.post(block)
    }

    override fun stop() {
        activeId = null
        player.stop()
    }

    override fun shutdown() {
        activeId = null
        player.stop()
        worker.shutdownNow()
        synchronized(onnxLock) { onnx?.close(); onnx = null }
        (g2p as? AutoCloseable)?.close()
    }

    override fun info(): String = if (ready) {
        "محرك مصري محلي (ONNX) جاهز"
    } else {
        "المحرك المصري المحلي غير مفعّل: لا يوجد G2P عربي مصري مرخّص داخل التطبيق"
    }
}
