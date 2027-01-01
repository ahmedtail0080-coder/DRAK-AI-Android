package com.drak.ai.voice

import android.content.Context
import android.media.MediaPlayer
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.drak.ai.orb.CoreController
import com.drak.ai.orb.CoreState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.drak.ai.ai.VoiceStyle
import com.drak.ai.net.Http
import com.drak.ai.voice.egyptian.EgyptianVoiceRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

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
    /** Why an utterance failed (shown to the user). Default no-op, so existing engines need no change. */
    fun onFailure(id: String?, reason: String) {}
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
    /**
     * Pick an installed embedded voice. A language match alone is not enough:
     * some engines expose network voices or voices that still need data downloads.
     * Android's Voice API is available from API 21; this app's minimum is API 27.
     */
    override fun setLanguage(locale: Locale): Int {
        val service = tts ?: return TextToSpeech.LANG_NOT_SUPPORTED
        val platformVoices = runCatching { service.voices?.toList().orEmpty() }
            .getOrElse { return TextToSpeech.LANG_NOT_SUPPORTED }
        if (platformVoices.isEmpty()) return TextToSpeech.LANG_MISSING_DATA

        val candidates = platformVoices.map { voice ->
            val features = runCatching { voice.features }.getOrNull()
            OfflineTtsVoiceCandidate(
                name = voice.name,
                localeTag = voice.locale.toLanguageTag(),
                quality = voice.quality,
                requiresNetwork = voice.isNetworkConnectionRequired,
                needsAdditionalData = features == null ||
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED in features,
            )
        }
        val selected = OfflineTtsVoiceSelector.choose(candidates, locale)
            ?: return TextToSpeech.LANG_MISSING_DATA
        val platformVoice = platformVoices.firstOrNull { it.name == selected.name }
            ?: return TextToSpeech.LANG_MISSING_DATA
        val result = runCatching { service.setVoice(platformVoice) }
            .getOrDefault(TextToSpeech.ERROR)
        if (result != TextToSpeech.SUCCESS) return TextToSpeech.LANG_MISSING_DATA

        return if (locale.country.isNotBlank() &&
            platformVoice.locale.country.equals(locale.country, ignoreCase = true)
        ) TextToSpeech.LANG_COUNTRY_AVAILABLE else TextToSpeech.LANG_AVAILABLE
    }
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
class ReplySpeaker(
    private val core: CoreController,
    private val cloudContext: Context? = null,
    private val cloudApiKey: () -> String = { "" },
    private val cloudEnabled: () -> Boolean = { false },
    private val factory: TtsFactory,
) {
    constructor(context: Context, core: CoreController) :
        this(core, context.applicationContext, { "" }, { false }, EgyptianVoiceRoute.factory(context.applicationContext))

    constructor(context: Context, core: CoreController, apiKey: () -> String, cloudEnabled: () -> Boolean) :
        this(core, context.applicationContext, apiKey, cloudEnabled, EgyptianVoiceRoute.factory(context.applicationContext))

    private val cloudScopeDelegate = lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    private val cloudScope by cloudScopeDelegate
    private var cloudJob: Job? = null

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
        override fun onFailure(id: String?, reason: String) { if (id != null && id == currentId) _voiceNote.value = "تعذّر النطق: $reason" }
    }

    init { start() }

    private fun start() {
        engine = try {
            factory({ code -> onEngineInit(code) }, events)
        } catch (e: Exception) { _status.value = SpeakerStatus.Unavailable("تعذّر تشغيل محرك النطق"); _voiceNote.value = "تعذّر تشغيل محرك النطق؛ الردود تظهر نصًا"; null }
        pendingInit?.let { pendingInit = null; onEngineInit(it) }
    }

    /** Re-creates the engine and re-probes the languages, e.g. after the user installed voice data. Never interrupts a ready, speaking engine. */
    fun refresh(force: Boolean = false) {
        if (_speaking.value) return
        if (!force && _status.value is SpeakerStatus.Ready) return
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
        if (text.isBlank()) return false
        val local = engine
        val useCloud = cloudEnabled() && cloudApiKey().isNotBlank() && cloudContext != null
        if (useCloud) return speakCloud(text, serious)
        if (local == null || _status.value !is SpeakerStatus.Ready) return false
        val style = VoiceStyle.classify(text, serious)
        local.setRateAndPitch((rate * style.rate).coerceIn(0.5f, 2f), style.pitch.coerceIn(0.5f, 2f))
        val id = "drak-${counter++}"
        currentId = id
        val ok = local.speak(text.take(3000), volume.coerceIn(0f, 1f), id)
        if (!ok) { currentId = null; finish() }
        return ok
    }

    /**
     * Reads text using only the installed device TTS engine. It never calls a cloud
     * provider, even when cloud speech is enabled for ordinary assistant replies.
     */
    fun speakLocalOnly(text: String, serious: Boolean = false): Boolean {
        if (text.isBlank()) return false
        val local = engine
        if (local == null || _status.value !is SpeakerStatus.Ready) return false
        val style = VoiceStyle.classify(text, serious)
        local.setRateAndPitch((rate * style.rate).coerceIn(0.5f, 2f), style.pitch.coerceIn(0.5f, 2f))
        val id = "drak-local-${counter++}"
        currentId = id
        val ok = local.speak(text.take(3000), volume.coerceIn(0f, 1f), id)
        if (!ok) { currentId = null; finish() }
        return ok
    }

    /** Optional, explicitly enabled OpenAI TTS fallback. Text is sent to OpenAI and may incur API charges. */
    private fun speakCloud(text: String, serious: Boolean): Boolean {
        val context = cloudContext ?: return false
        val key = cloudApiKey().trim()
        if (key.isBlank()) return false
        val id = "drak-cloud-${counter++}"
        cloudJob?.cancel()
        currentId = id
        _speaking.value = true
        core.resetSpeech()
        core.begin("tts", CoreState.SPEAKING)
        val style = VoiceStyle.classify(text, serious)
        cloudJob = cloudScope.launch {
            try {
                val payload = JSONObject()
                    .put("model", "gpt-4o-mini-tts")
                    .put("voice", "nova")
                    .put("input", text.take(3000))
                    .put("response_format", "mp3")
                    .put("speed", (rate * style.rate).coerceIn(0.75f, 1.25f))
                val audio = Http.postJsonBytes(
                    "https://api.openai.com/v1/audio/speech",
                    mapOf("Authorization" to "Bearer $key"),
                    payload.toString(),
                )
                if (currentId != id) return@launch
                playCloudAudio(context, audio)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (currentId == id) _voiceNote.value = "تعذّر النطق السحابي: ${e.message?.take(120)}"
            } finally {
                if (currentId == id) { currentId = null; finish() }
            }
        }
        return true
    }

    private suspend fun playCloudAudio(context: Context, audio: ByteArray) {
        require(audio.isNotEmpty() && audio.size <= 12 * 1024 * 1024) { "ملف الصوت فارغ أو أكبر من الحد المسموح" }
        val file = withContext(Dispatchers.IO) {
            File.createTempFile("drak_tts_", ".mp3", context.cacheDir).also { it.writeBytes(audio) }
        }
        try {
            suspendCancellableCoroutine<Unit> { cont ->
                val player = MediaPlayer()
                cont.invokeOnCancellation {
                    runCatching { if (player.isPlaying) player.stop() }
                    runCatching { player.release() }
                }
                try {
                    player.setDataSource(file.absolutePath)
                    player.setOnPreparedListener { it.start() }
                    player.setOnCompletionListener {
                        runCatching { it.release() }
                        if (cont.isActive) cont.resume(Unit)
                    }
                    player.setOnErrorListener { mp, what, extra ->
                        runCatching { mp.release() }
                        if (cont.isActive) cont.resumeWithException(IllegalStateException("MediaPlayer $what/$extra"))
                        true
                    }
                    player.prepareAsync()
                } catch (e: Exception) {
                    runCatching { player.release() }
                    if (cont.isActive) cont.resumeWithException(e)
                }
            }
        } finally {
            file.delete()
        }
    }

    fun stop() {
        currentId = null
        cloudJob?.cancel(); cloudJob = null
        runCatching { engine?.stop() }
        finish()
    }
    fun shutdown() {
        currentId = null
        cloudJob?.cancel(); cloudJob = null
        runCatching { engine?.stop(); engine?.shutdown() }
        engine = null
        finish()
        if (cloudScopeDelegate.isInitialized()) cloudScope.cancel()
    }
}
