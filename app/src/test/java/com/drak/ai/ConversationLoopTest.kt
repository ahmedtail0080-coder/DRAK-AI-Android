package com.drak.ai

import com.drak.ai.voice.*
import org.junit.Assert.*
import org.junit.Test

class ConversationLoopTest {
    private class Rig(var canListen: Boolean = true, var accept: Boolean = true, maxTurns: Int = 20) {
        var listens = 0; val sent = mutableListOf<String>()
        val loop = ConversationLoop({ listens++; canListen }, { sent += it; accept }, maxTurns)
    }

    @Test fun fullTurnThenListensAgain() {
        val r = Rig(); assertTrue(r.loop.start()); assertEquals(1, r.listens)
        r.loop.onHeard("مرحبا"); assertEquals(ConvPhase.THINKING, r.loop.ui.value.phase); assertEquals(listOf("مرحبا"), r.sent)
        r.loop.onReply(true, true); assertEquals(ConvPhase.SPEAKING, r.loop.ui.value.phase)
        r.loop.onSpeechDone(); assertEquals(ConvPhase.LISTENING, r.loop.ui.value.phase); assertEquals(2, r.listens)
    }
    @Test fun silentReplySkipsSpeakingPhase() {
        val r = Rig(); r.loop.start(); r.loop.onHeard("a"); r.loop.onReply(true, false)
        assertEquals(ConvPhase.LISTENING, r.loop.ui.value.phase); assertEquals(2, r.listens)
    }
    @Test fun twoQuietRoundsStop() {
        val r = Rig(); r.loop.start(); r.loop.onListenEnded(false, Dictation.HEARD_NOTHING)
        assertTrue(r.loop.active); r.loop.onListenEnded(false, Dictation.messageFor(6))
        assertFalse(r.loop.active); assertNotNull(r.loop.ui.value.stoppedReason)
    }
    @Test fun userCancelStopsAndErrorsStopAfterTwo() {
        val r = Rig(); r.loop.start(); r.loop.onListenEnded(false, null); assertFalse(r.loop.active)
        val e = Rig(); e.loop.start(); e.loop.onListenEnded(false, Dictation.messageFor(3)); assertTrue(e.loop.active)
        e.loop.onListenEnded(false, Dictation.messageFor(3)); assertFalse(e.loop.active)
    }
    @Test fun heardTextResetsCounters() {
        val r = Rig(); r.loop.start(); r.loop.onListenEnded(false, Dictation.HEARD_NOTHING)
        r.loop.onHeard("a"); r.loop.onReply(true, false); r.loop.onListenEnded(false, Dictation.HEARD_NOTHING); assertTrue(r.loop.active)
    }
    @Test fun failedReplyStops() { val r = Rig(); r.loop.start(); r.loop.onHeard("a"); r.loop.onReply(false, false); assertFalse(r.loop.active) }
    @Test fun maxTurnsStops() {
        val r = Rig(maxTurns = 2); r.loop.start()
        repeat(2) { r.loop.onHeard("x"); r.loop.onReply(true, false) }
        assertFalse(r.loop.active); assertEquals(2, r.loop.ui.value.turns)
    }
    @Test fun cannotListenStops() { val r = Rig(canListen = false); assertFalse(r.loop.start()); assertFalse(r.loop.active) }
    @Test fun busyAssistantDoesNotLoseTheLoop() { val r = Rig(accept = false); r.loop.start(); r.loop.onHeard("x"); assertEquals(ConvPhase.LISTENING, r.loop.ui.value.phase) }
    @Test fun lateEventsAfterStopAreIgnored() {
        val r = Rig(); r.loop.start(); r.loop.stop("x")
        r.loop.onHeard("late"); r.loop.onReply(true, true); r.loop.onSpeechDone(); r.loop.onListenEnded(false, "e")
        assertTrue(r.sent.isEmpty()); assertEquals(1, r.listens); assertFalse(r.loop.active)
    }
    @Test fun secondStartWhileActiveIsRejected() { val r = Rig(); r.loop.start(); assertFalse(r.loop.start()); assertEquals(1, r.listens) }
}
