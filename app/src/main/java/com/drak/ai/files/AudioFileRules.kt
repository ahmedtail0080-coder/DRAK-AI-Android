

package com.drak.ai.files
import android.net.Uri

/**
 * قواعد ملفات التفريغ الصوتي. لا يُخزَّن ملف الصوت؛ هذه القواعد تتحقق من الحجم والنوع
 * وتحوّل المدة إلى ثوانٍ كاملة لأغراض تقدير التكلفة والميزانية.
 */
data class PendingAudioFile(
    val uri: Uri,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val durationSeconds: Long,
)

data class AudioTranscriptionResult(
    val fileName: String,
    val durationSeconds: Long,
    val text: String,
    val truncated: Boolean,
    val referenceEstimateMicroUsd: Long?,
)

object AudioFileRules {
    const val MAX_BYTES: Int = 25_000_000
    const val MAX_TRANSCRIPT_CHARS: Int = 200_000
    const val MODEL: String = "gpt-transcribe"
    const val AUDIO_SECOND: String = "AUDIO_SECOND"

    // السعر المنشور المرجعي: 0.0045 USD/min = 0.000075 USD/sec = 75 micro-USD/sec.
    // لا يُضاف تلقائيًا إلى كتالوج الأسعار أو ميزانية المستخدم.
    private const val REFERENCE_MICRO_USD_PER_SECOND = 75L

    private val mimeByExtension = mapOf(
        "flac" to "audio/flac",
        "mp3" to "audio/mpeg",
        "mpeg" to "audio/mpeg",
        "mpga" to "audio/mpeg",
        "m4a" to "audio/mp4",
        "mp4" to "video/mp4",
        "ogg" to "audio/ogg",
        "oga" to "audio/ogg",
        "wav" to "audio/wav",
        "webm" to "audio/webm",
    )

    fun canonicalMime(fileName: String, declaredMime: String?): String? {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val canonical = mimeByExtension[ext] ?: return null
        val declared = declaredMime?.substringBefore(';')?.trim()?.lowercase()
        if (declared.isNullOrBlank() || declared == "application/octet-stream") return canonical
        val accepted = when (ext) {
            "mp3", "mpeg", "mpga" -> setOf("audio/mpeg", "audio/mp3")
            "m4a" -> setOf("audio/mp4", "audio/x-m4a", "video/mp4")
            "mp4" -> setOf("audio/mp4", "video/mp4")
            "wav" -> setOf("audio/wav", "audio/x-wav")
            "flac" -> setOf("audio/flac", "audio/x-flac")
            "ogg", "oga" -> setOf("audio/ogg", "application/ogg")
            "webm" -> setOf("audio/webm", "video/webm")
            else -> setOf(canonical)
        }
        if (declared !in accepted) return null
        return canonical
    }

    fun validSize(bytes: Long): Boolean = bytes in 1..MAX_BYTES.toLong()

    /** تقريب المدة لأعلى ثانية كاملة حتى لا نقلّل تقدير الميزانية. */
    fun billableSeconds(durationMs: Long?): Long? {
        if (durationMs == null || durationMs <= 0) return null
        return (durationMs - 1L) / 1000L + 1L
    }

    fun referenceEstimateMicroUsd(seconds: Long): Long? {
        if (seconds < 0) return null
        return runCatching { Math.multiplyExact(seconds, REFERENCE_MICRO_USD_PER_SECOND) }.getOrNull()
    }

    fun formatDuration(seconds: Long): String {
        val safe = seconds.coerceAtLeast(0)
        val hours = safe / 3600
        val minutes = (safe % 3600) / 60
        val secs = safe % 60
        return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, secs)
        else "%d:%02d".format(minutes, secs)
    }
}
