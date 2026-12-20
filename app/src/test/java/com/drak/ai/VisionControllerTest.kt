package com.drak.ai

import com.drak.ai.camera.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.io.File

class VisionControllerTest {
    private val log = mutableListOf<String>()
    private fun c() = VisionController { s, d -> log.add("$s|$d") }
    private fun running(c: VisionController, lens: Lens = Lens.BACK) { assertTrue(c.requestStart(lens)); assertTrue(c.onPermissionResult(true)); assertTrue(c.onBound()) }

    @Test fun startsStoppedAndCameraOffByDefault() {
        val c = c()
        assertEquals(VisionState.STOPPED, c.status.value.state)
        assertFalse(c.status.value.cameraOn); assertFalse(c.status.value.mustShowIndicator)
    }

    @Test fun permissionRequestedThenGrantedThenRunning() {
        val c = c()
        assertTrue(c.requestStart()); assertEquals(VisionState.REQUESTING_PERMISSION, c.status.value.state)
        assertTrue(c.status.value.mustShowIndicator)
        assertTrue(c.onPermissionResult(true)); assertTrue(c.onBound())
        assertEquals(VisionState.RUNNING, c.status.value.state)
    }

    @Test fun permissionDeniedNeverRunsTheCamera() {
        val c = c()
        c.requestStart()
        assertFalse(c.onPermissionResult(false))
        assertEquals(VisionState.STOPPED, c.status.value.state)
        assertNotNull(c.status.value.message)
        assertFalse(c.onBound()) // a late bind cannot resurrect it
    }

    @Test fun staleOrUnrequestedPermissionResultIsIgnored() {
        val c = c()
        assertFalse(c.onPermissionResult(true))
        assertEquals(VisionState.STOPPED, c.status.value.state)
    }

    @Test fun permissionRevokedWhileRunningStopsTheCamera() {
        val c = c(); running(c)
        c.onPermissionRevoked()
        assertEquals(VisionState.STOPPED, c.status.value.state)
        assertFalse(c.status.value.cameraOn)
        assertTrue(log.any { it.startsWith("CAMERA_PERMISSION_REVOKED") })
    }

    @Test fun noSecondSessionWhileOneIsActive() {
        val c = c(); running(c)
        assertFalse(c.requestStart(Lens.FRONT))
        assertEquals(Lens.BACK, c.status.value.lens)
    }

    @Test fun switchingReleasesOldLensFirstAndNeverRunsBoth() {
        val c = c(); running(c)
        assertEquals(Lens.FRONT, c.beginSwitch())
        assertEquals(VisionState.SWITCHING, c.status.value.state)
        assertNull(c.beginSwitch())      // no second switch while switching
        assertFalse(c.beginCapture())    // no capture mid-switch
        assertTrue(c.onBound())
        assertEquals(Lens.FRONT, c.status.value.lens); assertEquals(VisionState.RUNNING, c.status.value.state)
        assertEquals(Lens.BACK, c.beginSwitch())
    }

    @Test fun missingLensIsNeverSelected() {
        val c = c(); c.setAvailable(setOf(Lens.BACK))
        assertFalse(c.requestStart(Lens.FRONT))
        assertEquals(VisionState.ERROR, c.status.value.state)
        assertTrue(c.requestStart(Lens.BACK)); c.onPermissionResult(true); c.onBound()
        assertNull(c.beginSwitch())
        assertEquals(VisionState.RUNNING, c.status.value.state)
    }

    @Test fun noCameraAtAllIsUnavailableAndCannotStart() {
        val c = c(); c.setAvailable(emptySet())
        assertEquals(VisionState.UNAVAILABLE, c.status.value.state)
        assertFalse(c.requestStart())
        c.setAvailable(setOf(Lens.FRONT)) // a camera appeared
        assertEquals(VisionState.STOPPED, c.status.value.state); assertEquals(Lens.FRONT, c.status.value.lens)
    }

    @Test fun captureOnlyWhileRunningAndCounted() {
        val c = c()
        assertFalse(c.beginCapture())
        running(c)
        assertTrue(c.beginCapture()); assertFalse(c.beginCapture()) // no overlapping captures
        c.endCapture(true)
        assertEquals(1, c.status.value.captures); assertEquals(VisionState.RUNNING, c.status.value.state)
        assertTrue(c.beginCapture()); c.endCapture(false, "x")
        assertEquals(1, c.status.value.captures); assertEquals("x", c.status.value.message)
    }

    @Test fun stopIsIdempotentAndLeavingTheScreenAlwaysStops() {
        val c = c(); running(c)
        c.stop("left screen"); c.stop("background")
        assertEquals(VisionState.STOPPED, c.status.value.state)
        assertEquals(1, log.count { it.startsWith("CAMERA_STOPPED") })
        assertFalse(c.beginCapture())
    }

    @Test fun cameraDisconnectBecomesErrorThenCanRestart() {
        val c = c(); running(c)
        c.onCameraError("disconnected")
        assertEquals(VisionState.ERROR, c.status.value.state); assertFalse(c.status.value.cameraOn)
        assertTrue(c.requestStart())
    }

    @Test fun errorAfterStopDoesNotReviveTheIndicator() {
        val c = c(); running(c); c.stop()
        c.onCameraError("late callback")
        assertEquals(VisionState.STOPPED, c.status.value.state)
    }

    @Test fun auditNeverCarriesImageData() {
        val c = c(); running(c); c.beginCapture(); c.endCapture(true); c.stop()
        assertTrue(log.isNotEmpty()); assertTrue(log.none { it.length > 60 || it.contains("base64", true) })
    }

    @Test fun auditFailureDoesNotBreakTransitions() {
        val c = VisionController { _, _ -> throw RuntimeException("audit down") }
        assertTrue(c.requestStart()); assertTrue(c.onPermissionResult(true)); assertTrue(c.onBound())
    }

    // ---- interactive mode ----
    @Test fun liveModeNeedsConsentAndIsThrottled() {
        var now = 0L
        val p = LiveVisionPolicy(5_000, 60_000, { now })
        assertFalse(p.tryBeginSend())             // no consent yet
        assertTrue(p.start("openai")); assertFalse(p.start("gemini")) // one consented provider only
        assertTrue(p.tryBeginSend()); assertFalse(p.tryBeginSend()) // busy
        p.endSend(true); now += 1_000
        assertFalse(p.tryBeginSend())             // interval not elapsed
        now += 4_000; assertTrue(p.tryBeginSend()); p.endSend(false)
        assertEquals(1, p.sent)
    }

    @Test fun liveModeExpiresAndStopsByItself() {
        var now = 0L
        val p = LiveVisionPolicy(1_000, 10_000, { now })
        p.start("x"); now = 10_001
        assertTrue(p.expired()); assertFalse(p.tryBeginSend()); assertFalse(p.active)
        assertNull(p.consentedProvider)
    }

    @Test fun liveIntervalIsLongerOnLowRam() {
        assertTrue(LiveVisionPolicy.intervalFor(true) > LiveVisionPolicy.intervalFor(false))
        assertTrue(LiveVisionPolicy.intervalFor(false) >= 3_000) // never per-frame
    }

    /** Structural guards: the camera is only reachable from its screen, and the controller has no network code. */
    @Test fun cameraPackageHasNoNetworkAndNothingBackgroundUsesIt() {
        val cam = File("src/main/java/com/drak/ai/camera"); assumeTrue(cam.isDirectory)
        cam.listFiles { f -> f.extension == "kt" }!!.forEach { f ->
            val code = f.readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") || it.trim().startsWith("/*") }.joinToString("\n")
            listOf("okhttp", "providers", "Http.", "Service", "BroadcastReceiver").forEach { assertFalse("${f.name} has $it", code.contains(it)) }
        }
        val manifest = File("src/main/AndroidManifest.xml"); assumeTrue(manifest.isFile)
        val m = manifest.readText()
        assertFalse("no service may use the camera type", m.contains("foregroundServiceType=\"camera\""))
        assertTrue(m.contains("android.hardware.camera\" android:required=\"false\""))
    }
}
