package com.drak.ai

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.drak.ai.ui.MeetingViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Regression: rotating / recreating the activity must keep the open screen, the running meeting and the typed text. */
@RunWith(AndroidJUnit4::class)
class MeetingRoomRotationUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private var scenario: ActivityScenario<MainActivity>? = null

    @After fun cleanup() {
        runCatching { scenario?.onActivity { ViewModelProvider(it)[MeetingViewModel::class.java].manager.stop() } }
        scenario?.close()
    }

    @Test fun topicAndMeetingSurviveRecreation() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.openRoom()
        rule.onNodeWithTag("drak-meeting-topic").performTextInput("موضوع قبل التدوير")
        rule.waitForIdle()
        scenario!!.recreate()
        rule.waitForIdle()
        // still on the meeting room, topic text kept
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("drak-root-page-${MainActivity.TAB_ROOM}").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("drak-meeting-topic").assertTextContains("موضوع قبل التدوير")

        rule.onNodeWithTag("drak-meeting-start").performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("drak-meeting-composer").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("drak-meeting-composer").performTextInput("نص لا يجب أن يضيع")
        rule.waitForIdle()
        scenario!!.recreate()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("drak-meeting-composer").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("drak-meeting-composer").assertTextContains("نص لا يجب أن يضيع")
        rule.onNodeWithTag("drak-meeting-send").assertIsEnabled()

        var running = false
        scenario!!.onActivity { running = ViewModelProvider(it)[MeetingViewModel::class.java].manager.running.value }
        assertEquals("the meeting must still be running after recreation", true, running)
    }
}
