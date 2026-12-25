package com.drak.ai.voice

import com.drak.ai.orb.CoreController
import com.drak.ai.orb.CoreState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Seam over android.speech.SpeechRecognizer (in-app recognition: no external Google dialog). */
interface SpeechEngine {
    fun available(): Boolean
    fun start(language: String, cb: SpeechCallback)
    /** Ends capture and asks for the final result. */
    fun stop()
    /** Drops the session without a result. */
    fun cancel()
    fun destroy()
}

interface SpeechCallback {
    fun onReady()
    fun onPartial(text: String)
    fun onFinal(text: String?)
    fun onError(code: Int)
}

enum class ListenPhase { IDLE, LISTENING, PROCESSING }
data class ListenUi(val phase: ListenPhase = ListenPhase.IDLE, val partial: String = "", val language: String = "", val message: String? = null)

/**
 * One in-app dictation session at a time. The microphone is only started by [onPermissionResult] after the user pressed
 * the mic button and Android granted RECORD_AUDIO; LISTENING is shown only while the engine is really capturing, and every
 * end (final result, error, cancel, stop) clears it. Callbacks are tied to a session number so a late callback of an
 * older/cancelled session cannot change the state. Only text the recognizer returned is ever delivered, and it is delivered
 * to [onText] (the input box) — never sent automatically.
 */
class Dictation(
    private val core: CoreController,
    private val engine: SpeechEngine,
    private val onText: (String) -> Unit,
    private val log: (String) -> Unit = {},
    private val languages: List<String> = listOf("ar-EG", "ar"),
    /** Called at the end of every session: [delivered] = text was handed to [onText]; [message] = reason when it ended without text (null = user cancelled). */
    private val onEnded: (delivered: Boolean, message: String?) -> Unit = { _, _ -> },
) {
    private val _ui = MutableStateFlow(ListenUi())
    val ui: StateFlow<ListenUi> = _ui.asStateFlow()
    private var session = 0
    private var langIndex = 0
    private var gotAudioText = false

    fun onPermissionResult(granted: Boolean) {
        if (!granted) { log("microphone permission denied"); _ui.value = ListenUi(message = DENIED); return }
        if (_ui.value.phase != ListenPhase.IDLE) return // already listening: ignore a second tap/permission result
        if (!engine.available()) { _ui.value = ListenUi(message = NO_RECOGNIZER); return }
        langIndex = 0
        begin()
    }

    private fun begin() {
        val my = ++session
        _ui.value = ListenUi(ListenPhase.LISTENING, language = languages[langIndex])
        core.begin(SOURCE, CoreState.LISTENING)
        try {
            engine.start(languages[langIndex], object : SpeechCallback {
                override fun onReady() {}
                override fun onPartial(text: String) { if (my == session && _ui.value.phase != ListenPhase.IDLE) _ui.value = _ui.value.copy(partial = text) }
                override fun onFinal(text: String?) { if (my == session) finishWith(text) }
                override fun onError(code: Int) { if (my == session) handleError(code) }
            })
        } catch (e: Exception) { session++; end(NO_RECOGNIZER) }
    }

    /** User pressed "done": stop capturing and wait for the final text. */
    fun stop() {
        if (_ui.value.phase != ListenPhase.LISTENING) return
        _ui.value = _ui.value.copy(phase = ListenPhase.PROCESSING)
        try { engine.stop() } catch (e: Exception) { session++; end(NO_RECOGNIZER) }
    }

    /** User cancelled: nothing is delivered. */
    fun cancel() {
        if (_ui.value.phase == ListenPhase.IDLE) return
        session++
        runCatching { engine.cancel() }
        end(null)
    }

    fun shutdown() { session++; runCatching { engine.destroy() }; end(null) }

    fun dismissMessage() { if (_ui.value.phase == ListenPhase.IDLE) _ui.value = ListenUi() }

    private fun finishWith(text: String?) {
        val t = text?.trim().orEmpty()
        if (t.isEmpty()) { end(HEARD_NOTHING); return }
        end(null, delivered = true)
        onText(t)
    }

    private fun handleError(code: Int) {
        // Language not supported/available for ar-EG: retry once with generic Arabic before giving up.
        if ((code == 12 || code == 13) && langIndex + 1 < languages.size) {
            langIndex++; runCatching { engine.cancel() }; begin(); return
        }
        end(messageFor(code))
    }

    private fun end(message: String?, delivered: Boolean = false) { core.end(SOURCE); _ui.value = ListenUi(message = message); onEnded(delivered, message) }

    companion object {
        const val SOURCE = "dictation"
        const val DENIED = "إذن الميكروفون مرفوض؛ يمكنك منحه من تبويب الأمان، والكتابة تعمل كالمعتاد"
        const val NO_RECOGNIZER = "التعرف على الكلام غير متاح على هذا الجهاز؛ يمكنك الكتابة بدلًا منه"
        const val HEARD_NOTHING = "لم أسمع كلامًا واضحًا؛ جرّب مرة أخرى أو اكتب"
        /** Messages that mean "nobody spoke" (as opposed to a real failure). */
        fun isQuiet(message: String) = message == HEARD_NOTHING || message == messageFor(6) || message == messageFor(7)
        fun messageFor(code: Int): String = when (code) {
            1, 2, 4, 11 -> "تعذّر الاتصال بخدمة التعرف على الكلام (قد تحتاج إنترنت)؛ يمكنك الكتابة"
            3 -> "مشكلة في تسجيل الصوت من الميكروفون"
            6 -> "لم أسمع كلامًا؛ اضغط الميكروفون وتحدث"
            7 -> HEARD_NOTHING
            8 -> "خدمة التعرف مشغولة؛ حاول بعد لحظات"
            9 -> DENIED
            10 -> "طلبات كثيرة للتعرف على الكلام؛ حاول بعد قليل"
            12, 13 -> "اللغة العربية غير متاحة في خدمة التعرف على الكلام بهذا الجهاز"
            else -> "تعذّر التعرف على الكلام ($code)؛ يمكنك الكتابة"
        }
    }
}
