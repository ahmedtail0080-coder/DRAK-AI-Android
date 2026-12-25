package com.drak.ai

import com.drak.ai.ai.ContextWindow
import com.drak.ai.model.ChatTurn
import org.junit.Assert.*
import org.junit.Test

class ContextWindowTest {
    private fun t(i: Int, n: Int) = ChatTurn(if (i % 2 == 0) "user" else "assistant", "m$i:" + "x".repeat(n))

    @Test fun smallConversationIsUntouched() {
        val a = (0 until 4).map { t(it, 10) }
        assertEquals(a, ContextWindow.fit(a, 1000))
    }

    @Test fun dropsOldestFirstKeepsNewestAndMarks() {
        val a = (0 until 10).map { t(it, 100) }
        val r = ContextWindow.fit(a, 350)
        assertTrue(r.last().content.startsWith("m9:")); assertTrue(r.size in 2..3)
        assertTrue(r.first().content.startsWith(ContextWindow.MARKER))
        assertTrue(r.sumOf { it.content.length } <= 350 + ContextWindow.MARKER.length + 1)
    }

    @Test fun oversizedLatestTurnIsTruncatedNotDropped() {
        val r = ContextWindow.fit(listOf(t(0, 50), t(1, 5000)), 300)
        assertEquals(1, r.size); assertEquals("assistant", r[0].role); assertTrue(r[0].content.length <= 300 + ContextWindow.MARKER.length + 1)
    }

    @Test fun emptyAndTinyBudgets() {
        assertTrue(ContextWindow.fit(emptyList(), 10).isEmpty())
        assertEquals(1, ContextWindow.fit(listOf(t(0, 10)), 1).size)
    }
}
