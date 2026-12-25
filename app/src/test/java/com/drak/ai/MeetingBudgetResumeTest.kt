package com.drak.ai

import com.drak.ai.ai.AiProvider
import com.drak.ai.ai.ToolSession
import com.drak.ai.data.*
import com.drak.ai.meeting.*
import com.drak.ai.model.ChatTurn
import com.drak.ai.usage.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** Resuming an old meeting whose budget is (nearly) spent. Fake stores + scripted providers: logic only. */
class MeetingBudgetResumeTest {
    private class Mem : UsageStore, PricingStore, BudgetStore {
        val rows = mutableListOf<UsageRecord>(); val bs = mutableListOf<Budget>(); private var n = 1L
        override fun insertUsage(r: UsageRecord): Long { rows += r.copy(id = n++); return n }
        override fun recentUsage(limit: Int, since: Long) = rows.filter { it.startedAt >= since }
        override fun sumCost(currency: String, since: Long, until: Long, providerId: String?, meetingId: String?, taskId: String?) =
            rows.filter { it.currency == currency && it.startedAt in since until until && (meetingId == null || it.meetingId == meetingId) && (providerId == null || it.providerId == providerId) }.sumOf { it.costMicro ?: 0L }
        override fun upsertPrice(p: PriceEntry) = 0L
        override fun prices() = emptyList<PriceEntry>()
        override fun deletePrice(id: Long) {}
        @Synchronized override fun upsertBudget(b: Budget): Long { bs.removeAll { it.id == b.id && b.id != 0L }; val id = if (b.id == 0L) n++ else b.id; bs += b.copy(id = id); return id }
        override fun budgets() = bs.toList()
        override fun deleteBudget(id: Long) { bs.removeAll { it.id == id } }
    }

    private class P(override val id: String, val h: (String) -> String) : AiProvider {
        val calls = AtomicInteger()
        override suspend fun reply(system: String, turns: List<ChatTurn>, tools: ToolSession?): String { calls.incrementAndGet(); return h(system) }
    }
    private val plan = """{"analysis":"x","assignments":[{"id":"a","role":"ANALYST","task":"t"},{"id":"b","role":"CRITIC","task":"t"}],"order":["a","b"],"rounds":1}"""
    private fun mgr() = P("a") { s -> when { s.contains("Plan a structured discussion") -> plan; s.contains("find real disagreements") -> """{"conflicts":[],"done":true,"reason":"ok"}"""; s.contains("final summary") -> """{"opinions":{},"agreements":[],"disagreements":[],"evidence":[],"assumptions":[],"unverified":[],"recommendation":"r","confidence_note":"n"}"""; else -> "رد" } }
    private fun views() = listOf("a", "b").associateWith { ProviderView(it, "P$it", "m", true, "متصل") }

    private fun spent(m: Mem, meeting: Long, micro: Long) { m.rows += UsageRecord(m.rows.size + 1L, "m$meeting|r1:a|x", System.currentTimeMillis(), System.currentTimeMillis(), "a", "a", "OPENAI", "m", null, meeting.toString(), null, "OK", 1, 1, null, null, "USD", micro, CostBasis.COMPUTED, "t", null) }

    private fun setup(runner: MeetingRunner) = runner.create(MeetingSetup("n", "g", "", "a", listOf(SetupMember("a", null), SetupMember("b", MeetingRole.CRITIC)), 1, 5, 1_000_000, "USD")).getOrThrow()
    private fun await(r: MeetingRunner) = runBlocking { withTimeout(20_000) { while (r.state.value.running) delay(20) } }

    @Test fun exhaustedBudgetBlocksResumeWithoutAnyProviderCallOrReservation() {
        val m = Mem(); val repo = MeetingRunnerTest.MemRepo(); val a = mgr(); val b = P("b") { "x" }
        val acc = UsageAccountant(m, m, m)
        val r = MeetingRunner(CoroutineScope(SupervisorJob() + Dispatchers.Default), repo, { if (it == "a") a else b }, { views() }, MeetingRunnerTest.Audit(), { true }, m, acc, perModelTimeoutMs = 5_000)
        val id = setup(r); spent(m, id, 1_000_000)
        repo.updateMeeting(repo.getMeeting(id)!!.copy(status = MeetingStatus.STOPPED))
        r.resume(id).getOrThrow(); await(r)
        assertEquals("no paid request may go out once the budget is spent", 0, a.calls.get() + b.calls.get())
        assertNotEquals(MeetingStatus.COMPLETED, repo.getMeeting(id)!!.status)
        assertTrue("no reservation is left behind", acc.reservedFor(id.toString()).values.all { it == 0L })
    }

    @Test fun nearlyExhaustedBudgetResumesOnceAndNeverDuplicatesTheBudgetRow() {
        val m = Mem(); val repo = MeetingRunnerTest.MemRepo(); val a = mgr(); val b = P("b") { "x" }
        val acc = UsageAccountant(m, m, m)
        val r = MeetingRunner(CoroutineScope(SupervisorJob() + Dispatchers.Default), repo, { if (it == "a") a else b }, { views() }, MeetingRunnerTest.Audit(), { true }, m, acc, perModelTimeoutMs = 5_000)
        val id = setup(r); spent(m, id, 400_000)
        repo.updateMeeting(repo.getMeeting(id)!!.copy(status = MeetingStatus.STOPPED))
        r.resume(id).getOrThrow(); await(r)
        val first = a.calls.get() + b.calls.get(); assertTrue(first > 0)
        repo.updateMeeting(repo.getMeeting(id)!!.copy(status = MeetingStatus.STOPPED))
        r.resume(id).getOrThrow(); await(r)
        assertEquals("second resume replays from the ledger: no new paid calls", first, a.calls.get() + b.calls.get())
        assertEquals("exactly one MEETING budget row", 1, m.budgets().count { it.scope == BudgetScope.MEETING && it.scopeKey == id.toString() })
        assertTrue(acc.reservedFor(id.toString()).values.all { it == 0L })
    }

    @Test fun unknownOutcomeMeetingIsNeverMarkedCompleted() {
        val repo = MeetingRunnerTest.MemRepo(); val a = mgr(); val b = P("b") { "x" }
        val r = MeetingRunner(CoroutineScope(SupervisorJob() + Dispatchers.Default), repo, { if (it == "a") a else b }, { views() }, MeetingRunnerTest.Audit(), { true }, null, null, perModelTimeoutMs = 5_000)
        val id = r.create(MeetingSetup("n", "g", "", "a", listOf(SetupMember("a", null), SetupMember("b", MeetingRole.CRITIC)), 1, 5)).getOrThrow()
        repo.beginCall(id, "r1:b", 1, "RESPONSE", "b", "r", 1); repo.failCall(id, "r1:b", "timeout", true, 2)
        r.start(id).getOrThrow(); await(r)
        assertEquals(MeetingStatus.INTERRUPTED, repo.getMeeting(id)!!.status); assertEquals(0, b.calls.get())
    }
}
