package com.drak.ai.meeting

import org.json.JSONArray
import org.json.JSONObject

/** Functional roles. The instruction text is what the model is actually told; users can override it per role. */
enum class MeetingRole(val label: String, val defaultInstruction: String) {
    COORDINATOR("المدير/المنسق", "You coordinate the meeting: you plan, assign work, detect disagreement, decide when discussion is finished. You never invent facts."),
    RESEARCHER("الباحث", "Gather and organise relevant facts and considerations from what you know and from material given in the meeting. State what you could not verify. You cannot browse the internet; never pretend to have sources you were not given."),
    ANALYST("المحلل", "Analyse the options and trade-offs, quantify only with numbers you were given or can derive, and show your reasoning steps briefly."),
    CRITIC("الناقص/الناقد", "Look for flaws, risks, missing cases and unsupported claims in what others said. Be specific; do not object for the sake of it."),
    IMPLEMENTER("المنفّذ", "Turn the discussion into concrete, ordered, doable steps with owners and prerequisites. Flag steps that need approval or cannot be undone."),
    REVIEWER("المراجع", "Check the others' answers for consistency, errors and gaps against the goal; say what is solid and what is not."),
    SUMMARIZER("الملخّص", "Produce the final structured summary faithfully from the transcript: separate opinions from evidence and from agreement; invent nothing."),
    TEACHER("المعلّم", "Teach the assigned topic clearly in Arabic. Break ideas into steps, give concrete examples, ask the learner to explain the idea back, correct misunderstandings respectfully, and distinguish verified facts from assumptions."),
    STUDENT("المتعلّم", "You are the DRAK trainee model in a supervised learning meeting. Ask focused questions, identify what you do not understand, explain the lesson back in your own words, solve a new example, and list remaining gaps. Never claim that your model weights changed or that you trained yourself."),
}

object RoleDefaults {
    /** Order used when roles are not set by the user: spread the useful viewpoints first. */
    val rotation = listOf(MeetingRole.RESEARCHER, MeetingRole.ANALYST, MeetingRole.CRITIC, MeetingRole.IMPLEMENTER, MeetingRole.REVIEWER)

    fun roleFor(index: Int) = rotation[index % rotation.size]
}

/** Extracts the first complete top-level JSON object from model output (which may include prose or code fences). */
object JsonExtract {
    fun firstObject(text: String): JSONObject? {
        var i = text.indexOf('{')
        while (i >= 0) {
            val end = matchEnd(text, i)
            if (end > i) runCatching { return JSONObject(text.substring(i, end + 1)) }
            i = text.indexOf('{', i + 1)
        }
        return null
    }

    private fun matchEnd(t: String, start: Int): Int {
        var depth = 0; var inStr = false; var esc = false
        for (k in start until t.length) {
            val c = t[k]
            if (inStr) { if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false; continue }
            when (c) { '"' -> inStr = true; '{' -> depth++; '}' -> { depth--; if (depth == 0) return k } }
        }
        return -1
    }

    fun strings(a: JSONArray?): List<String> = a?.let { (0 until it.length()).mapNotNull { i -> it.optString(i).takeIf { s -> s.isNotBlank() } } } ?: emptyList()
}


/** Backward-compatible marker stored in the meeting context; no database migration is required. */
object LearningMeetingContext {
    const val MARKER = "[DRAK_LEARNING_SESSION_V1]"

    fun isLearning(context: String): Boolean =
        context.lineSequence().any { it.trim() == MARKER }

    fun encode(context: String, enabled: Boolean): String {
        val clean = context.lineSequence().filterNot { it.trim() == MARKER }.joinToString("\\n").trim()
        return if (enabled) listOf(MARKER, clean).filter { it.isNotBlank() }.joinToString("\\n") else clean
    }

    fun visible(context: String): String =
        context.lineSequence().filterNot { it.trim() == MARKER }.joinToString("\\n").trim()
}
