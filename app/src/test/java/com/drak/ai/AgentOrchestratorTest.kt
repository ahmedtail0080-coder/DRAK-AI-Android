package com.drak.ai

import com.drak.ai.ai.*
import com.drak.ai.data.AuditStore
import com.drak.ai.tools.Risk
import com.drak.ai.tools.ToolSpec
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Orchestrator logic with an in-memory store, scripted planner and scripted step executor (no model, no tools). */
class AgentOrchestratorTest {
    class MemStore : PlanStore {
        val ps = LinkedHashMap<Long, AgentPlan>(); val ss = LinkedHashMap<Long, PlanStep>(); private var n = 1L
        @Synchronized override fun createPlan(goal: String, summary: String, conversationId: Long?, status: PlanStatus, fallback: Boolean, steps: List<NewStep>, now: Long): Long {
            val id = n++; ps[id] = AgentPlan(id, goal, summary, status, conversationId, now, now, null, null, fallback)
            steps.forEachIndexed { i, s -> val sid = n++; ss[sid] = PlanStep(sid, id, i, s.title, s.detail, s.tool, s.risk, s.needsApproval, PlanStatus.PROPOSED, null, null, null, null) }; return id
        }
        override fun plan(id: Long) = ps[id]
        override fun plans(limit: Int) = ps.values.sortedByDescending { it.id }.take(limit)
        override fun steps(planId: Long) = ss.values.filter { it.planId == planId }.sortedBy { it.ord }
        override fun step(stepId: Long) = ss[stepId]
        @Synchronized override fun setPlan(id: Long, status: PlanStatus, error: String?, report: String?, now: Long) { ps[id] = ps.getValue(id).copy(status = status, error = error, report = report ?: ps.getValue(id).report, updatedAt = now) }
        @Synchronized override fun setStep(stepId: Long, status: PlanStatus, result: String?, error: String?, started: Long?, ended: Long?) {
            val s = ss.getValue(stepId); ss[stepId] = s.copy(status = status, result = result ?: s.result, error = error, startedAt = started ?: s.startedAt, endedAt = ended ?: s.endedAt)
        }
        override fun markInterrupted(now: Long): Int {
            ss.replaceAll { _, s -> if (s.status == PlanStatus.RUNNING) s.copy(status = PlanStatus.OUTCOME_UNKNOWN) else s }
            var c = 0; ps.replaceAll { _, p -> if (p.status == PlanStatus.RUNNING) { c++; p.copy(status = PlanStatus.INTERRUPTED) } else p }; return c
        }
        override fun delete(id: Long) { ps.remove(id); ss.keys.removeAll { ss[it]!!.planId == id } }
    }
    class Audit : AuditStore { val ev = java.util.Collections.synchronizedList(mutableListOf<String>()); @Volatile var ok = true
        override fun audit(source: String, task: String, tool: String, approval: String, result: String, detail: String): Boolean { if (ok) ev += tool; return ok } }

    private val specs = listOf(ToolSpec("send_sms", "sms", "{}", Risk.HIGH), ToolSpec("get_time", "time", "{}", Risk.LOW, readOnly = true))
    private val goodPlan = """{"summary":"s","steps":[{"title":"أ","detail":"d","tool":"get_time"},{"title":"ب","detail":"d","tool":"send_sms"},{"title":"ج","detail":"d","tool":null}]}"""

    private fun orch(store: MemStore, audit: Audit = Audit(), healthy: () -> Boolean = { true }, planner: suspend (String, List<ToolSpec>) -> String = { _, _ -> goodPlan }, exec: suspend (AgentPlan, PlanStep) -> StepOutcome) =
        AgentOrchestrator(CoroutineScope(SupervisorJob() + Dispatchers.Default), store, planner, exec, { specs }, audit, healthy)
    private fun await(o: AgentOrchestrator) = runBlocking { withTimeout(20_000) { while (o.state.value.running) delay(20) } }

    @Test fun riskAndApprovalComeFromToolSpecNotFromTheModel() {
        val p = PlanParser.parse("""{"steps":[{"title":"x","tool":"send_sms","risk":"LOW"},{"title":"y","tool":"rm_rf"}]}""", specs, "g")
        assertEquals(Risk.HIGH, p.steps[0].risk); assertTrue(p.steps[0].needsApproval)
        assertNull("unknown tool dropped", p.steps[1].tool); assertNotNull(p.note); assertFalse(p.fallback)
    }

    @Test fun garbageOrEmptyPlanBecomesVisibleFallbackNeverInvented() {
        listOf("not json", "{}", """{"steps":[]}""", """{"steps":[{"detail":"no title"}]}""").forEach {
            val p = PlanParser.parse(it, specs, "الهدف"); assertTrue(p.fallback); assertEquals(1, p.steps.size); assertEquals("الهدف", p.steps[0].detail)
        }
        assertEquals(8, PlanParser.parse("""{"steps":[${(1..20).joinToString(",") { "{\"title\":\"t$it\"}" }}]}""", specs, "g").steps.size)
    }

    @Test fun proposeSavesPlanWithApprovalRequiredWhenAStepNeedsIt() = runBlocking {
        val st = MemStore(); val o = orch(st) { _, _ -> StepOutcome(true, "ok") }
        val id = o.propose("هدف", 1).getOrThrow(); assertEquals(PlanStatus.APPROVAL_REQUIRED, st.plan(id)!!.status); assertEquals(3, st.steps(id).size)
        val bad = orch(st, planner = { _, _ -> throw java.io.IOException("down") }) { _, _ -> StepOutcome(true, "") }
        assertTrue(bad.propose("x", null).isFailure); assertEquals("failed planning saves nothing", 1, st.ps.size)
        assertTrue(o.propose("  ", null).isFailure)
    }

    @Test fun nothingRunsBeforeApproval() = runBlocking {
        val st = MemStore(); val calls = AtomicInteger(); val o = orch(st) { _, _ -> calls.incrementAndGet(); StepOutcome(true, "ok") }
        val id = o.propose("g", null).getOrThrow()
        assertTrue(o.execute(id).isFailure); assertEquals(0, calls.get())
        o.approve(id).getOrThrow(); o.execute(id).getOrThrow(); await(o)
        assertEquals(3, calls.get()); assertEquals(PlanStatus.SUCCEEDED, st.plan(id)!!.status); assertTrue(st.plan(id)!!.report!!.startsWith("نجحت 3 من 3"))
    }

    @Test fun failureStopsAndResumeRerunsOnlyFailedAndRemaining() = runBlocking {
        val st = MemStore(); val seen = java.util.Collections.synchronizedList(mutableListOf<Int>()); val failOnce = AtomicBoolean(true)
        val o = orch(st) { _, s -> seen += s.ord; if (s.ord == 1 && failOnce.getAndSet(false)) { StepOutcome(false, "denied") } else StepOutcome(true, "ok") }
        val id = o.propose("g", null).getOrThrow(); o.approve(id).getOrThrow(); o.execute(id).getOrThrow(); await(o)
        assertEquals(listOf(0, 1), seen.toList()); assertEquals(PlanStatus.FAILED, st.plan(id)!!.status); assertEquals(PlanStatus.PROPOSED, st.steps(id)[2].status)
        assertTrue("needs fresh approval", o.execute(id).isFailure)
        o.approve(id).getOrThrow(); o.execute(id).getOrThrow(); await(o)
        assertEquals("step 0 is not re-run", listOf(0, 1, 1, 2), seen.toList()); assertEquals(PlanStatus.SUCCEEDED, st.plan(id)!!.status)
    }

    @Test fun unknownOutcomeStopsAndIsNeverAutoRerunButManualRetryIsAudited() = runBlocking {
        val st = MemStore(); val audit = Audit(); val runs = AtomicInteger(); val unknown = AtomicBoolean(true)
        val o = orch(st, audit) { _, s -> runs.incrementAndGet(); if (s.ord == 1 && unknown.getAndSet(false)) { StepOutcome(false, "connection lost", unknown = true) } else StepOutcome(true, "ok") }
        val id = o.propose("g", null).getOrThrow(); o.approve(id).getOrThrow(); o.execute(id).getOrThrow(); await(o)
        assertEquals(PlanStatus.OUTCOME_UNKNOWN, st.plan(id)!!.status); val unk = st.steps(id)[1]; assertEquals(PlanStatus.OUTCOME_UNKNOWN, unk.status)
        val before = runs.get(); o.approve(id).getOrThrow(); o.execute(id).getOrThrow(); await(o)
        assertEquals("unknown step not auto re-sent", before, runs.get()); assertEquals(PlanStatus.OUTCOME_UNKNOWN, st.plan(id)!!.status)
        o.retryUnknown(unk.id).getOrThrow(); assertTrue("PLAN_STEP_RETRY_UNKNOWN" in audit.ev)
        o.approve(id).getOrThrow(); o.execute(id).getOrThrow(); await(o)
        assertEquals(PlanStatus.SUCCEEDED, st.plan(id)!!.status); assertTrue(st.plan(id)!!.report!!.contains("نجحت 3 من 3"))
        assertTrue(o.retryUnknown(st.steps(id)[0].id).isFailure)
    }

    @Test fun killedRunningPlanBecomesInterruptedWithUnknownStep() {
        val st = MemStore(); val id = st.createPlan("g", "", null, PlanStatus.RUNNING, false, listOf(NewStep("a", "", null, Risk.LOW, false), NewStep("b", "", null, Risk.LOW, false)), 1)
        val sid = st.steps(id)[0].id; st.setStep(sid, PlanStatus.RUNNING, started = 1)
        assertEquals(1, st.markInterrupted(2)); assertEquals(PlanStatus.INTERRUPTED, st.plan(id)!!.status); assertEquals(PlanStatus.OUTCOME_UNKNOWN, st.step(sid)!!.status)
    }

    @Test fun auditDegradedRefusesToRunAndStopCancels() = runBlocking {
        val st = MemStore(); val o = orch(st, healthy = { false }) { _, _ -> StepOutcome(true, "") }
        val id = o.propose("g", null).getOrThrow(); o.approve(id).getOrThrow(); assertTrue(o.execute(id).exceptionOrNull()!!.message!!.contains("AUDIT_DEGRADED"))

        val gate = CompletableDeferred<Unit>(); val o2 = orch(MemStore().also { }, planner = { _, _ -> goodPlan }) { _, _ -> gate.await(); StepOutcome(true, "") }
        val s2 = (o2.javaClass.getDeclaredField("store").also { it.isAccessible = true }.get(o2)) as MemStore
        val id2 = o2.propose("g", null).getOrThrow(); o2.approve(id2).getOrThrow(); o2.execute(id2).getOrThrow()
        assertTrue("one plan at a time", o2.approve(id2).isFailure)
        o2.stop(); await(o2)
        assertEquals(PlanStatus.CANCELLED, s2.plan(id2)!!.status); assertEquals(PlanStatus.CANCELLED, s2.steps(id2)[0].status)
    }
}
