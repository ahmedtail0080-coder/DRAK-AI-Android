package com.drak.ai

import com.drak.ai.orb.CoreController
import com.drak.ai.orb.CoreState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CoreStateTest {
    @Test fun startsIdleAndReturnsToIdle() = runTest {
        val c = CoreController(this)
        assertEquals(CoreState.IDLE, c.state.value)
        c.begin("agent", CoreState.THINKING); assertEquals(CoreState.THINKING, c.state.value)
        c.end("agent"); assertEquals(CoreState.IDLE, c.state.value)
    }

    @Test fun highestPriorityWins() = runTest {
        val c = CoreController(this)
        c.begin("meeting", CoreState.SPEAKING)
        c.begin("agent", CoreState.THINKING)
        assertEquals(CoreState.SPEAKING, c.state.value)
        c.begin("agent", CoreState.EXECUTING)
        assertEquals(CoreState.EXECUTING, c.state.value)
        c.end("agent"); assertEquals(CoreState.SPEAKING, c.state.value)
    }

    @Test fun errorStaysVisibleThenClears() = runTest {
        val c = CoreController(this, errorHoldMs = 1000)
        c.error("agent")
        c.end("agent") // a finally-block ending the source must not hide the error
        assertEquals(CoreState.ERROR, c.state.value)
        advanceTimeBy(1100)
        testScheduler.runCurrent()
        assertEquals(CoreState.IDLE, c.state.value)
    }

    @Test fun offlineShownOnlyWhenNothingElseIsHappening() = runTest {
        val c = CoreController(this)
        c.setOnline(false); assertEquals(CoreState.OFFLINE, c.state.value)
        c.begin("agent", CoreState.THINKING); assertEquals(CoreState.THINKING, c.state.value)
        c.end("agent"); assertEquals(CoreState.OFFLINE, c.state.value)
        c.setOnline(true); assertEquals(CoreState.IDLE, c.state.value)
    }

    @Test fun meetingIsBelowActivityStates() = runTest {
        val c = CoreController(this)
        c.begin("meeting-room", CoreState.MEETING); assertEquals(CoreState.MEETING, c.state.value)
        c.begin("meeting", CoreState.THINKING); assertEquals(CoreState.THINKING, c.state.value)
        c.end("meeting"); assertEquals(CoreState.MEETING, c.state.value)
    }
}
