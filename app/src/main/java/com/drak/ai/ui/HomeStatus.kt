package com.drak.ai.ui

import com.drak.ai.orb.CoreState

/** The seven states the user must always be able to read on the home screen. */
enum class HomeState(val label: String) {
    READY("جاهزة"), LISTENING("تستمع…"), THINKING("تفكّر…"), SPEAKING("تتحدث…"),
    WORKING("تنفّذ مهمة…"), MEETING("في اجتماع"), OFFLINE("غير متصلة بالإنترنت"), WAITING("بانتظار موافقتك"), ERROR("حدث خطأ"),
}

object HomeStatus {
    fun of(s: CoreState): HomeState = when (s) {
        CoreState.IDLE, CoreState.SUCCESS -> HomeState.READY
        CoreState.OFFLINE -> HomeState.OFFLINE
        CoreState.MEETING -> HomeState.MEETING
        CoreState.THINKING -> HomeState.THINKING
        CoreState.LISTENING -> HomeState.LISTENING
        CoreState.SPEAKING -> HomeState.SPEAKING
        CoreState.EXECUTING -> HomeState.WORKING
        CoreState.WAITING_APPROVAL -> HomeState.WAITING
        CoreState.ERROR -> HomeState.ERROR
    }
    /** Waveform bar heights 0..1 for [n] bars. Real [level] when known, otherwise a gentle fixed shape; flat when nothing is happening. */
    fun bars(n: Int, level: Float, active: Boolean, phase: Float): List<Float> = List(n) { i ->
        if (!active) 0.12f + 0.08f * kotlin.math.abs(kotlin.math.sin(i * 0.9f))
        else (0.15f + level.coerceIn(0f, 1f) * 0.85f * (0.5f + 0.5f * kotlin.math.sin(phase + i * 0.7f))).coerceIn(0.08f, 1f)
    }
}
