package com.drak.ai.data

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

data class Conversation(val id: Long, val title: String, val projectId: Long?, val archived: Boolean, val summary: String?, val createdAt: Long, val updatedAt: Long)
data class ConvMessage(val id: Long, val conversationId: Long, val role: String, val content: String, val ts: Long)
data class Project(val id: Long, val name: String, val description: String, val goals: String, val status: String, val summary: String, val createdAt: Long, val updatedAt: Long)
data class ProjectTask(val id: Long, val projectId: Long, val title: String, val status: String, val createdAt: Long)
data class ProjectEvent(val id: Long, val projectId: Long, val ts: Long, val kind: String, val detail: String)
data class Checkpoint(val id: Long, val projectId: Long, val ts: Long, val label: String)
data class MemoryEntry(
    val id: Long, val kind: String, val content: String, val createdAt: Long,
    val projectId: Long?, val source: String?, val topic: String?, val expiresAt: Long?, val updatedAt: Long?,
)

private fun Cursor.lng(i: Int): Long? = if (isNull(i)) null else getLong(i)
private fun like(q: String) = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

/** Multiple conversations. Messages are isolated per conversation; a conversation may belong to one project. */
class ConversationRepo(private val h: SQLiteOpenHelper) {
    companion object { const val DEFAULT_TITLE = "محادثة جديدة" }
    private val cols = "id,title,project_id,archived,summary,created_at,updated_at"
    private fun of(c: Cursor) = Conversation(c.getLong(0), c.getString(1), c.lng(2), c.getInt(3) == 1, c.getString(4), c.getLong(5), c.getLong(6))

    fun create(title: String = DEFAULT_TITLE, projectId: Long? = null, now: Long = System.currentTimeMillis()): Long =
        h.writableDatabase.insertOrThrow("conversations", null, ContentValues().apply {
            put("title", title.trim().ifBlank { DEFAULT_TITLE }.take(80)); if (projectId != null) put("project_id", projectId) else putNull("project_id")
            put("created_at", now); put("updated_at", now)
        })

    fun get(id: Long): Conversation? = h.readableDatabase.rawQuery("SELECT $cols FROM conversations WHERE id=?", arrayOf(id.toString())).use { if (it.moveToFirst()) of(it) else null }

    /** @param projectId null = all conversations; use [projectFilter] to ask for one project. */
    fun list(archived: Boolean = false, query: String? = null, projectFilter: Long? = null, limit: Int = 30, offset: Int = 0): List<Conversation> {
        val where = StringBuilder("archived=?"); val args = mutableListOf(if (archived) "1" else "0")
        if (projectFilter != null) { where.append(" AND project_id=?"); args += projectFilter.toString() }
        if (!query.isNullOrBlank()) {
            where.append(" AND (title LIKE ? ESCAPE '\\' OR EXISTS(SELECT 1 FROM conv_messages m WHERE m.conversation_id=conversations.id AND m.content LIKE ? ESCAPE '\\'))")
            args += like(query.trim()); args += like(query.trim())
        }
        return h.readableDatabase.rawQuery("SELECT $cols FROM conversations WHERE $where ORDER BY updated_at DESC, id DESC LIMIT $limit OFFSET $offset", args.toTypedArray())
            .use { c -> buildList { while (c.moveToNext()) add(of(c)) } }
    }

    fun latestOpen(): Conversation? = list(false, null, null, 1, 0).firstOrNull()
    fun rename(id: Long, title: String) { h.writableDatabase.update("conversations", ContentValues().apply { put("title", title.trim().ifBlank { DEFAULT_TITLE }.take(80)) }, "id=?", arrayOf(id.toString())) }
    fun setArchived(id: Long, archived: Boolean) { h.writableDatabase.update("conversations", ContentValues().apply { put("archived", if (archived) 1 else 0) }, "id=?", arrayOf(id.toString())) }
    fun setProject(id: Long, projectId: Long?) {
        h.writableDatabase.update("conversations", ContentValues().apply { if (projectId != null) put("project_id", projectId) else putNull("project_id") }, "id=?", arrayOf(id.toString()))
    }
    fun setSummary(id: Long, summary: String?) { h.writableDatabase.update("conversations", ContentValues().apply { put("summary", summary) }, "id=?", arrayOf(id.toString())) }

    fun delete(id: Long) {
        val d = h.writableDatabase; d.beginTransaction()
        try { d.delete("conv_messages", "conversation_id=?", arrayOf(id.toString())); d.delete("conversations", "id=?", arrayOf(id.toString())); d.setTransactionSuccessful() } finally { d.endTransaction() }
    }

    fun addMessage(conversationId: Long, role: String, content: String, now: Long = System.currentTimeMillis()): Long {
        val d = h.writableDatabase; d.beginTransaction()
        try {
            val id = d.insertOrThrow("conv_messages", null, ContentValues().apply { put("conversation_id", conversationId); put("role", role); put("content", content); put("ts", now) })
            d.update("conversations", ContentValues().apply { put("updated_at", now) }, "id=?", arrayOf(conversationId.toString()))
            d.setTransactionSuccessful(); return id
        } finally { d.endTransaction() }
    }

    fun count(conversationId: Long): Int = h.readableDatabase.rawQuery("SELECT COUNT(*) FROM conv_messages WHERE conversation_id=?", arrayOf(conversationId.toString())).use { it.moveToFirst(); it.getInt(0) }

    /** The newest [limit] messages, oldest first (so a conversation can be continued from its last message without loading everything). */
    fun last(conversationId: Long, limit: Int = 30, before: Long = Long.MAX_VALUE): List<ConvMessage> =
        h.readableDatabase.rawQuery("SELECT id,conversation_id,role,content,ts FROM conv_messages WHERE conversation_id=? AND id<? ORDER BY id DESC LIMIT $limit", arrayOf(conversationId.toString(), before.toString()))
            .use { c -> buildList { while (c.moveToNext()) add(ConvMessage(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getLong(4))) } }.reversed()

    fun renameIfDefault(id: Long, firstUserText: String) {
        val c = get(id) ?: return
        if (c.title == DEFAULT_TITLE) rename(id, firstUserText.replace(Regex("\\s+"), " ").trim().take(40))
    }
}

/** Project workspace: description, goals, tasks, change history, checkpoints and an updatable summary. Projects are isolated from each other. */
class ProjectRepo(private val h: SQLiteOpenHelper) {
    private val cols = "id,name,description,goals,status,summary,created_at,updated_at"
    private fun of(c: Cursor) = Project(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5), c.getLong(6), c.getLong(7))
    private fun event(projectId: Long, kind: String, detail: String, now: Long) {
        h.writableDatabase.insert("project_events", null, ContentValues().apply { put("project_id", projectId); put("ts", now); put("kind", kind); put("detail", detail.take(300)) })
    }

    fun create(name: String, description: String = "", goals: String = "", now: Long = System.currentTimeMillis()): Long {
        require(name.isNotBlank()) { "اسم المشروع مطلوب" }
        val id = h.writableDatabase.insertOrThrow("projects", null, ContentValues().apply {
            put("name", name.trim().take(80)); put("description", description); put("goals", goals); put("created_at", now); put("updated_at", now)
        })
        event(id, "CREATED", name.trim(), now); return id
    }
    fun get(id: Long): Project? = h.readableDatabase.rawQuery("SELECT $cols FROM projects WHERE id=?", arrayOf(id.toString())).use { if (it.moveToFirst()) of(it) else null }
    fun list(includeArchived: Boolean = false): List<Project> = h.readableDatabase.rawQuery(
        "SELECT $cols FROM projects ${if (includeArchived) "" else "WHERE status<>'ARCHIVED'"} ORDER BY updated_at DESC, id DESC", null).use { c -> buildList { while (c.moveToNext()) add(of(c)) } }

    fun update(id: Long, name: String? = null, description: String? = null, goals: String? = null, status: String? = null, summary: String? = null, now: Long = System.currentTimeMillis()) {
        val cv = ContentValues().apply {
            name?.let { require(it.isNotBlank()); put("name", it.trim().take(80)) }; description?.let { put("description", it) }; goals?.let { put("goals", it) }
            status?.let { put("status", it) }; summary?.let { put("summary", it) }; put("updated_at", now)
        }
        h.writableDatabase.update("projects", cv, "id=?", arrayOf(id.toString()))
        val changed = listOfNotNull(name?.let { "name" }, description?.let { "description" }, goals?.let { "goals" }, status?.let { "status=$it" }, summary?.let { "summary" })
        if (changed.isNotEmpty()) event(id, "UPDATED", changed.joinToString(), now)
    }

    /** Removes the project and its tasks/events/checkpoints and PROJECT-scoped memories; its conversations are kept but detached. */
    fun delete(id: Long) {
        val d = h.writableDatabase; d.beginTransaction()
        try {
            val a = arrayOf(id.toString())
            listOf("project_tasks", "project_events", "project_checkpoints").forEach { d.delete(it, "project_id=?", a) }
            d.delete("memories", "project_id=?", a)
            d.update("conversations", ContentValues().apply { putNull("project_id") }, "project_id=?", a)
            d.update("files", ContentValues().apply { putNull("project_id") }, "project_id=?", a)
            d.delete("projects", "id=?", a); d.setTransactionSuccessful()
        } finally { d.endTransaction() }
    }

    fun addTask(projectId: Long, title: String, now: Long = System.currentTimeMillis()): Long {
        require(title.isNotBlank())
        val id = h.writableDatabase.insertOrThrow("project_tasks", null, ContentValues().apply { put("project_id", projectId); put("title", title.trim()); put("created_at", now) })
        event(projectId, "TASK_ADDED", title.trim(), now); touch(projectId, now); return id
    }
    fun setTaskStatus(taskId: Long, status: String, now: Long = System.currentTimeMillis()) {
        val t = tasks(0, taskId) ?: return
        h.writableDatabase.update("project_tasks", ContentValues().apply { put("status", status) }, "id=?", arrayOf(taskId.toString()))
        event(t.projectId, "TASK_$status", t.title, now); touch(t.projectId, now)
    }
    fun deleteTask(taskId: Long, now: Long = System.currentTimeMillis()) {
        val t = tasks(0, taskId) ?: return
        h.writableDatabase.delete("project_tasks", "id=?", arrayOf(taskId.toString())); event(t.projectId, "TASK_DELETED", t.title, now)
    }
    private fun tasks(projectId: Long, taskId: Long): ProjectTask? = h.readableDatabase.rawQuery("SELECT id,project_id,title,status,created_at FROM project_tasks WHERE id=?", arrayOf(taskId.toString()))
        .use { if (it.moveToFirst()) ProjectTask(it.getLong(0), it.getLong(1), it.getString(2), it.getString(3), it.getLong(4)) else null }
    fun tasks(projectId: Long): List<ProjectTask> = h.readableDatabase.rawQuery("SELECT id,project_id,title,status,created_at FROM project_tasks WHERE project_id=? ORDER BY id", arrayOf(projectId.toString()))
        .use { c -> buildList { while (c.moveToNext()) add(ProjectTask(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getLong(4))) } }
    fun events(projectId: Long, limit: Int = 30, offset: Int = 0): List<ProjectEvent> = h.readableDatabase.rawQuery(
        "SELECT id,project_id,ts,kind,detail FROM project_events WHERE project_id=? ORDER BY id DESC LIMIT $limit OFFSET $offset", arrayOf(projectId.toString()))
        .use { c -> buildList { while (c.moveToNext()) add(ProjectEvent(c.getLong(0), c.getLong(1), c.getLong(2), c.getString(3), c.getString(4))) } }

    private fun touch(id: Long, now: Long) { h.writableDatabase.update("projects", ContentValues().apply { put("updated_at", now) }, "id=?", arrayOf(id.toString())) }

    fun conversations(projectId: Long): List<Conversation> = ConversationRepo(h).list(archived = false, projectFilter = projectId, limit = 100) + ConversationRepo(h).list(archived = true, projectFilter = projectId, limit = 100)

    // ---- checkpoints --------------------------------------------------------------------------------
    fun checkpoint(projectId: Long, label: String, now: Long = System.currentTimeMillis()): Long {
        val p = get(projectId) ?: throw IllegalArgumentException("مشروع غير موجود")
        val snap = JSONObject().put("name", p.name).put("description", p.description).put("goals", p.goals).put("status", p.status).put("summary", p.summary)
            .put("tasks", JSONArray().also { a -> tasks(projectId).forEach { a.put(JSONObject().put("title", it.title).put("status", it.status)) } })
        val id = h.writableDatabase.insertOrThrow("project_checkpoints", null, ContentValues().apply { put("project_id", projectId); put("ts", now); put("label", label.ifBlank { "نقطة حفظ" }.take(80)); put("snapshot", snap.toString()) })
        event(projectId, "CHECKPOINT", label, now); return id
    }
    fun checkpointSnapshots(projectId: Long): List<BackupCheckpoint> = h.readableDatabase.rawQuery("SELECT ts,label,snapshot FROM project_checkpoints WHERE project_id=? ORDER BY id", arrayOf(projectId.toString()))
        .use { c -> buildList { while (c.moveToNext()) add(BackupCheckpoint(c.getLong(0), c.getString(1), c.getString(2))) } }
    fun checkpoints(projectId: Long): List<Checkpoint> = h.readableDatabase.rawQuery("SELECT id,project_id,ts,label FROM project_checkpoints WHERE project_id=? ORDER BY id DESC", arrayOf(projectId.toString()))
        .use { c -> buildList { while (c.moveToNext()) add(Checkpoint(c.getLong(0), c.getLong(1), c.getLong(2), c.getString(3))) } }

    /**
     * Restores name/description/goals/status/summary and the TASK LIST of the project. Safe by construction: the current state is first saved
     * as its own checkpoint, so a restore can itself be undone. Conversations and memories are not rolled back (they are not part of a checkpoint).
     */
    fun restore(checkpointId: Long, now: Long = System.currentTimeMillis()): Boolean {
        val row = h.readableDatabase.rawQuery("SELECT project_id,snapshot FROM project_checkpoints WHERE id=?", arrayOf(checkpointId.toString())).use { if (it.moveToFirst()) it.getLong(0) to it.getString(1) else null } ?: return false
        val (pid, snap) = row
        val j = try { JSONObject(snap) } catch (e: Exception) { return false }
        if (get(pid) == null) return false
        checkpoint(pid, "تلقائي قبل الاستعادة", now)
        val d = h.writableDatabase; d.beginTransaction()
        try {
            d.update("projects", ContentValues().apply { put("name", j.getString("name")); put("description", j.getString("description")); put("goals", j.getString("goals"))
                put("status", j.getString("status")); put("summary", j.getString("summary")); put("updated_at", now) }, "id=?", arrayOf(pid.toString()))
            d.delete("project_tasks", "project_id=?", arrayOf(pid.toString()))
            val a = j.getJSONArray("tasks")
            for (i in 0 until a.length()) d.insert("project_tasks", null, ContentValues().apply { put("project_id", pid); put("title", a.getJSONObject(i).getString("title")); put("status", a.getJSONObject(i).getString("status")); put("created_at", now) })
            d.setTransactionSuccessful()
        } finally { d.endTransaction() }
        event(pid, "RESTORED", "checkpoint #$checkpointId", now); return true
    }
}

/**
 * Layered memory. Scope: global (project_id NULL) or one project. Never saves blocked patterns or things that look like secrets,
 * can be disabled globally, supports expiry and conflicts (same topic, different content) which are shown, never silently resolved.
 */
class MemoryRepo(private val h: SQLiteOpenHelper, private val settings: SettingsStore) {
    companion object {
        const val DISABLED = -1L; const val BLOCKED = -2L; const val SECRET = -3L; const val EMPTY = -4L
        fun reason(code: Long) = when (code) {
            DISABLED -> "الذاكرة معطّلة"; BLOCKED -> "هذه المعلومة ضمن قائمة ما لا يُحفظ"; SECRET -> "تبدو كسر (كلمة مرور/مفتاح/بطاقة) ولن تُحفظ"; EMPTY -> "النص فارغ"; else -> "تعذّر الحفظ"
        }
        private val secretWords = Regex("(password|passwd|api[_ -]?key|secret|token|cvv|كلمة\\s*(ال)?(سر|مرور)|الرقم\\s*السري)\\s*[:=]?\\s*\\S+", RegexOption.IGNORE_CASE)
        private val keyLike = Regex("(sk-[A-Za-z0-9_-]{16,}|AIza[0-9A-Za-z_-]{20,}|gh[pousr]_[A-Za-z0-9]{20,}|xox[abp]-[A-Za-z0-9-]{10,})")
        fun looksSecret(t: String): Boolean {
            if (keyLike.containsMatchIn(t) || secretWords.containsMatchIn(t)) return true
            Regex("(?:\\d[ -]?){13,19}").findAll(t).forEach { m -> val d = m.value.filter(Char::isDigit); if (d.length in 13..19 && luhn(d)) return true }
            return false
        }
        private fun luhn(d: String): Boolean { var sum = 0; var alt = false; for (i in d.indices.reversed()) { var n = d[i] - '0'; if (alt) { n *= 2; if (n > 9) n -= 9 }; sum += n; alt = !alt }; return sum % 10 == 0 }
    }
    private val cols = "id,kind,content,created_at,project_id,source,topic,expires_at,updated_at"
    private fun of(c: Cursor) = MemoryEntry(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), c.lng(4), c.getString(5), c.getString(6), c.lng(7), c.lng(8))

    var enabled: Boolean
        get() = settings.getSetting("memory.enabled") != "0"
        set(v) { settings.setSetting("memory.enabled", if (v) "1" else "0") }

    fun blocks(): List<Pair<Long, String>> = h.readableDatabase.rawQuery("SELECT id,pattern FROM memory_blocks ORDER BY id", null).use { c -> buildList { while (c.moveToNext()) add(c.getLong(0) to c.getString(1)) } }
    fun addBlock(pattern: String) { if (pattern.isNotBlank()) h.writableDatabase.insertWithOnConflict("memory_blocks", null, ContentValues().apply { put("pattern", pattern.trim()) }, android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE) }
    fun removeBlock(id: Long) { h.writableDatabase.delete("memory_blocks", "id=?", arrayOf(id.toString())) }

    /** @return the new id (> 0) or a negative code explained by [reason]. */
    fun add(kind: String, content: String, projectId: Long? = null, source: String? = null, topic: String? = null, expiresAt: Long? = null, now: Long = System.currentTimeMillis()): Long {
        val text = content.trim()
        if (text.isEmpty()) return EMPTY
        if (!enabled) return DISABLED
        if (blocks().any { text.contains(it.second, ignoreCase = true) }) return BLOCKED
        if (looksSecret(text)) return SECRET
        h.readableDatabase.rawQuery("SELECT id FROM memories WHERE content=? AND ${if (projectId == null) "project_id IS NULL" else "project_id=$projectId"}", arrayOf(text)).use { if (it.moveToFirst()) return it.getLong(0) }
        return h.writableDatabase.insertOrThrow("memories", null, ContentValues().apply {
            put("kind", kind.ifBlank { "fact" }); put("content", text); put("created_at", now); put("updated_at", now)
            if (projectId != null) put("project_id", projectId); put("source", source ?: "user"); if (!topic.isNullOrBlank()) put("topic", topic.trim().lowercase())
            if (expiresAt != null) put("expires_at", expiresAt)
        })
    }

    fun get(id: Long): MemoryEntry? = h.readableDatabase.rawQuery("SELECT $cols FROM memories WHERE id=?", arrayOf(id.toString())).use { if (it.moveToFirst()) of(it) else null }

    /** scope: null = everything; [GLOBAL] = global only; otherwise the given project only. */
    fun list(scope: Long? = null, includeExpired: Boolean = true, now: Long = System.currentTimeMillis(), limit: Int = 500): List<MemoryEntry> {
        val where = mutableListOf<String>(); val args = mutableListOf<String>()
        when (scope) { null -> {}; GLOBAL -> where += "project_id IS NULL"; else -> { where += "project_id=?"; args += scope.toString() } }
        if (!includeExpired) { where += "(expires_at IS NULL OR expires_at>?)"; args += now.toString() }
        return h.readableDatabase.rawQuery("SELECT $cols FROM memories ${if (where.isEmpty()) "" else "WHERE " + where.joinToString(" AND ")} ORDER BY id DESC LIMIT $limit", args.toTypedArray())
            .use { c -> buildList { while (c.moveToNext()) add(of(c)) } }
    }

    /** What the assistant may see for a conversation: global memory + that conversation's project memory only. Expired items excluded. Empty when memory is disabled. */
    fun forContext(projectId: Long?, now: Long = System.currentTimeMillis(), maxItems: Int = 40, maxChars: Int = 2000): List<MemoryEntry> {
        if (!enabled) return emptyList()
        val where = if (projectId == null) "project_id IS NULL" else "(project_id IS NULL OR project_id=$projectId)"
        val all = h.readableDatabase.rawQuery("SELECT $cols FROM memories WHERE $where AND (expires_at IS NULL OR expires_at>?) ORDER BY id DESC LIMIT $maxItems", arrayOf(now.toString()))
            .use { c -> buildList { while (c.moveToNext()) add(of(c)) } }
        var used = 0
        return all.takeWhile { used += it.content.length; used <= maxChars }
    }

    fun update(id: Long, content: String, now: Long = System.currentTimeMillis()): Boolean {
        val t = content.trim(); if (t.isEmpty() || blocks().any { t.contains(it.second, true) } || looksSecret(t)) return false
        h.writableDatabase.update("memories", ContentValues().apply { put("content", t); put("updated_at", now) }, "id=?", arrayOf(id.toString())); return true
    }
    fun delete(id: Long) { h.writableDatabase.delete("memories", "id=?", arrayOf(id.toString())) }
    fun clear(scope: Long?) {
        when (scope) { null -> h.writableDatabase.delete("memories", null, null); GLOBAL -> h.writableDatabase.delete("memories", "project_id IS NULL", null)
            else -> h.writableDatabase.delete("memories", "project_id=?", arrayOf(scope.toString())) }
    }
    fun purgeExpired(now: Long = System.currentTimeMillis()): Int = h.writableDatabase.delete("memories", "expires_at IS NOT NULL AND expires_at<=?", arrayOf(now.toString()))

    /** Same topic and scope with different content: shown to the user with source and date; never auto-resolved. */
    fun conflicts(now: Long = System.currentTimeMillis()): List<List<MemoryEntry>> =
        list(null, includeExpired = false, now = now).filter { !it.topic.isNullOrBlank() }.groupBy { it.projectId to it.topic }
            .values.filter { g -> g.map { it.content.trim().lowercase() }.distinct().size > 1 }

    fun exportJson(scope: Long? = null): String = JSONArray().also { a ->
        list(scope).forEach { a.put(JSONObject().put("kind", it.kind).put("content", it.content).put("createdAt", it.createdAt).putOpt("projectId", it.projectId).putOpt("source", it.source).putOpt("topic", it.topic).putOpt("expiresAt", it.expiresAt)) }
    }.toString(2)
}
const val GLOBAL = -1L
