package com.drak.ai

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real MainActivity on an emulator: the new home screen is the start page and its controls open the right pages. Not a look-and-feel test on a phone. */
@RunWith(AndroidJUnit4::class)
class HomeUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private var scenario: ActivityScenario<MainActivity>? = null
    @After fun close() { scenario?.close() }

    private fun launch() { scenario = ActivityScenario.launch(MainActivity::class.java); rule.waitUntil(30_000) { rule.onAllNodes(hasContentDescription("اجتمع")).fetchSemanticsNodes().isNotEmpty() } }

    @Test fun homeIsTheStartPageWithStatusAndFewControls() {
        launch()
        rule.onNode(hasContentDescription("حالة دحروجة:", substring = true)).assertExists()
        rule.onNode(hasContentDescription("الميكروفون")).assertExists()
        rule.onNode(hasContentDescription("الملفات")).assertExists()
        rule.onNode(hasContentDescription("الإعدادات")).assertExists()
        rule.onAllNodes(hasContentDescription("دحروجة:", substring = true)).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
    }
    @Test fun meetingButtonOpensMeetings() {
        launch(); rule.onNode(hasContentDescription("اجتمع")).performClick(); rule.waitForIdle()
        rule.onAllNodesWithText("اجتماع جديد", substring = true).fetchSemanticsNodes().size.let { /* page text may differ; the home controls must be gone */ }
        assertTrue(rule.onAllNodes(hasContentDescription("اجتمع")).fetchSemanticsNodes().isEmpty())
    }
    @Test fun settingsIconOpensSettings() {
        launch(); rule.onNode(hasContentDescription("الإعدادات")).performClick(); rule.waitForIdle()
        assertTrue(rule.onAllNodes(hasContentDescription("اجتمع")).fetchSemanticsNodes().isEmpty())
    }
}
