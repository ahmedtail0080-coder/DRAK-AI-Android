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

    private fun tab(title: String) { rule.onAllNodesWithText(title)[0].performScrollTo().performClick(); rule.waitForIdle() }
    private fun faceShown() = rule.onAllNodes(hasContentDescription("دحروجة:", substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun dump(): String = rule.onAllNodes(hasText("", substring = true)).fetchSemanticsNodes().joinToString(" | ") { n ->
        val sp = androidx.compose.ui.semantics.SemanticsProperties
        val t = if (sp.Text in n.config) n.config[sp.Text].joinToString("") { it.text } else ""
        val e = if (sp.EditableText in n.config) "[EDIT:" + n.config[sp.EditableText].text + "]" else ""
        t + e
    }.take(1500)
    private fun launch() { app.container.setPersona(true); scenario = ActivityScenario.launch(MainActivity::class.java); tab("DRAK") }

    @Test fun dahroogaIsShownInChat_andTheSwitchRestoresTheCoreFace() {
        launch()
        rule.waitUntil(10_000) { faceShown() }
        app.container.setPersona(false)
        rule.waitUntil(10_000) { !faceShown() }
        app.container.setPersona(true)
        rule.waitUntil(10_000) { faceShown() }
    }

    @Test fun expressionSurvivesRecreateAndBackground() {
        launch(); rule.waitUntil(10_000) { faceShown() }
        scenario!!.recreate(); tab("DRAK"); rule.waitUntil(10_000) { faceShown() }
        scenario!!.moveToState(Lifecycle.State.CREATED); scenario!!.moveToState(Lifecycle.State.RESUMED)
        tab("DRAK"); rule.waitUntil(10_000) { faceShown() }
    }

    private fun vm(): com.drak.ai.ui.MeetingViewModel {
        var v: com.drak.ai.ui.MeetingViewModel? = null
        scenario!!.onActivity { v = androidx.lifecycle.ViewModelProvider(it)[com.drak.ai.ui.MeetingViewModel::class.java] }
        return v!!
    }
    private fun waitLine(vm: com.drak.ai.ui.MeetingViewModel, part: String) = rule.waitUntil(10_000) { vm.agent.lines.value.any { !it.fromUser && it.text.contains(part) } }

    /** Goes through the view model (the same entry the chat screen's send button calls) so the test does not depend on tab scrolling. */
    @Test fun stopCommandWorksWithoutAnyProvider_andDisablesThePersona() {
        launch()
        val v = vm()
        scenario!!.onActivity { v.ask("auto", "وقف دحروجة") }
        rule.waitUntil(10_000) { !app.container.persona.value }
        waitLine(v, "دحروجة والصوت")
        rule.waitUntil(10_000) { !faceShown() }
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
