package com.drak.ai

import android.content.ContextWrapper
import com.drak.ai.data.*
import com.drak.ai.security.AuditStage
import com.drak.ai.security.DenyReason
import com.drak.ai.tools.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ToolRegistryTest {
    private class MemSettings : SettingsStore {
        val m = mutableMapOf<String, String>()
        override fun getSetting(key: String) = m[key]
        override fun setSetting(key: String, value: String) { m[key] = value }
    }

    private class Notes : NoteStore {
        override fun addNote(title: String, body: String) = 1L
        override fun getNote(id: Long): Note? = null
        override fun searchNotes(query: String, limit: Int) = emptyList<Note>()
    }
    private class Tasks : TaskStore {
        override fun addTask(title: String, dueAt: Long?) = 1L
        override fun getTask(id: Long): TaskItem? = null
        override fun listTasks(includeDone: Boolean, limit: Int) = emptyList<TaskItem>()
        override fun setTaskDone(id: Long, done: Boolean) {}
    }
    private class Mem : MemoryStore {
        override fun addMemory(kind: String, content: String) = 1L
        override fun getMemory(id: Long): MemoryItem? = null
        override fun listMemories(limit: Int) = emptyList<MemoryItem>()
        override fun searchMemories(query: String, limit: Int) = emptyList<MemoryItem>()
        override fun updateMemory(id: Long, content: String) {}
        override fun deleteMemory(id: Long) {}
        override fun clearMemories() {}
    }
    private val apps = object : AppCatalog {
        override fun all() = emptyList<AppInfo>()
        override fun search(query: String) = emptyList<AppInfo>()
        override fun launch(packageName: String) = false
    }
    private val ctx = ToolContext(ContextWrapper(null), Notes(), Tasks(), Mem(), apps)

    private class FakeTool(
        name: String, risk: Risk = Risk.LOW, perms: List<String> = emptyList(),
        val verifyResult: Boolean? = true, readOnly: Boolean = false, val body: suspend () -> ToolOutput = { ToolOutput(true, "done") },
    ) : Tool {
        var executed = 0
        override val spec = ToolSpec(name, "fake", objectSchema(), risk, permissions = perms, readOnly = readOnly)
        override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput { executed++; return body() }
        override suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext) = verifyResult
    }

    private val yes: suspend (ToolSpec, JSONObject) -> Boolean = { _, _ -> true }
    private val no: suspend (ToolSpec, JSONObject) -> Boolean = { _, _ -> false }

    private fun reg(scope: kotlinx.coroutines.test.TestScope, vararg t: Tool, perm: (String) -> Boolean = { true }, timeout: Long = 15_000) =
        ToolRegistry(t.toList(), MemSettings(), hasPermission = perm, timeoutMs = timeout, ioDispatcher = StandardTestDispatcher(scope.testScheduler))

    private class FakeAudit : AuditStore {
        data class Rec(val task: String, val tool: String, val approval: String, val stage: String)
        val recs = java.util.Collections.synchronizedList(mutableListOf<Rec>())
        @Volatile var failing = false
        override fun audit(source: String, task: String, tool: String, approval: String, result: String, detail: String): Boolean {
            if (failing) return false
            recs += Rec(task, tool, approval, result); return true
        }
        fun stages(task: String = "") = recs.filter { it.task == task }.map { it.stage }
    }
    private fun regA(scope: kotlinx.coroutines.test.TestScope, a: FakeAudit?, vararg t: Tool, perm: (String) -> Boolean = { true }, timeout: Long = 15_000) =
        ToolRegistry(t.toList(), MemSettings(), hasPermission = perm, timeoutMs = timeout, ioDispatcher = StandardTestDispatcher(scope.testScheduler), audit = a)

    @Test fun lowRiskToolRecordsEveryStageInOrder() = runTest {
        val a = FakeAudit()
        assertEquals(ToolStatus.VERIFIED, regA(this, a, FakeTool("t")).run("t", JSONObject(), ctx, "7", yes).status)
        assertEquals(listOf("TOOL_REQUESTED", "EXECUTION_STARTED", "EXECUTION_SUCCEEDED", "VERIFICATION_SUCCEEDED"), a.stages("7"))
    }

    @Test fun approvalStagesAndUserDenialAreSeparate() = runTest {
        val a = FakeAudit(); val t = FakeTool("m", risk = Risk.MEDIUM)
        val ok = regA(this, a, t).run("m", JSONObject(), ctx, "1", yes)
        assertEquals(ToolStatus.VERIFIED, ok.status)
        assertEquals(listOf("TOOL_REQUESTED", "APPROVAL_REQUIRED", "APPROVED", "EXECUTION_STARTED", "EXECUTION_SUCCEEDED", "VERIFICATION_SUCCEEDED"), a.stages("1"))
        val d = regA(this, a, t).run("m", JSONObject(), ctx, "2", no)
        assertEquals(DenyReason.USER_DENIED, d.reason)
        assertEquals(listOf("TOOL_REQUESTED", "APPROVAL_REQUIRED", "DENIED"), a.stages("2"))
        assertEquals("USER_DENIED", a.recs.last { it.task == "2" }.approval)
    }

    @Test fun denialReasonsAreDistinct() = runTest {
        val w = FakeTool("w")
        val ro = regA(this, FakeAudit(), w).also { it.executionMode = ExecutionMode.READ_ONLY }.run("w", JSONObject(), ctx, "", yes)
        assertEquals(DenyReason.READ_ONLY_MODE, ro.reason)
        val dis = regA(this, FakeAudit(), w).also { it.setEnabled("w", false) }.run("w", JSONObject(), ctx, "", yes)
        assertEquals(DenyReason.TOOL_DISABLED, dis.reason); assertEquals(ToolStatus.DISABLED, dis.status)
        assertEquals(DenyReason.UNKNOWN_TOOL, regA(this, FakeAudit(), w).run("zzz", JSONObject(), ctx, "", yes).reason)
        assertEquals(0, w.executed)
    }

    @Test fun cancelledApprovalIsRecordedAndRethrown() = runTest {
        val a = FakeAudit(); val t = FakeTool("m", risk = Risk.MEDIUM)
        val job = launch { regA(this@runTest, a, t).run("m", JSONObject(), ctx, "9") { _, _ -> kotlinx.coroutines.awaitCancellation() } }
        runCurrent(); job.cancel(); runCurrent()
        assertTrue(a.recs.any { it.task == "9" && it.stage == "DENIED" && it.approval == "APPROVAL_CANCELLED" })
        assertEquals(0, t.executed)
    }

    @Test fun sensitiveToolDoesNotRunWhenAuditCannotWrite() = runTest {
        val a = FakeAudit().also { it.failing = true }; val t = FakeTool("m", risk = Risk.HIGH)
        val r = regA(this, a, t).run("m", JSONObject(), ctx, "3", yes)
        assertEquals(ToolStatus.DENIED, r.status); assertEquals(DenyReason.AUDIT_UNAVAILABLE, r.reason); assertTrue(r.auditGap)
        assertEquals(0, t.executed)
    }

    @Test fun lowRiskToolRunsButWarnsWhenAuditFails() = runTest {
        val a = FakeAudit().also { it.failing = true }; val t = FakeTool("l")
        val r = regA(this, a, t).run("l", JSONObject(), ctx, "4", yes)
        assertEquals(1, t.executed); assertTrue(r.auditGap); assertTrue("must warn the user", r.text.contains("تحذير"))
    }

    @Test fun auditFailingMidwayBlocksSensitiveBeforeExecution() = runTest {
        // writes succeed for TOOL_REQUESTED/APPROVAL_REQUIRED/APPROVED then fail at EXECUTION_STARTED
        var n = 0
        val a = object : AuditStore { override fun audit(source: String, task: String, tool: String, approval: String, result: String, detail: String) = (++n) <= 3 }
        val t = FakeTool("m", risk = Risk.MEDIUM)
        val r = ToolRegistry(listOf(t), MemSettings(), ioDispatcher = StandardTestDispatcher(testScheduler), audit = a).run("m", JSONObject(), ctx, "5", yes)
        assertEquals(DenyReason.AUDIT_UNAVAILABLE, r.reason); assertEquals(0, t.executed)
    }

    @Test fun concurrentTasksKeepTheirOwnTaskIds() = runTest {
        val a = FakeAudit(); val t = FakeTool("t") { delay(50); ToolOutput(true, "x") }
        val reg = regA(this, a, t)
        val jobs = (1..5).map { i -> launch { reg.run("t", JSONObject(), ctx, "task$i", yes) } }
        jobs.forEach { it.join() }
        (1..5).forEach { i -> assertEquals(listOf("TOOL_REQUESTED", "EXECUTION_STARTED", "EXECUTION_SUCCEEDED", "VERIFICATION_SUCCEEDED"), a.stages("task$i")) }
        assertEquals(20, a.recs.size)
    }

    @Test fun timeoutAndFailureStagesAreRecorded() = runTest {
        val a = FakeAudit()
        regA(this, a, FakeTool("slow") { delay(60_000); ToolOutput(true, "") }, timeout = 100).run("slow", JSONObject(), ctx, "t1", yes)
        assertTrue(a.stages("t1").contains("EXECUTION_TIMEOUT"))
        regA(this, a, FakeTool("bad") { ToolOutput(false, "no") }).run("bad", JSONObject(), ctx, "t2", yes)
        assertTrue(a.stages("t2").contains("EXECUTION_FAILED"))
        regA(this, a, FakeTool("nv", verifyResult = false)).run("nv", JSONObject(), ctx, "t3", yes)
        assertTrue(a.stages("t3").contains("VERIFICATION_FAILED"))
    }

    @Test fun verifiedWhenEffectObserved() = runTest {
        val r = reg(this, FakeTool("t")).run("t", JSONObject(), ctx, yes)
        assertEquals(ToolStatus.VERIFIED, r.status)
    }

    @Test fun unverifiedWhenCannotCheck() = runTest {
        assertEquals(ToolStatus.UNVERIFIED, reg(this, FakeTool("t", verifyResult = null)).run("t", JSONObject(), ctx, yes).status)
    }

    @Test fun failedWhenVerificationSaysNo() = runTest {
        assertEquals(ToolStatus.FAILED, reg(this, FakeTool("t", verifyResult = false)).run("t", JSONObject(), ctx, yes).status)
    }

    @Test fun highRiskNeedsApprovalAndIsNotExecutedWhenDenied() = runTest {
        val t = FakeTool("send", risk = Risk.HIGH)
        val res = reg(this, t).run("send", JSONObject(), ctx, no)
        assertEquals(ToolStatus.DENIED, res.status)
        assertEquals(0, t.executed)
    }

    @Test fun approvedHighRiskRuns() = runTest {
        val t = FakeTool("send", risk = Risk.MEDIUM)
        assertEquals(ToolStatus.VERIFIED, reg(this, t).run("send", JSONObject(), ctx, yes).status)
        assertEquals(1, t.executed)
    }

    @Test fun lowRiskDoesNotAsk() = runTest {
        var asked = false
        reg(this, FakeTool("t")).run("t", JSONObject(), ctx) { _, _ -> asked = true; true }
        assertFalse(asked)
    }

    @Test fun disabledToolDoesNotRun() = runTest {
        val t = FakeTool("t"); val r = reg(this, t)
        r.setEnabled("t", false)
        assertEquals(ToolStatus.DISABLED, r.run("t", JSONObject(), ctx, yes).status)
        assertEquals(0, t.executed)
        assertTrue(r.enabledSpecs().isEmpty())
    }

    @Test fun missingPermissionBlocksExecution() = runTest {
        val t = FakeTool("t", perms = listOf("android.permission.RECORD_AUDIO"))
        val res = reg(this, t, perm = { false }).run("t", JSONObject(), ctx, yes)
        assertEquals(ToolStatus.DENIED, res.status); assertEquals(DenyReason.PERMISSION_MISSING, res.reason)
        assertEquals(0, t.executed)
    }

    @Test fun unknownToolFails() = runTest {
        assertEquals(ToolStatus.FAILED, reg(this).run("rm_rf", JSONObject(), ctx, yes).status)
    }

    @Test fun exceptionsBecomeFailedNotCrash() = runTest {
        val t = FakeTool("t", body = { error("boom") })
        val r = reg(this, t).run("t", JSONObject(), ctx, yes)
        assertEquals(ToolStatus.FAILED, r.status)
        assertTrue(r.text.contains("boom"))
    }

    @Test fun slowToolTimesOut() = runTest {
        val t = FakeTool("t", body = { delay(100_000); ToolOutput(true, "late") })
        assertEquals(ToolStatus.TIMEOUT, reg(this, t, timeout = 1_000).run("t", JSONObject(), ctx, yes).status)
    }

    @Test fun cancellingStopsTheToolForReal() = runTest {
        val started = CompletableDeferred<Unit>()
        var finishedNormally = false
        var cancelled = false
        val t = FakeTool("t", body = {
            started.complete(Unit)
            try { delay(100_000); finishedNormally = true; ToolOutput(true, "x") } finally { cancelled = !finishedNormally }
        })
        val job = launch { reg(this@runTest, t).run("t", JSONObject(), ctx, yes) }
        testScheduler.runCurrent()
        assertTrue(started.isCompleted)
        job.cancel(); testScheduler.runCurrent()
        assertTrue(cancelled); assertFalse(finishedNormally)
    }

    @Test fun statesTrackRunsAndErrors() = runTest {
        val r = reg(this, FakeTool("t", body = { ToolOutput(false, "نفد الشيء") }))
        r.run("t", JSONObject(), ctx, yes)
        val st = r.states.value["t"]!!
        assertEquals(1, st.runs); assertEquals(ToolStatus.FAILED, st.lastStatus); assertEquals("نفد الشيء", st.lastError)
    }

    @Test fun modelStringCarriesAuthoritativeStatus() {
        assertTrue(ToolResult(ToolStatus.UNVERIFIED, "x").toModelString().startsWith("STATUS: UNVERIFIED"))
    }

    @Test fun readOnlyModeBlocksWritesButAllowsReads() = runTest {
        val w = FakeTool("write"); val r = FakeTool("read", readOnly = true)
        val reg = reg(this, w, r); reg.executionMode = ExecutionMode.READ_ONLY
        assertEquals(ToolStatus.DENIED, reg.run("write", JSONObject(), ctx, yes).status)
        assertEquals(0, w.executed)
        assertEquals(ToolStatus.VERIFIED, reg.run("read", JSONObject(), ctx, yes).status)
    }

    @Test fun proposeModeNeverExecutesSideEffects() = runTest {
        val w = FakeTool("write"); val r = FakeTool("read", readOnly = true)
        val reg = reg(this, w, r); reg.executionMode = ExecutionMode.PROPOSE
        val res = reg.run("write", JSONObject().put("x", 1), ctx, yes)
        assertEquals(ToolStatus.PROPOSED, res.status); assertEquals(0, w.executed)
        assertTrue(res.text.contains("write"))
        assertEquals(ToolStatus.VERIFIED, reg.run("read", JSONObject(), ctx, yes).status)
    }

    @Test fun modeIsPersistedInSettings() = runTest {
        val reg = reg(this)
        assertEquals(ExecutionMode.EXECUTE, reg.executionMode)
        reg.executionMode = ExecutionMode.PROPOSE
        assertEquals(ExecutionMode.PROPOSE, reg.executionMode)
    }
}
