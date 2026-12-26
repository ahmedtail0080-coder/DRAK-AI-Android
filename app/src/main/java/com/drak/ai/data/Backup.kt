package com.drak.ai.data

import org.json.JSONArray
import org.json.JSONObject
import com.drak.ai.brain.BrainRelease
import com.drak.ai.brain.EvalReport
import com.drak.ai.brain.ReleaseStatus
import com.drak.ai.usage.CostBasis
import com.drak.ai.usage.UsageRecord
import com.drak.ai.learning.Lesson
import com.drak.ai.learning.LessonStage
import java.security.MessageDigest

data class BackupMessage(val msgId: Long, val speaker: String, val text: String, val heard: String?, val isSystem: Boolean, val ts: Long)
data class BackupMeeting(val topic: String, val startedAt: Long, val messages: List<BackupMessage>)

/** A structured meeting with everything needed to restore it: members, ledger (saved replies), messages, usage/cost rows. Ids are remapped on restore. */
data class BackupStructured(val meeting: MeetingRecord, val members: List<MeetingMemberRow>, val calls: List<CallRow>, val messages: List<BackupMessage>, val usage: List<UsageRecord>)

data class BackupConversation(val conversation: Conversation, val messages: List<ConvMessage>)
data class BackupCheckpoint(val ts: Long, val label: String, val snapshot: String)
data class BackupProject(val project: Project, val tasks: List<ProjectTask>, val events: List<ProjectEvent>, val checkpoints: List<BackupCheckpoint>)
/** A reviewed lesson plus its original database timestamp. */
data class BackupLesson(val lesson: Lesson, val createdAt: Long)
/** Brain metadata only; model weight files and credentials are never included in a backup. */
data class BackupBrainRegistry(val releases: List<BrainRelease>, val activationHistory: List<String>)
/** Conversations, projects and layered memory (v3). Ids are remapped on restore. Null in snapshots read from v1/v2 files. */
data class BackupWork(val conversations: List<BackupConversation>, val projects: List<BackupProject>, val memories: List<MemoryEntry>, val blocks: List<String>)

/** Everything a user can back up. API keys are deliberately NOT part of it. */
data class BackupSnapshot(
    val settings: Map<String, String>,
    val memories: List<MemoryItem>,
    val notes: List<Note>,
    val tasks: List<TaskItem>,
    val meetings: List<BackupMeeting>,
    val chat: List<ChatRow>,
    val structured: List<BackupStructured> = emptyList(),
    val work: BackupWork? = null,
    /** Null means an older v1-v3 backup did not contain lessons; restore must preserve current lessons. */
    val lessons: List<BackupLesson>? = null,
    /** Null means a legacy backup has no brain registry; restore preserves the current registry. */
    val brainRegistry: BackupBrainRegistry? = null,
)

class BackupException(message: String) : Exception(message)

/**
 * File format (UTF-8 JSON):
 *   { "format":"drak-backup", "version":1, "createdAt":<ms>, "sha256":"<hex of payload>", "payload":"<json string>" }
 * The hash covers the exact payload string, so any modification is detected on restore.
 */
object BackupCodec {
    const val FORMAT = "drak-backup"
    const val VERSION = 5

    fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    fun encode(s: BackupSnapshot, now: Long = System.currentTimeMillis()): String {
        val payload = JSONObject().apply {
            put("settings", JSONObject().also { o -> s.settings.forEach { (k, v) -> o.put(k, v) } })
            s.brainRegistry?.let { registry ->
                put("brainRegistry", JSONObject().apply {
                    put("releases", JSONArray().also { releasesJson ->
                        registry.releases.forEach { release ->
                            releasesJson.put(JSONObject().apply {
                                put("version", release.version)
                                put("baseModel", release.baseModel)
                                put("license", release.license)
                                put("weightsSha256", release.weightsSha256)
                                put("quantization", release.quantization)
                                put("status", release.status.name)
                                release.eval?.let { report ->
                                    put("evaluation", JSONObject().apply {
                                        put("scores", JSONObject().also { scores -> report.scores.forEach { (suite, score) -> scores.put(suite, score) } })
                                        put("safetyFailures", report.safetyFailures)
                                        put("weightsSha256", report.weightsSha256)
                                        put("datasetSha256", report.datasetSha256)
                                        put("evidenceSha256", report.evidenceSha256)
                                        put("evaluatorVersion", report.evaluatorVersion)
                                        put("evaluatedAt", report.evaluatedAt)
                                    })
                                }
                            })
                        }
                    })
                    put("activationHistory", JSONArray().also { history -> registry.activationHistory.forEach { history.put(it) } })
                })
            }
            put("memories", JSONArray().also { a -> s.memories.forEach { a.put(JSONObject().put("kind", it.kind).put("content", it.content).put("createdAt", it.createdAt)) } })
            put("notes", JSONArray().also { a -> s.notes.forEach { a.put(JSONObject().put("title", it.title).put("body", it.body).put("createdAt", it.createdAt)) } })
            put("tasks", JSONArray().also { a ->
                s.tasks.forEach {
                    a.put(JSONObject().put("title", it.title).put("dueAt", it.dueAt ?: JSONObject.NULL).put("done", it.done).put("createdAt", it.createdAt))
                }
            })
            put("chat", JSONArray().also { a -> s.chat.forEach { a.put(JSONObject().put("role", it.role).put("content", it.content).put("ts", it.ts)) } })
            s.work?.let { put("work", workToJson(it)) }
            put("structured", JSONArray().also { a -> s.structured.forEach { a.put(structuredToJson(it)) } })
            s.lessons?.let { lessons ->
                put("lessons", JSONArray().also { a -> lessons.forEach { b ->
                    val l = b.lesson
                    a.put(JSONObject().put("id", l.id).put("skill", l.skill).put("text", l.text)
                        .put("sourceModel", l.sourceModel).put("context", l.context).put("sensitive", l.sensitive)
                        .put("stage", l.stage.name).putN("rejectReason", l.rejectReason)
                        .put("checks", JSONArray().also { checks -> l.checks.forEach { checks.put(it) } })
                        .put("createdAt", b.createdAt))
                } })
            }
            put("meetings", JSONArray().also { a ->
                s.meetings.forEach { m ->
                    a.put(JSONObject().put("topic", m.topic).put("startedAt", m.startedAt).put("messages", JSONArray().also { ma ->
                        m.messages.forEach { x ->
                            ma.put(JSONObject().put("msgId", x.msgId).put("speaker", x.speaker).put("text", x.text)
                                .put("heard", x.heard ?: JSONObject.NULL).put("isSystem", x.isSystem).put("ts", x.ts))
                        }
                    }))
                }
            })
        }.toString()
        return JSONObject().put("format", FORMAT).put("version", VERSION).put("createdAt", now)
            .put("sha256", sha256(payload)).put("payload", payload).toString()
    }

    private fun JSONObject.putN(k: String, v: Any?): JSONObject = put(k, v ?: JSONObject.NULL)
    private fun JSONObject.strN(k: String) = if (isNull(k)) null else getString(k)
    private fun JSONObject.lngN(k: String) = if (isNull(k)) null else getLong(k)
    private fun <T> JSONObject.list(k: String, f: (JSONObject) -> T): List<T> { val a = optJSONArray(k) ?: return emptyList(); return (0 until a.length()).map { f(a.getJSONObject(it)) } }

    private fun workToJson(w: BackupWork): JSONObject = JSONObject().apply {
        put("conversations", JSONArray().also { a -> w.conversations.forEach { b -> val c = b.conversation
            a.put(JSONObject().put("id", c.id).put("title", c.title).putN("projectId", c.projectId).put("archived", c.archived).putN("summary", c.summary).put("createdAt", c.createdAt).put("updatedAt", c.updatedAt)
                .put("messages", JSONArray().also { ma -> b.messages.forEach { m -> ma.put(JSONObject().put("role", m.role).put("content", m.content).put("ts", m.ts)) } })) } })
        put("projects", JSONArray().also { a -> w.projects.forEach { b -> val p = b.project
            a.put(JSONObject().put("id", p.id).put("name", p.name).put("description", p.description).put("goals", p.goals).put("status", p.status).put("summary", p.summary).put("createdAt", p.createdAt).put("updatedAt", p.updatedAt)
                .put("tasks", JSONArray().also { ta -> b.tasks.forEach { t -> ta.put(JSONObject().put("title", t.title).put("status", t.status).put("createdAt", t.createdAt)) } })
                .put("events", JSONArray().also { ea -> b.events.forEach { e -> ea.put(JSONObject().put("ts", e.ts).put("kind", e.kind).put("detail", e.detail)) } })
                .put("checkpoints", JSONArray().also { ca -> b.checkpoints.forEach { c -> ca.put(JSONObject().put("ts", c.ts).put("label", c.label).put("snapshot", c.snapshot)) } })) } })
        put("memories", JSONArray().also { a -> w.memories.forEach { m -> a.put(JSONObject().put("kind", m.kind).put("content", m.content).put("createdAt", m.createdAt).putN("projectId", m.projectId)
            .putN("source", m.source).putN("topic", m.topic).putN("expiresAt", m.expiresAt).putN("updatedAt", m.updatedAt)) } })
        put("blocks", JSONArray().also { a -> w.blocks.forEach { a.put(it) } })
    }

    private fun workFromJson(o: JSONObject): BackupWork = BackupWork(
        o.list("conversations") { c ->
            val id = c.getLong("id")
            BackupConversation(Conversation(id, c.getString("title"), c.lngN("projectId"), c.getBoolean("archived"), c.strN("summary"), c.getLong("createdAt"), c.getLong("updatedAt")),
                c.list("messages") { ConvMessage(0, id, it.getString("role"), it.getString("content"), it.getLong("ts")) })
        },
        o.list("projects") { p ->
            val id = p.getLong("id")
            BackupProject(Project(id, p.getString("name"), p.getString("description"), p.getString("goals"), p.getString("status"), p.getString("summary"), p.getLong("createdAt"), p.getLong("updatedAt")),
                p.list("tasks") { ProjectTask(0, id, it.getString("title"), it.getString("status"), it.getLong("createdAt")) },
                p.list("events") { ProjectEvent(0, id, it.getLong("ts"), it.getString("kind"), it.getString("detail")) },
                p.list("checkpoints") { BackupCheckpoint(it.getLong("ts"), it.getString("label"), it.getString("snapshot")) })
        },
        o.list("memories") { MemoryEntry(0, it.getString("kind"), it.getString("content"), it.getLong("createdAt"), it.lngN("projectId"), it.strN("source"), it.strN("topic"), it.lngN("expiresAt"), it.lngN("updatedAt")) },
        o.optJSONArray("blocks")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
    )

    private fun structuredToJson(b: BackupStructured): JSONObject {
        val m = b.meeting
        return JSONObject().apply {
            put("meeting", JSONObject().put("id", m.id).put("name", m.name).put("goal", m.goal).put("context", m.context).put("createdAt", m.createdAt)
                .putN("startedAt", m.startedAt).putN("endedAt", m.endedAt).put("status", m.status.name).put("managerId", m.managerId)
                .put("maxRounds", m.maxRounds).put("maxMinutes", m.maxMinutes).putN("budgetMicro", m.budgetMicro).putN("budgetCurrency", m.budgetCurrency)
                .put("objections", m.objections).put("summaryEnabled", m.summaryEnabled).putN("stopReason", m.stopReason).putN("summaryJson", m.summaryJson)
                .put("roundsDone", m.roundsDone).putN("error", m.error))
            put("members", JSONArray().also { a -> b.members.forEach { x -> a.put(JSONObject().put("participantId", x.participantId).put("providerId", x.providerId).put("model", x.model)
                .putN("role", x.role).put("status", x.status).put("ord", x.ord).putN("startedAt", x.startedAt).putN("endedAt", x.endedAt).putN("error", x.error)) } })
            put("calls", JSONArray().also { a -> b.calls.forEach { x -> a.put(JSONObject().put("key", x.key).put("round", x.round).put("kind", x.kind).put("participantId", x.participantId)
                .put("status", x.status.name).put("requestId", x.requestId).put("startedAt", x.startedAt).putN("endedAt", x.endedAt).putN("output", x.output).putN("error", x.error)) } })
            put("messages", JSONArray().also { a -> b.messages.forEach { x -> a.put(JSONObject().put("msgId", x.msgId).put("speaker", x.speaker).put("text", x.text).putN("heard", x.heard).put("isSystem", x.isSystem).put("ts", x.ts)) } })
            put("usage", JSONArray().also { a -> b.usage.forEach { u -> a.put(JSONObject().put("requestId", u.requestId).put("startedAt", u.startedAt).put("endedAt", u.endedAt)
                .put("providerId", u.providerId).put("providerName", u.providerName).put("providerKind", u.providerKind).put("model", u.model)
                .putN("conversationId", u.conversationId).putN("taskId", u.taskId).put("status", u.status).putN("inputTokens", u.inputTokens).putN("outputTokens", u.outputTokens)
                .putN("cachedTokens", u.cachedTokens).putN("mediaUnits", u.mediaUnits).putN("currency", u.currency).putN("costMicro", u.costMicro)
                .put("costBasis", u.costBasis.name).put("usageSource", u.usageSource).putN("unavailableReason", u.unavailableReason)) } })
        }
    }

    private fun structuredFromJson(o: JSONObject): BackupStructured {
        val m = o.getJSONObject("meeting")
        val rec = MeetingRecord(m.getLong("id"), m.getString("name"), m.getString("goal"), m.getString("context"), m.getLong("createdAt"), m.lngN("startedAt"), m.lngN("endedAt"),
            MeetingStatus.values().firstOrNull { it.name == m.getString("status") } ?: MeetingStatus.FAILED, m.getString("managerId"), m.getInt("maxRounds"), m.getInt("maxMinutes"),
            m.lngN("budgetMicro"), m.strN("budgetCurrency"), m.getBoolean("objections"), m.getBoolean("summaryEnabled"), m.strN("stopReason"), m.strN("summaryJson"), m.getInt("roundsDone"), m.strN("error"))
        return BackupStructured(rec,
            o.list("members") { MeetingMemberRow(rec.id, it.getString("participantId"), it.getString("providerId"), it.getString("model"), it.strN("role"), it.getString("status"), it.getInt("ord"), it.lngN("startedAt"), it.lngN("endedAt"), it.strN("error")) },
            o.list("calls") { CallRow(rec.id, it.getString("key"), it.getInt("round"), it.getString("kind"), it.getString("participantId"), CallStatus.values().firstOrNull { s -> s.name == it.getString("status") } ?: CallStatus.OUTCOME_UNKNOWN,
                it.getString("requestId"), it.getLong("startedAt"), it.lngN("endedAt"), it.strN("output"), it.strN("error")) },
            o.list("messages") { BackupMessage(it.getLong("msgId"), it.getString("speaker"), it.getString("text"), it.strN("heard"), it.getBoolean("isSystem"), it.getLong("ts")) },
            o.list("usage") { UsageRecord(0, it.getString("requestId"), it.getLong("startedAt"), it.getLong("endedAt"), it.getString("providerId"), it.getString("providerName"), it.getString("providerKind"), it.getString("model"),
                it.strN("conversationId"), rec.id.toString(), it.strN("taskId"), it.getString("status"), it.lngN("inputTokens"), it.lngN("outputTokens"), it.lngN("cachedTokens"), it.lngN("mediaUnits"),
                it.strN("currency"), it.lngN("costMicro"), CostBasis.values().firstOrNull { c -> c.name == it.getString("costBasis") } ?: CostBasis.UNAVAILABLE, it.getString("usageSource"), it.strN("unavailableReason")) },
        )
    }

    fun decode(text: String): BackupSnapshot {
        val root = try { JSONObject(text) } catch (e: Exception) { throw BackupException("الملف ليس نسخة احتياطية صالحة") }
        if (root.optString("format") != FORMAT) throw BackupException("تنسيق الملف غير معروف")
        val ver = root.optInt("version", -1)
        if (ver < 1 || ver > VERSION) throw BackupException("إصدار النسخة غير مدعوم: $ver")
        val payload = root.optString("payload")
        if (sha256(payload) != root.optString("sha256")) throw BackupException("فشل التحقق من سلامة النسخة (الملف تالف أو معدَّل)")
        val p = try { JSONObject(payload) } catch (e: Exception) { throw BackupException("محتوى النسخة تالف") }
        fun <T> arr(name: String, f: (JSONObject) -> T): List<T> {
            val a = p.optJSONArray(name) ?: return emptyList()
            return (0 until a.length()).map { f(a.getJSONObject(it)) }
        }
        val settings = buildMap { p.optJSONObject("settings")?.let { o -> o.keys().forEach { k -> put(k, o.getString(k)) } } }
        val brainRegistry = p.optJSONObject("brainRegistry")?.let { registryJson ->
            val releases = registryJson.list("releases") { releaseJson ->
                val evaluation = releaseJson.optJSONObject("evaluation")?.let { evalJson ->
                    val scoreJson = evalJson.getJSONObject("scores")
                    val scores = buildMap {
                        val keys = scoreJson.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            put(key, scoreJson.getDouble(key))
                        }
                    }
                    EvalReport(
                        scores = scores,
                        safetyFailures = evalJson.getInt("safetyFailures"),
                        weightsSha256 = evalJson.getString("weightsSha256"),
                        datasetSha256 = evalJson.getString("datasetSha256"),
                        evidenceSha256 = evalJson.getString("evidenceSha256"),
                        evaluatorVersion = evalJson.getString("evaluatorVersion"),
                        evaluatedAt = evalJson.getLong("evaluatedAt"),
                    )
                }
                BrainRelease(
                    version = releaseJson.getString("version"),
                    baseModel = releaseJson.getString("baseModel"),
                    license = releaseJson.getString("license"),
                    weightsSha256 = releaseJson.getString("weightsSha256"),
                    quantization = releaseJson.optString("quantization", "none"),
                    status = ReleaseStatus.values().firstOrNull { it.name == releaseJson.optString("status") } ?: ReleaseStatus.REJECTED,
                    eval = evaluation,
                )
            }
            val historyJson = registryJson.optJSONArray("activationHistory")
            val history = historyJson?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
            BackupBrainRegistry(releases, history)
        }
        return BackupSnapshot(
            settings = settings,
            brainRegistry = brainRegistry,
            memories = arr("memories") { MemoryItem(0, it.getString("kind"), it.getString("content"), it.getLong("createdAt")) },
            notes = arr("notes") { Note(0, it.getString("title"), it.getString("body"), it.getLong("createdAt")) },
            tasks = arr("tasks") { TaskItem(0, it.getString("title"), if (it.isNull("dueAt")) null else it.getLong("dueAt"), it.getBoolean("done"), it.getLong("createdAt")) },
            chat = arr("chat") { ChatRow(it.getString("role"), it.getString("content"), it.getLong("ts")) },
            structured = arr("structured") { structuredFromJson(it) },
            work = p.optJSONObject("work")?.let { workFromJson(it) },
            lessons = if (p.has("lessons")) arr("lessons") { item ->
                val stage = LessonStage.values().firstOrNull { it.name == item.optString("stage") } ?: LessonStage.REJECTED
                val checks = item.optJSONArray("checks")?.let { a -> (0 until a.length()).map { i -> a.getString(i) } } ?: emptyList()
                BackupLesson(
                    Lesson(
                        item.getString("id"), item.getString("skill"), item.getString("text"),
                        item.getString("sourceModel"), item.getString("context"), item.optBoolean("sensitive"),
                        stage, item.strN("rejectReason"), checks,
                    ),
                    item.getLong("createdAt"),
                )
            } else null,
            meetings = arr("meetings") { m ->
                BackupMeeting(m.getString("topic"), m.getLong("startedAt"), m.getJSONArray("messages").let { ma ->
                    (0 until ma.length()).map { i ->
                        val x = ma.getJSONObject(i)
                        BackupMessage(x.getLong("msgId"), x.getString("speaker"), x.getString("text"), if (x.isNull("heard")) null else x.getString("heard"), x.getBoolean("isSystem"), x.getLong("ts"))
                    }
                })
            },
        )
    }
}

class BackupManager(private val db: DrakDb) {
    fun export(): String = BackupCodec.encode(db.exportSnapshot())
    /** Validates first (throws [BackupException]) and only then replaces data. */
    fun restore(text: String) { db.importSnapshot(BackupCodec.decode(text)) }
}
