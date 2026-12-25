package com.drak.ai.tools

import com.drak.ai.data.AuditStore
import com.drak.ai.data.EventLog
import com.drak.ai.data.SettingsStore
import com.drak.ai.security.AuditStage
import com.drak.ai.security.DenyReason
import com.drak.ai.data.ToolLogStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

data class ToolState(val runs: Int = 0, val lastStatus: ToolStatus? = null, val lastError: String? = null, val lastRunAt: Long? = null)

class ToolRegistry(
    tools: List<Tool>,
    private val settings: SettingsStore,
    private val toolLog: ToolLogStore? = null,
    private val events: EventLog? = null,
    private val hasPermission: (String) -> Boolean = { true },
    private val timeoutMs: Long = 15_000,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val audit: AuditStore? = null,
) {
    private val byName = java.util.concurrent.ConcurrentHashMap<String, Tool>().also { m -> tools.forEach { m[it.spec.name] = it } }
    val all: List<Tool> get() = byName.values.toList()

    /** Dynamic tools (external MCP servers). A name already used by a built-in tool is never replaced. */
    fun register(tool: Tool): Boolean {
        val builtin = tool.spec.name.startsWith("mcp_").not()
        if (builtin) return false
        return byName.putIfAbsent(tool.spec.name, tool) == null
    }
    fun unregisterPrefix(prefix: String) { byName.keys.filter { it.startsWith(prefix) }.forEach { byName.remove(it) } }

    private val _states = MutableStateFlow<Map<String, ToolState>>(emptyMap())
    val states: StateFlow<Map<String, ToolState>> = _states.asStateFlow()

    /** User-level setting shared by the agent: what kind of tools may run. */
    var executionMode: ExecutionMode
        get() = settings.getSetting("agent.mode")?.let { v -> ExecutionMode.values().firstOrNull { it.name == v } } ?: ExecutionMode.EXECUTE
        set(v) = settings.setSetting("agent.mode", v.name)

    /** External (MCP) tools are OFF until the user turns each one on; built-in tools are ON unless turned off. */
    fun isEnabled(name: String) = if (name.startsWith("mcp_")) settings.getSetting("tool.$name.enabled") == "1" else settings.getSetting("tool.$name.enabled") != "0"
    fun setEnabled(name: String, on: Boolean) = settings.setSetting("tool.$name.enabled", if (on) "1" else "0")
    fun enabledSpecs(): List<ToolSpec> = byName.values.map { it.spec }.filter { isEnabled(it.name) }

    /** Compatibility overload: no task id. */
    suspend fun run(name: String, args: JSONObject, ctx: ToolContext, approve: suspend (ToolSpec, JSONObject) -> Boolean): ToolResult =
        run(name, args, ctx, "", approve)

    /**
     * The single entry point for running a tool. Order of checks:
     * known -> enabled -> mode -> permissions -> audit -> user approval -> execute (timeout, cancellable) -> independent verification.
     * Every stage is a separate audit event tied to [taskId]. For sensitive tools (approval required or risk above LOW) an
     * audit event that cannot be written stops the action: nothing sensitive runs unrecorded. For LOW tools the action may
     * run, but the result carries an explicit warning and the audit health flips to degraded.
     */
    suspend fun run(
        name: String,
        args: JSONObject,
        ctx: ToolContext,
        taskId: String,
        approve: suspend (ToolSpec, JSONObject) -> Boolean,
    ): ToolResult {
        var gap = false
        fun rec(stage: AuditStage, approval: String = "", detail: String = ""): Boolean {
            val ok = audit?.audit("tool", taskId, name, approval, stage.name, detail) ?: true
            if (!ok) gap = true
            return ok
        }
        fun deny(status: ToolStatus, reason: DenyReason, text: String): ToolResult {
            rec(AuditStage.DENIED, reason.name, text.take(120))
            return finish(name, args, ToolResult(status, text, reason, gap))
        }
        val tool = byName[name]
        rec(AuditStage.TOOL_REQUESTED, "", args.toString().take(200))
        if (tool == null) return deny(ToolStatus.FAILED, DenyReason.UNKNOWN_TOOL, "أداة غير معروفة: $name")
        val spec = tool.spec
        val sensitive = spec.requiresApproval || spec.risk != Risk.LOW
        if (sensitive && gap) return finish(name, args, ToolResult(ToolStatus.DENIED, "لم يُنفَّذ: ${DenyReason.AUDIT_UNAVAILABLE.label}", DenyReason.AUDIT_UNAVAILABLE, true))
        if (!isEnabled(name)) return deny(ToolStatus.DISABLED, DenyReason.TOOL_DISABLED, "الأداة معطّلة من مركز الأدوات")
        if (!spec.readOnly) {
            when (executionMode) {
                ExecutionMode.READ_ONLY -> return deny(ToolStatus.DENIED, DenyReason.READ_ONLY_MODE, "وضع الوكيل «قراءة فقط»: لا تُنفَّذ أدوات تغيّر شيئًا")
                ExecutionMode.PROPOSE -> {
                    rec(AuditStage.DENIED, "PROPOSE_MODE", "proposal only")
                    return finish(name, args, ToolResult(ToolStatus.PROPOSED, "وضع «اقتراح»: لم يُنفَّذ شيء. الإجراء المقترح: $name ${args}", null, gap))
                }
                ExecutionMode.EXECUTE -> Unit
            }
        }
        spec.permissions.firstOrNull { !hasPermission(it) }?.let {
            return deny(ToolStatus.DENIED, DenyReason.PERMISSION_MISSING, "الصلاحية غير ممنوحة: $it")
        }
        if (spec.requiresApproval) {
            if (!rec(AuditStage.APPROVAL_REQUIRED) && sensitive) return finish(name, args, ToolResult(ToolStatus.DENIED, "لم يُنفَّذ: ${DenyReason.AUDIT_UNAVAILABLE.label}", DenyReason.AUDIT_UNAVAILABLE, true))
            val allowed = try { approve(spec, args) } catch (e: CancellationException) {
                rec(AuditStage.DENIED, DenyReason.APPROVAL_CANCELLED.name); finish(name, args, ToolResult(ToolStatus.DENIED, DenyReason.APPROVAL_CANCELLED.label, DenyReason.APPROVAL_CANCELLED, gap)); throw e
            }
            if (!allowed) return deny(ToolStatus.DENIED, DenyReason.USER_DENIED, "رفض المستخدم تنفيذ الأداة")
            if (!rec(AuditStage.APPROVED, "user_approved")) return finish(name, args, ToolResult(ToolStatus.DENIED, "لم يُنفَّذ: ${DenyReason.AUDIT_UNAVAILABLE.label}", DenyReason.AUDIT_UNAVAILABLE, true))
        }
        if (!rec(AuditStage.EXECUTION_STARTED) && sensitive) return finish(name, args, ToolResult(ToolStatus.DENIED, "لم يُنفَّذ: ${DenyReason.AUDIT_UNAVAILABLE.label}", DenyReason.AUDIT_UNAVAILABLE, true))
        val out = try {
            withTimeout(timeoutMs) { withContext(ioDispatcher) { tool.execute(args, ctx) } }
        } catch (e: TimeoutCancellationException) {
            rec(AuditStage.EXECUTION_TIMEOUT)
            return finish(name, args, ToolResult(ToolStatus.TIMEOUT, "انتهت المهلة (${timeoutMs / 1000}ث)", null, gap))
        } catch (e: CancellationException) {
            rec(AuditStage.EXECUTION_CANCELLED)
            throw e
        } catch (e: Exception) {
            rec(AuditStage.EXECUTION_FAILED, "", e.javaClass.simpleName)
            return finish(name, args, ToolResult(ToolStatus.FAILED, "خطأ: ${e.message?.take(200)}", null, gap))
        }
        if (!out.ok) { rec(AuditStage.EXECUTION_FAILED); return finish(name, args, ToolResult(ToolStatus.FAILED, out.text, null, gap)) }
        rec(AuditStage.EXECUTION_SUCCEEDED)
        val verified = try {
            withContext(ioDispatcher) { tool.verify(args, out, ctx) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        rec(when (verified) { true -> AuditStage.VERIFICATION_SUCCEEDED; false -> AuditStage.VERIFICATION_FAILED; null -> AuditStage.VERIFICATION_UNAVAILABLE })
        val warn = if (gap) "\n⚠ تحذير: سجل التدقيق تعطّل ولم تُسجَّل بعض مراحل هذا الإجراء." else ""
        return finish(
            name, args,
            when (verified) {
                true -> ToolResult(ToolStatus.VERIFIED, out.text + warn, null, gap)
                false -> ToolResult(ToolStatus.FAILED, "نُفِّذت الأداة لكن لم يتأكد الأثر: ${out.text}$warn", null, gap)
                null -> ToolResult(ToolStatus.UNVERIFIED, out.text + "\n(تعذّر التحقق من الأثر على Android)" + warn, null, gap)
            },
        )
    }

    private fun finish(name: String, args: JSONObject, r: ToolResult): ToolResult {
        _states.update { m ->
            val old = m[name] ?: ToolState()
            val failed = r.status == ToolStatus.FAILED || r.status == ToolStatus.TIMEOUT
            m + (name to ToolState(old.runs + 1, r.status, if (failed) r.text.take(200) else old.lastError, clock()))
        }
        runCatching { toolLog?.logTool(name, args.toString(), r.status.name, r.text) }
        if (r.status == ToolStatus.FAILED || r.status == ToolStatus.TIMEOUT)
            runCatching { events?.log("WARN", "tool:$name", r.text) }
        return r
    }
}
