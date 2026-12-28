package com.drak.ai

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.core.DrakApp
import com.drak.ai.ui.MeetingViewModel
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Regression: the real-time meeting composer must remain visible and usable after Android resizes for the keyboard. */
@RunWith(AndroidJUnit4::class)
class MeetingRoomKeyboardUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as DrakApp
    private var scenario: ActivityScenario<MainActivity>? = null

    @After fun cleanup() {
        scenario?.onActivity { activity ->
            ViewModelProvider(activity)[MeetingViewModel::class.java].manager.stop()
        }
        scenario?.close()
    }

    @Test fun meetingComposerRemainsUsableWhenKeyboardOpens() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.openRoom()
        rule.onNodeWithTag("drak-root-page-${MainActivity.TAB_ROOM}").assertExists()

        rule.onNodeWithTag("drak-meeting-topic").performTextInput("اختبار بقاء حقل الكتابة")
        rule.onNodeWithTag("drak-meeting-start").performClick()
        rule.waitUntil(10_000) { app.container.core.state.value == com.drak.ai.orb.CoreState.MEETING }

        rule.onNodeWithTag("drak-meeting-composer").assertExists().performClick()
        rule.waitForIdle()
        // Focusing the text field causes Compose to recompose for IME/focus state. Reacquire
        // semantics nodes instead of reusing an interaction bound to the previous tree.
        rule.waitUntil(5_000) {
            rule.onAllNodesWithTag("drak-meeting-composer").fetchSemanticsNodes().size == 1
        }
        rule.onNodeWithTag("drak-meeting-composer").assertExists().assertIsDisplayed()
            .performTextInput("اكتب ردًا تجريبيًا")
        rule.onNodeWithTag("drak-meeting-send").assertExists().assertIsDisplayed().assertIsEnabled()

        val composerBounds = rule.onNodeWithTag("drak-meeting-composer").fetchSemanticsNode().boundsInRoot
        val rootBounds = rule.onNodeWithTag("drak-root-page-${MainActivity.TAB_ROOM}").fetchSemanticsNode().boundsInRoot
        assertTrue("meeting composer should remain within the resized app window: composer=$composerBounds root=$rootBounds",
            composerBounds.bottom <= rootBounds.bottom + 2f)
        rule.onNodeWithTag("drak-root-page-${MainActivity.TAB_ROOM}").assertExists()
    }
}
