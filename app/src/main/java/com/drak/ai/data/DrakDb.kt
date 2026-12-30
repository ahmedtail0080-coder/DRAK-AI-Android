package com.drak.ai.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.drak.ai.meeting.MeetingStore
import com.drak.ai.meeting.RoomEvent
import com.drak.ai.meeting.RoomEventKind
import com.drak.ai.meeting.RoomMeetingSummary
import com.drak.ai.meeting.ROOM_LOG_LIMIT
import com.drak.ai.model.Message
import com.drak.ai.usage.*
import com.drak.ai.security.AnchorStatus
import com.drak.ai.security.AuditAnchor
import com.drak.ai.security.AuditChain
import com.drak.ai.security.AuditHealth
import com.drak.ai.security.AuditReport
import com.drak.ai.security.AuditEntry
import com.drak.ai.security.AuditVerdict
import com.drak.ai.security.Redactor

class DrakDb(context: Context, name: String = "drak_meetings.db", private val anchor: AuditAnchor? = null) :
    SQLiteOpenHelper(context, name, null, Migrations.LATEST),
    MeetingStore, SettingsStore, NoteStore, TaskStore, MemoryStore, EventLog, ToolLogStore, ProviderStore, AgentTaskStore, AuditStore, UsageStore, PricingStore, BudgetStore, MeetingRepo {

    override fun onCreate(db: SQLiteDatabase) = migrate(db, 0, Migrations.LATEST)

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = migrate(db, oldVersion, newVersion)

    private fun migrate(db: SQLiteDatabase, from: Int, to: Int) {
        for (v in from until to) Migrations.steps[v].forEach { db.execSQL(it) }
    }

    // ---- meetings -------------------------------------------------------------------------------
    override fun createMeeting(topic: String): Long = writableDatabase.insert(
        "meetings", null,
        ContentValues().apply { put("topic", topic); put("started_at", System.currentTimeMillis()) },
    )

    override fun saveMessage(meetingId: Long, m: Message) {
        writableDatabase.insertWithOnConflict(
            "messages", null,
            ContentValues().apply {
                put("meeting_id", meetingId); put("msg_id", m.id); put("speaker", m.speakerName)
                put("text", m.text); put("heard", m.heardText); put("is_system", if (m.isSystem) 1 else 0)
                put("ts", m.timestamp)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    override fun saveEvent(meetingId: Long, event: RoomEvent) {
        if (meetingId < 0L) return
        val d = writableDatabase
        d.beginTransaction()
        try {
            d.insertWithOnConflict(
                "meeting_room_events", null,
                ContentValues().apply {
                    put("meeting_id", meetingId); put("seq", event.seq); put("ts", event.timestamp)
                    put("kind", event.kind.name)
                    event.participantId?.let { put("participant_id", it) } ?: putNull("participant_id")
                    put("text", event.text)
                    event.messageId?.let { put("message_id", it) } ?: putNull("message_id")
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
            d.execSQL(
                "DELETE FROM meeting_room_events WHERE meeting_id=? AND seq NOT IN " +
                    "(SELECT seq FROM meeting_room_events WHERE meeting_id=? ORDER BY seq DESC LIMIT $ROOM_LOG_LIMIT)",
                arrayOf(meetingId.toString(), meetingId.toString()),
            )
            d.setTransactionSuccessful()
        } finally { d.endTransaction() }
    }

    override fun listRoomMeetings(limit: Int): List<RoomMeetingSummary> {
        val safeLimit = limit.coerceIn(1, 100)
        return readableDatabase.rawQuery(
            "SELECT m.id,COALESCE(m.topic,''),COALESCE(m.started_at,0),COUNT(e.seq) " +
                "FROM meetings m JOIN meeting_room_events e ON e.meeting_id=m.id " +
                "WHERE m.kind='LEGACY' GROUP BY m.id ORDER BY m.id DESC LIMIT $safeLimit",
            null,
        ).use { c ->
            buildList {
                while (c.moveToNext()) add(RoomMeetingSummary(c.getLong(0), c.getString(1), c.getLong(2), c.getInt(3)))
            }
        }
    }

    override fun loadRoomEvents(meetingId: Long, limit: Int): List<RoomEvent> {
        val safeLimit = limit.coerceIn(1, ROOM_LOG_LIMIT)
        return readableDatabase.rawQuery(
            "SELECT seq,ts,kind,participant_id,text,message_id FROM meeting_room_events " +
                "WHERE meeting_id=? ORDER BY seq DESC LIMIT $safeLimit",
            arrayOf(meetingId.toString()),
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val kind = RoomEventKind.values().firstOrNull { it.name == c.getString(2) } ?: RoomEventKind.SYSTEM
                    add(RoomEvent(
                        seq = c.getLong(0),
                        timestamp = c.getLong(1),
                        kind = kind,
                        participantId = c.getString(3),
                        text = c.getString(4) ?: "",
                        messageId = if (c.isNull(5)) null else c.getLong(5),
                    ))
                }
            }.asReversed()
        }
    }

    /** Plain-text export of the latest meeting log. */
    fun exportLatest(): String {
        val sb = StringBuilder()
        readableDatabase.rawQuery("SELECT id, topic FROM meetings ORDER BY id DESC LIMIT 1", null).use { c ->
            if (!c.moveToFirst()) return "لا توجد اجتماعات محفوظة."
            val id = c.getLong(0); sb.appendLine("الموضوع: ${c.getString(1)}")
            readableDatabase.rawQuery(
                "SELECT speaker, text, heard FROM messages WHERE meeting_id=? ORDER BY msg_id", arrayOf(id.toString()),
            ).use { m ->
                while (m.moveToNext()) {
                    sb.appendLine("${m.getString(0)}: ${m.getString(1)}")
                    m.getString(2)?.let { sb.appendLine("   (سُمع: $it)") }
                }
            }
        }
        return sb.toString()
    }

    // ---- settings -------------------------------------------------------------------------------
    override fun getSetting(key: String): String? =
        readableDatabase.rawQuery("SELECT value FROM settings WHERE key=?", arrayOf(key)).use { if (it.moveToFirst()) it.getString(0) else null }

    override fun setSetting(key: String, value: String) {
        writableDatabase.insertWithOnConflict(
            "settings", null, ContentValues().apply { put("key", key); put("value", value) }, SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    // ---- notes ----------------------------------------------------------------------------------
    private fun noteOf(c: Cursor) = Note(c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getLong(3))

    override fun addNote(title: String, body: String): Long = writableDatabase.insert(
        "notes", null,
        ContentValues().apply { put("title", title); put("body", body); put("created_at", System.currentTimeMillis()) },
    )

    override fun getNote(id: Long): Note? =
        readableDatabase.rawQuery("SELECT id,title,body,created_at FROM notes WHERE id=?", arrayOf(id.toString()))
            .use { if (it.moveToFirst()) noteOf(it) else null }

    override fun searchNotes(query: String, limit: Int): List<Note> {
        val q = "%${query.replace("%", "").replace("_", "")}%"
        return readableDatabase.rawQuery(
            "SELECT id,title,body,created_at FROM notes WHERE title LIKE ? OR body LIKE ? ORDER BY id DESC LIMIT $limit", arrayOf(q, q),
        ).use { c -> buildList { while (c.moveToNext()) add(noteOf(c)) } }
    }

    // ---- tasks ----------------------------------------------------------------------------------
    private fun taskOf(c: Cursor) = TaskItem(c.getLong(0), c.getString(1), if (c.isNull(2)) null else c.getLong(2), c.getInt(3) == 1, c.getLong(4))

    override fun addTask(title: String, dueAt: Long?): Long = writableDatabase.insert(
        "tasks", null,
        ContentValues().apply {
            put("title", title); if (dueAt != null) put("due_at", dueAt) else putNull("due_at")
            put("done", 0); put("created_at", System.currentTimeMillis())
        },
    )

    override fun getTask(id: Long): TaskItem? =
        readableDatabase.rawQuery("SELECT id,title,due_at,done,created_at FROM tasks WHERE id=?", arrayOf(id.toString()))
            .use { if (it.moveToFirst()) taskOf(it) else null }

    override fun listTasks(includeDone: Boolean, limit: Int): List<TaskItem> =
        readableDatabase.rawQuery(
            "SELECT id,title,due_at,done,created_at FROM tasks ${if (includeDone) "" else "WHERE done=0"} ORDER BY done, id DESC LIMIT $limit", null,
        ).use { c -> buildList { while (c.moveToNext()) add(taskOf(c)) } }

    override fun setTaskDone(id: Long, done: Boolean) {
        writableDatabase.update("tasks", ContentValues().apply { put("done", if (done) 1 else 0) }, "id=?", arrayOf(id.toString()))
    }

    // ---- memory ---------------------------------------------------------------------------------
    private fun memOf(c: Cursor) = MemoryItem(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3))

    val conversations by lazy { ConversationRepo(this) }
    val projects by lazy { ProjectRepo(this) }
    val memory by lazy { MemoryRepo(this, this) }
    val plans by lazy { com.drak.ai.ai.PlanRepo(this) }
    val files by lazy { FileRepo(this) }
    val lessons by lazy { LessonRepo(this) }
    /** Project of the conversation the agent is currently serving; memories saved by the agent's tool go to this scope (null = global). */
    @Volatile var memoryScopeProject: Long? = null

    /** Applies the same rules as the memory screen: disabled / blocked / looks-like-a-secret are rejected (negative code, see [MemoryRepo.reason]). */
    override fun addMemory(kind: String, content: String): Long = memory.add(kind, content, memoryScopeProject, "agent")

    override fun getMemory(id: Long): MemoryItem? =
        readableDatabase.rawQuery("SELECT id,kind,content,created_at FROM memories WHERE id=?", arrayOf(id.toString()))
            .use { if (it.moveToFirst()) memOf(it) else null }

    override fun listMemories(limit: Int): List<MemoryItem> =
        readableDatabase.rawQuery("SELECT id,kind,content,created_at FROM memories ORDER BY id DESC LIMIT $limit", null)
            .use { c -> buildList { while (c.moveToNext()) add(memOf(c)) } }

    override fun searchMemories(query: String, limit: Int): List<MemoryItem> {
        val q = "%${query.replace("%", "").replace("_", "")}%"
        return readableDatabase.rawQuery(
            "SELECT id,kind,content,created_at FROM memories WHERE content LIKE ? ORDER BY id DESC LIMIT $limit", arrayOf(q),
        ).use { c -> buildList { while (c.moveToNext()) add(memOf(c)) } }
    }

    override fun updateMemory(id: Long, content: String) {
        writableDatabase.update("memories", ContentValues().apply { put("content", content) }, "id=?", arrayOf(id.toString()))
    }

    override fun deleteMemory(id: Long) { writableDatabase.delete("memories", "id=?", arrayOf(id.toString())) }
    override fun clearMemories() { writableDatabase.delete("memories", null, null) }

    // ---- chat history -----------------------------------------------------------------------------
    fun addChat(role: String, content: String) {
        writableDatabase.insert("chat_messages", null, ContentValues().apply {
            put("role", role); put("content", content); put("ts", System.currentTimeMillis())
        })
    }

    fun recentChat(limit: Int): List<ChatRow> =
        readableDatabase.rawQuery("SELECT role,content,ts FROM chat_messages ORDER BY id DESC LIMIT $limit", null)
            .use { c -> buildList { while (c.moveToNext()) add(ChatRow(c.getString(0), c.getString(1), c.getLong(2))) } }.reversed()

    fun clearChat() { writableDatabase.delete("chat_messages", null, null) }

    // ---- logs (always redacted) -----------------------------------------------------------------
    override fun log(level: String, tag: String, message: String) {
        runCatching {
            writableDatabase.insert("event_log", null, ContentValues().apply {
                put("ts", System.currentTimeMillis()); put("level", level); put("tag", tag)
                put("message", Redactor.redact(message).take(500))
            })
        }
    }

    override fun recentEvents(limit: Int): List<LogRow> =
        readableDatabase.rawQuery("SELECT id,ts,level,tag,message FROM event_log ORDER BY id DESC LIMIT $limit", null)
            .use { c -> buildList { while (c.moveToNext()) add(LogRow(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getString(4))) } }

    override fun logTool(tool: String, args: String, status: String, output: String) {
        runCatching {
            writableDatabase.insert("tool_log", null, ContentValues().apply {
                put("ts", System.currentTimeMillis()); put("tool", tool)
                put("args", Redactor.redact(args).take(500)); put("status", status)
                put("output", Redactor.redact(output).take(500))
            })
        }
    }

    override fun recentTools(limit: Int): List<ToolLogRow> =
        readableDatabase.rawQuery("SELECT id,ts,tool,args,status,output FROM tool_log ORDER BY id DESC LIMIT $limit", null)
            .use { c -> buildList { while (c.moveToNext()) add(ToolLogRow(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5))) } }

    /** Deletes logs older than [days]; 0 = keep forever. */
    fun purgeLogs(days: Int) {
        if (days <= 0) return
        val cutoff = System.currentTimeMillis() - days * 86_400_000L
        writableDatabase.delete("event_log", "ts<?", arrayOf(cutoff.toString()))
        writableDatabase.delete("tool_log", "ts<?", arrayOf(cutoff.toString()))
    }

    // ---- audit chain ---------------------------------------------------------------------------------
    private val _auditHealth = kotlinx.coroutines.flow.MutableStateFlow(AuditHealth())
    val auditHealth: kotlinx.coroutines.flow.StateFlow<AuditHealth> = _auditHealth

    private fun auditFailed(e: Throwable?, why: String, anchorOnly: Boolean = false) {
        val msg = Redactor.redact("$why${e?.let { ": " + it.javaClass.simpleName + " " + (it.message ?: "") } ?: ""}").take(200)
        _auditHealth.value = _auditHealth.value.let {
            it.copy(degraded = true, lostEvents = it.lostEvents + if (anchorOnly) 0 else 1, anchorStale = it.anchorStale || anchorOnly, lastError = msg)
        }
        runCatching { writableDatabase.insert("event_log", null, ContentValues().apply {
            put("ts", System.currentTimeMillis()); put("level", "ERROR"); put("tag", "audit"); put("message", "AUDIT_DEGRADED: $msg") }) }
    }

    @Synchronized
    override fun audit(source: String, task: String, tool: String, approval: String, result: String, detail: String): Boolean {
        var seq = 0L; var hash = ""
        try {
            val d = writableDatabase
            d.beginTransaction()
            try {
                var prev = AuditChain.GENESIS; seq = 1L
                d.rawQuery("SELECT seq,hash FROM audit_log ORDER BY seq DESC LIMIT 1", null).use { if (it.moveToFirst()) { seq = it.getLong(0) + 1; prev = it.getString(1) } }
                val ts = System.currentTimeMillis()
                val det = Redactor.redact(detail).take(400)
                hash = AuditChain.hash(seq, ts, source, task, tool, approval, result, det, prev)
                d.insertOrThrow("audit_log", null, ContentValues().apply {
                    put("seq", seq); put("ts", ts); put("source", source); put("task", task); put("tool", tool)
                    put("approval", approval); put("result", result); put("detail", det); put("prev_hash", prev); put("hash", hash)
                })
                d.setTransactionSuccessful()
            } finally { d.endTransaction() }
        } catch (e: Exception) {
            auditFailed(e, "write failed")
            return false
        }
        if (anchor != null && !runCatching { anchor!!.update(seq, hash) }.getOrDefault(false)) auditFailed(null, "anchor not updated", anchorOnly = true)
        return true
    }

    fun auditEntries(limit: Int = Int.MAX_VALUE): List<AuditEntry> =
        readableDatabase.rawQuery("SELECT seq,ts,source,task,tool,approval,result,detail,prev_hash,hash FROM audit_log ORDER BY seq ASC" +
            (if (limit == Int.MAX_VALUE) "" else " LIMIT $limit"), null).use { c ->
            buildList { while (c.moveToNext()) add(AuditEntry(c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5), c.getString(6), c.getString(7), c.getString(8), c.getString(9))) }
        }

    /** Row count of a known table (whitelisted: the name is never taken from user input). */
    fun countRows(table: String): Int {
        require(table in setOf("conversations", "projects", "files", "meetings", "agent_plans", "memories")) { "unknown table" }
        return readableDatabase.rawQuery("SELECT COUNT(*) FROM $table", null).use { it.moveToFirst(); it.getInt(0) }
    }

    fun verifyAudit(): AuditReport {
        val entries = try { auditEntries() } catch (e: Exception) {
            return AuditReport(AuditVerdict(false, 0, null, "audit table unreadable: ${e.javaClass.simpleName}"), AnchorStatus.NOT_CONFIGURED, _auditHealth.value)
        }
        return AuditReport(AuditChain.verify(entries), anchor?.check(entries) ?: AnchorStatus.NOT_CONFIGURED, _auditHealth.value)
    }

    /** Explicit user action (e.g. after KEY_LOST). Audited itself. */
    fun resetAuditAnchor() {
        anchor?.reset(auditEntries().lastOrNull())
        audit("user", "", "audit", "user_action", "ANCHOR_RESET", "anchor re-created from current chain head")
    }

    /** Clears the degraded flag once the user has seen it. The lost-event count in the log of this session is kept in event_log. */
    fun acknowledgeAuditDegraded() { _auditHealth.value = AuditHealth() }

    // ---- usage, pricing, budgets ---------------------------------------------------------------------
    private fun cvLong(c: ContentValues, k: String, v: Long?) { if (v == null) c.putNull(k) else c.put(k, v) }

    override fun insertUsage(r: UsageRecord): Long = insertUsage(r, writableDatabase)
    private fun insertUsage(r: UsageRecord, d: SQLiteDatabase): Long = d.insertOrThrow("usage_log", null, ContentValues().apply {
        put("request_id", r.requestId); put("started_at", r.startedAt); put("ended_at", r.endedAt)
        put("provider_id", r.providerId); put("provider_name", r.providerName); put("provider_kind", r.providerKind); put("model", r.model)
        put("conversation_id", r.conversationId); put("meeting_id", r.meetingId); put("task_id", r.taskId); put("status", r.status)
        cvLong(this, "input_tokens", r.inputTokens); cvLong(this, "output_tokens", r.outputTokens)
        cvLong(this, "cached_tokens", r.cachedTokens); cvLong(this, "media_units", r.mediaUnits); put("media_unit", r.mediaUnit)
        put("currency", r.currency); cvLong(this, "cost_micro", r.costMicro)
        put("cost_basis", r.costBasis.name); put("usage_source", r.usageSource); put("unavailable_reason", r.unavailableReason?.let { Redactor.redact(it).take(300) })
    })

    private fun Cursor.longOrNull(i: Int) = if (isNull(i)) null else getLong(i)

    override fun recentUsage(limit: Int, since: Long): List<UsageRecord> = readableDatabase.rawQuery(
        "SELECT id,request_id,started_at,ended_at,provider_id,provider_name,provider_kind,model,conversation_id,meeting_id,task_id,status," +
            "input_tokens,output_tokens,cached_tokens,media_units,currency,cost_micro,cost_basis,usage_source,unavailable_reason,media_unit " +
            "FROM usage_log WHERE started_at>=? ORDER BY id DESC LIMIT $limit", arrayOf(since.toString()),
    ).use { c -> buildList { while (c.moveToNext()) add(UsageRecord(
        c.getLong(0), c.getString(1), c.getLong(2), c.getLong(3), c.getString(4), c.getString(5), c.getString(6), c.getString(7),
        c.getString(8), c.getString(9), c.getString(10), c.getString(11), c.longOrNull(12), c.longOrNull(13), c.longOrNull(14), c.longOrNull(15),
        c.getString(16), c.longOrNull(17), CostBasis.values().firstOrNull { it.name == c.getString(18) } ?: CostBasis.UNAVAILABLE, c.getString(19), c.getString(20), c.getString(21),
    )) } }

    override fun sumCost(currency: String, since: Long, until: Long, providerId: String?, meetingId: String?, taskId: String?): Long {
        val where = StringBuilder("currency=? AND cost_micro IS NOT NULL AND cost_basis IN ('COMPUTED','ACTUAL_PROVIDER','ESTIMATED') AND started_at>=? AND started_at<?")
        val args = mutableListOf(currency, since.toString(), until.toString())
        providerId?.let { where.append(" AND provider_id=?"); args += it }
        meetingId?.let { where.append(" AND meeting_id=?"); args += it }
        taskId?.let { where.append(" AND task_id=?"); args += it }
        return readableDatabase.rawQuery("SELECT COALESCE(SUM(cost_micro),0) FROM usage_log WHERE $where", args.toTypedArray()).use { it.moveToFirst(); it.getLong(0) }
    }

    override fun upsertPrice(p: PriceEntry): Long {
        val cv = ContentValues().apply {
            put("provider_kind", p.providerKind); put("model", p.model); put("currency", p.currency)
            put("input_micro_per_mtok", p.inputMicroPerMTok); put("output_micro_per_mtok", p.outputMicroPerMTok)
            cvLong(this, "cached_micro_per_mtok", p.cachedMicroPerMTok); cvLong(this, "media_micro_per_unit", p.mediaMicroPerUnit); put("effective_from", p.effectiveFrom)
            put("source", p.source); cvLong(this, "verified_at", p.verifiedAt); put("unit", p.unit)
        }
        return if (p.id > 0) { writableDatabase.update("price_catalog", cv, "id=?", arrayOf(p.id.toString())); p.id } else writableDatabase.insertOrThrow("price_catalog", null, cv)
    }
    override fun prices(): List<PriceEntry> = readableDatabase.rawQuery(
        "SELECT id,provider_kind,model,currency,input_micro_per_mtok,output_micro_per_mtok,cached_micro_per_mtok,effective_from,source,verified_at,unit,media_micro_per_unit FROM price_catalog ORDER BY provider_kind,model,effective_from DESC", null,
    ).use { c -> buildList { while (c.moveToNext()) add(PriceEntry(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4), c.getLong(5), c.longOrNull(6), c.getLong(7), c.getString(8), c.longOrNull(9), c.getString(10), c.longOrNull(11))) } }
    override fun deletePrice(id: Long) { writableDatabase.delete("price_catalog", "id=?", arrayOf(id.toString())) }

    override fun upsertBudget(b: Budget): Long {
        val cv = ContentValues().apply { put("scope", b.scope.name); put("scope_key", b.scopeKey); put("currency", b.currency); put("limit_micro", b.limitMicro); put("warn_percent", b.warnPercent) }
        return if (b.id > 0) { writableDatabase.update("budgets", cv, "id=?", arrayOf(b.id.toString())); b.id } else writableDatabase.insertOrThrow("budgets", null, cv)
    }
    override fun budgets(): List<Budget> = readableDatabase.rawQuery("SELECT id,scope,scope_key,currency,limit_micro,warn_percent FROM budgets ORDER BY id", null)
        .use { c -> buildList { while (c.moveToNext()) add(Budget(c.getLong(0), BudgetScope.valueOf(c.getString(1)), c.getString(2), c.getString(3), c.getLong(4), c.getInt(5))) } }
    override fun deleteBudget(id: Long) { writableDatabase.delete("budgets", "id=?", arrayOf(id.toString())) }

    // ---- structured meetings ---------------------------------------------------------------------------
    private fun cvNullable(c: ContentValues, k: String, v: Long?) { if (v == null) c.putNull(k) else c.put(k, v) }
    private fun Cursor.lng(i: Int): Long? = if (isNull(i)) null else getLong(i)

    private fun meetingCv(r: MeetingRecord) = ContentValues().apply {
        put("kind", "STRUCTURED"); put("topic", r.name); put("name", r.name); put("goal", r.goal); put("context", r.context)
        put("created_at", r.createdAt); cvNullable(this, "started_at", r.startedAt); cvNullable(this, "ended_at", r.endedAt)
        put("status", r.status.name); put("manager_id", r.managerId); put("max_rounds", r.maxRounds); put("max_minutes", r.maxMinutes)
        cvNullable(this, "budget_micro", r.budgetMicro); put("budget_currency", r.budgetCurrency)
        put("objections", if (r.objections) 1 else 0); put("summary_enabled", if (r.summaryEnabled) 1 else 0)
        put("stop_reason", r.stopReason); put("summary_json", r.summaryJson); put("rounds_done", r.roundsDone)
        put("error", r.error?.let { Redactor.redact(it).take(300) })
    }

    private val meetingCols = "id,name,goal,context,created_at,started_at,ended_at,status,manager_id,max_rounds,max_minutes,budget_micro,budget_currency,objections,summary_enabled,stop_reason,summary_json,rounds_done,error"
    private fun meetingOf(c: Cursor) = MeetingRecord(
        c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getString(3) ?: "", c.getLong(4), c.lng(5), c.lng(6),
        MeetingStatus.values().firstOrNull { it.name == c.getString(7) } ?: MeetingStatus.FAILED, c.getString(8) ?: "",
        if (c.isNull(9)) 2 else c.getInt(9), if (c.isNull(10)) 15 else c.getInt(10), c.lng(11), c.getString(12),
        c.isNull(13) || c.getInt(13) == 1, c.isNull(14) || c.getInt(14) == 1, c.getString(15), c.getString(16), if (c.isNull(17)) 0 else c.getInt(17), c.getString(18),
    )

    private fun memberCv(m: MeetingMemberRow) = ContentValues().apply {
        put("meeting_id", m.meetingId); put("participant_id", m.participantId); put("provider_id", m.providerId); put("model", m.model)
        put("role", m.role); put("status", m.status); put("ord", m.ord); cvNullable(this, "started_at", m.startedAt); cvNullable(this, "ended_at", m.endedAt)
        put("error", m.error?.let { Redactor.redact(it).take(300) })
    }

    override fun createStructured(rec: MeetingRecord, members: List<MeetingMemberRow>): Long {
        val d = writableDatabase; d.beginTransaction()
        try {
            val id = d.insertOrThrow("meetings", null, meetingCv(rec))
            members.forEach { d.insertOrThrow("meeting_members", null, memberCv(it.copy(meetingId = id))) }
            d.setTransactionSuccessful(); return id
        } finally { d.endTransaction() }
    }
    override fun updateMeeting(rec: MeetingRecord) { writableDatabase.update("meetings", meetingCv(rec), "id=?", arrayOf(rec.id.toString())) }
    override fun getMeeting(id: Long): MeetingRecord? = readableDatabase.rawQuery("SELECT $meetingCols FROM meetings WHERE id=? AND kind='STRUCTURED'", arrayOf(id.toString()))
        .use { if (it.moveToFirst()) meetingOf(it) else null }
    override fun listStructured(limit: Int): List<MeetingRecord> = readableDatabase.rawQuery("SELECT $meetingCols FROM meetings WHERE kind='STRUCTURED' ORDER BY id DESC LIMIT $limit", null)
        .use { c -> buildList { while (c.moveToNext()) add(meetingOf(c)) } }
    override fun members(meetingId: Long): List<MeetingMemberRow> = readableDatabase.rawQuery(
        "SELECT meeting_id,participant_id,provider_id,model,role,status,ord,started_at,ended_at,error FROM meeting_members WHERE meeting_id=? ORDER BY ord", arrayOf(meetingId.toString()),
    ).use { c -> buildList { while (c.moveToNext()) add(MeetingMemberRow(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5), c.getInt(6), c.lng(7), c.lng(8), c.getString(9))) } }
    override fun replaceMembers(meetingId: Long, members: List<MeetingMemberRow>) {
        val d = writableDatabase; d.beginTransaction()
        try {
            d.delete("meeting_members", "meeting_id=?", arrayOf(meetingId.toString()))
            members.forEach { d.insertOrThrow("meeting_members", null, memberCv(it.copy(meetingId = meetingId))) }
            d.setTransactionSuccessful()
        } finally { d.endTransaction() }
    }
    override fun setMemberStatus(meetingId: Long, participantId: String, status: String, error: String?, now: Long) {
        val cv = ContentValues().apply { put("status", status); put("error", error?.let { Redactor.redact(it).take(300) })
            if (status == "THINKING") put("started_at", now); if (status == "DONE" || status == "FAILED" || status == "UNKNOWN") put("ended_at", now) }
        writableDatabase.update("meeting_members", cv, "meeting_id=? AND participant_id=?", arrayOf(meetingId.toString(), participantId))
    }
    override fun deleteMeeting(id: Long) {
        val d = writableDatabase; d.beginTransaction()
        try {
            val a = arrayOf(id.toString())
            d.delete("meeting_calls", "meeting_id=?", a); d.delete("meeting_members", "meeting_id=?", a)
            d.delete("meeting_room_events", "meeting_id=?", a)
            d.delete("messages", "meeting_id=?", a); d.delete("meetings", "id=?", a)
            d.setTransactionSuccessful()
        } finally { d.endTransaction() }
    }
    override fun markInterrupted(): Int {
        val d = writableDatabase; var n = 0; d.beginTransaction()
        try {
            val now = System.currentTimeMillis()
            d.execSQL("UPDATE meeting_calls SET status='OUTCOME_UNKNOWN', ended_at=?, error='app stopped while the request was in flight' WHERE status='PENDING'", arrayOf(now))
            d.rawQuery("SELECT id FROM meetings WHERE kind='STRUCTURED' AND status='RUNNING'", null).use { n = it.count }
            d.execSQL("UPDATE meetings SET status='INTERRUPTED', ended_at=?, stop_reason='APP_STOPPED' WHERE kind='STRUCTURED' AND status='RUNNING'", arrayOf(now))
            d.setTransactionSuccessful()
        } finally { d.endTransaction() }
        return n
    }

    private fun callOf(c: Cursor) = CallRow(c.getLong(0), c.getString(1), c.getInt(2), c.getString(3), c.getString(4),
        CallStatus.values().firstOrNull { it.name == c.getString(5) } ?: CallStatus.OUTCOME_UNKNOWN, c.getString(6), c.getLong(7), c.lng(8), c.getString(9), c.getString(10))
    private val callCols = "meeting_id,call_key,round,kind,participant_id,status,request_id,started_at,ended_at,output,error"
    override fun callRow(meetingId: Long, key: String): CallRow? = readableDatabase.rawQuery("SELECT $callCols FROM meeting_calls WHERE meeting_id=? AND call_key=?", arrayOf(meetingId.toString(), key))
        .use { if (it.moveToFirst()) callOf(it) else null }
    override fun calls(meetingId: Long): List<CallRow> = readableDatabase.rawQuery("SELECT $callCols FROM meeting_calls WHERE meeting_id=? ORDER BY started_at, rowid", arrayOf(meetingId.toString()))
        .use { c -> buildList { while (c.moveToNext()) add(callOf(c)) } }
    /** @return false if the key already has a COMPLETED/PENDING/UNKNOWN row (never overwrite a recorded outcome). */
    override fun beginCall(meetingId: Long, key: String, round: Int, kind: String, participantId: String, requestId: String, now: Long): Boolean {
        val d = writableDatabase
        val existing = callRow(meetingId, key)
        if (existing != null && existing.status != CallStatus.FAILED) return false
        if (existing != null) d.delete("meeting_calls", "meeting_id=? AND call_key=?", arrayOf(meetingId.toString(), key))
        d.insertOrThrow("meeting_calls", null, ContentValues().apply {
            put("meeting_id", meetingId); put("call_key", key); put("round", round); put("kind", kind); put("participant_id", participantId)
            put("status", "PENDING"); put("request_id", requestId); put("started_at", now)
        })
        return true
    }
    override fun completeCall(meetingId: Long, key: String, output: String, now: Long) {
        writableDatabase.execSQL("UPDATE meeting_calls SET status='COMPLETED', ended_at=?, output=?, error=NULL WHERE meeting_id=? AND call_key=? AND status='PENDING'", arrayOf(now, Redactor.redact(output), meetingId, key))
    }
    override fun failCall(meetingId: Long, key: String, error: String, unknown: Boolean, now: Long) {
        writableDatabase.execSQL("UPDATE meeting_calls SET status=?, ended_at=?, error=? WHERE meeting_id=? AND call_key=? AND status='PENDING'",
            arrayOf(if (unknown) "OUTCOME_UNKNOWN" else "FAILED", now, Redactor.redact(error).take(300), meetingId, key))
    }
    override fun resetCall(meetingId: Long, key: String) { writableDatabase.delete("meeting_calls", "meeting_id=? AND call_key=? AND status<>'COMPLETED'", arrayOf(meetingId.toString(), key)) }

    override fun saveMeetingMessage(meetingId: Long, m: Message) = saveMessage(meetingId, m)
    override fun clearMeetingMessages(meetingId: Long) { writableDatabase.delete("messages", "meeting_id=?", arrayOf(meetingId.toString())) }
    override fun loadMeetingMessages(meetingId: Long, limit: Int, offset: Int): List<Message> = readableDatabase.rawQuery(
        "SELECT msg_id,speaker,text,heard,is_system,ts FROM messages WHERE meeting_id=? ORDER BY msg_id LIMIT $limit OFFSET $offset", arrayOf(meetingId.toString()),
    ).use { c -> buildList { while (c.moveToNext()) add(Message(c.getLong(0), c.getString(1) ?: "", c.getString(1) ?: "", c.getString(2) ?: "", c.getString(3), c.getInt(4) == 1, c.getLong(5))) } }
    override fun countMeetingMessages(meetingId: Long): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM messages WHERE meeting_id=?", arrayOf(meetingId.toString())).use { it.moveToFirst(); it.getInt(0) }

    // ---- providers ----------------------------------------------------------------------------------
    private fun provOf(c: Cursor) = ProviderConfig(
        c.getString(0), c.getString(1), c.getString(2), c.getString(3) ?: "", c.getString(4) ?: "", c.getInt(5) == 1,
        c.getString(6), c.getString(7), if (c.isNull(8)) null else c.getLong(8),
    )
    private val provCols = "id,kind,display_name,base_url,model,enabled,last_status,last_error,last_ok_at"

    override fun upsertProvider(c: ProviderConfig) {
        writableDatabase.insertWithOnConflict("providers", null, ContentValues().apply {
            put("id", c.id); put("kind", c.kind); put("display_name", c.displayName); put("base_url", c.baseUrl); put("model", c.model)
            put("enabled", if (c.enabled) 1 else 0); put("last_status", c.lastStatus); put("last_error", c.lastError)
            if (c.lastOkAt != null) put("last_ok_at", c.lastOkAt) else putNull("last_ok_at")
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }
    override fun getProvider(id: String): ProviderConfig? =
        readableDatabase.rawQuery("SELECT $provCols FROM providers WHERE id=?", arrayOf(id)).use { if (it.moveToFirst()) provOf(it) else null }
    override fun listProviders(): List<ProviderConfig> =
        readableDatabase.rawQuery("SELECT $provCols FROM providers ORDER BY rowid", null).use { c -> buildList { while (c.moveToNext()) add(provOf(c)) } }
    override fun deleteProvider(id: String) { writableDatabase.delete("providers", "id=?", arrayOf(id)) }
    override fun updateProviderStatus(id: String, status: String, error: String?, okAt: Long?) {
        writableDatabase.update("providers", ContentValues().apply {
            put("last_status", status); put("last_error", error?.let { Redactor.redact(it).take(300) })
            if (okAt != null) put("last_ok_at", okAt)
        }, "id=?", arrayOf(id))
    }

    // ---- agent tasks --------------------------------------------------------------------------------
    private fun taskRow(c: Cursor) = AgentTask(
        c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getLong(5), c.getLong(6), c.getString(7), c.getString(8),
    )
    private val taskCols = "id,title,status,mode,provider,created_at,updated_at,result,error"

    override fun createAgentTask(title: String, mode: String, provider: String?): Long {
        val now = System.currentTimeMillis()
        return writableDatabase.insert("agent_tasks", null, ContentValues().apply {
            put("title", Redactor.redact(title).take(200)); put("status", TaskStatus.RUNNING.name); put("mode", mode)
            put("provider", provider); put("created_at", now); put("updated_at", now)
        })
    }
    override fun setAgentTaskStatus(id: Long, status: TaskStatus, result: String?, error: String?) {
        writableDatabase.update("agent_tasks", ContentValues().apply {
            put("status", status.name); put("updated_at", System.currentTimeMillis())
            if (result != null) put("result", Redactor.redact(result).take(1000))
            if (error != null) put("error", Redactor.redact(error).take(500))
        }, "id=?", arrayOf(id.toString()))
    }
    override fun addTaskEvent(id: Long, kind: String, detail: String) {
        runCatching {
            writableDatabase.insert("task_events", null, ContentValues().apply {
                put("task_id", id); put("ts", System.currentTimeMillis()); put("kind", kind); put("detail", Redactor.redact(detail).take(300))
            })
        }
    }
    override fun getAgentTask(id: Long): AgentTask? =
        readableDatabase.rawQuery("SELECT $taskCols FROM agent_tasks WHERE id=?", arrayOf(id.toString())).use { if (it.moveToFirst()) taskRow(it) else null }
    override fun listAgentTasks(limit: Int): List<AgentTask> =
        readableDatabase.rawQuery("SELECT $taskCols FROM agent_tasks ORDER BY id DESC LIMIT $limit", null).use { c -> buildList { while (c.moveToNext()) add(taskRow(c)) } }
    override fun taskEvents(id: Long, limit: Int): List<TaskEvent> =
        readableDatabase.rawQuery("SELECT ts,kind,detail FROM task_events WHERE task_id=? ORDER BY id LIMIT $limit", arrayOf(id.toString()))
            .use { c -> buildList { while (c.moveToNext()) add(TaskEvent(c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: "")) } }
    override fun deleteAgentTask(id: Long) {
        writableDatabase.delete("task_events", "task_id=?", arrayOf(id.toString()))
        writableDatabase.delete("agent_tasks", "id=?", arrayOf(id.toString()))
    }
    override fun markRunningAsInterrupted(): Int = writableDatabase.update(
        "agent_tasks", ContentValues().apply { put("status", TaskStatus.INTERRUPTED.name); put("updated_at", System.currentTimeMillis()) },
        "status IN (?,?,?)", arrayOf(TaskStatus.RUNNING.name, TaskStatus.PLANNING.name, TaskStatus.WAITING_PERMISSION.name),
    )

    // ---- backup support ---------------------------------------------------------------------------
    fun exportSnapshot(): BackupSnapshot {
        val db = readableDatabase
        val settings = db.rawQuery("SELECT key,value FROM settings", null).use { c -> buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1) ?: "") } }
        val meetings = db.rawQuery("SELECT id,topic,started_at FROM meetings WHERE kind IS NULL OR kind<>'STRUCTURED' ORDER BY id", null).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val msgs = db.rawQuery("SELECT msg_id,speaker,text,heard,is_system,ts FROM messages WHERE meeting_id=? ORDER BY msg_id", arrayOf(id.toString())).use { m ->
                        buildList { while (m.moveToNext()) add(BackupMessage(m.getLong(0), m.getString(1) ?: "", m.getString(2) ?: "", m.getString(3), m.getInt(4) == 1, m.getLong(5))) }
                    }
                    add(BackupMeeting(c.getString(1) ?: "", c.getLong(2), msgs))
                }
            }
        }
        val allUsage = recentUsage(1_000_000, 0L)
        val structured = listStructured(100000).reversed().map { m ->
            val msgs = db.rawQuery("SELECT msg_id,speaker,text,heard,is_system,ts FROM messages WHERE meeting_id=? ORDER BY msg_id", arrayOf(m.id.toString())).use { c ->
                buildList { while (c.moveToNext()) add(BackupMessage(c.getLong(0), c.getString(1) ?: "", c.getString(2) ?: "", c.getString(3), c.getInt(4) == 1, c.getLong(5))) }
            }
            BackupStructured(m, members(m.id), calls(m.id), msgs, allUsage.filter { it.meetingId == m.id.toString() })
        }
        val work = BackupWork(
            conversations = conversations.list(false, null, null, 100000, 0).plus(conversations.list(true, null, null, 100000, 0)).sortedBy { it.id }.map { c ->
                BackupConversation(c, buildList { var before = Long.MAX_VALUE; while (true) { val page = conversations.last(c.id, 500, before); if (page.isEmpty()) break; addAll(0, page); before = page.first().id } })
            },
            projects = projects.list(true).sortedBy { it.id }.map { p -> BackupProject(p, projects.tasks(p.id), projects.events(p.id, 100000), projects.checkpointSnapshots(p.id)) },
            memories = memory.list(null, true, System.currentTimeMillis(), 1_000_000).reversed(),
            blocks = memory.blocks().map { it.second },
        )
        return BackupSnapshot(
            work = work,
            structured = structured,
            lessons = this.lessons.backupRows(),
            settings = settings,
            memories = listMemories(100000).reversed(),
            notes = db.rawQuery("SELECT id,title,body,created_at FROM notes ORDER BY id", null).use { c -> buildList { while (c.moveToNext()) add(noteOf(c)) } },
            tasks = db.rawQuery("SELECT id,title,due_at,done,created_at FROM tasks ORDER BY id", null).use { c -> buildList { while (c.moveToNext()) add(taskOf(c)) } },
            meetings = meetings,
            chat = db.rawQuery("SELECT role,content,ts FROM chat_messages ORDER BY id", null).use { c -> buildList { while (c.moveToNext()) add(ChatRow(c.getString(0), c.getString(1), c.getLong(2))) } },
        )
    }

    /** Replaces all user data with [s] inside one transaction (logs are not touched). */
    fun importSnapshot(s: BackupSnapshot) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            listOf("settings", "memories", "notes", "tasks", "chat_messages", "meeting_room_events", "messages", "meeting_calls", "meeting_members", "meetings",
                "conv_messages", "conversations", "project_tasks", "project_events", "project_checkpoints", "projects", "memory_blocks").forEach { db.delete(it, null, null) }
            // v1-v3 backups predate lesson backup support; preserve current lessons when restoring them.
            if (s.lessons != null) db.delete("lessons", null, null)
            db.delete("usage_log", "meeting_id IS NOT NULL", null)   // re-created from the backup below; no duplicates
            s.settings.forEach { (k, v) -> db.insert("settings", null, ContentValues().apply { put("key", k); put("value", v) }) }
            if (s.work == null) s.memories.forEach { db.insert("memories", null, ContentValues().apply { put("kind", it.kind); put("content", it.content); put("created_at", it.createdAt) }) }
            s.notes.forEach { db.insert("notes", null, ContentValues().apply { put("title", it.title); put("body", it.body); put("created_at", it.createdAt) }) }
            s.tasks.forEach { t ->
                db.insert("tasks", null, ContentValues().apply {
                    put("title", t.title); if (t.dueAt != null) put("due_at", t.dueAt) else putNull("due_at")
                    put("done", if (t.done) 1 else 0); put("created_at", t.createdAt)
                })
            }
            s.chat.forEach { db.insert("chat_messages", null, ContentValues().apply { put("role", it.role); put("content", it.content); put("ts", it.ts) }) }
            s.meetings.forEach { m ->
                val mid = db.insert("meetings", null, ContentValues().apply { put("topic", m.topic); put("started_at", m.startedAt) })
                m.messages.forEach { x ->
                    db.insert("messages", null, ContentValues().apply {
                        put("meeting_id", mid); put("msg_id", x.msgId); put("speaker", x.speaker); put("text", x.text)
                        put("heard", x.heard); put("is_system", if (x.isSystem) 1 else 0); put("ts", x.ts)
                    })
                }
            }
            val w = s.work
            if (w == null) {
                // v1/v2 backup: the single chat stream becomes one conversation
                if (s.chat.isNotEmpty()) {
                    val cid = db.insertOrThrow("conversations", null, ContentValues().apply { put("title", "من نسخة احتياطية"); put("created_at", s.chat.first().ts); put("updated_at", s.chat.last().ts) })
                    s.chat.forEach { r -> db.insert("conv_messages", null, ContentValues().apply { put("conversation_id", cid); put("role", r.role); put("content", r.content); put("ts", r.ts) }) }
                }
            } else {
                val pmap = HashMap<Long, Long>()
                w.projects.forEach { b ->
                    val p = b.project
                    val nid = db.insertOrThrow("projects", null, ContentValues().apply { put("name", p.name); put("description", p.description); put("goals", p.goals); put("status", p.status); put("summary", p.summary); put("created_at", p.createdAt); put("updated_at", p.updatedAt) })
                    pmap[p.id] = nid
                    b.tasks.forEach { t -> db.insert("project_tasks", null, ContentValues().apply { put("project_id", nid); put("title", t.title); put("status", t.status); put("created_at", t.createdAt) }) }
                    b.events.forEach { e -> db.insert("project_events", null, ContentValues().apply { put("project_id", nid); put("ts", e.ts); put("kind", e.kind); put("detail", e.detail) }) }
                    b.checkpoints.forEach { c -> db.insert("project_checkpoints", null, ContentValues().apply { put("project_id", nid); put("ts", c.ts); put("label", c.label); put("snapshot", c.snapshot) }) }
                }
                w.conversations.forEach { b ->
                    val c = b.conversation
                    val cid = db.insertOrThrow("conversations", null, ContentValues().apply {
                        put("title", c.title); c.projectId?.let { pid -> pmap[pid] }?.let { put("project_id", it) } ?: putNull("project_id")
                        put("archived", if (c.archived) 1 else 0); put("summary", c.summary); put("created_at", c.createdAt); put("updated_at", c.updatedAt)
                    })
                    b.messages.forEach { m -> db.insert("conv_messages", null, ContentValues().apply { put("conversation_id", cid); put("role", m.role); put("content", m.content); put("ts", m.ts) }) }
                }
                w.memories.forEach { m -> db.insert("memories", null, ContentValues().apply {
                    put("kind", m.kind); put("content", m.content); put("created_at", m.createdAt); m.projectId?.let { pid -> pmap[pid] }?.let { put("project_id", it) }
                    put("source", m.source); put("topic", m.topic); m.expiresAt?.let { put("expires_at", it) }; m.updatedAt?.let { put("updated_at", it) } }) }
                w.blocks.forEach { b -> db.insertWithOnConflict("memory_blocks", null, ContentValues().apply { put("pattern", b) }, SQLiteDatabase.CONFLICT_IGNORE) }
            }
            // Rebuild transcript entries for restored backups. Older backup formats contain messages, not event transitions.
            db.execSQL(
                "INSERT OR REPLACE INTO meeting_room_events(meeting_id,seq,ts,kind,participant_id,text,message_id) " +
                    "SELECT meeting_id,msg_id,ts,CASE WHEN is_system=1 THEN 'SYSTEM' WHEN speaker='المدير' THEN 'OWNER' ELSE 'REPLY' END,NULL,text,msg_id FROM messages",
            )
            s.structured.forEach { b ->
                // a backup taken mid-run cannot contain a live meeting: it is restored as INTERRUPTED with unknown in-flight calls
                val rec = if (b.meeting.status == MeetingStatus.RUNNING) b.meeting.copy(status = MeetingStatus.INTERRUPTED, stopReason = "APP_STOPPED") else b.meeting
                val nid = db.insertOrThrow("meetings", null, meetingCv(rec))
                fun remap(x: String) = x.replace("m${b.meeting.id}|", "m$nid|")
                b.members.forEach { db.insertOrThrow("meeting_members", null, memberCv(it.copy(meetingId = nid))) }
                b.calls.forEach { c ->
                    val st = if (c.status == CallStatus.PENDING) CallStatus.OUTCOME_UNKNOWN else c.status
                    db.insertOrThrow("meeting_calls", null, ContentValues().apply {
                        put("meeting_id", nid); put("call_key", c.key); put("round", c.round); put("kind", c.kind); put("participant_id", c.participantId)
                        put("status", st.name); put("request_id", remap(c.requestId)); put("started_at", c.startedAt); cvNullable(this, "ended_at", c.endedAt)
                        put("output", c.output); put("error", c.error)
                    })
                }
                b.messages.forEach { x ->
                    db.insert("messages", null, ContentValues().apply {
                        put("meeting_id", nid); put("msg_id", x.msgId); put("speaker", x.speaker); put("text", x.text)
                        put("heard", x.heard); put("is_system", if (x.isSystem) 1 else 0); put("ts", x.ts)
                    })
                }
                b.usage.forEach { u -> insertUsage(u.copy(requestId = remap(u.requestId), meetingId = nid.toString()), db) }
            }
            s.lessons?.forEach { this.lessons.save(it.lesson, it.createdAt) }
            db.delete("settings", "key IN ('conv.current', 'probe.pid', 'probe.meeting')", null)   // ids were remapped
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
