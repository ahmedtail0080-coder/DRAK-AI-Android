package com.drak.ai.meeting

import com.drak.ai.ai.AiProvider
import com.drak.ai.data.*
import com.drak.ai.model.Message
import com.drak.ai.model.Participant
import com.drak.ai.usage.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

data class SetupMember(val providerId: String, val role: MeetingRole?)
data class MeetingSetup(
    val name: String, val goal: String, val context: String, val managerId: String, val members: List<SetupMember>,
    val maxRounds: Int = 2, val maxMinutes: Int = 15, val budgetMicro: Long? = null, val budgetCurrency: String? = null,
    val objections: Boolean = true, val summaryEnabled: Boolean = true,
    val learningSession: Boolean = false,
)

/** What the runner may know about a provider. [usable] = enabled and configured; it does NOT mean the connection was proven. */
data class ProviderView(val id: String, val displayName: String, val model: String, val usable: Boolean, val statusLabel: String)

object MeetingValidator {
    fun validate(s: MeetingSetup, providers: Map<String, ProviderView>): List<String> {
        val e = mutableListOf<String>()
        if (s.goal.isBlank()) e += "الهدف أو السؤال الرئيسي مطلوب"
        if (s.members.size < 2) e += "يلزم مشاركان على الأقل"
        if (s.members.map { it.providerId }.toSet().size != s.members.size) e += "مشارك مكرر"
        if (s.members.none { it.providerId == s.managerId }) e += "المدير يجب أن يكون من المشاركين"
        s.members.forEach { m ->
            val p = providers[m.providerId]
            if (p == null) e += "مزود غير موجود: ${m.providerId}"
            else if (!p.usable) e += "${p.displayName} غير متاح (${p.statusLabel})"
            if (m.role == MeetingRole.COORDINATOR && m.providerId != s.managerId) e += "دور المدير/المنسق لا يُسند إلا للمدير"
        }
        if (s.maxRounds !in 1..5) e += "عدد الجولات بين 1 و5"
        if (s.maxMinutes !in 1..120) e += "وقت الاجتماع بين 1 و120 دقيقة"
        if (s.budgetMicro != null && (s.budgetMicro < 0 || s.budgetCurrency.isNullOrBlank())) e += "الميزانية تحتاج رقمًا غير سالب وعملة"
        if (s.learningSession) {
            if (s.members.size != 2) e += "جلسة تعلّم دحروجة تحتاج نموذجًا متعلّمًا ونموذجًا معلّمًا فقط"
            if (s.budgetMicro == null || s.budgetMicro <= 0 || s.budgetCurrency.isNullOrBlank()) e += "حدد سقف ميزانية موجبًا للجلسة قبل إرسال أي طلبات إلى النماذج"
            val learner = s.members.filter { it.providerId != s.managerId }
            if (learner.size == 1 && learner.single().role != MeetingRole.STUDENT) e += "يجب تعيين النموذج الثاني بدور المتعلّم"
            if (s.managerId.isBlank()) e += "اختر النموذج المعلّم"
        }
        return e
    }
}

data class RunState(
    val meetingId: Long? = null, val running: Boolean = false, val phase: Phase = Phase.IDLE, val round: Int = 0,
    val members: Map<String, MemberState> = emptyMap(), val messages: List<Message> = emptyList(),
    val elapsedMs: Long = 0, val stopReason: String? = null, val pendingOverride: String? = null, val error: String? = null,
)

/**
 * Owns the one running meeting. Runs on an application-level scope (not the Activity), persists everything as it happens,
 * and routes every provider call through the [CallLedger] so a finished call is never sent twice.
 */
class MeetingRunner(
    private val scope: CoroutineScope,
    private val repo: MeetingRepo,
    private val providerFor: (String) -> AiProvider,
    private val providerViews: () -> Map<String, ProviderView>,
    private val audit: AuditStore,
    private val auditHealthy: () -> Boolean,
    private val budgets: BudgetStore?,
    private val accountant: UsageAccountant?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val perModelTimeoutMs: Long = 60_000,
    /** Called once with the finished outcome (never for failed/cancelled meetings). Errors in it never affect the meeting. */
    private val onOutcome: (Long, MeetingRecord, Outcome) -> Unit = { _, _, _ -> },
) {
    private val _state = MutableStateFlow(RunState())
    val state: StateFlow<RunState> = _state.asStateFlow()
    private var job: Job? = null
    private var override: CompletableDeferred<Boolean>? = null
    @Volatile private var userStopped = false

    private fun a(meeting: Long, tool: String, result: String, detail: String = "") =
        audit.audit("meeting", meeting.toString(), tool, "", result, detail)

    // ---- create / edit ------------------------------------------------------------------------------
    fun create(s: MeetingSetup): Result<Long> {
        val errs = MeetingValidator.validate(s, providerViews())
        if (errs.isNotEmpty()) return Result.failure(IllegalArgumentException(errs.joinToString("؛ ")))
        val views = providerViews()
        val rec = MeetingRecord(name = s.name.ifBlank { s.goal.take(40) }, goal = s.goal.trim(), context = LearningMeetingContext.encode(s.context, s.learningSession), createdAt = clock(), managerId = s.managerId,
            maxRounds = s.maxRounds, maxMinutes = s.maxMinutes, budgetMicro = s.budgetMicro, budgetCurrency = s.budgetCurrency, objections = s.objections, summaryEnabled = s.summaryEnabled)
        val rows = s.members.mapIndexed { i, m -> MeetingMemberRow(0, m.providerId, m.providerId, views.getValue(m.providerId).model, (if (s.learningSession) {
                if (m.providerId == s.managerId) MeetingRole.TEACHER else (m.role ?: MeetingRole.STUDENT)
            } else if (m.providerId == s.managerId) MeetingRole.COORDINATOR else m.role)?.name, "WAITING", i) }
        val id = repo.createStructured(rec, rows)
        a(id, "meeting", "MEETING_CREATED", "members=${s.members.size} rounds=${s.maxRounds}")
        return Result.success(id)
    }

    fun update(id: Long, s: MeetingSetup): Result<Unit> {
        val cur = repo.getMeeting(id) ?: return Result.failure(IllegalStateException("الاجتماع غير موجود"))
        if (cur.status != MeetingStatus.CREATED) return Result.failure(IllegalStateException("لا يمكن تعديل اجتماع بدأ"))
        val errs = MeetingValidator.validate(s, providerViews())
        if (errs.isNotEmpty()) return Result.failure(IllegalArgumentException(errs.joinToString("؛ ")))
        val views = providerViews()
        repo.updateMeeting(cur.copy(name = s.name.ifBlank { s.goal.take(40) }, goal = s.goal.trim(), context = LearningMeetingContext.encode(s.context, s.learningSession), managerId = s.managerId, maxRounds = s.maxRounds,
            maxMinutes = s.maxMinutes, budgetMicro = s.budgetMicro, budgetCurrency = s.budgetCurrency, objections = s.objections, summaryEnabled = s.summaryEnabled))
        repo.replaceMembers(id, s.members.mapIndexed { i, m -> MeetingMemberRow(id, m.providerId, m.providerId, views.getValue(m.providerId).model, (if (s.learningSession) {
                if (m.providerId == s.managerId) MeetingRole.TEACHER else (m.role ?: MeetingRole.STUDENT)
            } else if (m.providerId == s.managerId) MeetingRole.COORDINATOR else m.role)?.name, "WAITING", i) })
        a(id, "meeting", "MEETING_SETTINGS_CHANGED", "members=${s.members.size} rounds=${s.maxRounds}")
        return Result.success(Unit)
    }

    fun delete(id: Long): Result<Unit> {
        if (_state.value.running && _state.value.meetingId == id) return Result.failure(IllegalStateException("أوقف الاجتماع أولًا"))
        a(id, "meeting", "MEETING_DELETED")
        repo.deleteMeeting(id); return Result.success(Unit)
    }

    /** Manual retry of a call whose outcome is unknown. The UI must warn that this can repeat a paid request. */
    fun retryUnknown(id: Long, key: String): Result<Unit> {
        val row = repo.callRow(id, key) ?: return Result.failure(IllegalStateException("لا طلب بهذا المفتاح"))
        if (row.status == CallStatus.COMPLETED) return Result.failure(IllegalStateException("الطلب مكتمل ومحفوظ: لا يُعاد"))
        a(id, key, "MEETING_CALL_RETRY", "previous=${row.status}")
        repo.resetCall(id, key); return Result.success(Unit)
    }

    // ---- run ---------------------------------------------------------------------------------------
    fun start(id: Long): Result<Unit> = launch(id, resume = false)
    fun resume(id: Long): Result<Unit> = launch(id, resume = true)

    fun stop() {
        val id = _state.value.meetingId ?: return
        if (!_state.value.running) return
        userStopped = true
        a(id, "meeting", "MEETING_STOPPED", "by user")
        override?.complete(false)
        job?.cancel()
    }

    fun decideOverride(allow: Boolean) { override?.complete(allow) }

    private fun launch(id: Long, resume: Boolean): Result<Unit> {
        if (_state.value.running) return Result.failure(IllegalStateException("اجتماع آخر يعمل الآن"))
        val rec = repo.getMeeting(id) ?: return Result.failure(IllegalStateException("الاجتماع غير موجود"))
        val okStatus = if (resume) rec.status in listOf(MeetingStatus.INTERRUPTED, MeetingStatus.STOPPED, MeetingStatus.FAILED) else rec.status == MeetingStatus.CREATED
        if (!okStatus) return Result.failure(IllegalStateException("حالة الاجتماع (${rec.status.label}) لا تسمح بـ" + if (resume) "الاستعادة" else "البدء"))
        if (!auditHealthy()) return Result.failure(IllegalStateException("سجل التدقيق متعطّل (AUDIT_DEGRADED): لا تُشغَّل اجتماعات تُرسل طلبات مدفوعة قبل إصلاحه"))
        val views = providerViews()
        val rows = repo.members(id)
        val bad = rows.firstOrNull { views[it.providerId]?.usable != true }
        if (bad != null) return Result.failure(IllegalStateException("${views[bad.providerId]?.displayName ?: bad.providerId} لم يعد متاحًا"))
        if (!a(id, "meeting", if (resume) "MEETING_RESUMED" else "MEETING_STARTED", "rounds=${rec.maxRounds}")) return Result.failure(IllegalStateException("تعذّر تسجيل بدء الاجتماع في سجل التدقيق"))

        userStopped = false
        val started = clock()
        repo.updateMeeting(rec.copy(status = MeetingStatus.RUNNING, startedAt = rec.startedAt ?: started, endedAt = null, stopReason = null, error = null))
        applyBudget(rec)
        repo.clearMeetingMessages(id)          // the transcript is rebuilt from the call ledger; nothing paid is lost or re-sent
        _state.value = RunState(meetingId = id, running = true, phase = Phase.PLANNING, members = rows.associate { it.participantId to MemberState() })
        job = scope.launch(Dispatchers.Default, start = CoroutineStart.ATOMIC) { runMeeting(id, rec, rows, views, started) }
        return Result.success(Unit)
    }

    private fun applyBudget(rec: MeetingRecord) {
        val b = budgets ?: return
        val key = rec.id.toString()
        b.budgets().filter { it.scope == BudgetScope.MEETING && it.scopeKey == key }.forEach { b.deleteBudget(it.id) }
        if (rec.budgetMicro != null && !rec.budgetCurrency.isNullOrBlank()) b.upsertBudget(Budget(scope = BudgetScope.MEETING, scopeKey = key, currency = rec.budgetCurrency, limitMicro = rec.budgetMicro))
    }

    private suspend fun runMeeting(id: Long, rec: MeetingRecord, rows: List<MeetingMemberRow>, views: Map<String, ProviderView>, startedAt: Long) {
        val ids = AtomicLong(1)
        val names = rows.associate { it.participantId to (views[it.providerId]?.displayName ?: it.providerId) }
        fun push(m: Message) {
            runCatching { repo.saveMeetingMessage(id, m) }.onFailure { a(id, "meeting", "MESSAGE_SAVE_FAILED", it.javaClass.simpleName) }
            _state.value = _state.value.let { s -> s.copy(messages = (s.messages + m).takeLast(300)) }
        }
        val sink = object : MeetingSink {
            override fun emit(memberId: String, name: String, text: String) = push(Message(ids.getAndIncrement(), memberId, name, text))
            override fun system(text: String) = push(Message(ids.getAndIncrement(), "system", "النظام", text, isSystem = true))
            override fun phase(p: Phase, round: Int) { _state.value = _state.value.copy(phase = p, round = round) }
            override fun member(id2: String, s: MemberState) {
                runCatching { repo.setMemberStatus(id, id2, s.status.name, s.note, clock()) }
                _state.value = _state.value.copy(members = _state.value.members + (id2 to s))
            }
        }
        val ledger = object : CallLedger {
            override fun lookup(key: String) = repo.callRow(id, key)
            override fun begin(key: String, round: Int, kind: String, participantId: String): Boolean {
                if (!a(id, key, "CALL_STARTED", "kind=$kind participant=$participantId")) return false
                return repo.beginCall(id, key, round, kind, participantId, "m$id|$key", clock())
            }
            override fun complete(key: String, output: String) { repo.completeCall(id, key, output, clock()); a(id, key, "CALL_COMPLETED") }
            override fun fail(key: String, error: String, unknown: Boolean) { repo.failCall(id, key, error, unknown, clock()); a(id, key, if (unknown) "CALL_OUTCOME_UNKNOWN" else "CALL_FAILED", error.take(100)) }
        }
        val members = rows.map { r ->
            Member(Participant(r.participantId, names.getValue(r.participantId), r.providerId), providerFor(r.providerId),
                r.role?.let { n -> MeetingRole.values().firstOrNull { it.name == n } }?.takeIf { it != MeetingRole.COORDINATOR })
        }
        val cfg = CoordinatorConfig(
            maxRounds = rec.maxRounds, perModelTimeoutMs = perModelTimeoutMs, objectionsEnabled = rec.objections, summaryEnabled = rec.summaryEnabled, meetingId = id.toString(),
            override = { reason -> askOverride(reason) }, onWarning = { w -> sink.system("تنبيه ميزانية: $w") },
        )
        val budgetView = accountant?.let { acc ->
            object : MeetingBudget {
                override fun exhausted() = acc.remaining(id.toString()).any { it.second <= 0 }
                override fun remainingText() = acc.remaining(id.toString()).minByOrNull { it.second }?.let { CostCalculator.format(it.second.coerceAtLeast(0), it.first.currency) }
            }
        }
        val ticker = scope.launch { while (isActive) { delay(1000); _state.value = _state.value.copy(elapsedMs = clock() - startedAt) } }
        var status = MeetingStatus.COMPLETED; var reason: String? = null; var summary: String? = null; var error: String? = null
        try {
            val learningSession = LearningMeetingContext.isLearning(rec.context)
            val sessionInstruction = if (learningSession) {
                "[DRAK_LEARNING_SESSION]\nThis is a supervised DRAK learning session. The TEACHER must teach the topic step by step with examples and short checks. The STUDENT is Dahrooga trainee: ask questions, explain the lesson back, solve a fresh example, identify gaps and accept corrections. Produce reviewable learning notes; never claim model-weight training.\n"
            } else ""
            val cleanContext = LearningMeetingContext.visible(rec.context)
            val goal = rec.goal + sessionInstruction + if (cleanContext.isNotBlank()) "\nContext from the manager: $cleanContext" else ""
            val runCfg = if (learningSession) cfg.copy(roleInstruction = { role ->
                when (role) {
                    MeetingRole.TEACHER -> "Teach in clear Egyptian or Modern Standard Arabic as appropriate. Use a short lesson, concrete examples, ask the student to explain it back, correct errors, and label unverified claims."
                    MeetingRole.STUDENT -> "You are Dahrooga in the learner seat. Ask questions, restate what you understood, try a new example, accept correction, and end with specific remaining gaps. Do not claim your weights changed."
                    else -> role.defaultInstruction
                }
            }) else cfg
            val outcome = withTimeout(rec.maxMinutes * 60_000L) { MeetingCoordinator(members, rec.managerId, runCfg, sink, budgetView, ledger).run(goal) }
            summary = outcome.summary?.toJson()?.toString()
            runCatching { onOutcome(id, rec, outcome) }
            reason = outcome.stopReason.name
            status = when (outcome.stopReason) {
                StopReason.NEEDS_REVIEW -> MeetingStatus.INTERRUPTED
                StopReason.ALL_FAILED, StopReason.NO_PARTICIPANTS -> MeetingStatus.FAILED
                StopReason.BUDGET -> MeetingStatus.STOPPED
                else -> MeetingStatus.COMPLETED
            }
            // a paid call whose outcome is unknown is never silently "completed": the user must review it
            if (status == MeetingStatus.COMPLETED && repo.calls(id).any { it.status == CallStatus.OUTCOME_UNKNOWN }) {
                status = MeetingStatus.INTERRUPTED; reason = StopReason.NEEDS_REVIEW.name
            }
        } catch (e: TimeoutCancellationException) {
            status = MeetingStatus.STOPPED; reason = "TIME_LIMIT"; sink.system("توقف الاجتماع: بلغ حد الوقت (${rec.maxMinutes} دقيقة).")
        } catch (e: CancellationException) {
            status = MeetingStatus.STOPPED; reason = if (userStopped) "USER_STOPPED" else "CANCELLED"
            withContext(NonCancellable) { finish(id, rec, status, reason, summary, error, ticker, startedAt) }
            throw e
        } catch (e: Exception) {
            status = MeetingStatus.FAILED; reason = "ERROR"; error = e.javaClass.simpleName + ": " + (e.message ?: "").take(160)
            sink.system("فشل الاجتماع: $error")
        }
        finish(id, rec, status, reason, summary, error, ticker, startedAt)
    }

    private fun finish(id: Long, rec: MeetingRecord, status: MeetingStatus, reason: String?, summary: String?, error: String?, ticker: Job, startedAt: Long) {
        ticker.cancel()
        val rounds = repo.calls(id).filter { it.kind == "RESPONSE" && it.status == CallStatus.COMPLETED }.map { it.round }.distinct().size
        val cur = repo.getMeeting(id) ?: rec
        repo.updateMeeting(cur.copy(status = status, endedAt = clock(), stopReason = reason, summaryJson = summary ?: cur.summaryJson, roundsDone = rounds, error = error))
        a(id, "meeting", "MEETING_FINISHED", "status=${status.name} reason=$reason rounds=$rounds")
        _state.value = _state.value.copy(running = false, phase = if (status == MeetingStatus.COMPLETED) Phase.DONE else Phase.STOPPED, stopReason = reason, error = error, pendingOverride = null, elapsedMs = clock() - startedAt)
    }

    private suspend fun askOverride(reason: String): Boolean {
        val d = CompletableDeferred<Boolean>(); override = d
        _state.value = _state.value.copy(pendingOverride = reason)
        return try { d.await() } finally { override = null; _state.value = _state.value.copy(pendingOverride = null) }
    }
}
