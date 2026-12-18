package com.drak.ai.tools

import android.content.Context
import com.drak.ai.data.MemoryStore
import com.drak.ai.data.NoteStore
import com.drak.ai.data.TaskStore
import com.drak.ai.data.SettingsStore
import org.json.JSONArray
import org.json.JSONObject

enum class Risk { LOW, MEDIUM, HIGH }

enum class ToolStatus { VERIFIED, UNVERIFIED, FAILED, DENIED, DISABLED, TIMEOUT, PROPOSED }

/** READ_ONLY: only read tools run. PROPOSE: nothing with side effects runs; the plan is shown. EXECUTE: normal, with approvals. */
enum class ExecutionMode(val label: String) { READ_ONLY("قراءة فقط"), PROPOSE("اقتراح"), EXECUTE("تنفيذ") }

/**
 * Static description of a tool. Only tools registered in [ToolRegistry] can ever run: there is no
 * generic shell or code-execution tool, by design.
 */
data class ToolSpec(
    val name: String,
    val description: String,
    val schemaJson: String,
    val risk: Risk,
    /** Android permission strings this tool needs (checked before running). */
    val permissions: List<String> = emptyList(),
    /** Medium/High tools always ask the user first; a LOW tool may also opt in. */
    val requiresApproval: Boolean = risk != Risk.LOW,
    val preconditions: String = "",
    val verification: String = "",
    val cancellable: Boolean = true,
    /** True for tools that never change anything (allowed in READ_ONLY mode and executed in PROPOSE mode). */
    val readOnly: Boolean = false,
)

data class ToolOutput(val ok: Boolean, val text: String)
data class ToolResult(val status: ToolStatus, val text: String, val reason: com.drak.ai.security.DenyReason? = null, val auditGap: Boolean = false) {
    /** What the model sees. The status is authoritative: only VERIFIED means the effect was observed. */
    fun toModelString() = "STATUS: $status\n$text"
}

class ToolContext(
    val context: Context,
    val notes: NoteStore,
    val tasks: TaskStore,
    val memory: MemoryStore,
    val apps: AppCatalog,
    val settings: SettingsStore? = null,
)

interface Tool {
    val spec: ToolSpec

    /** Performs the action. Must not throw for expected failures; return ok=false instead. */
    suspend fun execute(args: JSONObject, ctx: ToolContext): ToolOutput

    /**
     * Independent check that the effect really happened.
     * true = observed, false = checked and NOT observed, null = cannot be verified on Android.
     */
    suspend fun verify(args: JSONObject, out: ToolOutput, ctx: ToolContext): Boolean? = null
}

/** Builds a JSON-schema object: props are (name, type, description). */
fun objectSchema(vararg props: Triple<String, String, String>, required: List<String> = emptyList()): String {
    val p = JSONObject()
    props.forEach { (n, t, d) -> p.put(n, JSONObject().put("type", t).put("description", d)) }
    return JSONObject().put("type", "object").put("properties", p).put("required", JSONArray(required)).toString()
}
