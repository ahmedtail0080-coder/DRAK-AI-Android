package com.drak.ai

import com.drak.ai.orb.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.*
import org.junit.Test

class CoreFaceTest {
    @Test fun mouthUsesRealPulsesWhenAvailableAndEstimateOtherwise() {
        assertEquals(1f, mouthOpen(CoreState.SPEAKING, 1f, true, 0f), 0f)
        assertEquals(0.25f, mouthOpen(CoreState.SPEAKING, 0.25f, true, 0.3f), 0f)
        assertTrue(mouthOpen(CoreState.SPEAKING, 0f, false, 0.04f) in 0.25f..0.6f)
        assertEquals(0f, mouthOpen(CoreState.IDLE, 1f, true, 0f), 0f)
        assertEquals(0f, mouthOpen(CoreState.ERROR, 1f, true, 0f), 0f)
    }

    @Test fun approvalOutranksEverythingButError() {
        val c = CoreController(CoroutineScope(Dispatchers.Unconfined))
        c.begin("agent", CoreState.EXECUTING); c.begin("approval", CoreState.WAITING_APPROVAL)
        assertEquals(CoreState.WAITING_APPROVAL, c.state.value)
        c.end("approval"); assertEquals(CoreState.EXECUTING, c.state.value)
        c.begin("x", CoreState.ERROR); c.begin("approval", CoreState.WAITING_APPROVAL); assertEquals(CoreState.ERROR, c.state.value)
    }

    @Test fun successIsTransientAndNeverHidesWork() = runBlocking {
        val c = CoreController(CoroutineScope(Dispatchers.Default))
        c.begin("agent", CoreState.THINKING); c.success("ok", holdMs = 50); assertEquals(CoreState.THINKING, c.state.value)
        c.end("agent"); assertEquals(CoreState.SUCCESS, c.state.value)
        kotlinx.coroutines.delay(300); assertEquals(CoreState.IDLE, c.state.value)
    }

    @Test fun realSpeechPulsesAreFlaggedAndResetClearsThem() {
        val c = CoreController(CoroutineScope(Dispatchers.Unconfined))
        assertFalse(c.levelReal.value); c.pulse(); assertTrue(c.levelReal.value); assertEquals(1f, c.level.value, 0f)
        c.resetSpeech(); assertFalse(c.levelReal.value); assertEquals(0f, c.level.value, 0f)
    }
}
