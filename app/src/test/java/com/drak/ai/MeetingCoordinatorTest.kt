package com.drak.ai

import com.drak.ai.ai.AiProvider
import com.drak.ai.ai.BudgetBlockedException
import com.drak.ai.ai.ToolSession
import com.drak.ai.meeting.*
import com.drak.ai.model.ChatTurn
import com.drak.ai.model.Participant
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** Coordinator logic against SCRIPTED mock providers. Says nothing about real vendors. */
@OptIn(ExperimentalCoroutinesApi::class)
class MeetingCoordinatorTest {
    private class Script(override val id: String, val h: suspend (system: String, turns: List<ChatTurn>, n: Int) -> String) : AiProvider {
        var n = 0; val seen = mutableListOf<Pair<String, List<ChatTurn>>>()
        override suspend fun reply(system: String, turns: List<ChatTurn>, tools: ToolSession?): String { seen += system to turns; return h(system, turns, n++) }
    }
    private class Sink : MeetingSink {
        val said = mutableListOf<Triple<String, String, String>>(); val sys = mutableListOf<String>(); val phases = mutableListOf<Phase>()
        val states = mutableMapOf<String, MemberState>()
        override fun emit(memberId: String, name: String, text: String) { said += Triple(memberId, name, text) }
        override fun system(text: String) { sys += text }
        override fun phase(p: Phase, round: Int) { phases += p }
        override fun member(id: String, s: MemberState) { states[id] = s }
    }

    private fun isPlan(s: String) = s.contains("Plan a structured discussion")
    private fun isCheck(s: String) = s.contains("find real disagreements")
    private fun isSummary(s: String) = s.contains("final summary of a multi-AI meeting")
    private fun mem(p: AiProvider, name: String = p.id, role: MeetingRole? = null) = Member(Participant(p.id, name, p.id), p, role)

    private fun planJson(vararg ids: String, rounds: Int = 2) = """{"analysis":"تحليل","assignments":[${ids.mapIndexed { i, id -> """{"id":"$id","role":"${listOf("RESEARCHER", "ANALYST", "CRITIC", "REVIEWER")[i % 4]}","task":"مهمة $id"}""" }.joinToString()}],"order":[${ids.joinToString { "\"$it\"" }}],"rounds":$rounds}"""
    private val noConflict = """{"conflicts":[],"done":true,"reason":"متفقون"}"""
    private fun summaryJson(vararg ids: String) = """{"opinions":{${ids.joinToString { "\"$it\":\"رأي $it\"" }}},"agreements":["اتفاق"],"disagreements":[{"issue":"سعر","positions":{"${ids[0]}":"غالٍ","${ids.last()}":"مقبول"}}],"evidence":[{"claim":"ادعاء أ","support":"cited","detail":"وثيقة المدير"},{"claim":"ادعاء ب","support":"cited","detail":""},{"claim":"ادعاء ج","support":"opinion","detail":""}],"assumptions":["افتراض"],"unverified":["غير محقق"],"recommendation":"توصية","confidence_note":"حدود"}"""

    private fun coordinatorModel(ids: List<String>, check: String = noConflict, plan: String? = null): suspend (String, List<ChatTurn>, Int) -> String = { s, _, _ ->
        when { isPlan(s) -> plan ?: planJson(*ids.toTypedArray()); isCheck(s) -> check; isSummary(s) -> summaryJson(*ids.toTypedArray()); else -> "رأي المنسق" }
    }

    @Test fun twoParticipantMeetingProducesPlanRoundAndStructuredSummary() = runTest {
        val a = Script("a", coordinatorModel(listOf("a", "b"))); val b = Script("b") { _, _, _ -> "رد b" }
        val sink = Sink()
        val out = MeetingCoordinator(listOf(mem(a), mem(b)), "a", CoordinatorConfig(), sink).run("هدف")
        assertEquals(StopReason.FINISHED, out.stopReason); assertEquals(PlanSource.COORDINATOR_MODEL, out.plan!!.source)
        assertTrue(out.summary!!.structured)
        assertEquals(listOf(Phase.PLANNING, Phase.ROUND, Phase.CONFLICT_CHECK, Phase.SUMMARIZING, Phase.DONE), sink.phases)
        assertTrue(sink.said.any { it.first == "b" && it.third == "رد b" })
        assertTrue(sink.said.last().third.contains("الخلاصة النهائية"))
    }

    @Test fun fourParticipantsGetDistinctRolesAndTasks() = runTest {
        val ids = listOf("a", "b", "c", "d")
        val ps = ids.map { id -> if (id == "a") Script(id, coordinatorModel(ids)) else Script(id) { _, _, _ -> "رد $id" } }
        val out = MeetingCoordinator(ps.map { mem(it) }, "a", CoordinatorConfig(), Sink()).run("g")
        assertEquals(4, out.plan!!.assignments.map { it.role }.toSet().size)
        // each member's system prompt carries its own role and task
        assertTrue(ps[2].seen.first().first.contains(MeetingRole.CRITIC.label)); assertTrue(ps[2].seen.first().first.contains("مهمة c"))
    }

    @Test fun userPinnedRoleBeatsCoordinatorPlan() = runTest {
        val a = Script("a", coordinatorModel(listOf("a", "b"))); val b = Script("b") { _, _, _ -> "x" }
        val out = MeetingCoordinator(listOf(mem(a), mem(b, role = MeetingRole.IMPLEMENTER)), "a", CoordinatorConfig(), Sink()).run("g")
        assertEquals(MeetingRole.IMPLEMENTER, out.plan!!.assignments.first { it.memberId == "b" }.role)
        assertTrue(b.seen.first().first.contains(MeetingRole.IMPLEMENTER.label))
    }

    @Test fun invalidPlanFallsBackVisiblyNotSilently() = runTest {
        val a = Script("a") { s, _, _ -> if (isPlan(s)) "لا أعرف" else if (isCheck(s)) noConflict else if (isSummary(s)) summaryJson("a", "b") else "x" }
        val b = Script("b") { _, _, _ -> "y" }; val sink = Sink()
        val out = MeetingCoordinator(listOf(mem(a), mem(b)), "a", CoordinatorConfig(), sink).run("g")
        assertEquals(PlanSource.FALLBACK, out.plan!!.source)
        assertTrue(sink.sys.any { it.contains("خطة احتياطية") })
    }

    @Test fun failedParticipantIsReportedAndNeverFabricated() = runTest {
        val ids = listOf("a", "b", "c")
        val a = Script("a", coordinatorModel(ids)); val b = Script("b") { _, _, _ -> throw com.drak.ai.ai.AiException("401 bad key", 401) }; val c = Script("c") { _, _, _ -> "رد c" }
        val sink = Sink()
        val out = MeetingCoordinator(listOf(mem(a), mem(b), mem(c)), "a", CoordinatorConfig(), sink).run("g")
        assertTrue(out.failures.containsKey("b")); assertEquals(MemberStatus.FAILED, sink.states["b"]!!.status)
        assertTrue(sink.said.none { it.first == "b" }); assertTrue(sink.sys.any { it.contains("فشل b") && it.contains("لم تُختلق") })
        assertTrue(sink.said.any { it.first == "c" })
    }

    @Test fun timeoutFailsOnlyThatParticipant() = runTest {
        val a = Script("a", coordinatorModel(listOf("a", "b"))); val b = Script("b") { _, _, _ -> delay(10 * 60_000); "late" }
        val out = MeetingCoordinator(listOf(mem(a), mem(b)), "a", CoordinatorConfig(perModelTimeoutMs = 1_000), Sink()).run("g")
        assertTrue(out.failures["b"]!!.contains("مهلة"))
    }

    @Test fun conflictTriggersObjectionRoundThenBoundedStop() = runTest {
        val ids = listOf("a", "b")
        var checks = 0
        val a = Script("a") { s, _, n -> when {
            isPlan(s) -> planJson("a", "b", rounds = 2)
            isCheck(s) -> { checks++; """{"conflicts":[{"between":["a","b"],"issue":"الميزانية"}],"done":false,"reason":""}""" }
            isSummary(s) -> summaryJson("a", "b")
            else -> "موقف a رقم $n مختلف تماما عن السابق ${n * 7} كلمات جديدة$n" } }
        val b = Script("b") { _, _, n -> "اعتراض b رقم $n بحجج مختلفة كليا ${n * 13} نقطة$n" }
        val sink = Sink()
        val out = MeetingCoordinator(listOf(mem(a), mem(b)), "a", CoordinatorConfig(maxRounds = 2), sink).run("g")
        assertEquals(StopReason.MAX_ROUNDS, out.stopReason); assertEquals(2, out.rounds)
        assertTrue(sink.sys.any { it.contains("خلاف: الميزانية") })
        assertEquals("one conflict check per round; objections only after a non-final round", 2, checks)
        assertTrue(sink.phases.contains(Phase.OBJECTIONS))
    }

    @Test fun repeatedAnswersStopTheLoop() = runTest {
        val a = Script("a") { s, _, _ -> when { isPlan(s) -> planJson("a", "b", rounds = 2); isCheck(s) -> """{"conflicts":[{"between":["a","b"],"issue":"x"}],"done":false}"""; isSummary(s) -> summaryJson("a", "b"); else -> "نفس الكلام تماما بلا جديد اطلاقا" } }
        val b = Script("b") { _, _, _ -> "نفس الرد الثابت تماما كل مرة بلا تغيير ابدا" }
        val out = MeetingCoordinator(listOf(mem(a), mem(b)), "a", CoordinatorConfig(maxRounds = 5), Sink()).run("g")
        assertTrue(out.stopReason == StopReason.REPETITION || out.stopReason == StopReason.MAX_ROUNDS)
        assertTrue("bounded", out.rounds <= 3)
    }

    @Test fun cancellationPropagatesAndNoSummaryIsInvented() = runTest {
        val a = Script("a", coordinatorModel(listOf("a", "b"))); val b = Script("b") { _, _, _ -> awaitCancellation() }
        val sink = Sink()
        val job = launch { MeetingCoordinator(listOf(mem(a), mem(b)), "a", CoordinatorConfig(perModelTimeoutMs = 3_600_000), sink).run("g") }
        testScheduler.runCurrent(); job.cancel(); testScheduler.runCurrent()
        assertTrue(job.isCancelled); assertTrue(sink.said.none { it.third.contains("الخلاصة") })
    }

    @Test fun tooFewParticipants() = runTest {
        val a = Script("a") { _, _, _ -> "x" }
        assertEquals(StopReason.NO_PARTICIPANTS, MeetingCoordinator(listOf(mem(a)), "a", CoordinatorConfig(), Sink()).run("g").stopReason)
        assertEquals(StopReason.NO_PARTICIPANTS, MeetingCoordinator(emptyList(), "zzz", CoordinatorConfig(), Sink()).run("g").stopReason)
    }

    @Test fun everyoneFailingEndsCleanly() = runTest {
        val bad = { id: String -> Script(id) { _, _, _ -> throw com.drak.ai.ai.AiException("down", 503) } }
        val out = MeetingCoordinator(listOf(mem(bad("a")), mem(bad("b"))), "a", CoordinatorConfig(), Sink()).run("g")
        assertEquals(StopReason.ALL_FAILED, out.stopReason); assertNull(out.summary)
    }

    @Test fun exhaustedMeetingBudgetStopsBeforeNextRequest() = runTest {
        var calls = 0
        val a = Script("a") { s, t, n -> calls++; coordinatorModel(listOf("a", "b"))(s, t, n) }; val b = Script("b") { _, _, _ -> calls++; "x" }
        val budget = object : MeetingBudget { override fun exhausted() = calls >= 2; override fun remainingText() = "0" }
        val out = MeetingCoordinator(listOf(mem(a), mem(b)), "a", CoordinatorConfig(), Sink(), budget).run("g")
        assertEquals(StopReason.BUDGET, out.stopReason); assertTrue("no further request after exhaustion: $calls", calls <= 3)
    }

    @Test fun providerSideBudgetBlockAlsoStops() = runTest {
        val a = Script("a", coordinatorModel(listOf("a", "b"))); val b = Script("b") { _, _, _ -> throw BudgetBlockedException("الميزانية: حد") }
        val sink = Sink()
        val out = MeetingCoordinator(listOf(mem(a), mem(b)), "a", CoordinatorConfig(), sink).run("g")
        assertEquals(StopReason.BUDGET, out.stopReason)
    }

    @Test fun summaryDoesNotEqualOpinionWithEvidence() = runTest {
        val a = Script("a", coordinatorModel(listOf("a", "b"))); val b = Script("b") { _, _, _ -> "x" }
        val out = MeetingCoordinator(listOf(mem(a), mem(b)), "a", CoordinatorConfig(), Sink()).run("g")
        val ev = out.summary!!.evidence
        assertTrue(ev[0].cited); assertFalse("cited without a named source is downgraded", ev[1].cited); assertFalse(ev[2].cited)
        val text = out.summary!!.render { it }
        assertTrue(text.contains("رأي نموذج بلا مصدر")); assertTrue(text.contains("لم يتحقق DRAK منه")); assertTrue(text.contains("نقاط الخلاف"))
    }

    @Test fun unparsableSummaryIsLabelledUnstructured() = runTest {
        val a = Script("a") { s, _, _ -> if (isPlan(s)) planJson("a", "b") else if (isCheck(s)) noConflict else if (isSummary(s)) "نص حر بلا JSON" else "x" }
        val out = MeetingCoordinator(listOf(mem(a), mem(Script("b") { _, _, _ -> "y" })), "a", CoordinatorConfig(), Sink()).run("g")
        assertFalse(out.summary!!.structured); assertTrue(out.summary!!.render { it }.contains("غير منظّمة"))
    }

    @Test fun meetingsDoNotLeakContextIntoEachOther() = runTest {
        suspend fun meet(secret: String): Script {
            val a = Script("a", coordinatorModel(listOf("a", "b"))); val b = Script("b") { _, _, _ -> "رد $secret" }
            MeetingCoordinator(listOf(mem(a), mem(b)), "a", CoordinatorConfig(), Sink()).run("هدف $secret"); return b
        }
        meet("سر-الاجتماع-الأول"); val second = meet("سر-الثاني")
        assertTrue(second.seen.none { (s, t) -> s.contains("سر-الاجتماع-الأول") || t.any { it.content.contains("سر-الاجتماع-الأول") } })
    }

    @Test fun jsonExtractionToleratesProseFencesAndBracesInStrings() {
        assertEquals("v", JsonExtract.firstObject("هاك:\n```json\n{\"k\":\"v\"}\n```")!!.getString("k"))
        assertEquals("}{", JsonExtract.firstObject("x {\"k\":\"}{\"} y")!!.getString("k"))
        assertNull(JsonExtract.firstObject("no json")); assertNull(JsonExtract.firstObject("{broken"))
        assertEquals("ok", JsonExtract.firstObject("{bad} then {\"k\":\"ok\"}")!!.getString("k"))
    }

    @Test fun connectionDroppedAfterSendIsUnknownNotFailureAndNeedsReview() = runTest {
        val a = Script("a") { _, _, _ -> throw java.io.IOException("connection reset") }; val b = Script("b") { _, _, _ -> "x" }
        val out = MeetingCoordinator(listOf(mem(a), mem(b)), "a", CoordinatorConfig(), Sink()).run("g")
        assertEquals(StopReason.NEEDS_REVIEW, out.stopReason)
    }
}
