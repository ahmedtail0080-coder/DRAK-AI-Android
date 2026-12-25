package com.drak.ai.orb

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Expressions of Dahrooga. Each one is derived from real app activity (see [moodFor]); none is picked at random. */
enum class Mood(val label: String) {
    IDLE("في الانتظار"), WELCOME("أهلًا"), LISTENING("يستمع"), THINKING("يفكر"), SPEAKING("يتحدث"),
    JOY("مبسوطة"), LAUGH("بتضحك"), CURIOUS("فضول"), SERIOUS("جدّية"), CONFUSED("حيرة"), ERROR("خطأ"), OFFLINE("لا يوجد اتصال"),
}

/** Short-lived, event-driven hints that no [CoreState] can express. All of them expire on their own. */
data class MoodHints(val welcome: Boolean = false, val laugh: Boolean = false, val curious: Boolean = false, val confused: Boolean = false, val touched: Boolean = false)

/**
 * State -> expression. LISTENING exists only while the real dictation source holds it (the microphone is on) and SPEAKING only while the
 * TTS engine/meeting runner is producing speech, so Dahrooga can never look like she is listening or talking when she is not.
 */
fun moodFor(state: CoreState, hints: MoodHints = MoodHints()): Mood = when (state) {
    CoreState.ERROR -> Mood.ERROR
    CoreState.WAITING_APPROVAL -> Mood.SERIOUS
    CoreState.SPEAKING -> if (hints.laugh) Mood.LAUGH else Mood.SPEAKING
    CoreState.LISTENING -> Mood.LISTENING
    CoreState.EXECUTING, CoreState.THINKING, CoreState.MEETING -> Mood.THINKING
    CoreState.SUCCESS -> if (hints.laugh) Mood.LAUGH else Mood.JOY
    CoreState.OFFLINE -> Mood.OFFLINE
    CoreState.IDLE -> when {
        hints.confused -> Mood.CONFUSED
        hints.touched -> Mood.JOY // a tap on the face: a brief smile, only while nothing real is happening
        hints.welcome -> Mood.WELCOME
        hints.curious -> Mood.CURIOUS
        else -> Mood.IDLE
    }
}

/** Owns the temporary hints. Nothing runs when nobody flashes a hint, so it costs no battery. */
class DahroogaDirector(private val scope: CoroutineScope, private val holdMs: Long = 2500) {
    private val _hints = MutableStateFlow(MoodHints())
    val hints: StateFlow<MoodHints> = _hints.asStateFlow()
    private var welcomed = false
    private val jobs = HashMap<String, Job>()

    /** Greets once per process start; the greeting is a brief expression, not spoken text. */
    fun welcomeOnce() { if (!welcomed) { welcomed = true; flash("welcome", holdMs, { it.copy(welcome = true) }, { it.copy(welcome = false) }) } }
    fun laugh() = flash("laugh", holdMs + 1000, { it.copy(laugh = true) }, { it.copy(laugh = false) })
    fun touch() = flash("touch", 1200, { it.copy(touched = true) }, { it.copy(touched = false) })
    fun confused() = flash("confused", holdMs, { it.copy(confused = true) }, { it.copy(confused = false) })
    /** Curiosity follows a real condition (camera on / screen shared / an image waiting) and is cleared with it. */
    fun curious(on: Boolean) { jobs.remove("curious")?.cancel(); _hints.value = _hints.value.copy(curious = on) }
    fun clear() { jobs.values.forEach { it.cancel() }; jobs.clear(); _hints.value = MoodHints() }

    private fun flash(key: String, ms: Long, on: (MoodHints) -> MoodHints, off: (MoodHints) -> MoodHints) {
        jobs.remove(key)?.cancel()
        _hints.value = on(_hints.value)
        jobs[key] = scope.launch { delay(ms); _hints.value = off(_hints.value) }
    }
}
