package com.drak.ai

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.core.DrakApp
import com.drak.ai.data.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Drives the real Meetings screen in the real MainActivity (Compose UI test). No provider is called. */
@RunWith(AndroidJUnit4::class)
class MeetingsUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as DrakApp
    private var seeded = 0L
    private var scenario: ActivityScenario<MainActivity>? = null

    @After fun cleanup() { scenario?.close(); if (seeded != 0L) app.container.db.deleteMeeting(seeded) }

    private fun seed(status: MeetingStatus): Long {
        val db = app.container.db
        val id = db.createStructured(
            MeetingRecord(name = "اجتماع قديم UI", goal = "هدف قديم", context = "", createdAt = 1_000, managerId = "a", status = status),
            listOf(MeetingMemberRow(0, "a", "a", "m", "COORDINATOR", ord = 0), MeetingMemberRow(0, "b", "b", "m", "CRITIC", ord = 1)),
        )
        seeded = id; return id
    }

    private fun openMeetingsTab() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.onAllNodesWithText("الاجتماعات")[0].performScrollTo().performClick()
        rule.waitForIdle()
    }

    @Test fun meetingsReachableFromMainNavigationAndOldMeetingListed() {
        seed(MeetingStatus.INTERRUPTED); openMeetingsTab()
        rule.onNodeWithText("اجتماع جديد").assertExists()
        rule.onNodeWithText("اجتماع قديم UI").assertExists()
    }

    @Test fun savingEmptyFormShowsFriendlyValidationErrorAndCancelReturns() {
        openMeetingsTab()
        rule.onNodeWithText("اجتماع جديد").performClick()
        rule.onNodeWithText("حفظ").performScrollTo().performClick()
        val hits = rule.onAllNodes(hasText("الهدف", substring = true) and hasText("مطلوب", substring = true)).fetchSemanticsNodes().size
        assertTrue("label + validation error expected, saw $hits", hits >= 2)
        rule.onNodeWithText("إلغاء").performScrollTo().performClick()
        rule.onNodeWithText("اجتماع جديد").assertExists()
    }

    @Test fun openOldMeetingShowsResumeAndDeleteNeedsConfirmation() {
        val id = seed(MeetingStatus.INTERRUPTED); openMeetingsTab()
        rule.onNodeWithText("اجتماع قديم UI").performClick()
        rule.onNodeWithText("استعادة (الأجزاء غير المنفّذة فقط)").assertExists()
        rule.onNodeWithText("حذف").performClick()
        rule.onNodeWithText("حذف الاجتماع؟").assertExists()
        rule.onNodeWithText("تراجع").performClick()
        rule.onAllNodesWithText("حذف الاجتماع؟").assertCountEquals(0)
        assertNotNull("cancel must not delete", app.container.db.getMeeting(id))
        rule.onNodeWithText("حذف").performClick()
        rule.onNodeWithText("تأكيد").performClick()
        rule.waitUntil(5_000) { app.container.db.getMeeting(id) == null }
        rule.onNodeWithText("اجتماع جديد").assertExists()
        seeded = 0
    }

    @Test fun unknownOutcomeCallIsShownWithManualRetryAndWarning() {
        val id = seed(MeetingStatus.INTERRUPTED)
        val db = app.container.db
        db.beginCall(id, "r1:b", 1, "RESPONSE", "b", "r", 1); db.failCall(id, "r1:b", "timeout", true, 2)
        openMeetingsTab()
        rule.onNodeWithText("اجتماع قديم UI").performClick()
        rule.onNodeWithText("طلبات نتيجتها غير معروفة (OUTCOME_UNKNOWN)").assertExists()
        rule.onNodeWithText("إعادة يدوية").performScrollTo().performClick()
        rule.waitForIdle()
        try { rule.onNodeWithText("إعادة إرسال طلب غير معروف النتيجة؟").assertExists() }
        catch (e: AssertionError) { throw AssertionError("dialog missing; tree=" + rule.onRoot(useUnmergedTree = true).printToString().take(1500), e) }
        rule.onNode(hasText("تكرّر التكلفة", substring = true)).assertExists()
        rule.onNodeWithText("تراجع").performClick()
        assertEquals("declined retry keeps the unknown state", CallStatus.OUTCOME_UNKNOWN, db.callRow(id, "r1:b")!!.status)
    }
}
