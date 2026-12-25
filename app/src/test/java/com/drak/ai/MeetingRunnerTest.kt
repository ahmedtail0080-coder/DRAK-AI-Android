package com.drak.ai

import com.drak.ai.ai.AiProvider
import com.drak.ai.ai.ToolSession
import com.drak.ai.data.*
import com.drak.ai.meeting.*
import com.drak.ai.model.ChatTurn
import com.drak.ai.model.Message
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Runner + ledger logic over an in-memory repo and SCRIPTED providers. Proves logic only; says nothing about real vendors. */
class MeetingRunnerTest {
    class MemRepo : MeetingRepo {
        val meetings = ConcurrentHashMap<Long, MeetingRecord>(); val mem = ConcurrentHashMap<Long, List<MeetingMemberRow>>()
        val callRows = ConcurrentHashMap<String, CallRow>(); val msgs = ConcurrentHashMap<Long, MutableList<Message>>()
        private var next = 1L
        @Synchronized override fun createStructured(rec: MeetingRecord, members: List<MeetingMemberRow>): Long { val id = next++; meetings[id] = rec.copy(id = id); mem[id] = members.map { it.copy(meetingId = id) }; return id }
        override fun updateMeeting(rec: MeetingRecord) { meetings[rec.id] = rec }
        override fun getMeeting(id: Long) = meetings[id]
        override fun listStructured(limit: Int) = meetings.values.sortedByDescending { it.id }.take(limit)
        override fun members(meetingId: Long) = mem[meetingId] ?: emptyList()
        override fun replaceMembers(meetingId: Long, members: List<MeetingMemberRow>) { mem[meetingId] = members.map { it.copy(meetingId = meetingId) } }
        override fun setMemberStatus(meetingId: Long, participantId: String, status: String, error: String?, now: Long) {
            mem[meetingId] = members(meetingId).map { if (it.participantId == participantId) it.copy(status = status, error = error) else it }
        }
        override fun deleteMeeting(id: Long) { meetings.remove(id); mem.remove(id); msgs.remove(id); callRows.keys.removeAll { it.startsWith("$id|") } }
        override fun markInterrupted(): Int {
            var n = 0
            callRows.replaceAll { _, r -> if (r.status == CallStatus.PENDING) r.copy(status = CallStatus.OUTCOME_UNKNOWN) else r }
            meetings.replaceAll { _, m -> if (m.status == MeetingStatus.RUNNING) { n++; m.copy(status = MeetingStatus.INTERRUPTED, stopReason = "APP_STOPPED") } else m }
            return n
        }
        override fun callRow(meetingId: Long, key: String) = callRows["$meetingId|$key"]
        override fun calls(meetingId: Long) = callRows.values.filter { it.meetingId == meetingId }
        @Synchronized override fun beginCall(meetingId: Long, key: String, round: Int, kind: String, participantId: String, requestId: String, now: Long): Boolean {
            val k = "$meetingId|$key"; val cur = callRows[k]
            if (cur != null && cur.status != CallStatus.FAILED) return false
            callRows[k] = CallRow(meetingId, key, round, kind, participantId, CallStatus.PENDING, requestId, now, null, null, null); return true
        }
        override fun completeCall(meetingId: Long, key: String, output: String, now: Long) { callRows["$meetingId|$key"] = callRows.getValue("$meetingId|$key").copy(status = CallStatus.COMPLETED, output = output, endedAt = now) }
        override fun failCall(meetingId: Long, key: String, error: String, unknown: Boolean, now: Long) {
            callRows["$meetingId|$key"] = callRows.getValue("$meetingId|$key").copy(status = if (unknown) CallStatus.OUTCOME_UNKNOWN else CallStatus.FAILED, error = error, endedAt = now)
        }
        override fun resetCall(meetingId: Long, key: String) { val r = callRows["$meetingId|$key"]; if (r != null && r.status != CallStatus.COMPLETED) callRows.remove("$meetingId|$key") }
        override fun saveMeetingMessage(meetingId: Long, m: Message) { msgs.getOrPut(meetingId) { java.util.Collections.synchronizedList(mutableListOf()) }.add(m) }
        override fun clearMeetingMessages(meetingId: Long) { msgs.remove(meetingId) }
        override fun loadMeetingMessages(meetingId: Long, limit: Int, offset: Int) = (msgs[meetingId] ?: emptyList<Message>()).drop(offset).take(limit)
        override fun countMeetingMessages(meetingId: Long) = msgs[meetingId]?.size ?: 0
    }

    class Audit : AuditStore {
        val events = java.util.Collections.synchronizedList(mutableListOf<String>()); @Volatile var ok = true
        override fun audit(source: String, task: String, tool: String, approval: String, result: String, detail: String): Boolean { if (ok) events += result; return ok }
    }

    private class P(override val id: String, val h: (system: String, n: Int) -> String) : AiProvider {
        val calls = AtomicInteger()
        override suspend fun reply(system: String, turns: List<ChatTurn>, tools: ToolSession?): String = h(system, calls.getAndIncrement())
    }

    private val plan = """{"analysis":"x","assignments":[{"id":"a","role":"ANALYST","task":"t"},{"id":"b","role":"CRITIC","task":"t"}],"order":["a","b"],"rounds":1}"""
    private val check = """{"conflicts":[],"done":true,"reason":"ok"}"""
    private val sum = """{"opinions":{"a":"ra","b":"rb"},"agreements":["ag"],"disagreements":[],"evidence":[],"assumptions":[],"unverified":[],"recommendation":"rec","confidence_note":"n"}"""
    private fun mgr() = P("a") { s, _ -> when { s.contains("Plan a structured discussion") -> plan; s.contains("find real disagreements") -> check; s.contains("final summary of a multi-AI meeting") -> sum; else -> "رد a" } }
    private fun views(vararg bad: String) = listOf("a", "b").associateWith { ProviderView(it, "P$it", "m", it !in bad, if (it in bad) "يحتاج مفتاحًا" else "متصل") }
    private fun setup(goal: String = "هدف", manager: String = "a", members: List<SetupMember> = listOf(SetupMember("a", null), SetupMember("b", MeetingRole.CRITIC))) =
        MeetingSetup("اجتماع", goal, "", manager, members, maxRounds = 1, maxMinutes = 5)

    private fun runner(repo: MeetingRepo, audit: Audit, scope: CoroutineScope, a: P, b: P, healthy: () -> Boolean = { true }, v: Map<String, ProviderView> = views()) =
        MeetingRunner(scope, repo, { if (it == "a") a else b }, { v }, audit, healthy, null, null, perModelTimeoutMs = 5_000)

    private fun await(r: MeetingRunner) = runBlocking { withTimeout(20_000) { while (r.state.value.running) delay(20) } }
    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // ---- creation / validation -------------------------------------------------------------------
    @Test fun validMeetingIsCreatedAndSettingsSaved() {
        val repo = MemRepo(); val r = runner(repo, Audit(), scope(), mgr(), P("b") { _, _ -> "x" })
        val id = r.create(setup().copy(maxRounds = 3, objections = false, summaryEnabled = false)).getOrThrow()
        val rec = repo.getMeeting(id)!!
        assertEquals(3, rec.maxRounds); assertFalse(rec.objections); assertFalse(rec.summaryEnabled); assertEquals(MeetingStatus.CREATED, rec.status)
        assertEquals(MeetingRole.COORDINATOR.name, repo.members(id).first { it.providerId == "a" }.role)
        assertEquals(MeetingRole.CRITIC.name, repo.members(id).first { it.providerId == "b" }.role)
    }

    @Test fun invalidSetupsAreBlocked() {
        val v = views(); val bv = views("b")
        assertTrue(MeetingValidator.validate(setup(goal = " "), v).isNotEmpty())
        assertTrue(MeetingValidator.validate(setup(manager = "zzz"), v).isNotEmpty())
        assertTrue(MeetingValidator.validate(setup(), bv).any { it.contains("غير متاح") })
        assertTrue(MeetingValidator.validate(setup(members = listOf(SetupMember("a", null))), v).isNotEmpty())
        assertTrue(MeetingValidator.validate(setup(members = listOf(SetupMember("a", null), SetupMember("b", MeetingRole.COORDINATOR))), v).isNotEmpty())
        assertTrue(MeetingValidator.validate(setup().copy(maxRounds = 9), v).isNotEmpty())
        assertTrue(MeetingValidator.validate(setup().copy(budgetMicro = 5, budgetCurrency = null), v).isNotEmpty())
        assertTrue(MeetingValidator.validate(setup(), v).isEmpty())
        assertTrue(runner(MemRepo(), Audit(), scope(), mgr(), mgr()).create(setup(goal = "")).isFailure)
    }

    @Test fun editableOnlyBeforeStart() {
        val repo = MemRepo(); val r = runner(repo, Audit(), scope(), mgr(), P("b") { _, _ -> "رد b" })
        val id = r.create(setup()).getOrThrow()
        assertTrue(r.update(id, setup(goal = "هدف جديد")).isSuccess); assertEquals("هدف جديد", repo.getMeeting(id)!!.goal)
        r.start(id).getOrThrow(); await(r)
        assertTrue(r.update(id, setup(goal = "x")).isFailure)
    }

    // ---- run & persistence -----------------------------------------------------------------------
    @Test fun fullRunPersistsEverythingAndAudits() {
        val repo = MemRepo(); val audit = Audit(); val b = P("b") { _, _ -> "رد b" }; val r = runner(repo, audit, scope(), mgr(), b)
        val id = r.create(setup()).getOrThrow(); r.start(id).getOrThrow(); await(r)
        val rec = repo.getMeeting(id)!!
        assertEquals(MeetingStatus.COMPLETED, rec.status); assertNotNull(rec.summaryJson); assertEquals(1, rec.roundsDone)
        assertTrue(repo.calls(id).all { it.status == CallStatus.COMPLETED }); assertTrue(repo.calls(id).any { it.key == "plan" })
        assertTrue(repo.countMeetingMessages(id) > 0)
        listOf("MEETING_CREATED", "MEETING_STARTED", "CALL_STARTED", "CALL_COMPLETED", "MEETING_FINISHED").forEach { assertTrue(it, it in audit.events) }
    }

    @Test fun resumeNeverResendsCompletedCalls() {
        val repo = MemRepo(); val a = mgr(); val b = P("b") { _, _ -> "رد b" }; val r = runner(repo, Audit(), scope(), a, b)
        val id = r.create(setup()).getOrThrow(); r.start(id).getOrThrow(); await(r)
        val before = a.calls.get() + b.calls.get()
        repo.updateMeeting(repo.getMeeting(id)!!.copy(status = MeetingStatus.STOPPED))
        r.resume(id).getOrThrow(); await(r)
        assertEquals("completed paid calls must be replayed from the ledger", before, a.calls.get() + b.calls.get())
        assertEquals(MeetingStatus.COMPLETED, repo.getMeeting(id)!!.status)
    }

    @Test fun killedMeetingBecomesInterruptedAndUnknownCallIsNotAutoResent() {
        val repo = MemRepo(); val audit = Audit(); val a = mgr(); val b = P("b") { _, _ -> "رد b" }; val r = runner(repo, audit, scope(), a, b)
        val id = r.create(setup()).getOrThrow()
        // simulate a process kill: meeting RUNNING, plan done, b's round call PENDING
        repo.updateMeeting(repo.getMeeting(id)!!.copy(status = MeetingStatus.RUNNING))
        repo.beginCall(id, "plan", 0, "PLAN", "a", "m$id|plan", 1); repo.completeCall(id, "plan", plan, 2)
        repo.beginCall(id, "r1:a", 1, "RESPONSE", "a", "m$id|r1:a", 3); repo.completeCall(id, "r1:a", "رد a", 4)
        repo.beginCall(id, "r1:b", 1, "RESPONSE", "b", "m$id|r1:b", 5)
        assertEquals(1, repo.markInterrupted())
        assertEquals(MeetingStatus.INTERRUPTED, repo.getMeeting(id)!!.status); assertEquals(CallStatus.OUTCOME_UNKNOWN, repo.callRow(id, "r1:b")!!.status)
        r.resume(id).getOrThrow(); await(r)
        assertEquals("b must not be re-asked automatically", 0, b.calls.get())
        assertEquals(CallStatus.OUTCOME_UNKNOWN, repo.callRow(id, "r1:b")!!.status)
        assertNotEquals(MeetingStatus.COMPLETED, repo.getMeeting(id)!!.status)
        // manual, audited retry
        assertTrue(r.retryUnknown(id, "r1:b").isSuccess); assertTrue("MEETING_CALL_RETRY" in audit.events)
        r.resume(id).getOrThrow(); await(r)
        assertTrue(b.calls.get() >= 1); assertEquals(CallStatus.COMPLETED, repo.callRow(id, "r1:b")!!.status)
    }

    @Test fun completedCallCannotBeReset() {
        val repo = MemRepo(); val r = runner(repo, Audit(), scope(), mgr(), mgr()); val id = r.create(setup()).getOrThrow()
        repo.beginCall(id, "plan", 0, "PLAN", "a", "x", 1); repo.completeCall(id, "plan", "p", 2)
        assertTrue(r.retryUnknown(id, "plan").isFailure); assertEquals(CallStatus.COMPLETED, repo.callRow(id, "plan")!!.status)
    }

    @Test fun participantFailureIsRecordedNotFabricated() {
        val repo = MemRepo(); val b = P("b") { _, _ -> throw com.drak.ai.ai.AiException("HTTP 500", 500) }; val r = runner(repo, Audit(), scope(), mgr(), b)
        val id = r.create(setup()).getOrThrow(); r.start(id).getOrThrow(); await(r)
        assertEquals(CallStatus.FAILED, repo.callRow(id, "r1:b")!!.status)
        assertNull(repo.callRow(id, "r1:b")!!.output)
        assertTrue(repo.members(id).first { it.providerId == "b" }.status == "FAILED")
    }

    @Test fun auditDegradedRefusesToStartAndUnavailableProviderBlocks() {
        val repo = MemRepo(); val a = mgr(); val b = P("b") { _, _ -> "x" }
        val r = runner(repo, Audit(), scope(), a, b, healthy = { false }); val id = r.create(setup()).getOrThrow()
        assertTrue(r.start(id).exceptionOrNull()!!.message!!.contains("AUDIT_DEGRADED")); assertEquals(0, a.calls.get())
        val audit = Audit(); audit.ok = false
        assertTrue(runner(repo, audit, scope(), a, b).start(id).isFailure)
        val r2 = runner(repo, Audit(), scope(), a, b, v = views("b")); assertTrue(r2.start(id).isFailure)
    }

    @Test fun onlyOneMeetingRunsAtATimeAndDeleteBlockedWhileRunning() {
        val repo = MemRepo(); val gate = CompletableDeferred<Unit>()
        val b = object : AiProvider { override val id = "b"; override suspend fun reply(system: String, turns: List<ChatTurn>, tools: ToolSession?): String { gate.await(); return "x" } }
        val r = MeetingRunner(scope(), repo, { if (it == "a") mgr() else b }, { views() }, Audit(), { true }, null, null, perModelTimeoutMs = 10_000)
        val id = r.create(setup()).getOrThrow(); val id2 = r.create(setup()).getOrThrow()
        r.start(id).getOrThrow()
        assertTrue(r.start(id2).isFailure); assertTrue(r.delete(id).isFailure)
        r.stop(); await(r)
        assertEquals(MeetingStatus.STOPPED, repo.getMeeting(id)!!.status); gate.complete(Unit)
        assertTrue(r.delete(id).isSuccess); assertNull(repo.getMeeting(id))
    }

    @Test fun summaryJsonRoundTrips() {
        val s = summaryFromJson(sum)!!; val back = summaryFromJson(s.toJson().toString())!!
        assertEquals(s.recommendation, back.recommendation); assertEquals(s.opinions, back.opinions)
    }
}
