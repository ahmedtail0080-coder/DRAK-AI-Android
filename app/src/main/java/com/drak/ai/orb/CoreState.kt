package com.drak.ai.orb

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Visual/behavioural state of the DRAK Core orb. Higher [priority] wins when several sources are active. */
enum class CoreState(val priority: Int, val label: String) {
    IDLE(0, "في الانتظار"),
    OFFLINE(1, "لا يوجد اتصال"),
    SUCCESS(2, "تم بنجاح"),
    MEETING(3, "اجتماع النماذج"),
    THINKING(4, "يفكر"),
    LISTENING(5, "يستمع"),
    SPEAKING(6, "يتحدث"),
    EXECUTING(7, "ينفّذ"),
    WAITING_APPROVAL(8, "بانتظار موافقتك"),
    ERROR(9, "خطأ"),
}

/**
 * Aggregates the real activity of independent sources (agent, meeting room, dictation, tools)
 * into the single state the orb shows. Nothing here is cosmetic: every state is set by the
 * component that is actually doing that work, and cleared when it finishes.
 */
class CoreController(private val scope: CoroutineScope, private val errorHoldMs: Long = 3000) {
    private val active = MutableStateFlow<Map<String, CoreState>>(emptyMap())
    private val _state = MutableStateFlow(CoreState.IDLE)
    val state: StateFlow<CoreState> = _state.asStateFlow()

    /** Real output level 0..1 when known (0 = unknown / not available). */
    private val online = MutableStateFlow(true)
    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()

    fun begin(source: String, s: CoreState) { active.update { it + (source to s) }; recompute() }
    /** ERROR is kept until its own timer expires so the failure stays visible. */
    fun end(source: String) { active.update { if (it[source] == CoreState.ERROR) it else it - source }; recompute() }
    /** Network reachability; with no active source the orb shows OFFLINE instead of IDLE. */
    fun setOnline(v: Boolean) { online.value = v; recompute() }
    fun setLevel(v: Float) { _level.value = v.coerceIn(0f, 1f) }

    /** True only while real speech-timing events (TTS word boundaries) are arriving; otherwise the face uses a labelled estimate. */
    private val _levelReal = MutableStateFlow(false)
    val levelReal: StateFlow<Boolean> = _levelReal.asStateFlow()
    private var pulseJob: kotlinx.coroutines.Job? = null
    /** One real word-boundary event: mouth opens now and relaxes shortly after. */
    fun pulse() { _levelReal.value = true; _level.value = 1f; pulseJob?.cancel(); pulseJob = scope.launch { delay(110); _level.value = 0.25f } }
    fun resetSpeech() { pulseJob?.cancel(); _levelReal.value = false; _level.value = 0f }

    /** Brief SUCCESS display, then released (never hides a higher-priority state). */
    fun success(source: String, holdMs: Long = 1500) {
        begin(source, CoreState.SUCCESS)
        scope.launch { delay(holdMs); if (active.value[source] == CoreState.SUCCESS) { active.update { it - source }; recompute() } }
    }

    /** Shows ERROR for a short time, then the source is released. */
    fun error(source: String) {
        begin(source, CoreState.ERROR)
        scope.launch { delay(errorHoldMs); if (active.value[source] == CoreState.ERROR) { active.update { it - source }; recompute() } }
    }

    private fun recompute() {
        _state.value = active.value.values.maxByOrNull { it.priority } ?: if (online.value) CoreState.IDLE else CoreState.OFFLINE
    }
}
