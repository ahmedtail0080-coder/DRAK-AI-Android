package com.drak.ai.meeting

enum class RoomEventKind(val label: String) { SYSTEM("النظام"), OWNER("أنت"), REPLY("رد"), STATE("حالة"), VOICE("صوت") }

/** One line of the live room log, in arrival order. Only things the engine really did; attachment payloads are never stored here. */
data class RoomEvent(
    val seq: Long,
    val timestamp: Long,
    val kind: RoomEventKind,
    val participantId: String?,
    val text: String,
    val messageId: Long? = null,
)

/** Real start/end of a participant's latest turn. [endedAt] stays null while the turn is running. */
data class RoomMeetingSummary(
    val id: Long,
    val topic: String,
    val startedAt: Long,
    val eventCount: Int,
)

data class TurnTimes(val startedAt: Long? = null, val endedAt: Long? = null) {
    val durationMs: Long? get() = if (startedAt != null && endedAt != null) (endedAt - startedAt).coerceAtLeast(0) else null
}

const val ROOM_LOG_LIMIT = 500

fun MeetingMemberActivity.logLabel(): String = when (this) {
    MeetingMemberActivity.READY -> "جاهز"
    MeetingMemberActivity.WAITING -> "ينتظر دوره"
    MeetingMemberActivity.THINKING -> "يفكر"
    MeetingMemberActivity.SPEAKING -> "يتحدث"
    MeetingMemberActivity.DONE -> "أنهى الرد"
    MeetingMemberActivity.FAILED -> "فشل الرد"
    MeetingMemberActivity.STOPPED -> "توقف"
    MeetingMemberActivity.DISABLED -> "موقوف"
}
