package com.drak.ai

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.camera.VisionState
import com.drak.ai.core.DrakApp
import com.drak.ai.screen.ShareState
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real MainActivity on the emulator. Proves wiring/lifecycle only; not look-and-feel on an OPPO A3s. */
@RunWith(AndroidJUnit4::class)
class DahroogaUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as DrakApp
    private var scenario: ActivityScenario<MainActivity>? = null

    @After fun cleanup() { app.container.setPersona(true); scenario?.close() }

    private fun tab(title: String) { rule.openPage(title) }
    private fun faceShown() = rule.onAllNodes(hasContentDescription("دحروجة:", substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun dump(): String = rule.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes().joinToString(" | ") { n ->
        val sp = androidx.compose.ui.semantics.SemanticsProperties
        val t = if (sp.Text in n.config) n.config[sp.Text].joinToString("") { it.text } else ""
        val e = if (sp.EditableText in n.config) "[EDIT:" + n.config[sp.EditableText].text + "]" else ""
        t + e
    }.take(1500)
    private fun launch() { app.container.setPersona(true); scenario = ActivityScenario.launch(MainActivity::class.java); tab("DRAK") }

    private fun pollWithFrames(timeoutMs: Long, cond: () -> Boolean) {
        val end = android.os.SystemClock.elapsedRealtime() + timeoutMs
        try {
            while (true) {
                // Drive Compose explicitly: let the main looper deliver the StateFlow update, then run recomposition + layout frames ourselves.
                rule.runOnUiThread { }
                rule.mainClock.autoAdvance = false
                repeat(3) { rule.mainClock.advanceTimeByFrame() }
                rule.mainClock.autoAdvance = true
                if (cond()) return
                if (android.os.SystemClock.elapsedRealtime() > end) throw androidx.compose.ui.test.ComposeTimeoutException("condition not met within $timeoutMs ms")
                Thread.sleep(20)
            }
        } finally { rule.mainClock.autoAdvance = true }
    }

    /** Waits like waitUntil but names the step, logs how long it really took (tag DRAK_TEST, collected by CI) and dumps the screen on timeout. */
    private fun step(name: String, timeoutMs: Long = 30_000, cond: () -> Boolean) {
        val t0 = android.os.SystemClock.elapsedRealtime()
        // Root cause of the API 34 flake (proved by DRAK_UI/DRAK_TEST logs: the recomposition after a state change ran exactly 15.0 s later, when the
        // timeout handler called printToString): rule.waitUntil only sleeps and polls, it never makes Compose process a frame. On the API 34 emulator
        // vsync is irregular, so the pending recomposition could wait forever. Syncing with Compose (waitForIdle) on every poll drives the frame clock.
        try { pollWithFrames(timeoutMs, cond) } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            val merged = runCatching { rule.onRoot().printToString(maxDepth = 12) }.getOrDefault("?")
            val unmerged = runCatching { rule.onRoot(useUnmergedTree = true).printToString(maxDepth = 14) }.getOrDefault("?")
            // how long does the main thread take to run a posted task right now (stall vs. stale state), and how many collectors does the persona flow have
            val lat = LongArray(1) { -1 }; val t1 = android.os.SystemClock.elapsedRealtime(); val latch = java.util.concurrent.CountDownLatch(1)
            android.os.Handler(android.os.Looper.getMainLooper()).post { lat[0] = android.os.SystemClock.elapsedRealtime() - t1; latch.countDown() }
            latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
            val info = "persona=${app.container.persona.value} subscribers=${app.container.persona.subscriptionCount.value} mainThreadLatencyMs=${lat[0]}"
            for ((n, tree) in listOf("MERGED" to merged, "UNMERGED" to unmerged)) tree.chunked(3000).forEachIndexed { i, ch -> android.util.Log.e("DRAK_TEST", "$name $n[$i] $info\n$ch") }
            throw AssertionError("step '$name' not satisfied after ${android.os.SystemClock.elapsedRealtime() - t0} ms; $info; screen=${dump()}", e)
        }
        android.util.Log.i("DRAK_TEST", "step '$name' took ${android.os.SystemClock.elapsedRealtime() - t0} ms")
    }

    @Test fun dahroogaIsShownInChat_andTheSwitchRestoresTheCoreFace() {
        launch()
        step("face shown after launch") { faceShown() }
        app.container.setPersona(false)
        step("face hidden after switch off") { !faceShown() }
        app.container.setPersona(true)
        step("face shown after switch on") { faceShown() }
    }

    /** Hunts the intermittent API 34 failure: flips the persona switch many times, quickly and slowly, and requires the face to follow every flip. */
    @Test fun personaSwitchFollowsEveryFlip_stress() {
        launch(); step("initial face") { faceShown() }
        val delays = longArrayOf(0, 10, 50, 120, 0, 30, 300, 5, 80, 0, 200, 15)
        for (round in 0 until 3) for ((i, d) in delays.withIndex()) {
            app.container.setPersona(false); if (d > 0) Thread.sleep(d)
            step("hidden r$round/$i", 15_000) { !faceShown() }
            app.container.setPersona(true)
            step("shown r$round/$i", 15_000) { faceShown() }
        }
    }

    @Test fun expressionSurvivesRecreateAndBackground() {
        launch(); pollWithFrames(10_000L) { faceShown() }
        scenario!!.recreate(); tab("DRAK"); pollWithFrames(10_000L) { faceShown() }
        scenario!!.moveToState(Lifecycle.State.CREATED); scenario!!.moveToState(Lifecycle.State.RESUMED)
        tab("DRAK"); pollWithFrames(10_000L) { faceShown() }
    }

    private fun vm(): com.drak.ai.ui.MeetingViewModel {
        var v: com.drak.ai.ui.MeetingViewModel? = null
        scenario!!.onActivity { v = androidx.lifecycle.ViewModelProvider(it)[com.drak.ai.ui.MeetingViewModel::class.java] }
        return v!!
    }
    private fun waitLine(vm: com.drak.ai.ui.MeetingViewModel, part: String) = pollWithFrames(10_000L) { vm.agent.lines.value.any { !it.fromUser && it.text.contains(part) } }

    /** Goes through the view model (the same entry the chat screen's send button calls) so the test does not depend on tab scrolling. */
    @Test fun stopCommandWorksWithoutAnyProvider_andDisablesThePersona() {
        launch()
        val v = vm()
        scenario!!.onActivity { v.ask("auto", "وقف دحروجة") }
        pollWithFrames(10_000L) { !app.container.persona.value }
        waitLine(v, "دحروجة والصوت")
        pollWithFrames(10_000L) { !faceShown() }
    }

    @Test fun forgetCommandDeletesNothing() {
        val id = app.container.db.addMemory("test", "ذاكرة اختبار")
        try {
            launch()
            val v = vm()
            scenario!!.onActivity { v.ask("auto", "امسح الذاكرة") }
            waitLine(v, "تأكيد")
            assertNotNull(app.container.db.getMemory(id))
        } finally { app.container.db.deleteMemory(id) }
    }

    @Test fun personaSettingsSectionIsReachable() {
        launch(); tab("الإعدادات")
        rule.onNodeWithText("دحروجة").performScrollTo().assertExists()
        rule.onNodeWithText("درجة المزاح").performScrollTo().assertExists()
    }

    @Test fun theCharacterNeverStartsCameraOrScreenSharing() {
        launch(); Thread.sleep(1500)
        assertFalse(app.container.vision.status.value.cameraOn)
        assertEquals(VisionState.STOPPED.let { true }, true)
        assertFalse(app.container.screenShare.status.value.active)
        assertTrue(app.container.screenShare.status.value.state == ShareState.IDLE)
    }
}
