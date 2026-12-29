package com.drak.ai

import com.drak.ai.orb.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DahroogaMotionTest {
    @Test fun touchSmilesOnlyWhenNothingRealIsHappening() {
        assertEquals(Mood.JOY, moodFor(CoreState.IDLE, MoodHints(touched = true)))
        assertEquals(Mood.THINKING, moodFor(CoreState.THINKING, MoodHints(touched = true)))
        assertEquals(Mood.LISTENING, moodFor(CoreState.LISTENING, MoodHints(touched = true)))
        assertEquals(Mood.ERROR, moodFor(CoreState.ERROR, MoodHints(touched = true)))
    }
    @Test fun touchHintExpiresByItself() = runTest {
        val d = DahroogaDirector(this); d.touch(); assertTrue(d.hints.value.touched)
        advanceTimeBy(1300); assertFalse(d.hints.value.touched)
    }
    @Test fun mouthNeverMovesLikeTalkingWithoutRealSpeech() {
        listOf(0f, 0.13f, 0.31f, 0.77f).forEach { t ->
            Mood.values().filter { it != Mood.SPEAKING }.forEach { m ->
                assertEquals("$m at $t", dahroogaMouth(m, 1f, true, t), dahroogaMouth(m, 0f, false, 0f), 0f)
            }
        }
    }
    @Test fun expressionTargetsAreStableAndDistinct() {
        assertTrue(dahroogaEyeScale(Mood.CURIOUS) > dahroogaEyeScale(Mood.IDLE))
        assertTrue(dahroogaEyeScale(Mood.OFFLINE) < dahroogaEyeScale(Mood.IDLE))
        assertEquals(-9f, dahroogaTilt(Mood.CONFUSED), 0f)
        assertEquals(7f, dahroogaTilt(Mood.CURIOUS), 0f)
        assertEquals(0.07f, dahroogaEyeLook(Mood.THINKING).x, 0f)
        assertEquals(-0.08f, dahroogaEyeLook(Mood.THINKING).y, 0f)
    }

    @Test fun normalExpressionsDoNotForceHeadTilt() {
        assertEquals(0f, dahroogaTilt(Mood.IDLE), 0f)
        assertEquals(0f, dahroogaTilt(Mood.LISTENING), 0f)
        assertEquals(0f, dahroogaTilt(Mood.SPEAKING), 0f)
    }

    @Test fun realWordBoundaryKeepsTheMouthVisiblyOpen() {
        assertTrue(dahroogaMouth(Mood.SPEAKING, 0f, true, 0f) >= 0.2f)
        assertEquals(1f, dahroogaMouth(Mood.SPEAKING, 1f, true, 0f), 0f)
    }
}
