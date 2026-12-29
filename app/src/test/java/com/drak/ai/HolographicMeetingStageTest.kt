package com.drak.ai

import com.drak.ai.data.CallRow
import com.drak.ai.data.CallStatus
import com.drak.ai.meeting.MeetingTimelineBuilder
import com.drak.ai.model.Message
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HolographicMeetingStageTest {
    @Test fun timelineCombinesStoredMessagesAndCallLedgerInTimestampOrder() {
        val messages = listOf(
            Message(2, "provider-b", "المشارك ب", "رد فعلي", timestamp = 200),
            Message(1, "system", "النظام", "بدأ الاجتماع", isSystem = true, timestamp = 100),
        )
        val calls = listOf(
            CallRow(7, "r1:b", 1, "RESPONSE", "provider-b", CallStatus.COMPLETED, "req", 120, 180, "رد فعلي", null),
        )
        val events = MeetingTimelineBuilder.build(messages, calls, { if (it == "provider-b") "المشارك ب" else it })
        assertEquals(listOf(100L, 180L, 200L), events.map { it.timestamp })
        assertEquals("حدث نظام مسجل", events[0].label)
        assertEquals("طلب مزود اكتمل", events[1].label)
        assertEquals("رد مشارك فعلي", events[2].label)
    }

    @Test fun unknownProviderCallIsNeverShownAsACompletedReply() {
        val call = CallRow(1, "r2:x", 2, "RESPONSE", "x", CallStatus.OUTCOME_UNKNOWN, "req", 10, 20, null, "timeout")
        val event = MeetingTimelineBuilder.build(emptyList(), listOf(call), { "المشارك" }).single()
        assertEquals("نتيجة طلب المزود غير معروفة", event.label)
        assertTrue(event.isFailure)
    }

    @Test fun managerMessagesAreNotOfferedAsParticipantAudio() {
        val events = MeetingTimelineBuilder.build(
            listOf(Message(1, "manager", "المالك", "سؤال", timestamp = 1)),
            emptyList(),
            { it },
        )
        assertFalse(events.single().speechText != null)
        assertEquals("رسالة المالك", events.single().label)
    }
}
