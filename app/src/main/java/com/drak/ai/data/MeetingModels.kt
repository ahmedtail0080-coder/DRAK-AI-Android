package com.drak.ai.data

import com.drak.ai.model.Message

enum class MeetingStatus(val label: String) {
    CREATED("جاهز للبدء"), RUNNING("يعمل"), COMPLETED("مكتمل"), STOPPED("أوقفه المستخدم"), FAILED("فشل"), INTERRUPTED("منقطع (يحتاج استعادة)"),
}

data class MeetingRecord(
    val id: Long = 0, val name: String, val goal: String, val context: String,
    val createdAt: Long, val startedAt: Long? = null, val endedAt: Long? = null,
    val status: MeetingStatus = MeetingStatus.CREATED, val managerId: String,
    val maxRounds: Int = 2, val maxMinutes: Int = 15,
    val budgetMicro: Long? = null, val budgetCurrency: String? = null,
    val objections: Boolean = true, val summaryEnabled: Boolean = true,
    val stopReason: String? = null, val summaryJson: String? = null, val roundsDone: Int = 0, val error: String? = null,
)

data class MeetingMemberRow(
    val meetingId: Long, val participantId: String, val providerId: String, val model: String, val role: String?,
    val status: String = "WAITING", val ord: Int = 0, val startedAt: Long? = null, val endedAt: Long? = null, val error: String? = null,
)

/** The idempotency ledger: one row per provider call of a meeting. */
enum class CallStatus { PENDING, COMPLETED, FAILED, OUTCOME_UNKNOWN }

data class CallRow(
    val meetingId: Long, val key: String, val round: Int, val kind: String, val participantId: String,
    val status: CallStatus, val requestId: String, val startedAt: Long, val endedAt: Long?, val output: String?, val error: String?,
)

interface MeetingRepo {
    fun createStructured(rec: MeetingRecord, members: List<MeetingMemberRow>): Long
    fun updateMeeting(rec: MeetingRecord)
    fun getMeeting(id: Long): MeetingRecord?
    fun listStructured(limit: Int = 100): List<MeetingRecord>
    fun members(meetingId: Long): List<MeetingMemberRow>
    fun replaceMembers(meetingId: Long, members: List<MeetingMemberRow>)
    fun setMemberStatus(meetingId: Long, participantId: String, status: String, error: String?, now: Long)
    fun deleteMeeting(id: Long)
    /** RUNNING meetings found at startup were killed with the app; their PENDING calls have an unknown outcome. */
    fun markInterrupted(): Int

    // ledger
    fun callRow(meetingId: Long, key: String): CallRow?
    fun calls(meetingId: Long): List<CallRow>
    fun beginCall(meetingId: Long, key: String, round: Int, kind: String, participantId: String, requestId: String, now: Long): Boolean
    fun completeCall(meetingId: Long, key: String, output: String, now: Long)
    fun failCall(meetingId: Long, key: String, error: String, unknown: Boolean, now: Long)
    /** Manual retry of an unknown/failed call: removes the ledger row so it can be sent again. */
    fun resetCall(meetingId: Long, key: String)

    // transcript (derived from the ledger; rebuilt on resume)
    fun saveMeetingMessage(meetingId: Long, m: Message)
    fun clearMeetingMessages(meetingId: Long)
    fun loadMeetingMessages(meetingId: Long, limit: Int, offset: Int): List<Message>
    fun countMeetingMessages(meetingId: Long): Int
}
