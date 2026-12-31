package com.drak.ai.voice.egyptian

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

sealed interface EgyptianPlayback {
    data class Completed(val frames: Int) : EgyptianPlayback
    data object Cancelled : EgyptianPlayback
    data class Failed(val reason: String) : EgyptianPlayback
}

/**
 * Plays mono float PCM through AudioTrack (API 27 compatible). Blocking: call from a worker thread.
 * Returns [EgyptianPlayback.Completed] only after the playback head has reached the last frame.
 * It never substitutes silence or another voice when something fails.
 */
class EgyptianAudioPlayer {
    @Volatile private var active: AudioTrack? = null

    fun play(samples: FloatArray, sampleRateHz: Int, volume: Float, cancelled: () -> Boolean): EgyptianPlayback {
        if (samples.isEmpty()) return EgyptianPlayback.Failed("الموجة الصوتية فارغة")
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRateHz, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT,
        )
        if (minBuffer <= 0) return EgyptianPlayback.Failed("تنسيق الصوت غير مدعوم على الجهاز (min=$minBuffer)")
        val bufferBytes = maxOf(minBuffer, sampleRateHz * Float.SIZE_BYTES / 2)
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setSampleRate(sampleRateHz)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            return EgyptianPlayback.Failed("تعذّر فتح مخرج الصوت: ${e.message?.take(120)}")
        }
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            return EgyptianPlayback.Failed("مخرج الصوت لم يُهيّأ")
        }
        runCatching { track.setVolume(volume.coerceIn(0f, 1f)) }
        active = track
        try {
            track.play()
            var offset = 0
            // Non-blocking writes: a blocking write cannot be woken up by stop(), so cancellation
            // would hang the worker. Poll the cancel flag between short waits instead.
            while (offset < samples.size) {
                if (cancelled()) return EgyptianPlayback.Cancelled
                val written = track.write(
                    samples, offset, samples.size - offset, AudioTrack.WRITE_NON_BLOCKING,
                )
                when {
                    written < 0 -> return EgyptianPlayback.Failed("خطأ أثناء تشغيل الصوت ($written)")
                    written == 0 -> Thread.sleep(5)
                    else -> offset += written
                }
            }
            val durationMs = samples.size * 1000L / sampleRateHz
            val deadline = System.currentTimeMillis() + durationMs + 3_000L
            while (track.playbackHeadPosition < samples.size) {
                if (cancelled()) return EgyptianPlayback.Cancelled
                if (System.currentTimeMillis() > deadline) return EgyptianPlayback.Failed("انتهت مهلة تشغيل الصوت")
                Thread.sleep(20)
            }
            return EgyptianPlayback.Completed(samples.size)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            return EgyptianPlayback.Cancelled
        } catch (e: Exception) {
            return EgyptianPlayback.Failed("فشل تشغيل الصوت: ${e.message?.take(120)}")
        } finally {
            active = null
            runCatching { track.stop() }
            track.release()
        }
    }

    /**
     * Stops the current playback from another thread. The worker sees cancellation through its own
     * flag within one 5 ms poll; this only silences the output early. Safe when nothing is playing.
     */
    fun stop() {
        val track = active ?: return
        runCatching { track.stop() }
    }
}
