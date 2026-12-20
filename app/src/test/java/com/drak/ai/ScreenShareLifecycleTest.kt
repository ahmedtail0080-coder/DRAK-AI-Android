package com.drak.ai

import com.drak.ai.model.ImagePart
import com.drak.ai.screen.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Phase A: lifecycle rules of screen sharing that can be proven on the JVM. Real consent/virtual-display behaviour is in docs/SCREEN_SHARE_VERIFICATION.md. */
class ScreenShareLifecycleTest {
    private class Src : FrameSource { override fun latestFrame() = Result.success(ImagePart("image/jpeg", "AAAA")) }
    private fun ctl() = ScreenShareController(clock = { 1L })
    private fun active(c: ScreenShareController) { assertTrue(c.requestConsent()); assertTrue(c.onConsentResult(true)); assertTrue(c.onStarted(Src())) }

    @Test fun rotationNeedsResizeOnlyWhenSizeChanges() {
        val portrait = FrameBudget.plan(1080, 2400, false)
        val landscape = FrameBudget.plan(2400, 1080, false)
        assertTrue(FrameBudget.needsResize(portrait, landscape))
        assertEquals(portrait.width, landscape.height); assertEquals(portrait.height, landscape.width)
        assertFalse(FrameBudget.needsResize(portrait, FrameBudget.plan(1080, 2400, false)))
    }

    @Test fun lowRamMemoryStaysSmallInBothOrientations() {
        for ((w, h) in listOf(720 to 1520, 1520 to 720)) {
            val p = FrameBudget.plan(w, h, lowRam = true)
            assertTrue("worst case ${p.worstCaseBytes}", p.worstCaseBytes <= 8L * 1024 * 1024)
            assertTrue(p.width % 2 == 0 && p.height % 2 == 0)
        }
    }

    @Test fun secondSessionIsRefusedInEveryNonIdleState() {
        val c = ctl()
        assertTrue(c.requestConsent()); assertFalse(c.requestConsent())          // awaiting consent
        assertTrue(c.onConsentResult(true)); assertFalse(c.requestConsent())      // starting
        assertTrue(c.onStarted(Src())); assertFalse(c.requestConsent())           // active
        assertTrue(c.requestStop()); assertFalse(c.requestConsent())              // stopping
        c.onStopped(StopReason.USER); assertTrue(c.requestConsent())              // idle again
    }

    @Test fun cancellingTheConsentDialogNeverStartsTheService() {
        val c = ctl()
        assertTrue(c.requestConsent())
        assertFalse(c.onConsentResult(false)) // caller must not start the service
        assertEquals(ShareState.IDLE, c.status.value.state)
        assertEquals(StopReason.CONSENT_DENIED, c.status.value.lastStop)
        assertFalse(c.status.value.mustShowIndicator)
    }

    @Test fun staleConsentResultIsIgnored() {
        val c = ctl()
        assertFalse(c.onConsentResult(true)) // no pending request: must not move to STARTING
        assertEquals(ShareState.IDLE, c.status.value.state)
    }

    @Test fun stopIsIdempotentAndNeverLeavesAPhantomBanner() {
        val c = ctl(); active(c)
        assertTrue(c.requestStop()); assertFalse(c.requestStop()) // second tap changes nothing
        c.onStopped(StopReason.USER); c.onStopped(StopReason.SYSTEM) // late system callback
        assertEquals(StopReason.USER, c.status.value.lastStop)
        assertFalse(c.status.value.mustShowIndicator)
    }

    @Test fun cancelWhileStartingEndsInIdle() {
        val c = ctl()
        c.requestConsent(); c.onConsentResult(true)
        assertTrue(c.requestStop())
        c.onStopped(StopReason.USER)
        assertEquals(ShareState.IDLE, c.status.value.state)
    }

    @Test fun systemKillOrRevocationMidSessionBlocksFurtherFrames() {
        val c = ctl(); active(c)
        assertTrue(c.captureFrame().isSuccess)
        c.onStopped(StopReason.SERVICE_ENDED, "killed")
        assertTrue(c.captureFrame().isFailure)
        assertTrue(c.honestStatusText().contains("لا أرى شاشتك"))
    }

    @Test fun framesTakenSurvivesStopForTheReportButNotTheFrame() {
        val c = ctl(); active(c); c.captureFrame(); c.captureFrame()
        c.onStopped(StopReason.USER)
        assertEquals(2, c.status.value.framesTaken)
        assertTrue(c.captureFrame().isFailure)
    }

    /** The screen package must have no network/provider code path: a frame can only go to the UI's pending image. */
    @Test fun screenPackageHasNoNetworkOrProviderReferences() {
        val dir = File("src/main/java/com/drak/ai/screen")
        assumeTrue(dir.isDirectory)
        val banned = listOf("okhttp", "HttpURLConnection", "providers", "Provider", "reply(", "Http.")
        dir.listFiles { f -> f.extension == "kt" }!!.forEach { f ->
            val code = f.readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") || it.trim().startsWith("/*") }.joinToString("\n")
            banned.forEach { assertFalse("${f.name} references $it", code.contains(it)) }
        }
    }

    @Test fun serviceIsNeverStartedFromToolsOrModels() {
        val root = File("src/main/java/com/drak/ai")
        assumeTrue(root.isDirectory)
        root.walkTopDown().filter { it.extension == "kt" && !it.path.contains("/ui/") && !it.path.contains("/screen/") }.forEach { f ->
            assertFalse("${f.name} must not start the projection service", f.readText().contains("ScreenShareService"))
        }
    }
}
