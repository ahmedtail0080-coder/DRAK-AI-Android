package com.drak.ai.meeting

import com.drak.ai.ai.AiProvider
import com.drak.ai.ai.BudgetBlockedException
import com.drak.ai.ai.buildTurns
import com.drak.ai.data.CallRow
import com.drak.ai.data.CallStatus
import com.drak.ai.usage.UsageContext
import kotlinx.coroutines.withContext
import com.drak.ai.model.ChatTurn
import com.drak.ai.model.Message
import com.drak.ai.model.Participant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

enum class Phase(val label: String) { IDLE("جاهز"), PLANNING("التخطيط"), ROUND("جولة ردود"), CONFLICT_CHECK("كشف الخلاف"), OBJECTIONS("اعتراضات"), SUMMARIZING("الخلاصة"), DONE("انتهى"), STOPPED("أُوقف") }
enum class MemberStatus { WAITING, THINKING, DONE, FAILED, UNKNOWN, SKIPPED }
data class MemberState(val status: MemberStatus = MemberStatus.WAITING, val note: String? = null)
enum class PlanSource { COORDINATOR_MODEL, FALLBACK }
enum class StopReason(val label: String) {
    FINISHED("أعلن المنسق انتهاء النقاش"), MAX_ROUNDS("بلغ الحد الأقصى للجولات"), REPETITION("تكرار بلا جديد"), BUDGET("الميزانية"),
    ALL_FAILED("فشل كل المشاركين"), NO_PARTICIPANTS("لا مشاركين"),
    NEEDS_REVIEW("نتيجة طلب المنسق غير معروفة: يحتاج مراجعتك قبل الاستكمال"),
}

data class Member(val participant: Participant, val provider: AiProvider, val role: MeetingRole?)
data class Assignment(val memberId: String, val role: MeetingRole, val task: String)
data class Plan(val analysis: String, val assignments: List<Assignment>, val order: List<String>, val rounds: Int, val source: PlanSource, val note: String? = null)
data class Conflict(val between: List<String>, val issue: String)
data class Evidence(val claim: String, val cited: Boolean, val detail: String)
data class Disagreement(val issue: String, val positions: Map<String, String>)
data class Summary(
    val opinions: Map<String, String>, val agreements: List<String>, val disagreements: List<Disagreement>, val evidence: List<Evidence>,
    val assumptions: List<String>, val unverified: List<String>, val recommendation: String, val confidenceNote: String,
    val structured: Boolean, val raw: String? = null,
)
data class Outcome(val stopReason: StopReason, val rounds: Int, val summary: Summary?, val failures: Map<String, String>, val plan: Plan?)

data class CoordinatorConfig(
    val maxRounds: Int = 2,
    val perModelTimeoutMs: Long = 60_000,
    val maxConflictsPerRound: Int = 3,
    val roleInstruction: (MeetingRole) -> String = { it.defaultInstruction },
    val objectionsEnabled: Boolean = true,
    val summaryEnabled: Boolean = true,
    /** Ties every provider call (and its usage rows) to the stored meeting. */
    val meetingId: String? = null,
    val override: (suspend (String) -> Boolean)? = null,
    val onWarning: ((String) -> Unit)? = null,
)

/** Persistent record of provider calls. A COMPLETED call is replayed from storage, never re-sent (no repeated paid requests). */
interface CallLedger {
    fun lookup(key: String): CallRow?
    /** @return false if the key already holds a recorded outcome that must not be overwritten. */
    fun begin(key: String, round: Int, kind: String, participantId: String): Boolean
    fun complete(key: String, output: String)
    fun fail(key: String, error: String, unknown: Boolean)
}

interface MeetingSink {
    fun emit(memberId: String, name: String, text: String)
    fun system(text: String)
    fun phase(p: Phase, round: Int) {}
    fun member(id: String, s: MemberState) {}
}

/** Lets the coordinator see budget limits before sending the next request (null = no meeting budget configured). */
interface MeetingBudget {
    fun exhausted(): Boolean
    fun remainingText(): String?
}

/**
 * Runs a structured meeting: plan -> role-based round -> disagreement detection -> bounded objection rounds -> structured summary.
 * Every model call goes through the member's provider (real vendor, or a metered/mocked one in tests). A failed member is shown as
 * failed; its answer is never fabricated. All loops are bounded: rounds, conflicts per round, timeouts, repetition guard.
 */
class MeetingCoordinator(
    members: List<Member>,
    private val coordinatorId: String,
    private val config: CoordinatorConfig,
    private val sink: MeetingSink,
    private val budget: MeetingBudget? = null,
    private val ledger: CallLedger? = null,
) {
    private val members = members.associateBy { it.participant.id }
    private val ids = AtomicLong(1)
    private val transcript = mutableListOf<Message>()
    private val failures = linkedMapOf<String, String>()
    private val roles = mutableMapOf<String, MeetingRole>()
    private var budgetStop = false
    private class NeedsReview(val why: String) : Exception(why)

    private fun name(id: String) = members[id]?.participant?.displayName ?: id
    private fun alive() = members.keys.filter { it !in failures && it != "" }

    private fun post(id: String, text: String) {
        transcript += Message(ids.getAndIncrement(), id, name(id), text)
        sink.emit(id, name(id), text)
    }

    private sealed class Call {
        data class Ok(val text: String, val replayed: Boolean = false) : Call()
        data class Fail(val why: String, val budget: Boolean = false, val unknown: Boolean = false) : Call()
    }

    private fun isKnownNotSent(e: Exception) = e is java.net.UnknownHostException || e is java.net.ConnectException

    private suspend fun call(id: String, system: String, turns: List<ChatTurn>, key: String, kind: String, round: Int): Call {
        val m = members[id] ?: return Call.Fail("مشارك غير معروف")
        ledger?.lookup(key)?.let { e ->
            when (e.status) {
                CallStatus.COMPLETED -> return Call.Ok(e.output ?: "", replayed = true)
                CallStatus.PENDING, CallStatus.OUTCOME_UNKNOWN ->
                    return Call.Fail("نتيجة الطلب غير معروفة (انقطع بعد الإرسال). لم يُعد DRAK إرساله تلقائيًا لتجنب تكلفة مكررة؛ يمكنك إعادة المحاولة يدويًا.", unknown = true)
                CallStatus.FAILED -> Unit      // the provider answered with a clear error: safe to try again
            }
        }
        if (budget?.exhausted() == true) { budgetStop = true; return Call.Fail("بلغت ميزانية الاجتماع حدها", budget = true) }
        if (ledger?.begin(key, round, kind, id) == false) return Call.Fail("تعذّر تسجيل بداية الطلب (قاعدة البيانات أو سجل التدقيق) فلم يُرسل شيء", unknown = false)
        sink.member(id, MemberState(MemberStatus.THINKING))
        return try {
            val out = withTimeout(config.perModelTimeoutMs) {
                withContext(UsageContext(meetingId = config.meetingId, callKey = key, override = config.override, onWarning = config.onWarning)) { m.provider.reply(system, turns) }
            }.trim()
            if (out.isBlank()) { ledger?.fail(key, "رد فارغ", unknown = false); Call.Fail("رد فارغ") }
            else { ledger?.complete(key, out); Call.Ok(out) }
        } catch (e: TimeoutCancellationException) {
            ledger?.fail(key, "timeout after send", unknown = true)
            // a deadline of the whole meeting is a cancellation of this coroutine, not just this call's timeout
            if (!currentCoroutineContext().isActive) throw e
            Call.Fail("انتهت مهلة ${config.perModelTimeoutMs / 1000}ث (النتيجة غير معروفة)", unknown = true)
        } catch (e: CancellationException) {
            ledger?.fail(key, "cancelled while in flight", unknown = true)
            throw e
        } catch (e: BudgetBlockedException) {
            ledger?.fail(key, e.message ?: "budget", unknown = false)
            budgetStop = true; Call.Fail(e.message ?: "الميزانية", budget = true)
        } catch (e: Exception) {
            val unknown = e !is com.drak.ai.ai.AiException && !isKnownNotSent(e)
            ledger?.fail(key, e.javaClass.simpleName + ": " + (e.message ?: "").take(120), unknown)
            Call.Fail(e.message?.take(160) ?: e.javaClass.simpleName, unknown = unknown)
        }
    }

    private fun fail(id: String, why: String, unknown: Boolean = false) {
        failures[id] = why
        sink.member(id, MemberState(if (unknown) MemberStatus.UNKNOWN else MemberStatus.FAILED, why))
        sink.system((if (unknown) "نتيجة غير معروفة لـ ${name(id)}: " else "فشل ${name(id)}: ") + "$why (لم تُختلق إجابة بديلة)")
    }

    private fun memberSystem(id: String, goal: String, task: String): String {
        val role = roles[id] ?: MeetingRole.ANALYST
        return "You are ${name(id)}, one participant in a structured multi-AI meeting run by a human manager. Your role: ${role.label}. ${config.roleInstruction(role)}\n" +
            "Meeting goal: \"$goal\". Your assignment: $task\n" +
            "Rules: reply in the language of the goal; at most about 120 words; put (رأي) after any claim that is your own judgement and name the source for any claim you rely on; " +
            "you cannot browse the web, so never claim to have checked a source you were not given; say what you could not verify; do not repeat what others said, add something new, agree briefly, or object with a reason."
    }

    private fun others(id: String) = alive().filter { it != id }.map { members.getValue(it).participant }

    private fun transcriptFor(id: String): List<ChatTurn> = buildTurns(members.getValue(id).participant, transcript)

    suspend fun run(goal: String): Outcome = try {
        runInternal(goal)
    } catch (e: NeedsReview) {
        sink.system("توقف الاجتماع: ${StopReason.NEEDS_REVIEW.label} — ${e.why}")
        sink.phase(Phase.STOPPED, 0)
        Outcome(StopReason.NEEDS_REVIEW, 0, null, failures.toMap(), null)
    }

    private suspend fun runInternal(goal: String): Outcome {
        val ids0 = members.keys.toList()
        if (ids0.size < 2 || members.values.none { it.participant.id == coordinatorId }) {
            sink.system("اجتماع المنسق يحتاج منسقًا ومشاركًا آخر على الأقل."); sink.phase(Phase.STOPPED, 0)
            return Outcome(StopReason.NO_PARTICIPANTS, 0, null, emptyMap(), null)
        }
        // user-pinned roles first; the coordinator may only fill the gaps
        members.values.forEach { m -> m.role?.let { roles[m.participant.id] = it } }

        sink.phase(Phase.PLANNING, 0)
        val plan = plan(goal)
        sink.system("خطة المنسق (${if (plan.source == PlanSource.COORDINATOR_MODEL) "من نموذج المنسق" else "خطة احتياطية ثابتة: ${plan.note ?: ""}"}): ${plan.analysis.take(300)}")
        plan.assignments.forEach { sink.system("• ${name(it.memberId)} — ${it.role.label}: ${it.task.take(160)}") }

        var round = 0; var stop = StopReason.MAX_ROUNDS
        val tasks = plan.assignments.associate { it.memberId to it.task }
        val rounds = plan.rounds.coerceIn(1, config.maxRounds)
        while (round < rounds) {
            round++
            sink.phase(Phase.ROUND, round)
            val speakers = plan.order.filter { it in alive() }
            if (speakers.isEmpty()) { stop = StopReason.ALL_FAILED; break }
            var anyOk = false; var repeats = 0; var asked = 0
            for (id in speakers) {
                if (budgetStop) break
                asked++
                val task = if (round == 1) tasks[id] ?: "Give your view on the goal." else "Respond to the others' points so far; add only what is new or correct yourself."
                when (val r = call(id, memberSystem(id, goal, task), withGoal(transcriptFor(id), goal, round), "r$round:$id", "RESPONSE", round)) {
                    is Call.Ok -> {
                        val prior = transcript.filter { it.speakerId == id }.takeLast(3).map { it.text }
                        if (round > 1 && Repetition.isRepeat(r.text, prior)) {
                            repeats++; sink.member(id, MemberState(MemberStatus.DONE, "تكرار"))
                            sink.system("${name(id)} كرّر كلامه فلم يُحتسب رد جديد.")
                        } else { post(id, r.text); anyOk = true; sink.member(id, MemberState(MemberStatus.DONE)) }
                    }
                    is Call.Fail -> fail(id, r.why, r.unknown)
                }
            }
            if (budgetStop) { stop = StopReason.BUDGET; break }
            if (!anyOk) { stop = if (asked > 0 && repeats == asked) StopReason.REPETITION else StopReason.ALL_FAILED; break }

            sink.phase(Phase.CONFLICT_CHECK, round)
            val check = detectConflicts(goal, round)
            if (check == null) {
                sink.system("تعذّر تحليل الخلاف بنموذج المنسق؛ لا يمكن الجزم بوجود اتفاق.")
                if (round >= rounds) stop = StopReason.MAX_ROUNDS
                continue
            }
            if (check.second || check.first.isEmpty()) { stop = StopReason.FINISHED; break }
            if (round >= rounds) { stop = StopReason.MAX_ROUNDS; break }
            sink.phase(Phase.OBJECTIONS, round)
            if (config.objectionsEnabled && !objections(goal, check.first.take(config.maxConflictsPerRound), round)) { stop = if (budgetStop) StopReason.BUDGET else StopReason.REPETITION; break }
            stop = StopReason.MAX_ROUNDS
        }

        sink.phase(Phase.SUMMARIZING, round)
        val summary = if (config.summaryEnabled) summarize(goal, plan) else { sink.system("التلخيص النهائي معطّل في إعدادات الاجتماع."); null }
        summary?.let { post(coordinatorId.takeIf { it in members } ?: members.keys.first(), it.render { id -> name(id) }) }
        budget?.remainingText()?.let { sink.system("الميزانية المتبقية للاجتماع: $it") }
        sink.system("انتهى اجتماع المنسق — السبب: ${stop.label}.")
        sink.phase(Phase.DONE, round)
        return Outcome(stop, round, summary, failures.toMap(), plan)
    }

    private fun withGoal(turns: List<ChatTurn>, goal: String, round: Int): List<ChatTurn> {
        // providers need the conversation to end with a user turn that states what to do now
        val last = turns.last()
        val prompt = if (round == 1) "Meeting goal: $goal\nGive your contribution now." else "Continue: respond to what others said (round $round)."
        return if (last.role == "user") turns.dropLast(1) + ChatTurn("user", last.content + "\n\n" + prompt) else turns + ChatTurn("user", prompt)
    }

    private suspend fun plan(goal: String): Plan {
        val list = members.values.joinToString("\n") { "- id=${it.participant.id} name=${it.participant.displayName}" + (roles[it.participant.id]?.let { r -> " (role fixed by user: ${r.name})" } ?: "") }
        val sys = "You are the meeting coordinator. Plan a structured discussion among the listed participants for the manager's goal. " +
            "Return ONLY a JSON object: {\"analysis\":\"one or two sentences on what is being asked\",\"assignments\":[{\"id\":\"<participant id>\",\"role\":\"RESEARCHER|ANALYST|CRITIC|IMPLEMENTER|REVIEWER|SUMMARIZER|TEACHER|STUDENT\",\"task\":\"specific task\"}],\"order\":[\"<id>\",...],\"rounds\":1or2}. " +
            "Use only the given ids. Keep roles fixed by the user. Include every participant in assignments and order; TEACHER and STUDENT are valid role names for supervised learning meetings."
        val r = call(coordinatorId, sys, listOf(ChatTurn("user", "Goal: $goal\nParticipants:\n$list")), "plan", "PLAN", 0)
        if (r is Call.Fail && r.unknown) throw NeedsReview(r.why)
        val parsed = (r as? Call.Ok)?.let { parsePlan(it.text, goal) }
        if (parsed != null) return parsed
        return fallbackPlan(goal, if (r is Call.Fail) r.why else "ردّ المنسق لم يكن JSON صالحًا")
    }

    private fun parsePlan(text: String, goal: String): Plan? {
        val o = JsonExtract.firstObject(text) ?: return null
        val arr = o.optJSONArray("assignments") ?: return null
        val out = mutableListOf<Assignment>()
        for (i in 0 until arr.length()) {
            val a = arr.optJSONObject(i) ?: continue
            val id = a.optString("id"); if (id !in members) continue
            val role = roles[id] ?: MeetingRole.values().firstOrNull { it.name == a.optString("role").uppercase() && it != MeetingRole.COORDINATOR } ?: continue
            out += Assignment(id, role, a.optString("task").ifBlank { "Contribute from your role." })
            roles[id] = role
        }
        if (out.isEmpty()) return null

        // A planner response is untrusted model output. Even when its JSON is valid, it may omit
        // a participant. Preserve user-pinned roles and add every missing participant so a
        // supervised TEACHER/STUDENT session cannot silently turn into a one-sided lesson.
        val assignedIds = out.map { it.memberId }.toSet()
        members.keys.filter { it !in assignedIds }.forEachIndexed { index, id ->
            val role = roles[id] ?: RoleDefaults.roleFor(out.size + index).also { roles[id] = it }
            out += Assignment(id, role, "Contribute to the goal from your role.")
        }

        val order = JsonExtract.strings(o.optJSONArray("order")).filter { it in members && it != "" }.distinct()
            .let { ord -> ord + out.map { it.memberId }.filter { it !in ord } }.filter { id -> out.any { it.memberId == id } }
        return Plan(o.optString("analysis").ifBlank { goal }, out, order, o.optInt("rounds", 1).coerceIn(1, config.maxRounds), PlanSource.COORDINATOR_MODEL)
    }

    private fun fallbackPlan(goal: String, why: String): Plan {
        var k = 0
        val a = members.keys.map { id ->
            val role = roles[id] ?: RoleDefaults.roleFor(k++).also { roles[id] = it }
            Assignment(id, role, "Contribute to the goal from your role.")
        }
        return Plan(goal, a, a.map { it.memberId }, config.maxRounds, PlanSource.FALLBACK, why)
    }

    /** @return (conflicts, done) or null if the coordinator model could not be used. */
    private suspend fun detectConflicts(goal: String, round: Int): Pair<List<Conflict>, Boolean>? {
        if (coordinatorId in failures) return null
        val sys = "You are the meeting coordinator. Read the discussion and find real disagreements between participants. Return ONLY JSON: " +
            "{\"conflicts\":[{\"between\":[\"<id>\",\"<id>\"],\"issue\":\"what they disagree on\"}],\"done\":true|false,\"reason\":\"why\"}. " +
            "done=true only if positions are clear enough that more discussion will not change the outcome. Participant ids: " + members.keys.joinToString()
        val text = transcript.filter { !it.isSystem }.joinToString("\n") { "[${it.speakerId}] ${it.text}" }
        val r = call(coordinatorId, sys, listOf(ChatTurn("user", "Goal: $goal\nDiscussion:\n$text")), "check$round", "CHECK", round)
        if (r is Call.Fail && r.unknown) throw NeedsReview(r.why)
        val o = (r as? Call.Ok)?.let { JsonExtract.firstObject(it.text) } ?: return null
        val cs = o.optJSONArray("conflicts")
        val list = (0 until (cs?.length() ?: 0)).mapNotNull { i ->
            val c = cs!!.optJSONObject(i) ?: return@mapNotNull null
            val between = JsonExtract.strings(c.optJSONArray("between")).filter { it in members }
            if (between.size < 2 || c.optString("issue").isBlank()) null else Conflict(between, c.optString("issue"))
        }
        return list to o.optBoolean("done", false)
    }

    /** @return false if the discussion should stop (nobody adds anything new, or budget). */
    private suspend fun objections(goal: String, conflicts: List<Conflict>, round: Int): Boolean {
        var fresh = 0
        for ((ci, c) in conflicts.withIndex()) {
            sink.system("خلاف: ${c.issue} (بين ${c.between.joinToString { name(it) }})")
            for (id in c.between.filter { it in alive() }) {
                if (budgetStop) return false
                val task = "The coordinator found this disagreement: \"${c.issue}\" between ${c.between.joinToString { name(it) }}. Give your strongest specific objection or concede the point, at most 80 words."
                when (val r = call(id, memberSystem(id, goal, task), withGoal(transcriptFor(id), goal, 2), "obj$round:$ci:$id", "OBJECTION", round)) {
                    is Call.Ok -> {
                        val prior = transcript.filter { it.speakerId == id }.map { it.text }
                        if (Repetition.isRepeat(r.text, prior)) { sink.system("${name(id)} كرّر موقفه دون جديد.") }
                        else { post(id, r.text); fresh++; sink.member(id, MemberState(MemberStatus.DONE)) }
                    }
                    is Call.Fail -> fail(id, r.why, r.unknown)
                }
            }
        }
        return fresh > 0
    }

    private suspend fun summarize(goal: String, plan: Plan): Summary? {
        val said = transcript.filter { !it.isSystem }
        if (said.isEmpty()) { sink.system("لا ردود لتلخيصها: لم يجب أي مشارك."); return null }
        val learningNote = if (goal.contains("[DRAK_LEARNING_SESSION]")) {
            "This is a supervised teaching session. In the summary, extract the core lesson, the teacher examples, the student teach-back, corrections, remaining knowledge gaps, and safe next exercises. Put only mutually supported points in agreements; preserve disagreements and unverified claims. "
        } else ""
        val sys = learningNote + "You write the final summary of a multi-AI meeting from the transcript ONLY. Invent nothing. Do not give numeric probabilities. " +
            "Separate what participants merely opined from what is supported by a named source. Return ONLY JSON: " +
            "{\"opinions\":{\"<id>\":\"each participant's position\"},\"agreements\":[\"..\"],\"disagreements\":[{\"issue\":\"..\",\"positions\":{\"<id>\":\"..\"}}]," +
            "\"evidence\":[{\"claim\":\"..\",\"support\":\"cited|opinion\",\"detail\":\"source named in the transcript or empty\"}],\"assumptions\":[\"..\"],\"unverified\":[\"..\"]," +
            "\"recommendation\":\"..\",\"confidence_note\":\"plain-language limits of this result\"}. Participant ids: " + members.keys.joinToString()
        val text = said.joinToString("\n") { "[${it.speakerId}] ${it.text}" }
        val order = (listOf(plan.assignments.firstOrNull { it.role == MeetingRole.SUMMARIZER }?.memberId, coordinatorId).filterNotNull() + alive()).distinct().filter { it !in failures }
        for (id in order) {
            when (val r = call(id, sys, listOf(ChatTurn("user", "Goal: $goal\nTranscript:\n$text")), "sum:$id", "SUMMARY", 99)) {
                is Call.Ok -> return parseSummary(r.text)
                is Call.Fail -> { if (r.unknown) throw NeedsReview(r.why); sink.system("تعذّرت الخلاصة عبر ${name(id)}: ${r.why}"); if (r.budget) break }
            }
        }
        sink.system("لا خلاصة منظّمة: تعذّر على كل نموذج إعدادها. الردود الأصلية أعلاه هي النتيجة.")
        return null
    }

    internal fun parseSummary(text: String): Summary {
        val o = JsonExtract.firstObject(text) ?: return Summary(emptyMap(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), "", "", false, text.take(1500))
        val opinions = o.optJSONObject("opinions")?.let { op -> op.keys().asSequence().associateWith { op.optString(it) } } ?: emptyMap()
        val dis = o.optJSONArray("disagreements")?.let { a -> (0 until a.length()).mapNotNull { i ->
            val d = a.optJSONObject(i) ?: return@mapNotNull null
            val pos = d.optJSONObject("positions")?.let { p -> p.keys().asSequence().associateWith { p.optString(it) } } ?: emptyMap()
            Disagreement(d.optString("issue"), pos)
        } } ?: emptyList()
        val ev = o.optJSONArray("evidence")?.let { a -> (0 until a.length()).mapNotNull { i ->
            val e = a.optJSONObject(i) ?: return@mapNotNull null
            val detail = e.optString("detail").trim()
            // a claim only counts as supported if a source is actually named
            Evidence(e.optString("claim"), e.optString("support") == "cited" && detail.isNotEmpty(), detail)
        } } ?: emptyList()
        return Summary(opinions, JsonExtract.strings(o.optJSONArray("agreements")), dis, ev, JsonExtract.strings(o.optJSONArray("assumptions")),
            JsonExtract.strings(o.optJSONArray("unverified")), o.optString("recommendation"), o.optString("confidence_note"), true)
    }
}

fun Summary.render(name: (String) -> String): String {
    if (!structured) return "الخلاصة (غير منظّمة — تعذّر تحليل رد النموذج):\n${raw ?: ""}"
    val sb = StringBuilder("الخلاصة النهائية للمنسق (مبنية على ردود النماذج فقط):\n")
    if (opinions.isNotEmpty()) { sb.append("\nآراء المشاركين:\n"); opinions.forEach { (id, t) -> sb.append("• ${name(id)}: $t\n") } }
    if (agreements.isNotEmpty()) { sb.append("\nنقاط الاتفاق:\n"); agreements.forEach { sb.append("• $it\n") } }
    if (disagreements.isNotEmpty()) {
        sb.append("\nنقاط الخلاف:\n")
        disagreements.forEach { d -> sb.append("• ${d.issue}\n"); d.positions.forEach { (id, t) -> sb.append("   – ${name(id)}: $t\n") } }
    }
    if (evidence.isNotEmpty()) {
        sb.append("\nالأدلة والحجج:\n")
        evidence.forEach { sb.append("• ${it.claim} — " + if (it.cited) "مصدر مذكور: ${it.detail} (لم يتحقق DRAK منه)" else "رأي نموذج بلا مصدر") ; sb.append("\n") }
    }
    if (assumptions.isNotEmpty()) { sb.append("\nافتراضات غير مؤكدة:\n"); assumptions.forEach { sb.append("• $it\n") } }
    if (unverified.isNotEmpty()) { sb.append("\nلم يُتحقق منه:\n"); unverified.forEach { sb.append("• $it\n") } }
    if (recommendation.isNotBlank()) sb.append("\nتوصية المنسق: $recommendation\n")
    if (confidenceNote.isNotBlank()) sb.append("\nحدود النتيجة: $confidenceNote\n")
    sb.append("\nتنبيه: النماذج لا تتصفح الإنترنت ولا يتحقق DRAK من مصادرها؛ القرار النهائي للمدير.")
    return sb.toString()
}

fun Summary.toJson(): JSONObject = JSONObject()
    .put("structured", structured).put("raw", raw ?: JSONObject.NULL)
    .put("opinions", JSONObject(opinions)).put("agreements", org.json.JSONArray(agreements))
    .put("disagreements", org.json.JSONArray(disagreements.map { d -> JSONObject().put("issue", d.issue).put("positions", JSONObject(d.positions)) }))
    .put("evidence", org.json.JSONArray(evidence.map { e -> JSONObject().put("claim", e.claim).put("cited", e.cited).put("detail", e.detail) }))
    .put("assumptions", org.json.JSONArray(assumptions)).put("unverified", org.json.JSONArray(unverified))
    .put("recommendation", recommendation).put("confidence_note", confidenceNote)

fun summaryFromJson(text: String): Summary? = runCatching {
    val o = JSONObject(text)
    fun map(j: JSONObject?) = j?.keys()?.asSequence()?.associateWith { j.optString(it) } ?: emptyMap()
    Summary(
        map(o.optJSONObject("opinions")), JsonExtract.strings(o.optJSONArray("agreements")),
        o.optJSONArray("disagreements")?.let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { d -> Disagreement(d.optString("issue"), map(d.optJSONObject("positions"))) } } } ?: emptyList(),
        o.optJSONArray("evidence")?.let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { e -> Evidence(e.optString("claim"), e.optBoolean("cited"), e.optString("detail")) } } } ?: emptyList(),
        JsonExtract.strings(o.optJSONArray("assumptions")), JsonExtract.strings(o.optJSONArray("unverified")),
        o.optString("recommendation"), o.optString("confidence_note"), o.optBoolean("structured", true), o.optString("raw").takeIf { it.isNotEmpty() && it != "null" },
    )
}.getOrNull()
