package com.drak.ai

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.core.DrakApp
import com.drak.ai.model.ImagePart
import com.drak.ai.screen.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real MainActivity + the real service stop path, with the controller driven to ACTIVE by a fake frame source
 * (the Android consent dialog and the virtual display cannot be driven by an instrumented test; see docs/SCREEN_SHARE_VERIFICATION.md).
 */
@RunWith(AndroidJUnit4::class)
class ScreenShareUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as DrakApp
    private var scenario: ActivityScenario<MainActivity>? = null
    private val bannerText = "● مشاركة الشاشة نشطة"
    private class Src : FrameSource { override fun latestFrame() = Result.success(ImagePart("image/jpeg", "AAAA")) }

    @After fun cleanup() { app.container.screenShare.onStopped(StopReason.USER); scenario?.close() }

    private fun bannerShown() = rule.onAllNodesWithText(bannerText).fetchSemanticsNodes().isNotEmpty()
    private fun waitBanner(shown: Boolean) = rule.waitUntil(10_000) { bannerShown() == shown }
    private fun tab(title: String) { rule.onAllNodesWithText(title)[0].performScrollTo().performClick(); rule.waitForIdle() }

    private fun launchAndActivate(): ScreenShareController {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        val c = app.container.screenShare
        assertFalse(bannerShown())
        assertTrue(c.requestConsent()); assertTrue(c.onConsentResult(true)); assertTrue(c.onStarted(Src()))
        waitBanner(true)
        return c
    }

    @Test fun bannerStaysOnEveryTabAndAcrossRecreateAndBackground() {
        val c = launchAndActivate()
        for (t in listOf("المهام", "الأمان", "الإعدادات", "GitHub", "الاجتماعات", "الملفات", "التشخيص", "MCP")) { tab(t); assertTrue("banner missing on $t", bannerShown()) }
        scenario!!.recreate()                          // rotation / configuration change recreates the activity
        waitBanner(true); assertTrue(c.status.value.active)
        scenario!!.moveToState(Lifecycle.State.CREATED) // app goes to the background
        assertTrue(c.status.value.active)               // the session does not depend on the activity
        scenario!!.moveToState(Lifecycle.State.RESUMED)
        waitBanner(true)
    }

    @Test fun cannotStartASecondSessionWhileActive() {
        val c = launchAndActivate()
        assertFalse(c.requestConsent())
        assertTrue(c.status.value.active)
    }

    @Test fun stopFromTheBannerGoesThroughTheServiceAndClearsTheBanner() {
        val c = launchAndActivate()
        rule.onNode(hasText("إيقاف") and hasClickAction()).performClick()
        rule.waitUntil(10_000) { c.status.value.state == ShareState.IDLE }
        assertEquals(StopReason.USER, c.status.value.lastStop)
        waitBanner(false)
        assertTrue(c.captureFrame().isFailure)
    }

    @Test fun stopFromTheNotificationActionUsesTheSameServiceIntent() {
        val c = launchAndActivate()
        // The notification's "stop" PendingIntent is exactly this intent; the service must settle the controller.
        app.startService(ScreenShareService.stopIntent(app))
        rule.waitUntil(10_000) { c.status.value.state == ShareState.IDLE }
        assertEquals(StopReason.USER, c.status.value.lastStop)
        waitBanner(false)
    }
}
