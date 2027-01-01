package com.drak.ai.voice.egyptian

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EgyptianVoiceGateTest {
    private val size = EgyptianOnnxContract.MODEL_BYTES

    @Test
    fun opensOnlyWhenCompanionSignatureAndPinnedModelAreAllPresent() {
        assertTrue(EgyptianVoiceGate.decide(companionInstalled = true, signatureMatches = true, modelExists = true, modelBytes = size))
    }

    @Test
    fun staysClosedWhenAnyConditionFails() {
        assertFalse(EgyptianVoiceGate.decide(false, true, true, size))
        assertFalse(EgyptianVoiceGate.decide(true, false, true, size))
        assertFalse(EgyptianVoiceGate.decide(true, true, false, size))
        assertFalse(EgyptianVoiceGate.decide(true, true, true, size - 1))
        assertFalse(EgyptianVoiceGate.decide(true, true, true, size + 1))
        assertFalse(EgyptianVoiceGate.decide(true, true, true, -1L))
    }
}
