package com.drak.ai.meeting

/** Real, engine-driven phase of one meeting participant. Nothing here is decorative: each value is set by MeetingManager at the moment it happens. */
enum class Phase(val label: String) {
    IDLE("جاهز"), QUEUED("في الانتظار"), WRITING("يكتب"), SPEAKING("يتحدث"), DONE("أنهى"), FAILED("فشل"),
}

data class PStatus(val phase: Phase = Phase.IDLE, val startedAt: Long? = null, val endedAt: Long? = null, val note: String? = null) {
    /** Seconds the task took, only when both real timestamps exist. */
    val durationMs: Long? get() = if (startedAt != null && endedAt != null) (endedAt - startedAt).coerceAtLeast(0) else null
}

enum class EventKind(val label: String) {
    SYSTEM("النظام"), OWNER("المدير"), MESSAGE("مشارك"), PHASE("حالة"), VOICE("صوت"), ERROR("خطأ"), DAHROOGA("دحروجة"),
}

/** One line of the unified room log, in strict arrival order ([seq]). Text is exactly what the engine produced. */
data class RoomEvent(val seq: Long, val ts: Long, val kind: EventKind, val participantId: String?, val text: String, val messageId: Long? = null)

/** Pure helpers used by the room UI (unit-tested). */
object RoomAnalysis {
    /** Word-overlap similarity of each participant's latest reply (0..1); a low value means the answers really differ. */
    fun agreement(latest: Map<String, String>): Double? {
        val l = latest.values.filter { it.isNotBlank() }
        if (l.size < 2) return null
        var sum = 0.0; var n = 0
        for (i in l.indices) for (j in i + 1 until l.size) { sum += Repetition.similarity(l[i], l[j]); n++ }
        return sum / n
    }

    fun latestReplies(events: List<RoomEvent>): Map<String, String> =
        events.filter { it.kind == EventKind.MESSAGE && it.participantId != null }.associate { it.participantId!! to it.text }
}
