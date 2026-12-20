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
import com.drak.ai.ai.VoiceStyle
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
    /** What the device can really do, shown to the user as is (never assumed): Egyptian / generic Arabic / no Arabic / no engine. */
    private val _voiceNote = MutableStateFlow("جارٍ فحص محرك الصوت…")
    val voiceNote: StateFlow<String> = _voiceNote.asStateFlow()
    private var tts: TextToSpeech? = null
    private var counter = 0

    init {
        tts = try {
            TextToSpeech(context.applicationContext) { code ->
                val t = tts
                if (code != TextToSpeech.SUCCESS || t == null) { _status.value = SpeakerStatus.Unavailable("لا يوجد محرك نطق على هذا الجهاز"); _voiceNote.value = "لا يوجد محرك نطق؛ الردود تظهر نصًا"; return@TextToSpeech }
                val eg = t.setLanguage(Locale("ar", "EG"))
                val egOk = eg != TextToSpeech.LANG_MISSING_DATA && eg != TextToSpeech.LANG_NOT_SUPPORTED
                val ar = if (egOk) eg else t.setLanguage(Locale("ar"))
                _voiceNote.value = when {
                    egOk -> "صوت عربي مصري مثبّت على هذا الجهاز (الجودة تعتمد على المحرك)"
                    ar != TextToSpeech.LANG_MISSING_DATA && ar != TextToSpeech.LANG_NOT_SUPPORTED -> "صوت عربي عام (غير مصري) — اللهجة المصرية غير متاحة في محرك هذا الجهاز"
                    else -> "لا يوجد صوت عربي مثبّت؛ الردود تظهر نصًا" 
                }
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
        } catch (e: Exception) { _status.value = SpeakerStatus.Unavailable("تعذّر تشغيل محرك النطق"); _voiceNote.value = "تعذّر تشغيل محرك النطق؛ الردود تظهر نصًا"; null }
    }

    private fun finish() { _speaking.value = false; core.resetSpeech(); core.end("tts") }

    /** @return true if the utterance was queued. */
    fun speak(text: String, serious: Boolean = false): Boolean {
        val t = tts ?: return false
        if (_status.value !is SpeakerStatus.Ready || text.isBlank()) return false
        val style = VoiceStyle.classify(text, serious) // delivery follows the situation: greeting / explaining / joke / serious / alert
        t.setSpeechRate((rate * style.rate).coerceIn(0.5f, 2f))
        t.setPitch(style.pitch.coerceIn(0.5f, 2f))
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume.coerceIn(0f, 1f)) }
        return t.speak(text.take(3000), TextToSpeech.QUEUE_FLUSH, params, "drak-${counter++}") == TextToSpeech.SUCCESS
    }

    fun stop() { tts?.stop(); finish() }
    fun shutdown() { runCatching { tts?.stop(); tts?.shutdown() }; tts = null; finish() }
}
