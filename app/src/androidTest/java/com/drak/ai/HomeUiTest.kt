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

/** Real MainActivity on an emulator: home actions must navigate to their intended destinations. */
@RunWith(AndroidJUnit4::class)
class HomeUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private var scenario: ActivityScenario<MainActivity>? = null
    @After fun close() { scenario?.close() }

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitUntil(30_000) {
            rule.onAllNodesWithTag("drak-root-page-${MainActivity.TAB_HOME}").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test fun homeIsTheStartPageWithStatusAndFewControls() {
        launch()
        rule.onNode(hasContentDescription("حالة دحروجة:", substring = true)).assertExists()
        rule.onNode(hasContentDescription("الميكروفون")).assertExists()
        rule.onNode(hasContentDescription("الملفات")).assertExists()
        rule.onNode(hasContentDescription("الإعدادات")).assertExists()
        rule.onAllNodes(hasContentDescription("دحروجة:", substring = true)).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        rule.onNodeWithText("ابدأ محادثة مع دحروجة").assertExists()
        rule.onNodeWithText("غرفة الاجتماعات").assertExists()
    }

    @Test fun primaryHomeActionOpensDahroogaChat() {
        launch()
        rule.onNodeWithText("ابدأ محادثة مع دحروجة").performClick()
        rule.waitUntil(10_000) {
            rule.onAllNodesWithTag("drak-root-page-${MainActivity.TAB_CHAT}").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("اكتب رسالة لدحروجة…").assertExists()
        rule.onNodeWithText("إرسال").assertIsNotEnabled()
    }

    @Test fun meetingButtonOpensMeetingManagement() {
        launch()
        rule.onNodeWithText("غرفة الاجتماعات").performClick()
        rule.waitUntil(10_000) {
            rule.onAllNodesWithTag("drak-root-page-${MainActivity.TAB_MEETINGS}").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText("اجتماع جديد").assertExists()
    }

    @Test fun settingsIconOpensSettings() {
        launch()
        rule.onNode(hasContentDescription("الإعدادات")).performClick()
        rule.waitUntil(10_000) {
            rule.onAllNodesWithTag("drak-root-page-${MainActivity.TAB_SETTINGS}").fetchSemanticsNodes().isNotEmpty()
        }
        // The word "الإعدادات" also appears in the navigation label; assert the unique page heading.
        rule.onNodeWithText("إعدادات DRAK AI").assertExists()
    }
}
