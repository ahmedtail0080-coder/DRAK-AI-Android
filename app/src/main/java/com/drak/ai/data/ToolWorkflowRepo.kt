package com.drak.ai.data

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.drak.ai.tools.ToolResult
import com.drak.ai.tools.ToolStatus
import com.drak.ai.tools.ToolWorkflowEngine
import com.drak.ai.tools.ToolWorkflowPlan
import com.drak.ai.tools.ToolWorkflowStep
import com.drak.ai.tools.WorkflowValue
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

data class StoredToolWorkflow(
    val id: String,
    val name: String,
    val description: String,
    val currentVersion: Int,
    val enabled: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val sha256: String,
)

data class ToolWorkflowVersion(
    val workflowId: String,
    val version: Int,
    val sha256: String,
    val createdAt: Long,
)

data class StoredToolWorkflowRun(
    val id: Long,
    val workflowId: String,
    val version: Int,
    val state: String,
    val createdAt: Long,
    val updatedAt: Long,
    val error: String?,
)

/**
 * Persistent catalog for declarative workflows. It stores data, never executable source code.
 * Version rollback changes the active version pointer; it never rewrites or deletes old versions.
 */
class ToolWorkflowRepo(
    private val helper: SQLiteOpenHelper,
    private val processSessionId: String = PROCESS_SESSION_ID,
) {
    private val db get() = helper.writableDatabase
    private val readDb get() = helper.readableDatabase

    private val recordColumns = "w.id,w.name,w.description,w.current_version,w.enabled,w.created_at,w.updated_at,v.sha256"

    private fun record(c: Cursor) = StoredToolWorkflow(
        id = c.getString(0),
        name = c.getString(1),
        description = c.getString(2),
        currentVersion = c.getInt(3),
        enabled = c.getInt(4) == 1,
        createdAt = c.getLong(5),
        updatedAt = c.getLong(6),
        sha256 = c.getString(7),
    )

    fun get(id: String): StoredToolWorkflow? = readDb.rawQuery(
        "SELECT $recordColumns FROM tool_workflows w JOIN tool_workflow_versions v ON v.workflow_id=w.id AND v.version=w.current_version WHERE w.id=?",
        arrayOf(id),
    ).use { if (it.moveToFirst()) record(it) else null }

    fun list(includeDisabled: Boolean = true, limit: Int = 100): List<StoredToolWorkflow> {
        val safeLimit = limit.coerceIn(1, 200)
        val where = if (includeDisabled) "" else "WHERE w.enabled=1"
        return readDb.rawQuery(
            "SELECT $recordColumns FROM tool_workflows w JOIN tool_workflow_versions v ON v.workflow_id=w.id AND v.version=w.current_version $where ORDER BY w.updated_at DESC LIMIT $safeLimit",
            null,
        ).use { c -> buildList { while (c.moveToNext()) add(record(c)) } }
    }

    fun versions(workflowId: String): List<ToolWorkflowVersion> = readDb.rawQuery(
        "SELECT workflow_id,version,sha256,created_at FROM tool_workflow_versions WHERE workflow_id=? ORDER BY version DESC",
        arrayOf(workflowId),
    ).use { c ->
        buildList {
            while (c.moveToNext()) add(ToolWorkflowVersion(c.getString(0), c.getInt(1), c.getString(2), c.getLong(3)))
        }
    }

    /**
     * Creates a workflow or saves a new immutable version. Structural validation is performed
     * here; actual tool availability is checked again immediately before execution.
     */
    fun save(
        name: String,
        description: String,
        plan: ToolWorkflowPlan,
        enableAfterSave: Boolean = false,
        now: Long = System.currentTimeMillis(),
    ): StoredToolWorkflow {
        require(name.isNotBlank() && name.length <= MAX_NAME) { "اسم سير العمل مطلوب وبحد أقصى $MAX_NAME حرفًا" }
        require(description.length <= MAX_DESCRIPTION) { "وصف سير العمل أطول من الحد المسموح" }
        val textValues = plan.steps.flatMap { step -> step.arguments.values.filterIsInstance<WorkflowValue.Text>().map { it.value } }
        require((listOf(name, description, plan.title) + textValues).none { MemoryRepo.looksSecret(it) }) {
            "لا تحفظ بيانات اعتماد أو مفاتيح أو أسرار داخل تعريف سير العمل"
        }
        val validator = ToolWorkflowEngine(
            toolExists = { true },
            invoke = { _, _, _ -> ToolResult(ToolStatus.FAILED, "validation only") },
        )
        val errors = validator.validate(plan)
        require(errors.isEmpty()) { errors.joinToString("؛ ") }

        val json = encode(plan)
        val hash = sha256(json)
        val nowSafe = now.coerceAtLeast(0)
        val d = db
        d.beginTransaction()
        try {
            val existing = d.rawQuery("SELECT current_version,created_at FROM tool_workflows WHERE id=?", arrayOf(plan.id)).use {
                if (it.moveToFirst()) it.getInt(0) to it.getLong(1) else null
            }
            val version = (existing?.first ?: 0) + 1
            if (existing == null) {
                d.insertOrThrow("tool_workflows", null, ContentValues().apply {
                    put("id", plan.id); put("name", name.trim()); put("description", description.trim())
                    put("current_version", version); put("enabled", if (enableAfterSave) 1 else 0)
                    put("created_at", nowSafe); put("updated_at", nowSafe)
                })
            } else {
                d.update("tool_workflows", ContentValues().apply {
                    put("name", name.trim()); put("description", description.trim())
                    put("current_version", version); put("enabled", if (enableAfterSave) 1 else 0)
                    put("updated_at", nowSafe)
                }, "id=?", arrayOf(plan.id))
            }
            d.insertOrThrow("tool_workflow_versions", null, ContentValues().apply {
                put("workflow_id", plan.id); put("version", version); put("definition_json", json)
                put("sha256", hash); put("created_at", nowSafe)
            })
            d.setTransactionSuccessful()
            return StoredToolWorkflow(plan.id, name.trim(), description.trim(), version, enableAfterSave, existing?.second ?: nowSafe, nowSafe, hash)
        } finally {
            d.endTransaction()
        }
    }

    /** Hash is verified before JSON is parsed; corrupt or tampered versions cannot be activated. */
    fun loadPlan(workflowId: String, version: Int? = null): ToolWorkflowPlan? {
        val v = version ?: get(workflowId)?.currentVersion ?: return null
        val row = readDb.rawQuery(
            "SELECT definition_json,sha256 FROM tool_workflow_versions WHERE workflow_id=? AND version=?",
            arrayOf(workflowId, v.toString()),
        ).use { if (it.moveToFirst()) it.getString(0) to it.getString(1) else null } ?: return null
        if (!constantTimeEquals(sha256(row.first), row.second)) return null
        return runCatching { decode(row.first).takeIf { it.id == workflowId } }.getOrNull()
    }

    fun setEnabled(workflowId: String, enabled: Boolean, now: Long = System.currentTimeMillis()): Boolean =
        db.update("tool_workflows", ContentValues().apply {
            put("enabled", if (enabled) 1 else 0); put("updated_at", now.coerceAtLeast(0))
        }, "id=?", arrayOf(workflowId)) == 1

    /** Re-activates an existing, hash-valid version without deleting newer versions. */
    fun activateVersion(workflowId: String, version: Int, now: Long = System.currentTimeMillis()): Boolean {
        if (loadPlan(workflowId, version) == null) return false
        return db.update("tool_workflows", ContentValues().apply {
            put("current_version", version); put("updated_at", now.coerceAtLeast(0))
        }, "id=?", arrayOf(workflowId)) == 1
    }

    /** A workflow with an in-progress run cannot be deleted. */
    fun delete(workflowId: String): Boolean {
        val d = db
        d.beginTransaction()
        try {
            val running = d.rawQuery(
                "SELECT COUNT(*) FROM tool_workflow_runs WHERE workflow_id=? AND state='RUNNING'",
                arrayOf(workflowId),
            ).use { it.moveToFirst() && it.getInt(0) > 0 }
            if (running) return false
            val runIds = d.rawQuery("SELECT id FROM tool_workflow_runs WHERE workflow_id=?", arrayOf(workflowId)).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getLong(0)) }
            }
            runIds.forEach { d.delete("tool_workflow_run_steps", "run_id=?", arrayOf(it.toString())) }
            d.delete("tool_workflow_runs", "workflow_id=?", arrayOf(workflowId))
            d.delete("tool_workflow_versions", "workflow_id=?", arrayOf(workflowId))
            val deleted = d.delete("tool_workflows", "id=?", arrayOf(workflowId)) == 1
            d.setTransactionSuccessful()
            return deleted
        } finally {
            d.endTransaction()
        }
    }

    /**
     * A process restart makes every RUNNING workflow from an older process ambiguous.
     * Mark it INTERRUPTED; never replay tool steps automatically because they may not be idempotent.
     */
    @Synchronized
    fun recoverInterruptedRuns(now: Long = System.currentTimeMillis()): Int = db.update(
        "tool_workflow_runs",
        ContentValues().apply {
            put("state", "INTERRUPTED")
            put("error", "توقف التطبيق أثناء سير العمل السابق؛ لم تتم إعادة تشغيل أي خطوة تلقائيًا.")
            put("updated_at", now.coerceAtLeast(0))
        },
        "state='RUNNING' AND active_session_id<>?",
        arrayOf(processSessionId),
    )

    /** Only enabled workflows can be started, and the active definition hash is rechecked. */
    @Synchronized
    fun beginRun(workflowId: String, now: Long = System.currentTimeMillis()): Long? {
        recoverInterruptedRuns(now)
        val d = db
        d.beginTransaction()
        try {
            val active = d.rawQuery(
                "SELECT w.current_version,w.enabled,v.definition_json,v.sha256 FROM tool_workflows w " +
                    "JOIN tool_workflow_versions v ON v.workflow_id=w.id AND v.version=w.current_version WHERE w.id=?",
                arrayOf(workflowId),
            ).use { cursor ->
                if (!cursor.moveToFirst()) null else arrayOf(
                    cursor.getInt(0).toString(), cursor.getInt(1).toString(), cursor.getString(2), cursor.getString(3),
                )
            } ?: return null
            if (active[1] != "1") return null
            val definition = active[2] ?: return null
            val expectedHash = active[3] ?: return null
            if (!constantTimeEquals(sha256(definition), expectedHash)) return null
            val parsed = runCatching { decode(definition) }.getOrNull() ?: return null
            if (parsed.id != workflowId) return null
            val alreadyRunning = d.rawQuery(
                "SELECT 1 FROM tool_workflow_runs WHERE workflow_id=? AND state='RUNNING' LIMIT 1",
                arrayOf(workflowId),
            ).use { it.moveToFirst() }
            if (alreadyRunning) return null
            val version = active[0].toInt()
            val id = d.insert("tool_workflow_runs", null, ContentValues().apply {
                put("workflow_id", workflowId); put("version", version); put("state", "RUNNING")
                put("created_at", now.coerceAtLeast(0)); put("updated_at", now.coerceAtLeast(0))
                put("active_session_id", processSessionId)
            })
            if (id <= 0) return null
            d.setTransactionSuccessful()
            return id
        } finally {
            d.endTransaction()
        }
    }

    fun recordStep(runId: Long, ordinal: Int, stepId: String, toolName: String, state: String, toolStatus: String?, detail: String, now: Long = System.currentTimeMillis()) {
        require(ordinal >= 0)
        val d = db
        // Keep the session check and evidence insert in one SQLite write transaction so a process-recovery
        // update cannot interleave between them and allow a stale callback to append a step.
        d.beginTransaction()
        try {
            require(isActiveInCurrentProcess(d, runId)) { "workflow run is not active in this app process" }
            val inserted = d.insertWithOnConflict("tool_workflow_run_steps", null, ContentValues().apply {
                put("run_id", runId); put("ord", ordinal); put("step_id", stepId.take(64)); put("tool_name", toolName.take(64))
                put("state", state.take(40)); put("tool_status", toolStatus?.take(40)); put("detail", detail.take(MAX_DETAIL))
                put("updated_at", now.coerceAtLeast(0))
            }, SQLiteDatabase.CONFLICT_REPLACE)
            check(inserted != -1L) { "workflow step evidence could not be saved" }
            d.setTransactionSuccessful()
        } finally {
            d.endTransaction()
        }
    }

    fun finishRun(runId: Long, state: String, resultJson: String? = null, error: String? = null, now: Long = System.currentTimeMillis()) {
        require(state in TERMINAL_RUN_STATES)
        db.update("tool_workflow_runs", ContentValues().apply {
            put("state", state); put("result_json", resultJson?.take(MAX_RESULT)); put("error", error?.take(MAX_DETAIL))
            put("updated_at", now.coerceAtLeast(0))
        }, "id=? AND state='RUNNING' AND active_session_id=?", arrayOf(runId.toString(), processSessionId))
    }

    fun run(runId: Long): StoredToolWorkflowRun? = readDb.rawQuery(
        "SELECT id,workflow_id,version,state,created_at,updated_at,error FROM tool_workflow_runs WHERE id=?",
        arrayOf(runId.toString()),
    ).use { c ->
        if (!c.moveToFirst()) null else StoredToolWorkflowRun(
            c.getLong(0), c.getString(1), c.getInt(2), c.getString(3), c.getLong(4), c.getLong(5), c.getString(6),
        )
    }

    fun runSteps(runId: Long): List<WorkflowStepEvidence> = readDb.rawQuery(
        "SELECT ord,step_id,tool_name,state,tool_status,detail,updated_at FROM tool_workflow_run_steps WHERE run_id=? ORDER BY ord",
        arrayOf(runId.toString()),
    ).use { c ->
        buildList {
            while (c.moveToNext()) add(WorkflowStepEvidence(c.getInt(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5), c.getLong(6)))
        }
    }

    private fun isActiveInCurrentProcess(database: SQLiteDatabase, runId: Long): Boolean = database.rawQuery(
        "SELECT 1 FROM tool_workflow_runs WHERE id=? AND state='RUNNING' AND active_session_id=?",
        arrayOf(runId.toString(), processSessionId),
    ).use { it.moveToFirst() }

    private fun encode(plan: ToolWorkflowPlan): String = JSONObject().apply {
        put("id", plan.id); put("title", plan.title)
        put("steps", JSONArray().apply {
            plan.steps.forEach { step ->
                put(JSONObject().apply {
                    put("id", step.id); put("tool", step.toolName)
                    put("dependsOn", JSONArray(step.dependsOn.sorted()))
                    put("arguments", JSONObject().apply {
                        step.arguments.toSortedMap().forEach { (key, value) -> put(key, encodeValue(value)) }
                    })
                })
            }
        })
    }.toString()

    private fun encodeValue(value: WorkflowValue): JSONObject = JSONObject().apply {
        when (value) {
            is WorkflowValue.Text -> put("type", "text").put("value", value.value)
            is WorkflowValue.Flag -> put("type", "flag").put("value", value.value)
            is WorkflowValue.Whole -> put("type", "whole").put("value", value.value)
            is WorkflowValue.Decimal -> put("type", "decimal").put("value", value.value)
            WorkflowValue.Empty -> put("type", "empty")
            is WorkflowValue.FromStep -> put("type", "from_step").put("stepId", value.stepId)
        }
    }

    private fun decode(json: String): ToolWorkflowPlan {
        val root = JSONObject(json)
        val stepsJson = root.getJSONArray("steps")
        val steps = List(stepsJson.length()) { index ->
            val item = stepsJson.getJSONObject(index)
            val depsJson = item.optJSONArray("dependsOn") ?: JSONArray()
            val deps = buildSet { for (i in 0 until depsJson.length()) add(depsJson.getString(i)) }
            val argsJson = item.optJSONObject("arguments") ?: JSONObject()
            val args = buildMap {
                val keys = argsJson.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    put(key, decodeValue(argsJson.getJSONObject(key)))
                }
            }
            ToolWorkflowStep(item.getString("id"), item.getString("tool"), args, deps)
        }
        return ToolWorkflowPlan(root.getString("id"), root.getString("title"), steps)
    }

    private fun decodeValue(value: JSONObject): WorkflowValue = when (value.getString("type")) {
        "text" -> WorkflowValue.Text(value.getString("value"))
        "flag" -> WorkflowValue.Flag(value.getBoolean("value"))
        "whole" -> WorkflowValue.Whole(value.getLong("value"))
        "decimal" -> WorkflowValue.Decimal(value.getDouble("value"))
        "empty" -> WorkflowValue.Empty
        "from_step" -> WorkflowValue.FromStep(value.getString("stepId"))
        else -> throw IllegalArgumentException("Unsupported workflow value type")
    }

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.US_ASCII), b.toByteArray(Charsets.US_ASCII))

    companion object {
        private val PROCESS_SESSION_ID: String = UUID.randomUUID().toString()
        private const val MAX_NAME = 100
        private const val MAX_DESCRIPTION = 1_000
        private const val MAX_DETAIL = 1_000
        private const val MAX_RESULT = 16_000
        private val TERMINAL_RUN_STATES = setOf("COMPLETED", "INVALID", "FAILED", "NEEDS_ATTENTION", "CANCELLED", "INTERRUPTED")
    }
}

data class WorkflowStepEvidence(
    val ordinal: Int,
    val stepId: String,
    val toolName: String,
    val state: String,
    val toolStatus: String?,
    val detail: String,
    val updatedAt: Long,
)
