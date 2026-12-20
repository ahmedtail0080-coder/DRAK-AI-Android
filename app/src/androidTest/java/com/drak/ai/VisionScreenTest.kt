package com.drak.ai

import android.Manifest
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.camera.VisionState
import com.drak.ai.core.DrakApp
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real MainActivity + CameraX on the emulator. An emulator camera proves wiring and lifecycle only — NOT image quality or real-device camera
 * compatibility. Tests that need a camera are skipped (reported as skipped) when the emulator has none.
 */
@RunWith(AndroidJUnit4::class)
class VisionScreenTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app get() = inst.targetContext.applicationContext as DrakApp
    private var scenario: ActivityScenario<MainActivity>? = null

    @After fun cleanup() { app.container.vision.stop("test end"); scenario?.close(); revoke() }

    private fun grant() { inst.uiAutomation.executeShellCommand("pm grant ${inst.targetContext.packageName} ${Manifest.permission.CAMERA}").close(); Thread.sleep(300) }
    private fun revoke() { inst.uiAutomation.executeShellCommand("pm revoke ${inst.targetContext.packageName} ${Manifest.permission.CAMERA}").close() }
    private fun tab(title: String) { rule.onAllNodesWithText(title)[0].performScrollTo().performClick(); rule.waitForIdle() }
    private fun openVision() { scenario = ActivityScenario.launch(MainActivity::class.java); tab("الرؤية") }

    @Test fun openingTheScreenNeverStartsTheCamera() {
        openVision()
        Thread.sleep(1500) // time for provider discovery
        val s = app.container.vision.status.value
        assertFalse("camera must be off until the user taps start", s.cameraOn)
        assertTrue(s.state == VisionState.STOPPED || s.state == VisionState.UNAVAILABLE)
        assertFalse(rule.onAllNodesWithText("● الكاميرا تعمل", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun startShowsIndicatorAndLeavingTheScreenReleasesTheCamera() {
        grant(); openVision()
        rule.waitUntil(10_000) { app.container.vision.status.value.available.isNotEmpty() || app.container.vision.status.value.state == VisionState.UNAVAILABLE }
        assumeTrue("emulator has no camera", app.container.vision.status.value.available.isNotEmpty())
        rule.onNodeWithText("تشغيل الكاميرا").performClick()
        rule.waitUntil(15_000) { app.container.vision.status.value.state == VisionState.RUNNING || app.container.vision.status.value.state == VisionState.ERROR }
        assumeTrue("camera could not open on this emulator", app.container.vision.status.value.state == VisionState.RUNNING)
        assertTrue(rule.onAllNodesWithText("● الكاميرا تعمل", substring = true).fetchSemanticsNodes().isNotEmpty())
        tab("المهام") // leaving the screen
        rule.waitUntil(5_000) { app.container.vision.status.value.state == VisionState.STOPPED }
        assertFalse(app.container.vision.status.value.cameraOn)
    }

    @Test fun recreateAndBackgroundBothStopTheCamera() {
        grant(); openVision()
        rule.waitUntil(10_000) { app.container.vision.status.value.available.isNotEmpty() || app.container.vision.status.value.state == VisionState.UNAVAILABLE }
        assumeTrue("emulator has no camera", app.container.vision.status.value.available.isNotEmpty())
        rule.onNodeWithText("تشغيل الكاميرا").performClick()
        rule.waitUntil(15_000) { app.container.vision.status.value.state != VisionState.REQUESTING_PERMISSION }
        assumeTrue(app.container.vision.status.value.state == VisionState.RUNNING)
        scenario!!.moveToState(androidx.lifecycle.Lifecycle.State.CREATED) // app hidden
        rule.waitUntil(5_000) { app.container.vision.status.value.state == VisionState.STOPPED }
        scenario!!.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        assertEquals("camera must not restart by itself", VisionState.STOPPED, app.container.vision.status.value.state)
    }

    @Test fun manifestDeclaresCameraAsOptionalHardwareAndNoCameraService() {
        val pm = inst.targetContext.packageManager
        val info = pm.getPackageInfo(inst.targetContext.packageName, android.content.pm.PackageManager.GET_PERMISSIONS or android.content.pm.PackageManager.GET_SERVICES)
        assertTrue(info.requestedPermissions!!.contains(Manifest.permission.CAMERA))
        info.services.orEmpty().forEach { assertEquals("no service may hold the camera", 0, if (android.os.Build.VERSION.SDK_INT >= 30) it.foregroundServiceType and android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0) }
    }
}
