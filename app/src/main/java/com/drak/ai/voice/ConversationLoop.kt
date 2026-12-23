package com.drak.ai.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ConvPhase { OFF, LISTENING, THINKING, SPEAKING }
data class ConvUi(val phase: ConvPhase = ConvPhase.OFF, val turns: Int = 0, val stoppedReason: String? = null) { val active get() = phase != ConvPhase.OFF }

/**
 * Continuous voice conversation: listen → send → think → speak → listen again, until the user stops it.
 * It exists only because the user pressed "start voice chat" and a visible bar (with a stop button) is shown the whole time.
 * It stops by itself after two quiet rounds, two errors in a row, [maxTurns] turns, a failed reply, the app leaving the screen,
 * or when the user cancels the listening. Pure logic: the platform actions are injected, so every rule is unit-tested.
 */
class ConversationLoop(
    /** Starts one listening session; false when it cannot (no permission/recognizer). */
    private val listen: () -> Boolean,
    /** Sends recognised text as a chat request; false when it was not accepted (busy). */
    private val send: (String) -> Boolean,
    private val maxTurns: Int = 20,
    private val maxQuietRounds: Int = 2,
    private val maxErrors: Int = 2,
) {
    private val _ui = MutableStateFlow(ConvUi())
    val ui: StateFlow<ConvUi> = _ui.asStateFlow()
    private var quiet = 0
    private var errors = 0
    val active get() = _ui.value.active

    fun start(): Boolean {
        if (active) return false
        quiet = 0; errors = 0
        _ui.value = ConvUi(ConvPhase.LISTENING, 0, null)
        if (!listen()) { stop("تعذّر بدء الاستماع"); return false }
        return true
    }

    fun stop(reason: String? = null) { if (active || reason != null) _ui.value = ConvUi(ConvPhase.OFF, _ui.value.turns, reason) }

    /** Recognised text arrived while listening. */
    fun onHeard(text: String) {
        if (_ui.value.phase != ConvPhase.LISTENING) return
        val t = text.trim()
        if (t.isEmpty()) { quietRound(); return }
        quiet = 0; errors = 0
        _ui.value = _ui.value.copy(phase = ConvPhase.THINKING, turns = _ui.value.turns + 1)
        if (!send(t)) nextListen()      // assistant busy: do not lose the turn, listen again
    }

    /** The listening session ended without text ([delivered]=false) with an optional error [message]. */
    fun onListenEnded(delivered: Boolean, message: String?) {
        if (_ui.value.phase != ConvPhase.LISTENING || delivered) return
        when {
            message == null -> stop("أوقفتَ الاستماع")
            Dictation.isQuiet(message) -> quietRound()
            else -> { if (++errors >= maxErrors) stop(message) else nextListen() }
        }
    }

    fun onReply(ok: Boolean, spoke: Boolean) {
        if (_ui.value.phase != ConvPhase.THINKING) return
        when { !ok -> stop("تعذّر الرد؛ أوقفتُ المحادثة الصوتية"); spoke -> _ui.value = _ui.value.copy(phase = ConvPhase.SPEAKING); else -> nextListen() }
    }

    fun onSpeechDone() { if (_ui.value.phase == ConvPhase.SPEAKING) nextListen() }

    private fun quietRound() { if (++quiet >= maxQuietRounds) stop("لم أسمع شيئًا؛ أوقفتُ المحادثة الصوتية") else nextListen() }

    private fun nextListen() {
        if (_ui.value.turns >= maxTurns) { stop("وصلنا للحد الأقصى من الأدوار؛ ابدأ من جديد عند الحاجة"); return }
        _ui.value = _ui.value.copy(phase = ConvPhase.LISTENING)
        if (!listen()) stop("تعذّر الاستماع من جديد")
    }
}
