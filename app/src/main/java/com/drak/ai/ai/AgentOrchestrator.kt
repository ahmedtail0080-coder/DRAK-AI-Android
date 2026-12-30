package com.drak.ai.ai

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteOpenHelper
import com.drak.ai.data.AuditStore
import com.drak.ai.meeting.JsonExtract
import com.drak.ai.tools.Risk
import com.drak.ai.tools.ToolSpec
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class PlanStatus { PROPOSED, APPROVAL_REQUIRED, APPROVED, RUNNING, SUCCEEDED, FAILED, CANCELLED, INTERRUPTED, OUTCOME_UNKNOWN }

data class AgentPlan(val id: Long, val goal: String, val summary: String, val status: PlanStatus, val conversationId: Long?, val createdAt: Long, val updatedAt: Long, val error: String?, val report: String?, val fallback: Boolean)
data class PlanStep(val id: Long, val planId: Long, val ord: Int, val title: String, val detail: String, val tool: String?, val risk: Risk, val needsApproval: Boolean, val status: PlanStatus, val result: String?, val error: String?, val startedAt: Long?, val endedAt: Long?)
data class NewStep(val title: String, val detail: String, val tool: String?, val risk: Risk, val needsApproval: Boolean)
data class StepOutcome(val ok: Boolean, val text: String, val unknown: Boolean = false)

interface PlanStore {
    fun createPlan(goal: String, summary: String, conversationId: Long?, status: PlanStatus, fallback: Boolean, steps: List<NewStep>, now: Long): Long
    fun plan(id: Long): AgentPlan?
    fun plans(limit: Int = 30): List<AgentPlan>
    fun steps(planId: Long): List<PlanStep>
    fun step(stepId: Long): PlanStep?
    fun setPlan(id: Long, status: PlanStatus, error: String? = null, report: String? = null, now: Long)
    fun setStep(stepId: Long, status: PlanStatus, result: String? = null, error: String? = null, started: Long? = null, ended: Long? = null)
    /** After a process death: RUNNING plans → INTERRUPTED; RUNNING steps → OUTCOME_UNKNOWN (a tool may or may not have executed). Returns affected plans. */
    fun markInterrupted(now: Long): Int
    fun delete(id: Long)
}

object PlanParser {
    data class Parsed(val summary: String, val steps: List<NewStep>, val fallback: Boolean, val note: String?)

    /**
     * The model proposes; we decide. Tool names must exist and be enabled; risk and approval need come from the tool's own spec, never from
     * the model's claim. Unparseable output yields a visible single-step fallback plan (flagged), never an invented one.
     */
    fun parse(text: String, specs: List<ToolSpec>, goal: String, maxSteps: Int = 8): Parsed {
        val byName = specs.associateBy { it.name }
        val arr = JsonExtract.firstObject(text)?.optJSONArray("steps")
        val steps = mutableListOf<NewStep>(); var dropped = 0
        if (arr != null) for (i in 0 until minOf(arr.length(), maxSteps)) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title").trim(); if (title.isEmpty()) continue
            val hint = o.optString("tool").trim().takeIf { it.isNotEmpty() && !it.equals("null", true) }
            val spec = hint?.let { byName[it] }; if (hint != null && spec == null) dropped++
            steps += NewStep(title.take(120), o.optString("detail").trim().take(600), spec?.name, spec?.risk ?: Risk.LOW, spec?.requiresApproval ?: false)
        }
        val summary = JsonExtract.firstObject(text)?.optString("summary").orEmpty().trim().take(300)
        if (steps.isEmpty()) return Parsed("", listOf(NewStep("تنفيذ الهدف كما هو", goal.take(600), null, Risk.LOW, false)), true, "تعذّر فهم خطة النموذج؛ خطة احتياطية من خطوة واحدة")
        return Parsed(summary, steps, false, if (dropped > 0) "أُهملت إشارة إلى $dropped أداة غير موجودة/معطّلة" else null)
    }
}

data class OrchState(val planId: Long? = null, val running: Boolean = false, val currentStepId: Long? = null, val message: String? = null)

/**
 * Understand goal → propose steps → USER approves → run approved steps in order → record each result → final report built from the
 * recorded results (not from a model's claim). Plans persist; after a kill nothing re-runs by itself and unknown-outcome steps need an explicit,
 * audited manual retry. Sensitive tools still pass through ToolRegistry approvals/audit when a step runs.
 */
class AgentOrchestrator(
    private val scope: CoroutineScope,
    private val store: PlanStore,
    private val planner: suspend (goal: String, specs: List<ToolSpec>) -> String,
    private val executor: suspend (AgentPlan, PlanStep) -> StepOutcome,
    private val specs: () -> List<ToolSpec>,
    private val audit: AuditStore,
    private val auditHealthy: () -> Boolean,
    private val clock: () -> Long = { System.currentTimeMillis() },
    /** True only for steps that are safe to repeat automatically (read-only tool, no approval, no side effects). One retry at most. */
    private val retrySafe: (PlanStep) -> Boolean = { false },
) {
    private val _state = MutableStateFlow(OrchState()); val state: StateFlow<OrchState> = _state.asStateFlow()
    @Volatile private var job: Job? = null
    @Volatile private var userStop = false
    private fun log(plan: Long, event: String, detail: String = "") { audit.audit("agent-plan", plan.toString(), event, "", event, detail.take(200)) }

    suspend fun propose(goal: String, conversationId: Long?): Result<Long> {
        if (goal.isBlank()) return Result.failure(IllegalArgumentException("الهدف مطلوب"))
        val sp = specs()
        val raw = try { planner(goal.trim(), sp) } catch (e: CancellationException) { throw e } catch (e: Exception) { return Result.failure(IllegalStateException("تعذّر إنشاء الخطة: ${e.message?.take(120)}")) }
        val parsed = PlanParser.parse(raw, sp, goal)
        val status = if (parsed.steps.any { it.needsApproval }) PlanStatus.APPROVAL_REQUIRED else PlanStatus.PROPOSED
        val id = store.createPlan(goal.trim(), listOfNotNull(parsed.summary.ifBlank { null }, parsed.note).joinToString(" — "), conversationId, status, parsed.fallback, parsed.steps, clock())
        log(id, "PLAN_PROPOSED", "steps=${parsed.steps.size} fallback=${parsed.fallback}")
        return Result.success(id)
    }

    /** The user's consent to run this plan. Failed/interrupted plans need it again; FAILED steps are reset, SUCCEEDED and unknown ones are not touched. */
    fun approve(planId: Long): Result<Unit> {
        val p = store.plan(planId) ?: return Result.failure(IllegalArgumentException("خطة غير موجودة"))
        if (_state.value.running) return Result.failure(IllegalStateException("خطة أخرى قيد التنفيذ"))
        if (p.status !in listOf(PlanStatus.PROPOSED, PlanStatus.APPROVAL_REQUIRED, PlanStatus.FAILED, PlanStatus.INTERRUPTED, PlanStatus.OUTCOME_UNKNOWN)) return Result.failure(IllegalStateException("لا يمكن الموافقة في الحالة ${p.status}"))
        store.steps(planId).filter { it.status == PlanStatus.FAILED || it.status == PlanStatus.INTERRUPTED }.forEach { store.setStep(it.id, PlanStatus.PROPOSED) }
        store.setPlan(planId, PlanStatus.APPROVED, null, null, clock()); log(planId, "PLAN_APPROVED"); return Result.success(Unit)
    }

    fun cancel(planId: Long): Result<Unit> {
        val p = store.plan(planId) ?: return Result.failure(IllegalArgumentException("خطة غير موجودة"))
        if (_state.value.running && _state.value.planId == planId) return Result.failure(IllegalStateException("أوقف التنفيذ أولًا"))
        if (p.status == PlanStatus.SUCCEEDED) return Result.failure(IllegalStateException("الخطة منتهية"))
        store.steps(planId).filter { it.status in listOf(PlanStatus.PROPOSED, PlanStatus.APPROVAL_REQUIRED, PlanStatus.APPROVED) }.forEach { store.setStep(it.id, PlanStatus.CANCELLED) }
        store.setPlan(planId, PlanStatus.CANCELLED, null, report(planId), clock()); log(planId, "PLAN_CANCELLED"); return Result.success(Unit)
    }

    /** Manual, audited retry of a step whose outcome is unknown. The caller must have warned the user that the action may be repeated. */
    fun retryUnknown(stepId: Long): Result<Unit> {
        val s = store.step(stepId) ?: return Result.failure(IllegalArgumentException("خطوة غير موجودة"))
        if (s.status != PlanStatus.OUTCOME_UNKNOWN) return Result.failure(IllegalStateException("الخطوة ليست مجهولة النتيجة"))
        store.setStep(stepId, PlanStatus.PROPOSED); log(s.planId, "PLAN_STEP_RETRY_UNKNOWN", "step=${s.ord}"); return Result.success(Unit)
    }

    fun execute(planId: Long): Result<Unit> {
        val p = store.plan(planId) ?: return Result.failure(IllegalArgumentException("خطة غير موجودة"))
        if (p.status != PlanStatus.APPROVED) return Result.failure(IllegalStateException("الخطة لم تُعتمد من المستخدم"))
        if (_state.value.running) return Result.failure(IllegalStateException("خطة أخرى قيد التنفيذ"))
        if (!auditHealthy()) return Result.failure(IllegalStateException("سجل التدقيق متعطّل (AUDIT_DEGRADED): لا تُنفَّذ الخطط"))
        if (!audit.audit("agent-plan", planId.toString(), "PLAN_STARTED", "", "PLAN_STARTED", "")) return Result.failure(IllegalStateException("تعذّرت كتابة سجل التدقيق"))
        userStop = false; _state.value = OrchState(planId, true)
        store.setPlan(planId, PlanStatus.RUNNING, null, null, clock())
        job = scope.launch(Dispatchers.Default, start = CoroutineStart.ATOMIC) { runPlan(planId) }
        return Result.success(Unit)
    }

    fun stop() { userStop = true; job?.cancel() }

    private suspend fun runPlan(planId: Long) {
        var final = PlanStatus.SUCCEEDED; var error: String? = null
        try {
            for (st in store.steps(planId)) {
                if (st.status == PlanStatus.SUCCEEDED || st.status == PlanStatus.CANCELLED) continue
                if (st.status == PlanStatus.OUTCOME_UNKNOWN) { final = PlanStatus.OUTCOME_UNKNOWN; error = "الخطوة ${st.ord + 1} نتيجتها غير معروفة؛ راجعها يدويًا"; break }
                val plan = store.plan(planId)!!
                store.setStep(st.id, PlanStatus.RUNNING, started = clock()); _state.value = OrchState(planId, true, st.id)
                log(planId, "PLAN_STEP_STARTED", "step=${st.ord + 1} tool=${st.tool ?: "-"}")
                var out = try { executor(plan, st.copy(status = PlanStatus.RUNNING)) }
                catch (e: CancellationException) { withContext(NonCancellable) { store.setStep(st.id, if (userStop) PlanStatus.CANCELLED else PlanStatus.OUTCOME_UNKNOWN, error = if (userStop) "أوقفها المستخدم" else "قُطعت أثناء التنفيذ", ended = clock()) }; throw e }
                catch (e: Exception) { StepOutcome(false, e.message?.take(200) ?: "خطأ") }
                if (!out.ok && !out.unknown && retrySafe(st)) {
                    log(planId, "PLAN_STEP_AUTO_RETRY", "step=${st.ord + 1} tool=${st.tool ?: "-"} reason=${out.text.take(80)}")
                    out = try { executor(plan, st.copy(status = PlanStatus.RUNNING)) }
                    catch (e: CancellationException) { withContext(NonCancellable) { store.setStep(st.id, if (userStop) PlanStatus.CANCELLED else PlanStatus.OUTCOME_UNKNOWN, error = if (userStop) "أوقفها المستخدم" else "قُطعت أثناء التنفيذ", ended = clock()) }; throw e }
                    catch (e: Exception) { StepOutcome(false, e.message?.take(200) ?: "خطأ") }
                }
                when {
                    out.unknown -> { store.setStep(st.id, PlanStatus.OUTCOME_UNKNOWN, error = out.text.take(300), ended = clock()); log(planId, "PLAN_STEP_OUTCOME_UNKNOWN", "step=${st.ord + 1}"); final = PlanStatus.OUTCOME_UNKNOWN; error = "الخطوة ${st.ord + 1} نتيجتها غير معروفة"; break }
                    out.ok -> { store.setStep(st.id, PlanStatus.SUCCEEDED, result = out.text.take(2000), ended = clock()); log(planId, "PLAN_STEP_SUCCEEDED", "step=${st.ord + 1}") }
                    else -> { store.setStep(st.id, PlanStatus.FAILED, error = out.text.take(500), ended = clock()); log(planId, "PLAN_STEP_FAILED", "step=${st.ord + 1}"); final = PlanStatus.FAILED; error = "فشلت الخطوة ${st.ord + 1}"; break }
                }
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                final = if (userStop) PlanStatus.CANCELLED else PlanStatus.INTERRUPTED
                finish(planId, final, if (userStop) "أوقفها المستخدم" else "انقطع التنفيذ")
            }
            throw e
        }
        finish(planId, final, error)
    }

    private fun finish(planId: Long, status: PlanStatus, error: String?) {
        store.setPlan(planId, status, error, report(planId), clock()); log(planId, "PLAN_FINISHED", status.name)
        _state.value = OrchState(null, false, null, error)
    }

    /** Built only from recorded step results. */
    fun report(planId: Long): String {
        val steps = store.steps(planId); val ok = steps.count { it.status == PlanStatus.SUCCEEDED }
        return buildString {
            append("نجحت $ok من ${steps.size} خطوة.\n")
            steps.forEach { s ->
                append("${s.ord + 1}. ${s.title} — ${s.status}")
                when { s.status == PlanStatus.SUCCEEDED -> s.result?.take(200)?.let { append(": ").append(it.replace('\n', ' ')) }
                    s.error != null -> append(": ").append(s.error.take(200)) }
                append('\n')
            }
            if (steps.any { it.status == PlanStatus.OUTCOME_UNKNOWN }) append("تنبيه: خطوات نتيجتها غير معروفة قد تكون نُفّذت فعلًا.\n")
        }.trim()
    }
}

class PlanRepo(private val h: SQLiteOpenHelper) : PlanStore {
    private fun lng(c: Cursor, i: Int): Long? = if (c.isNull(i)) null else c.getLong(i)
    private fun st(s: String) = PlanStatus.values().firstOrNull { it.name == s } ?: PlanStatus.FAILED
    private val pc = "id,goal,summary,status,conversation_id,created_at,updated_at,error,report,fallback"
    private fun p(c: Cursor) = AgentPlan(c.getLong(0), c.getString(1), c.getString(2), st(c.getString(3)), lng(c, 4), c.getLong(5), c.getLong(6), c.getString(7), c.getString(8), c.getInt(9) == 1)

    override fun createPlan(goal: String, summary: String, conversationId: Long?, status: PlanStatus, fallback: Boolean, steps: List<NewStep>, now: Long): Long {
        val d = h.writableDatabase; d.beginTransaction()
        try {
            val id = d.insertOrThrow("agent_plans", null, ContentValues().apply {
                put("goal", goal); put("summary", summary); put("status", status.name); conversationId?.let { put("conversation_id", it) }; put("created_at", now); put("updated_at", now); put("fallback", if (fallback) 1 else 0) })
            steps.forEachIndexed { i, s -> d.insertOrThrow("agent_plan_steps", null, ContentValues().apply {
                put("plan_id", id); put("ord", i); put("title", s.title); put("detail", s.detail); put("tool", s.tool); put("risk", s.risk.name); put("needs_approval", if (s.needsApproval) 1 else 0) }) }
            d.setTransactionSuccessful(); return id
        } finally { d.endTransaction() }
    }
    override fun plan(id: Long) = h.readableDatabase.rawQuery("SELECT $pc FROM agent_plans WHERE id=?", arrayOf(id.toString())).use { if (it.moveToFirst()) p(it) else null }
    override fun plans(limit: Int) = h.readableDatabase.rawQuery("SELECT $pc FROM agent_plans ORDER BY id DESC LIMIT $limit", null).use { c -> buildList { while (c.moveToNext()) add(p(c)) } }
    override fun steps(planId: Long) = h.readableDatabase.rawQuery(
        "SELECT id,plan_id,ord,title,detail,tool,risk,needs_approval,status,result,error,started_at,ended_at FROM agent_plan_steps WHERE plan_id=? ORDER BY ord", arrayOf(planId.toString()))
        .use { c -> buildList { while (c.moveToNext()) add(PlanStep(c.getLong(0), c.getLong(1), c.getInt(2), c.getString(3), c.getString(4), c.getString(5), Risk.values().firstOrNull { it.name == c.getString(6) } ?: Risk.LOW,
            c.getInt(7) == 1, st(c.getString(8)), c.getString(9), c.getString(10), lng(c, 11), lng(c, 12))) } }
    override fun step(stepId: Long): PlanStep? = h.readableDatabase.rawQuery("SELECT plan_id FROM agent_plan_steps WHERE id=?", arrayOf(stepId.toString())).use { if (it.moveToFirst()) it.getLong(0) else null }
        ?.let { pid -> steps(pid).firstOrNull { it.id == stepId } }
    override fun setPlan(id: Long, status: PlanStatus, error: String?, report: String?, now: Long) {
        h.writableDatabase.update("agent_plans", ContentValues().apply { put("status", status.name); put("error", error); if (report != null) put("report", report); put("updated_at", now) }, "id=?", arrayOf(id.toString()))
    }
    override fun setStep(stepId: Long, status: PlanStatus, result: String?, error: String?, started: Long?, ended: Long?) {
        h.writableDatabase.update("agent_plan_steps", ContentValues().apply {
            put("status", status.name); if (result != null) put("result", result); put("error", error); started?.let { put("started_at", it) }; ended?.let { put("ended_at", it) } }, "id=?", arrayOf(stepId.toString()))
    }
    override fun markInterrupted(now: Long): Int {
        val d = h.writableDatabase; d.beginTransaction()
        try {
            d.update("agent_plan_steps", ContentValues().apply { put("status", PlanStatus.OUTCOME_UNKNOWN.name); put("error", "انقطع التطبيق أثناء التنفيذ؛ قد تكون الأداة نُفّذت") }, "status=?", arrayOf(PlanStatus.RUNNING.name))
            val n = d.update("agent_plans", ContentValues().apply { put("status", PlanStatus.INTERRUPTED.name); put("error", "انقطع التطبيق"); put("updated_at", now) }, "status=?", arrayOf(PlanStatus.RUNNING.name))
            d.setTransactionSuccessful(); return n
        } finally { d.endTransaction() }
    }
    override fun delete(id: Long) { val d = h.writableDatabase; d.delete("agent_plan_steps", "plan_id=?", arrayOf(id.toString())); d.delete("agent_plans", "id=?", arrayOf(id.toString())) }
}
