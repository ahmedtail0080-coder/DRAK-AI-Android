package com.drak.ai

import com.drak.ai.ai.AiProvider
import com.drak.ai.ai.BudgetBlockedException
import com.drak.ai.ai.MeteredProvider
import com.drak.ai.ai.ToolSession
import com.drak.ai.data.AuditStore
import com.drak.ai.model.ChatTurn
import com.drak.ai.usage.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class UsageTest {
    // ---- in-memory stores -------------------------------------------------------------------------------
    private class Mem : UsageStore, PricingStore, BudgetStore {
        val rows = mutableListOf<UsageRecord>(); val priceList = mutableListOf<PriceEntry>(); val budgetList = mutableListOf<Budget>()
        override fun insertUsage(r: UsageRecord): Long { rows += r.copy(id = rows.size + 1L); return rows.size.toLong() }
        override fun recentUsage(limit: Int, since: Long) = rows.filter { it.startedAt >= since }.reversed().take(limit)
        override fun sumCost(currency: String, since: Long, until: Long, providerId: String?, meetingId: String?, taskId: String?) =
            rows.filter { it.currency == currency && it.costMicro != null && it.costBasis in listOf(CostBasis.COMPUTED, CostBasis.ACTUAL_PROVIDER, CostBasis.ESTIMATED) &&
                it.startedAt >= since && it.startedAt < until && (providerId == null || it.providerId == providerId) &&
                (meetingId == null || it.meetingId == meetingId) && (taskId == null || it.taskId == taskId) }.sumOf { it.costMicro!! }
        override fun upsertPrice(p: PriceEntry): Long { priceList += p; return priceList.size.toLong() }
        override fun prices() = priceList.toList()
        override fun deletePrice(id: Long) {}
        override fun upsertBudget(b: Budget): Long { budgetList += b; return budgetList.size.toLong() }
        override fun budgets() = budgetList.toList()
        override fun deleteBudget(id: Long) {}
    }

    private val utc = ZoneId.of("UTC")
    private val now = ZonedDateTime.of(2026, 12, 16, 10, 0, 0, 0, utc).toInstant().toEpochMilli()   // a Wednesday
    private val call = CallInfo("p1", "OpenAI", "OPENAI", "m1", isLocal = false)
    // 1.00 USD per million tokens, both directions
    private val price = PriceEntry(providerKind = "OPENAI", model = "m1", currency = "USD", inputMicroPerMTok = 1_000_000, outputMicroPerMTok = 1_000_000,
        cachedMicroPerMTok = null, effectiveFrom = 0, source = "test", verifiedAt = 0)

    private fun acc(m: Mem, policy: UnknownCostPolicy = UnknownCostPolicy.BLOCK, at: () -> Long = { now }) = UsageAccountant(m, m, m, at, utc) { policy }
    private fun sample(i: Long, o: Long, c: Long? = null, src: String = "openai.usage") = UsageSample(i, o, c, null, src)

    // ---- parsers ----------------------------------------------------------------------------------------
    @Test fun openAiParsing() {
        val full = UsageParsers.openAi(JSONObject("""{"usage":{"prompt_tokens":10,"completion_tokens":5,"prompt_tokens_details":{"cached_tokens":4}}}"""))
        assertEquals(Triple(10L, 5L, 4L), Triple(full.inputTokens, full.outputTokens, full.cachedTokens))
        val partial = UsageParsers.openAi(JSONObject("""{"usage":{"prompt_tokens":10}}"""))
        assertEquals(10L, partial.inputTokens); assertNull(partial.outputTokens); assertTrue(partial.available)
        val none = UsageParsers.openAi(JSONObject("""{"choices":[]}"""))
        assertFalse(none.available); assertTrue(none.unavailableReason!!.startsWith(USAGE_UNAVAILABLE))
        assertFalse(UsageParsers.openAi(JSONObject("""{"usage":{}}""")).available)
    }
    @Test fun anthropicParsing() {
        val s = UsageParsers.anthropic(JSONObject("""{"usage":{"input_tokens":7,"output_tokens":3,"cache_read_input_tokens":20}}"""))
        assertEquals(7L, s.inputTokens); assertEquals(3L, s.outputTokens); assertEquals(20L, s.cachedTokens)
        assertFalse(UsageParsers.anthropic(JSONObject("{}")).available)
    }
    @Test fun geminiParsingCountsThinkingAsOutput() {
        val s = UsageParsers.gemini(JSONObject("""{"usageMetadata":{"promptTokenCount":9,"candidatesTokenCount":4,"thoughtsTokenCount":6,"cachedContentTokenCount":2}}"""))
        assertEquals(9L, s.inputTokens); assertEquals(10L, s.outputTokens); assertEquals(2L, s.cachedTokens)
        assertFalse(UsageParsers.gemini(JSONObject("""{"candidates":[]}""")).available)
    }

    // ---- cost math --------------------------------------------------------------------------------------
    @Test fun fullUsageExactCost() = assertEquals(3_000L, CostCalculator.costMicro(sample(1000, 2000), price))   // 3000 tokens * 1 USD/M = 0.003 USD
    @Test fun roundingIsHalfUpOncePerRequest() {
        val p = price.copy(inputMicroPerMTok = 500_000, outputMicroPerMTok = 0)
        assertEquals(1L, CostCalculator.costMicro(sample(1, 0), p))      // 0.5 micro -> 1
        assertEquals(0L, CostCalculator.costMicro(sample(0, 0), p))
        assertEquals(1L, CostCalculator.costMicro(sample(2, 0), p.copy(inputMicroPerMTok = 300_000)))   // 0.6 -> 1
        assertEquals(0L, CostCalculator.costMicro(sample(1, 0), p.copy(inputMicroPerMTok = 400_000)))   // 0.4 -> 0
    }
    @Test fun partialUsageGivesNoCost() { assertNull(CostCalculator.costMicro(UsageSample(inputTokens = 5), price)); assertNull(CostCalculator.costMicro(UsageSample(), price)) }
    @Test fun cachedTokensAreCountedPerVendorSemantics() {
        val p = price.copy(inputMicroPerMTok = 1_000_000, outputMicroPerMTok = 0, cachedMicroPerMTok = 100_000)
        // OpenAI: cached is inside prompt tokens: (1000-400)*1.0 + 400*0.1 = 640
        assertEquals(640L, CostCalculator.costMicro(sample(1000, 0, 400), p))
        // Anthropic: cache reads are separate: 1000*1.0 + 400*0.1 = 1040
        assertEquals(1040L, CostCalculator.costMicro(sample(1000, 0, 400, "anthropic.usage"), p))
    }
    @Test fun priceHistoryPicksPriceInForceAtThatTime() {
        val old = price.copy(effectiveFrom = 100, inputMicroPerMTok = 1); val new = price.copy(effectiveFrom = 200, inputMicroPerMTok = 2)
        val l = listOf(old, new)
        assertNull(CostCalculator.priceAt(l, "OPENAI", "m1", 50))
        assertEquals(1L, CostCalculator.priceAt(l, "OPENAI", "m1", 150)!!.inputMicroPerMTok)
        assertEquals(2L, CostCalculator.priceAt(l, "OPENAI", "m1", 250)!!.inputMicroPerMTok)
        assertNull(CostCalculator.priceAt(l, "OPENAI", "other", 250))
    }
    @Test fun formatKeepsCurrencySeparate() { assertEquals("1.5000 USD", CostCalculator.format(1_500_000, "USD")); assertEquals("0.0030 EGP", CostCalculator.format(3000, "EGP")) }

    // ---- media/audio cost ------------------------------------------------------------------------------
    private val audioPrice = PriceEntry(
        providerKind = "OPENAI", model = "gpt-transcribe", currency = "USD",
        inputMicroPerMTok = 0, outputMicroPerMTok = 0, cachedMicroPerMTok = null,
        effectiveFrom = 0, source = "owner-configured", verifiedAt = 0,
        unit = "AUDIO_SECOND", mediaMicroPerUnit = 75,
    )
    private val audioCall = call.copy(model = "gpt-transcribe")
    private fun audioSample(seconds: Long) = UsageSample(
        mediaUnits = seconds, mediaUnit = "AUDIO_SECOND",
        source = "openai.audio.transcriptions.duration_estimate",
    )

    @Test fun audioSecondCostUsesOnlyTheExplicitMediaRate() {
        assertEquals(4_500L, CostCalculator.costMicro(audioSample(60), audioPrice))
        assertEquals(9_000L, CostCalculator.costMicro(audioSample(120), audioPrice))
        assertNull(CostCalculator.costMicro(audioSample(60), audioPrice.copy(mediaMicroPerUnit = null)))
        assertNull(CostCalculator.costMicro(audioSample(60), audioPrice.copy(unit = "TOKENS_1M")))
        assertNull(CostCalculator.costMicro(audioSample(60).copy(mediaUnit = null), audioPrice))
    }

    @Test fun audioBudgetReservesDurationCostBeforeUpload() {
        val m = Mem().apply { priceList += audioPrice; budgetList += Budget(scope = BudgetScope.DAILY, scopeKey = "", currency = "USD", limitMicro = 5_000) }
        val a = acc(m)
        val first = a.precheckMedia(audioCall, 60, "AUDIO_SECOND") as BudgetDecision.Allow
        assertNotNull(first.reservation)
        assertTrue(a.precheckMedia(audioCall, 60, "AUDIO_SECOND") is BudgetDecision.NeedsOverride)
        a.release(first.reservation)
        assertTrue(a.precheckMedia(audioCall, 60, "AUDIO_SECOND") is BudgetDecision.Allow)
    }

    @Test fun audioWithBudgetAndUnknownRateIsBlockedOrAsksPerPolicy() {
        val m = Mem().apply { budgetList += Budget(scope = BudgetScope.DAILY, scopeKey = "", currency = "USD", limitMicro = 50_000) }
        assertTrue(acc(m, UnknownCostPolicy.BLOCK).precheckMedia(audioCall, 60, "AUDIO_SECOND") is BudgetDecision.Block)
        assertTrue(acc(m, UnknownCostPolicy.ASK).precheckMedia(audioCall, 60, "AUDIO_SECOND") is BudgetDecision.NeedsOverride)
    }

    @Test fun audioDurationUsageIsRecordedAsEstimatedAndCountedInBudgetSpend() {
        val m = Mem().apply { priceList += audioPrice }
        acc(m).record(null, audioCall, "audio-1", now, "OK", listOf(audioSample(60)))
        val row = m.rows.single()
        assertEquals(CostBasis.ESTIMATED, row.costBasis)
        assertEquals(4_500L, row.costMicro)
        assertEquals(60L, row.mediaUnits)
        assertEquals("AUDIO_SECOND", row.mediaUnit)
        assertEquals(4_500L, m.sumCost("USD", 0, now + 1, null, null, null))
    }

    @Test fun audioBudgetBlocksWhenEstimatedCostWouldExceedLimit() {
        val m = Mem().apply { priceList += audioPrice; budgetList += Budget(scope = BudgetScope.DAILY, scopeKey = "", currency = "USD", limitMicro = 4_499) }
        assertTrue(acc(m).precheckMedia(audioCall, 60, "AUDIO_SECOND") is BudgetDecision.NeedsOverride)
    }

    // ---- recording --------------------------------------------------------------------------------------
    @Test fun recordsComputedCostWithSourceAndIds() {
        val m = Mem().apply { priceList += price }
        acc(m).record(null, call.copy(meetingId = "7", taskId = "3"), "r1", now - 5, "OK", listOf(sample(1000, 2000)))
        val r = m.rows.single()
        assertEquals(CostBasis.COMPUTED, r.costBasis); assertEquals(3000L, r.costMicro); assertEquals("USD", r.currency)
        assertEquals("openai.usage", r.usageSource); assertEquals("7", r.meetingId); assertEquals("3", r.taskId); assertNull(r.unavailableReason)
    }
    @Test fun usageMissingIsMarkedUnavailableNotGuessed() {
        val m = Mem().apply { priceList += price }
        acc(m).record(null, call, "r", now, "OK", listOf(UsageParsers.openAi(JSONObject("{}"))))
        val r = m.rows.single(); assertNull(r.inputTokens); assertNull(r.costMicro); assertEquals(CostBasis.UNAVAILABLE, r.costBasis)
        assertTrue(r.unavailableReason!!.contains(USAGE_UNAVAILABLE))
    }
    @Test fun modelWithoutPriceKeepsTokensButNoCost() {
        val m = Mem()
        acc(m).record(null, call, "r", now, "OK", listOf(sample(10, 10)))
        val r = m.rows.single(); assertEquals(10L, r.inputTokens); assertNull(r.costMicro); assertTrue(r.unavailableReason!!.startsWith("PRICE_UNAVAILABLE"))
    }
    @Test fun failedRequestIsRecordedWithBillingWarning() {
        val m = Mem().apply { priceList += price }
        acc(m).record(null, call, "r", now, "FAILED", emptyList(), "SocketTimeoutException")
        val r = m.rows.single(); assertEquals("FAILED", r.status); assertNull(r.costMicro)
        assertTrue(r.unavailableReason!!.contains("may still have been billed"))
    }
    @Test fun localServerIsFreeAndNeverBudgeted() {
        val m = Mem().apply { budgetList += Budget(scope = BudgetScope.DAILY, scopeKey = "", currency = "USD", limitMicro = 0) }
        val local = call.copy(isLocal = true)
        assertTrue(acc(m).precheck(local, 100, 100) is BudgetDecision.Allow)
        acc(m).record(null, local, "r", now, "OK", listOf(sample(5, 5)))
        assertEquals(CostBasis.LOCAL_FREE, m.rows.single().costBasis); assertEquals(0L, m.rows.single().costMicro)
    }
    @Test fun toolLoopRecordsOneRowPerHttpResponse() {
        val m = Mem().apply { priceList += price }
        acc(m).record(null, call, "r", now, "OK", listOf(sample(10, 1), sample(20, 2), sample(30, 3)))
        assertEquals(listOf("r#1", "r#2", "r#3"), m.rows.map { it.requestId })
    }
    @Test fun priceChangeAppliesFromItsDateOnly() {
        val m = Mem().apply { priceList += price.copy(inputMicroPerMTok = 1_000_000, outputMicroPerMTok = 0, effectiveFrom = 0); priceList += price.copy(inputMicroPerMTok = 2_000_000, outputMicroPerMTok = 0, effectiveFrom = 1000) }
        acc(m).record(null, call, "a", 500, "OK", listOf(sample(1000, 0)))
        acc(m).record(null, call, "b", 1500, "OK", listOf(sample(1000, 0)))
        assertEquals(1000L, m.rows.first { it.requestId == "a" }.costMicro); assertEquals(2000L, m.rows.first { it.requestId == "b" }.costMicro)
    }

    // ---- budgets ----------------------------------------------------------------------------------------
    private fun spend(m: Mem, micro: Long, at: Long = now, meeting: String? = null, task: String? = null, prov: String = "p1") {
        m.rows += UsageRecord(m.rows.size + 1L, "x${m.rows.size}", at, at, prov, prov, "OPENAI", "m1", null, meeting, task, "OK", 1, 1, null, null, "USD", micro, CostBasis.COMPUTED, "t", null)
    }
    private fun withBudget(scope: BudgetScope, limit: Long, key: String = "", warn: Int = 80) =
        Mem().apply { priceList += price; budgetList += Budget(scope = scope, scopeKey = key, currency = "USD", limitMicro = limit, warnPercent = warn) }

    @Test fun zeroLimitBlocksEveryPaidRequest() = assertTrue(acc(withBudget(BudgetScope.DAILY, 0)).precheck(call, 10, 10) is BudgetDecision.Block)
    @Test fun noBudgetMeansNoGate() = assertTrue(acc(Mem()).precheck(call, 10_000, 600) is BudgetDecision.Allow)

    @Test fun dailyLimitCountsOnlyToday() {
        val m = withBudget(BudgetScope.DAILY, 10_000)
        spend(m, 9_900, at = now - 86_400_000L)   // yesterday: ignored
        assertTrue(acc(m).precheck(call, 300, 100) is BudgetDecision.Allow)
        spend(m, 9_900)                           // today
        assertTrue(acc(m).precheck(call, 300, 100) is BudgetDecision.NeedsOverride)
    }
    @Test fun weeklyAndMonthlyWindows() {
        val a = acc(Mem())
        assertEquals(ZonedDateTime.of(2026, 12, 14, 0, 0, 0, 0, utc).toInstant().toEpochMilli(), a.windowStart(BudgetScope.WEEKLY, now))
        assertEquals(ZonedDateTime.of(2026, 12, 1, 0, 0, 0, 0, utc).toInstant().toEpochMilli(), a.windowStart(BudgetScope.MONTHLY, now))
        val m = withBudget(BudgetScope.MONTHLY, 5_000); spend(m, 4_900, at = ZonedDateTime.of(2026, 12, 2, 0, 0, 0, 0, utc).toInstant().toEpochMilli())
        assertTrue(acc(m).precheck(call, 300, 100) is BudgetDecision.NeedsOverride)
        val w = withBudget(BudgetScope.WEEKLY, 5_000); spend(w, 4_900, at = ZonedDateTime.of(2026, 12, 2, 0, 0, 0, 0, utc).toInstant().toEpochMilli())
        assertTrue("spend before this week's Monday does not count", acc(w).precheck(call, 300, 100) is BudgetDecision.Allow)
    }
    @Test fun warningAtUserThreshold() {
        val m = withBudget(BudgetScope.DAILY, 1_000, warn = 50)   // estimate for (300 chars,100 out) = 200 micro
        spend(m, 400)
        val d = acc(m).precheck(call, 300, 100) as BudgetDecision.Allow
        assertNotNull(d.warning)
        assertNull((acc(withBudget(BudgetScope.DAILY, 1_000_000, warn = 50)).precheck(call, 300, 100) as BudgetDecision.Allow).warning)
    }
    @Test fun meetingBudgetIsPerMeeting() {
        val m = withBudget(BudgetScope.MEETING, 1_000); spend(m, 900, meeting = "A")
        assertTrue(acc(m).precheck(call.copy(meetingId = "A"), 300, 100) is BudgetDecision.NeedsOverride)
        assertTrue(acc(m).precheck(call.copy(meetingId = "B"), 300, 100) is BudgetDecision.Allow)
        assertTrue("outside a meeting the meeting budget does not apply", acc(m).precheck(call, 300, 100) is BudgetDecision.Allow)
    }
    @Test fun taskAndProviderBudgets() {
        val t = withBudget(BudgetScope.TASK, 1_000); spend(t, 900, task = "9")
        assertTrue(acc(t).precheck(call.copy(taskId = "9"), 300, 100) is BudgetDecision.NeedsOverride)
        val p = withBudget(BudgetScope.PROVIDER, 1_000, key = "p1"); spend(p, 900, prov = "p1")
        assertTrue(acc(p).precheck(call, 300, 100) is BudgetDecision.NeedsOverride)
        assertTrue(acc(p).precheck(call.copy(providerId = "p2"), 300, 100) is BudgetDecision.Allow)
    }
    @Test fun unknownPriceFollowsConservativePolicy() {
        fun m() = Mem().apply { budgetList += Budget(scope = BudgetScope.DAILY, scopeKey = "", currency = "USD", limitMicro = 1_000_000) }   // no price entry
        assertTrue(acc(m(), UnknownCostPolicy.BLOCK).precheck(call, 10, 10) is BudgetDecision.Block)
        assertTrue(acc(m(), UnknownCostPolicy.ASK).precheck(call, 10, 10) is BudgetDecision.NeedsOverride)
        assertTrue(acc(m(), UnknownCostPolicy.ALLOW).precheck(call, 10, 10) is BudgetDecision.Allow)
    }
    @Test fun currencyMismatchIsNotSilentlyCompared() {
        val m = Mem().apply { priceList += price.copy(currency = "EUR"); budgetList += Budget(scope = BudgetScope.DAILY, scopeKey = "", currency = "USD", limitMicro = 1_000_000) }
        assertTrue(acc(m).precheck(call, 10, 10) is BudgetDecision.Block)
    }
    @Test fun parallelRequestsCannotAllPassTheSameRemainingBudget() {
        val m = withBudget(BudgetScope.DAILY, 4_000)       // each estimate = 3000/3 + 500 = 1500 micro
        val a = acc(m); val pool = Executors.newFixedThreadPool(5); val go = CountDownLatch(1)
        val results = java.util.Collections.synchronizedList(mutableListOf<BudgetDecision>())
        repeat(5) { pool.execute { go.await(); results += a.precheck(call, 3000, 500) } }
        go.countDown(); pool.shutdown(); assertTrue(pool.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(2, results.count { it is BudgetDecision.Allow }); assertEquals(3, results.count { it is BudgetDecision.NeedsOverride })
    }
    @Test fun releasedReservationFreesTheBudget() {
        val m = withBudget(BudgetScope.DAILY, 2_000); val a = acc(m)
        val first = a.precheck(call, 3000, 500) as BudgetDecision.Allow
        assertTrue(a.precheck(call, 3000, 500) is BudgetDecision.NeedsOverride)
        a.release(first.reservation)
        assertTrue(a.precheck(call, 3000, 500) is BudgetDecision.Allow)
    }

    // ---- MeteredProvider --------------------------------------------------------------------------------
    private class Fake(val usage: UsageSample? = UsageSample(100, 50, null, null, "openai.usage"), val fail: Boolean = false) : AiProvider {
        override val id = "p1"; var calls = 0
        override suspend fun reply(system: String, turns: List<ChatTurn>, tools: ToolSession?): String {
            calls++; usage?.let { UsageReporter.report(it) }
            if (fail) throw java.io.IOException("boom")
            return "ok"
        }
    }
    private class Aud : AuditStore { val l = mutableListOf<String>(); override fun audit(source: String, task: String, tool: String, approval: String, result: String, detail: String): Boolean { l += result; return true } }
    private val turns = listOf(ChatTurn("user", "hi"))

    @Test fun meteredCallRecordsUsageWithMeetingId() = runTest {
        val m = Mem().apply { priceList += price }; val f = Fake()
        val p = MeteredProvider(f, acc(m), { call }, null)
        assertEquals("ok", withContext(UsageContext(meetingId = "5", taskId = "2")) { p.reply("s", turns) })
        val r = m.rows.single(); assertEquals("5", r.meetingId); assertEquals("2", r.taskId); assertEquals(150L, r.costMicro!!)
    }
    @Test fun blockedRequestNeverReachesProviderAndIsAudited() = runTest {
        val m = withBudget(BudgetScope.DAILY, 0); val f = Fake(); val a = Aud()
        val e = runCatching { MeteredProvider(f, acc(m), { call }, a).reply("s", turns) }.exceptionOrNull()
        assertTrue(e is BudgetBlockedException); assertEquals(0, f.calls); assertTrue(a.l.contains("BUDGET_BLOCKED")); assertTrue(m.rows.isEmpty())
    }
    @Test fun overrideRequiresExplicitApprovalAndIsAudited() = runTest {
        val m = withBudget(BudgetScope.DAILY, 100); spend(m, 99); val f = Fake(); val a = Aud()
        val p = MeteredProvider(f, acc(m), { call }, a)
        assertTrue(runCatching { p.reply("s", turns) }.exceptionOrNull() is BudgetBlockedException)          // no way to ask => refused
        assertTrue(runCatching { withContext(UsageContext(override = { false })) { p.reply("s", turns) } }.exceptionOrNull() is BudgetBlockedException)
        assertEquals(0, f.calls)
        assertEquals("ok", withContext(UsageContext(override = { true })) { p.reply("s", turns) })
        assertEquals(1, f.calls); assertTrue(a.l.contains("BUDGET_OVERRIDE"))
    }
    @Test fun failedAndCancelledCallsStillRecorded() = runTest {
        val m = Mem().apply { priceList += price }
        runCatching { MeteredProvider(Fake(usage = null, fail = true), acc(m), { call }, null).reply("s", turns) }
        assertEquals("FAILED", m.rows.single().status); assertNull(m.rows.single().costMicro)
        val slow = object : AiProvider { override val id = "p1"; override suspend fun reply(system: String, turns: List<ChatTurn>, tools: ToolSession?): String { delay(60_000); return "" } }
        val job = launch { MeteredProvider(slow, acc(m), { call }, null).reply("s", turns) }
        testScheduler.runCurrent(); job.cancel(); testScheduler.runCurrent()
        assertEquals("CANCELLED", m.rows.last().status)
    }
    @Test fun twoMeetingsDoNotShareContext() = runTest {
        val m = Mem().apply { priceList += price }; val p = MeteredProvider(Fake(), acc(m), { call }, null)
        withContext(UsageContext(meetingId = "A")) { p.reply("s", turns) }
        withContext(UsageContext(meetingId = "B")) { p.reply("s", turns) }
        assertEquals(listOf("A", "B"), m.rows.map { it.meetingId })
    }
    @Test fun parseMoneyInputExactly() {
        assertEquals(1_500_000L, parseMicro("1.5")); assertEquals(1_500_000L, parseMicro("1,5"))
        assertEquals(0L, parseMicro("0")); assertNull(parseMicro("-1")); assertNull(parseMicro("abc"))
        assertEquals(1L, parseMicro("0.0000005"))
    }
}
