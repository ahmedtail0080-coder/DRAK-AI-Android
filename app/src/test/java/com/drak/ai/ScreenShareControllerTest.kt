package com.drak.ai

import com.drak.ai.model.ImagePart
import com.drak.ai.screen.*
import org.junit.Assert.*
import org.junit.Test

class ScreenShareControllerTest {
    private val log = mutableListOf<String>()
    private fun ctl() = ScreenShareController(clock = { 1000L }, audit = { s, d -> log.add("$s|$d") })
    private class Src(var fail: Boolean = false) : FrameSource {
        override fun latestFrame(): Result<ImagePart> = if (fail) Result.failure(RuntimeException("x")) else Result.success(ImagePart("image/jpeg", "AAAA"))
    }
    private fun active(c: ScreenShareController, s: FrameSource = Src()) { assertTrue(c.requestConsent()); assertTrue(c.onConsentResult(true)); assertTrue(c.onStarted(s)) }

    @Test fun startsIdleAndNothingCanBeCaptured() {
        val c = ctl()
        assertEquals(ShareState.IDLE, c.status.value.state)
        assertTrue(c.captureFrame().isFailure)
    }
    @Test fun fullHappyPath() {
        val c = ctl(); active(c)
        assertEquals(ShareState.ACTIVE, c.status.value.state)
        assertTrue(c.captureFrame().isSuccess)
        assertEquals(1, c.status.value.framesTaken)
        assertTrue(c.requestStop()); assertEquals(ShareState.STOPPING, c.status.value.state)
        c.onStopped(StopReason.USER)
        assertEquals(ShareState.IDLE, c.status.value.state); assertEquals(StopReason.USER, c.status.value.lastStop)
    }
    @Test fun denialNeverStarts() {
        val c = ctl(); c.requestConsent()
        assertFalse(c.onConsentResult(false))
        assertEquals(ShareState.IDLE, c.status.value.state); assertEquals(StopReason.CONSENT_DENIED, c.status.value.lastStop)
        assertFalse(c.onStarted(Src())); assertTrue(c.captureFrame().isFailure)
    }
    @Test fun cannotStartWithoutConsentOrTwice() {
        val c = ctl()
        assertFalse(c.onConsentResult(true)); assertFalse(c.onStarted(Src()))
        assertTrue(c.requestConsent()); assertFalse(c.requestConsent())
    }
    @Test fun noCaptureWhileStartingOrStopping() {
        val c = ctl(); c.requestConsent(); c.onConsentResult(true)
        assertTrue(c.captureFrame().isFailure)
        c.onStarted(Src()); c.requestStop()
        assertTrue(c.captureFrame().isFailure)
    }
    @Test fun systemStopReleasesSourceAndIsIdempotent() {
        val c = ctl(); active(c)
        c.onStopped(StopReason.SYSTEM); c.onStopped(StopReason.USER)
        assertEquals(StopReason.SYSTEM, c.status.value.lastStop)
        assertTrue(c.captureFrame().isFailure)
        assertEquals(1, log.count { it.startsWith("STOPPED") })
    }
    @Test fun startFailureAndWatchdog() {
        val c = ctl(); c.requestConsent(); c.onConsentResult(true)
        assertTrue(c.failIfStillStarting()); assertEquals(StopReason.START_FAILED, c.status.value.lastStop)
        assertFalse(c.failIfStillStarting())
        val d = ctl(); d.requestConsent(); d.onConsentResult(true); d.onStartFailed("boom")
        assertEquals(ShareState.IDLE, d.status.value.state)
    }
    @Test fun watchdogDoesNotKillActiveSession() {
        val c = ctl(); active(c); assertFalse(c.failIfStillStarting()); assertTrue(c.status.value.active)
    }
    @Test fun failedFrameIsNotCounted() {
        val c = ctl(); active(c, Src(fail = true))
        assertTrue(c.captureFrame().isFailure); assertEquals(0, c.status.value.framesTaken)
    }
    @Test fun auditNeverContainsImageData() {
        val c = ctl(); active(c); c.captureFrame(); c.onStopped(StopReason.USER)
        assertTrue(log.map { it.substringBefore('|') }.containsAll(listOf("CONSENT_REQUESTED", "CONSENT_GRANTED", "STARTED", "FRAME_CAPTURED", "STOPPED")))
        assertTrue(log.none { it.contains("AAAA") })
    }
    @Test fun honestTextNeverClaimsSightWhenInactive() {
        for (s in ShareState.values().filter { it != ShareState.ACTIVE })
            assertTrue(ScreenShareController.honestStatusText(ShareStatus(s)).contains("لا أرى شاشتك"))
        assertTrue(ScreenShareController.honestStatusText(ShareStatus(ShareState.ACTIVE)).contains("لقطة تختارها"))
    }
    @Test fun indicatorShownForEveryNonIdleState() {
        assertFalse(ShareStatus(ShareState.IDLE).mustShowIndicator)
        ShareState.values().filter { it != ShareState.IDLE }.forEach { assertTrue(ShareStatus(it).mustShowIndicator) }
    }
    @Test fun auditFailureDoesNotBreakTransitions() {
        val c = ScreenShareController(clock = { 0L }, audit = { _, _ -> throw RuntimeException("db") })
        assertTrue(c.requestConsent()); assertTrue(c.onConsentResult(true))
    }
}
