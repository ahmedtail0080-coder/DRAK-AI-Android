package com.drak.ai.ai

import com.drak.ai.model.ChatTurn

/**
 * Keeps the conversation sent to a model inside a character budget (a small private model has a small window).
 * Newest turns win; the latest turn is always kept (truncated from the front of its text if it alone is too long);
 * dropped turns are replaced by one short marker so the model knows earlier context was cut. Pure and deterministic.
 */
object ContextWindow {
    const val DEFAULT_CHARS = 12000
    const val MARKER = "[تم حذف رسائل أقدم من السياق لضيق النافذة]"

    fun fit(turns: List<ChatTurn>, maxChars: Int = DEFAULT_CHARS): List<ChatTurn> {
        if (turns.isEmpty()) return turns
        val budget = maxChars.coerceAtLeast(200)
        val out = ArrayDeque<ChatTurn>()
        var used = 0
        for (t in turns.asReversed()) {
            val cost = t.content.length
            if (out.isEmpty()) {
                val keep = if (cost > budget) t.copy(content = t.content.takeLast(budget)) else t
                out.addFirst(keep); used += keep.content.length
            } else if (used + cost <= budget) { out.addFirst(t); used += cost } else break
        }
        val dropped = turns.size - out.size
        if (dropped > 0) {
            // keep roles alternating-friendly: the marker is folded into the first kept turn instead of adding a new role
            val first = out.removeFirst()
            out.addFirst(first.copy(content = MARKER + "\n" + first.content))
        }
        return out.toList()
    }
}
