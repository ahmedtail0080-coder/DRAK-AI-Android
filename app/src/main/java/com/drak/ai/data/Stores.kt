package com.drak.ai.data

data class Note(val id: Long, val title: String, val body: String, val createdAt: Long)
data class TaskItem(val id: Long, val title: String, val dueAt: Long?, val done: Boolean, val createdAt: Long)
data class MemoryItem(val id: Long, val kind: String, val content: String, val createdAt: Long)
data class LogRow(val id: Long, val ts: Long, val level: String, val tag: String, val message: String)
data class ToolLogRow(val id: Long, val ts: Long, val tool: String, val args: String, val status: String, val output: String)
data class ChatRow(val role: String, val content: String, val ts: Long)

interface SettingsStore {
    fun getSetting(key: String): String?
    fun setSetting(key: String, value: String)
}

interface NoteStore {
    fun addNote(title: String, body: String): Long
    fun getNote(id: Long): Note?
    fun searchNotes(query: String, limit: Int = 20): List<Note>
}

interface TaskStore {
    fun addTask(title: String, dueAt: Long?): Long
    fun getTask(id: Long): TaskItem?
    fun listTasks(includeDone: Boolean, limit: Int = 50): List<TaskItem>
    fun setTaskDone(id: Long, done: Boolean)
}

interface MemoryStore {
    fun addMemory(kind: String, content: String): Long
    fun getMemory(id: Long): MemoryItem?
    fun listMemories(limit: Int = 200): List<MemoryItem>
    fun searchMemories(query: String, limit: Int = 20): List<MemoryItem>
    fun updateMemory(id: Long, content: String)
    fun deleteMemory(id: Long)
    fun clearMemories()
}

interface EventLog {
    fun log(level: String, tag: String, message: String)
    fun recentEvents(limit: Int = 50): List<LogRow>
}

interface ToolLogStore {
    fun logTool(tool: String, args: String, status: String, output: String)
    fun recentTools(limit: Int = 50): List<ToolLogRow>
}

data class ProviderConfig(
    val id: String, val kind: String, val displayName: String, val baseUrl: String, val model: String,
    val enabled: Boolean, val lastStatus: String?, val lastError: String?, val lastOkAt: Long?,
)

interface ProviderStore {
    fun upsertProvider(c: ProviderConfig)
    fun getProvider(id: String): ProviderConfig?
    fun listProviders(): List<ProviderConfig>
    fun deleteProvider(id: String)
    fun updateProviderStatus(id: String, status: String, error: String?, okAt: Long?)
}

enum class TaskStatus(val label: String) {
    PENDING("بانتظار البدء"), PLANNING("تخطيط"), RUNNING("قيد التنفيذ"), WAITING_PERMISSION("بانتظار موافقتك"),
    WAITING_NETWORK("بانتظار الإنترنت"), PAUSED("متوقفة مؤقتًا"), FAILED("فشلت"), COMPLETED("اكتملت"),
    CANCELLED("أُلغيت"), INTERRUPTED("انقطعت (أُغلق التطبيق)"),
}

data class AgentTask(
    val id: Long, val title: String, val status: String, val mode: String, val provider: String?,
    val createdAt: Long, val updatedAt: Long, val result: String?, val error: String?,
)
data class TaskEvent(val ts: Long, val kind: String, val detail: String)

interface AgentTaskStore {
    fun createAgentTask(title: String, mode: String, provider: String?): Long
    fun setAgentTaskStatus(id: Long, status: TaskStatus, result: String? = null, error: String? = null)
    fun addTaskEvent(id: Long, kind: String, detail: String)
    fun getAgentTask(id: Long): AgentTask?
    fun listAgentTasks(limit: Int = 50): List<AgentTask>
    fun taskEvents(id: Long, limit: Int = 50): List<TaskEvent>
    fun deleteAgentTask(id: Long)
    /** Tasks left RUNNING/WAITING_* when the process died become INTERRUPTED. @return how many. */
    fun markRunningAsInterrupted(): Int
}

interface AuditStore {
    /** Appends a record to the hash chain. Never throws. Returns true only if the record was durably written. */
    fun audit(source: String, task: String, tool: String, approval: String, result: String, detail: String): Boolean
}
