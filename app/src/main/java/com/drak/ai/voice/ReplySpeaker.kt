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

/** Minimal seam over the platform engine so the speaking lifecycle can be tested with a controllable fake (real engines are only exercised on devices). */
interface TtsEngine {
    fun setLanguage(locale: Locale): Int
    fun setRateAndPitch(rate: Float, pitch: Float)
    /** Queues [text] replacing anything playing; true if the engine accepted it. */
    fun speak(text: String, volume: Float, id: String): Boolean
    fun stop()
    fun shutdown()
    /** Human-readable description of the platform engines (empty for fakes), used only in diagnostics. */
    fun info(): String = ""
}

/** Engine callbacks, always tagged with the utterance id they belong to. */
interface TtsEvents {
    fun onStart(id: String?)
    fun onRange(id: String?)
    fun onDone(id: String?)
    fun onError(id: String?)
    fun onStop(id: String?)
}

typealias TtsFactory = (onInit: (Int) -> Unit, events: TtsEvents) -> TtsEngine

/** The real Android TextToSpeech behind [TtsEngine]. */
class AndroidTts(context: Context, onInit: (Int) -> Unit, private val events: TtsEvents) : TtsEngine {
    private var tts: TextToSpeech? = null
    init {
        tts = TextToSpeech(context) { code ->
            if (code == TextToSpeech.SUCCESS) tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = events.onStart(utteranceId)
                /** Word boundaries (API 26+, engine-dependent): the only real timing signal available. */
                override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) = events.onRange(utteranceId)
                override fun onDone(utteranceId: String?) = events.onDone(utteranceId)
                @Deprecated("deprecated in API 21") override fun onError(utteranceId: String?) = events.onError(utteranceId)
                override fun onError(utteranceId: String?, errorCode: Int) = events.onError(utteranceId)
                override fun onStop(utteranceId: String?, interrupted: Boolean) = events.onStop(utteranceId)
            })
            onInit(code)
        }
    }
    override fun setLanguage(locale: Locale): Int = tts?.setLanguage(locale) ?: TextToSpeech.LANG_NOT_SUPPORTED
    override fun setRateAndPitch(rate: Float, pitch: Float) { tts?.setSpeechRate(rate); tts?.setPitch(pitch) }
    override fun speak(text: String, volume: Float, id: String): Boolean {
        val params = Bundle().apply { putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume) }
        return tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, id) == TextToSpeech.SUCCESS
    }
    override fun stop() { tts?.stop() }
    override fun shutdown() { tts?.shutdown(); tts = null }
    override fun info(): String = try {
        val t = tts
        val all = t?.engines?.joinToString("، ") { "${it.label} (${it.name})" }.orEmpty()
        "المحرك الافتراضي: ${t?.defaultEngine ?: "غير معروف"}؛ المحركات المثبتة: ${if (all.isBlank()) "لا شيء" else all}"
    } catch (e: Exception) { "" }
}

/**
 * Speaks assistant replies with the device's TextToSpeech engine (offline if the voice data is installed;
 * DRAK never claims offline speech without the engine reporting it ready). The orb shows SPEAKING exactly
 * while the engine is producing audio, and stop() interrupts immediately. Callbacks are matched to the
 * current utterance id, so a late callback from an old/stopped utterance can never flip the state back.
 * Arabic text is only ever spoken with an Arabic voice; without one the reply stays text.
 */
class ReplySpeaker(private val core: CoreController, private val factory: TtsFactory) {
    constructor(context: Context, core: CoreController) : this(core, { init, ev -> AndroidTts(context.applicationContext, init, ev) })

    private val _status = MutableStateFlow<SpeakerStatus>(SpeakerStatus.Starting)
    val status: StateFlow<SpeakerStatus> = _status.asStateFlow()
    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    @Volatile var rate: Float = 1.0f
    @Volatile var volume: Float = 1.0f
    /** What the device can really do, shown to the user as is (never assumed): Egyptian / generic Arabic / no Arabic / no engine. */
    private val _voiceNote = MutableStateFlow("جارٍ فحص محرك الصوت…")
    val voiceNote: StateFlow<String> = _voiceNote.asStateFlow()
    private var engine: TtsEngine? = null
    private var pendingInit: Int? = null
    private var counter = 0
    @Volatile private var currentId: String? = null

    private val events = object : TtsEvents {
        override fun onStart(id: String?) { if (id != null && id == currentId) { core.resetSpeech(); _speaking.value = true; core.begin("tts", CoreState.SPEAKING) } }
        override fun onRange(id: String?) { if (id != null && id == currentId && _speaking.value) core.pulse() }
        override fun onDone(id: String?) { endIfCurrent(id) }
        override fun onError(id: String?) { endIfCurrent(id) }
        override fun onStop(id: String?) { endIfCurrent(id) }
    }

    init { start() }

    private fun start() {
        engine = try {
            factory({ code -> onEngineInit(code) }, events)
        } catch (e: Exception) { _status.value = SpeakerStatus.Unavailable("تعذّر تشغيل محرك النطق"); _voiceNote.value = "تعذّر تشغيل محرك النطق؛ الردود تظهر نصًا"; null }
        pendingInit?.let { pendingInit = null; onEngineInit(it) }
    }

    /** Re-creates the engine and re-probes the languages, e.g. after the user installed voice data. Never interrupts a ready, speaking engine. */
    fun refresh() {
        if (_status.value is SpeakerStatus.Ready) return
        runCatching { engine?.shutdown() }
        engine = null; pendingInit = null
        _status.value = SpeakerStatus.Starting; _voiceNote.value = "جارٍ فحص محرك الصوت…"
        start()
    }

    private fun isMissing(r: Int) = r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED

    private fun onEngineInit(code: Int) {
        val t = engine
        if (t == null) { if (code == TextToSpeech.SUCCESS) pendingInit = code else noEngine(); return }
        if (code != TextToSpeech.SUCCESS) { noEngine(); return }
        val eg = t.setLanguage(Locale("ar", "EG"))
        // Only a country-level match is Egyptian; LANG_AVAILABLE means the engine has Arabic but not the Egyptian variant.
        val egyptian = eg == TextToSpeech.LANG_COUNTRY_AVAILABLE || eg == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE
        val arabicOk = egyptian || !isMissing(if (isMissing(eg)) t.setLanguage(Locale("ar")) else eg)
        when {
            egyptian -> { _voiceNote.value = "صوت عربي مصري مثبّت على هذا الجهاز (الجودة تعتمد على المحرك)"; _status.value = SpeakerStatus.Ready }
            arabicOk -> { t.setLanguage(Locale("ar")); _voiceNote.value = "صوت عربي عام (غير مصري) — اللهجة المصرية غير متاحة في محرك هذا الجهاز"; _status.value = SpeakerStatus.Ready }
            else -> {
                val info = t.info()
                val fix = "الحل: الإعدادات ← اللغة والإدخال (أو إدارة عامة) ← تحويل النص إلى كلام ← ⚙ بجانب المحرك ← تثبيت بيانات الصوت ← العربية، ثم ارجع واضغط «إعادة فحص الصوت»."
                _voiceNote.value = "لا يوجد صوت عربي مثبّت؛ الردود تظهر نصًا. ${if (info.isNotBlank()) "$info. " else ""}$fix"
                _status.value = SpeakerStatus.Unavailable("بيانات الصوت العربي غير مثبّتة (المحرك لا يدعم ar-EG ولا ar)")
            }
        }
    }

    private fun noEngine() {
        _status.value = SpeakerStatus.Unavailable("لا يوجد محرك نطق على هذا الجهاز")
        _voiceNote.value = "لا يوجد محرك نطق يعمل على الجهاز؛ الردود تظهر نصًا. الحل: ثبّت محرك نطق يدعم العربية (مثل «Speech Services by Google» من متجر التطبيقات) ثم ثبّت بيانات العربية من إعدادات تحويل النص إلى كلام، وارجع واضغط «إعادة فحص الصوت»."
    }

    private fun endIfCurrent(id: String?) { if (id != null && id == currentId) { currentId = null; finish() } }
    private fun finish() { _speaking.value = false; core.resetSpeech(); core.end("tts") }

    /** @return true if the utterance was queued. */
    fun speak(text: String, serious: Boolean = false): Boolean {
        val t = engine ?: return false
        if (_status.value !is SpeakerStatus.Ready || text.isBlank()) return false
        val style = VoiceStyle.classify(text, serious) // delivery follows the situation: greeting / explaining / joke / serious / alert
        t.setRateAndPitch((rate * style.rate).coerceIn(0.5f, 2f), style.pitch.coerceIn(0.5f, 2f))
        val id = "drak-${counter++}"
        currentId = id   // from now on only this utterance may change the speaking state; older callbacks are ignored
        val ok = t.speak(text.take(3000), volume.coerceIn(0f, 1f), id)
        if (!ok) { currentId = null; finish() }
        return ok
    }

    fun stop() { currentId = null; runCatching { engine?.stop() }; finish() }
    fun shutdown() { currentId = null; runCatching { engine?.stop(); engine?.shutdown() }; engine = null; finish() }
}
