package com.drak.ai

import com.drak.ai.ai.AiProvider
import com.drak.ai.ai.ToolSession
import com.drak.ai.meeting.*
import com.drak.ai.model.ChatTurn
import com.drak.ai.model.Ids
import com.drak.ai.model.Message
import com.drak.ai.model.Participant
import com.drak.ai.ui.latestReplies
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MeetingRoomLogTest {
    private val gpt = Participant(Ids.CHATGPT, "ChatGPT", Ids.CHATGPT)
    private val claude = Participant(Ids.CLAUDE, "Claude", Ids.CLAUDE)
    private val mgr = Participant(Ids.MANAGER, "المدير", null)

    private class Fake(override val id: String, val answer: () -> String) : AiProvider {
        override suspend fun reply(system: String, turns: List<ChatTurn>, tools: ToolSession?): String = answer()
    }

    private fun manager(scope: TestScope, a: () -> String, b: () -> String) =
        MeetingManager(scope, listOf(mgr, gpt, claude), mapOf(Ids.CHATGPT to Fake(Ids.CHATGPT, a), Ids.CLAUDE to Fake(Ids.CLAUDE, b)), null, null)

    @Test fun logKeepsOrderedMessagesAndRealStateChanges() = runTest {
        val m = manager(this, { "alpha answer about pricing" }, { "completely different beta view" })
        m.voiceOn = false
        m.start("t"); m.managerSays("question"); advanceUntilIdle()
        val events = m.events.value
        assertEquals(events.map { it.seq }, events.map { it.seq }.sorted())
        assertTrue(events.any { it.kind == RoomEventKind.OWNER && it.text == "question" })
        assertEquals(2, events.count { it.kind == RoomEventKind.REPLY })
        val gptStates = events.filter { it.kind == RoomEventKind.STATE && it.participantId == Ids.CHATGPT }.map { it.text }
        assertEquals(listOf("ينتظر دوره", "يفكر", "أنهى الرد"), gptStates)
        val t = m.turnTimes.value.getValue(Ids.CLAUDE)
        assertNotNull(t.startedAt); assertNotNull(t.durationMs)
        // every reply event points at a message that exists
        val ids = m.messages.value.map { it.id }.toSet()
        assertTrue(events.filter { it.kind == RoomEventKind.REPLY }.all { it.messageId in ids })
    }

    @Test fun failureIsLoggedAndSkippedMemberGetsNoFakeTimes() = runTest {
        val m = manager(this, { error("provider down") }, { "never" })
        m.voiceOn = false
        m.start("t"); m.managerSays("q"); advanceUntilIdle()
        assertTrue(m.events.value.any { it.participantId == Ids.CHATGPT && it.text == "فشل الرد" })
        assertNotNull(m.turnTimes.value[Ids.CHATGPT]?.durationMs)
        assertNull("a member that never ran has no start time", m.turnTimes.value[Ids.CLAUDE])
    }

    @Test fun newMeetingStartsWithAnEmptyLog() = runTest {
        val m = manager(this, { "x one" }, { "y two" })
        m.voiceOn = false
        m.start("first"); m.managerSays("q"); advanceUntilIdle()
        m.start("second")
        assertEquals(1, m.events.value.size)
        assertTrue(m.turnTimes.value.isEmpty())
    }

    @Test fun compareShowsOnlyRepliesToTheLastQuestion() {
        val messages = listOf(
            Message(1, Ids.MANAGER, "المدير", "q1"), Message(2, Ids.CHATGPT, "ChatGPT", "old"),
            Message(3, Ids.MANAGER, "المدير", "q2"), Message(4, Ids.CLAUDE, "Claude", "c"),
            Message(5, "system", "النظام", "note", isSystem = true), Message(6, Ids.CHATGPT, "ChatGPT", "new"),
        )
        assertEquals(listOf("c", "new"), latestReplies(messages).map { it.text })
    }
}
