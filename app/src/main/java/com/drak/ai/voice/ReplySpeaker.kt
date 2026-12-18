package com.drak.ai.voice

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.drak.ai.orb.CoreController
import com.drak.ai.orb.CoreState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

sealed interface SpeakerStatus {
    object Starting : SpeakerStatus
    object Ready : SpeakerStatus
    /** No usable engine/voice. [reason] is shown to the user as is. */
    data class Unavailable(val reason: String) : SpeakerStatus
}

/**
 * Speaks assistant replies with the device's TextToSpeech engine (offline if the voice data is installed;
 * DRAK never claims offline speech without the engine reporting it ready). The orb shows SPEAKING exactly
 * while the engine is producing audio, and stop() interrupts immediately.
 */
class ReplySpeaker(context: Context, private val core: CoreController) {
    private val _status = MutableStateFlow<SpeakerStatus>(SpeakerStatus.Starting)
    val status: StateFlow<SpeakerStatus> = _status.asStateFlow()
    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    @Volatile var rate: Float = 1.0f
    @Volatile var volume: Float = 1.0f
    private var tts: TextToSpeech? = null
    private var counter = 0

    init {
        tts = try {
            TextToSpeech(context.applicationContext) { code ->
                val t = tts
                if (code != TextToSpeech.SUCCESS || t == null) { _status.value = SpeakerStatus.Unavailable("لا يوجد محرك نطق على هذا الجهاز"); return@TextToSpeech }
                val ar = t.setLanguage(Locale("ar"))
                _status.value = if (ar == TextToSpeech.LANG_MISSING_DATA || ar == TextToSpeech.LANG_NOT_SUPPORTED) {
                    val en = t.setLanguage(Locale.getDefault())
                    if (en == TextToSpeech.LANG_MISSING_DATA || en == TextToSpeech.LANG_NOT_SUPPORTED)
                        SpeakerStatus.Unavailable("بيانات الصوت العربي غير مثبّتة (ثبّتها من إعدادات تحويل النص إلى كلام)")
                    else SpeakerStatus.Ready   // works, but not with an Arabic voice
                } else SpeakerStatus.Ready
                t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) { core.resetSpeech(); _speaking.value = true; core.begin("tts", CoreState.SPEAKING) }
                    /** Word boundaries (API 26+, engine-dependent): the only real timing signal available; absent on engines that do not emit it. */
                    override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) { core.pulse() }
                    override fun onDone(utteranceId: String?) { finish() }
                    @Deprecated("deprecated in API 21") override fun onError(utteranceId: String?) { finish() }
                    override fun onError(utteranceId: String?, errorCode: Int) { finish() }
                    override fun onStop(utteranceId: String?, interrupted: Boolean) { finish() }
                })
            }
        } catch (e: Exception) { _status.value = SpeakerStatus.Unavailable("تعذّر تشغيل محرك النطق"); null }
    }

    private fun finish() { _speaking.value = false; core.resetSpeech(); core.end("tts") }

    /** @return true if the utterance was queued. */
    fun speak(text: String): Boolean {
        val t = tts ?: return false
        if (_status.value !is SpeakerStatus.Ready || text.isBlank()) return false
        t.setSpeechRate(rate.coerceIn(0.5f, 2f))
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume.coerceIn(0f, 1f)) }
        return t.speak(text.take(3000), TextToSpeech.QUEUE_FLUSH, params, "drak-${counter++}") == TextToSpeech.SUCCESS
    }

    fun stop() { tts?.stop(); finish() }
    fun shutdown() { runCatching { tts?.stop(); tts?.shutdown() }; tts = null; finish() }
}
