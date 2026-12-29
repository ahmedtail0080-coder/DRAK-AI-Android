package com.drak.ai.voice

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import com.drak.ai.net.Http
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Real audio path between participants:
 *   speaker text --TTS--> audio bytes --(played aloud + STT)--> text delivered to listeners.
 * The returned string is what STT actually heard, so listeners only get what is in the audio.
 */
interface VoiceChannel {
    suspend fun speakAndHear(text: String, voice: String): String

    /** Output level for the actual participant audio playback; normalized to 0..1. */
    fun setPlaybackVolume(volume: Float) = Unit
}

class OpenAiVoiceChannel(
    private val context: Context,
    private val apiKey: () -> String,
    private val ttsModel: String = "gpt-4o-mini-tts",
    private val sttModel: String = "gpt-4o-mini-transcribe",
) : VoiceChannel {
    @Volatile private var playbackVolume: Float = 0.85f
    @Volatile private var activePlayer: MediaPlayer? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun setPlaybackVolume(volume: Float) {
        val safe = volume.coerceIn(0f, 1f)
        playbackVolume = safe
        // MediaPlayer belongs to the main thread. Keep the value for the next clip and
        // update the currently playing clip immediately when one exists.
        val player = activePlayer ?: return
        val update = Runnable {
            if (activePlayer === player) runCatching { player.setVolume(safe, safe) }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) update.run() else mainHandler.post(update)
    }

    override suspend fun speakAndHear(text: String, voice: String): String =
        kotlinx.coroutines.coroutineScope {
            val auth = mapOf("Authorization" to "Bearer ${apiKey()}")
            val body = JSONObject().put("model", ttsModel).put("voice", voice)
                .put("input", text).put("response_format", "mp3").toString()
            val audio = Http.postJsonBytes("https://api.openai.com/v1/audio/speech", auth, body)

            // Play aloud while the listener's STT runs on the same bytes.
            val playing = async(Dispatchers.Main) { play(audio) }
            val heard = async {
                val raw = Http.postAudioTranscription(
                    "https://api.openai.com/v1/audio/transcriptions", auth, audio, "speech.mp3", sttModel,
                )
                JSONObject(raw).optString("text").trim()
            }
            try {
                heard.await().also { playing.await() }
            } finally {
                playing.cancel(); heard.cancel()
            }
        }

    private suspend fun play(audio: ByteArray) {
        val f = withContext(Dispatchers.IO) {
            File.createTempFile("drak_", ".mp3", context.cacheDir).also { it.writeBytes(audio) }
        }
        try {
            suspendCancellableCoroutine<Unit> { cont ->
                val mp = MediaPlayer()
                val released = AtomicBoolean(false)

                // All MediaPlayer state changes are serialized on the main thread. The
                // atomic guard makes completion, error and cancellation cleanup idempotent.
                fun release(stop: Boolean) {
                    if (!released.compareAndSet(false, true)) return
                    if (activePlayer === mp) activePlayer = null
                    if (stop) runCatching { mp.stop() }
                    runCatching { mp.release() }
                }

                fun releaseOnMain(stop: Boolean) {
                    if (Looper.myLooper() == Looper.getMainLooper()) release(stop)
                    else mainHandler.post { release(stop) }
                }

                activePlayer = mp
                cont.invokeOnCancellation { releaseOnMain(stop = true) }
                try {
                    mp.setDataSource(f.absolutePath)
                    mp.setOnCompletionListener {
                        release(stop = false)
                        if (cont.isActive) cont.resume(Unit)
                    }
                    mp.setOnErrorListener { _, what, extra ->
                        release(stop = false)
                        if (cont.isActive) cont.resumeWithException(
                            RuntimeException("MediaPlayer error $what/$extra")
                        )
                        true
                    }
                    mp.setOnPreparedListener { player ->
                        if (released.get() || !cont.isActive) {
                            release(stop = true)
                            return@setOnPreparedListener
                        }
                        try {
                            val volume = playbackVolume.coerceIn(0f, 1f)
                            player.setVolume(volume, volume)
                            player.start()
                        } catch (t: Throwable) {
                            release(stop = true)
                            if (cont.isActive) cont.resumeWithException(t)
                        }
                    }
                    mp.prepareAsync()
                } catch (t: Throwable) {
                    release(stop = true)
                    if (cont.isActive) cont.resumeWithException(t)
                }
            }
        } finally {
            f.delete()
        }
    }
}
