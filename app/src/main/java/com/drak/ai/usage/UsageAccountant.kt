package com.drak.ai.usage

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.UUID

sealed class BudgetDecision {
    /** Request may go. [warning] is shown to the user if a warn threshold was crossed. [reservation] must be passed to record/release. */
    data class Allow(val reservation: String, val warning: String? = null) : BudgetDecision()
    /** Over a limit (or cost unknowable under the conservative policy): stop unless the user explicitly approves. */
    data class NeedsOverride(val reason: String) : BudgetDecision()
    data class Block(val reason: String) : BudgetDecision()
}

data class CallInfo(
    val providerId: String, val providerName: String, val providerKind: String, val model: String,
    val isLocal: Boolean, val conversationId: String? = null, val meetingId: String? = null, val taskId: String? = null,
)

/** What to do when a budget exists but the cost of the next request cannot be known. */
enum class UnknownCostPolicy { BLOCK, ASK, ALLOW }

/**
 * Records usage and enforces user budgets. Pure Kotlin over the store interfaces, so every rule is unit-testable.
 *
 * Honest limits: the provider reports real usage only AFTER a call, so before a call we use an estimate
 * (characters/3 for input, the requested max output) and keep an in-memory reservation so that parallel requests
 * cannot all pass the same remaining budget. Tool-loop steps after the first are not pre-checked individually; a
 * provider can still bill more than estimated. Budgets reduce, but cannot absolutely prevent, overspend.
 */
class UsageAccountant(
    private val usage: UsageStore,
    private val pricing: PricingStore,
    private val budgets: BudgetStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val unknownPolicy: () -> UnknownCostPolicy = { UnknownCostPolicy.BLOCK },
) {
    private data class Reservation(val call: CallInfo, val currency: String, val micro: Long)
    private val reserved = HashMap<String, Reservation>()

    fun windowStart(scope: BudgetScope, now: Long = clock()): Long {
        val d = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val start = when (scope) {
            BudgetScope.DAILY -> d
            BudgetScope.WEEKLY -> d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            BudgetScope.MONTHLY -> d.withDayOfMonth(1)
            else -> return 0L
        }
        return start.atStartOfDay(zone).toInstant().toEpochMilli()
    }

    private fun reservedFor(currency: String, scope: BudgetScope, b: Budget, call: CallInfo): Long = reserved.values.filter { r ->
        r.currency == currency && when (scope) {
            BudgetScope.MEETING -> r.call.meetingId != null && r.call.meetingId == call.meetingId
            BudgetScope.TASK -> r.call.taskId != null && r.call.taskId == call.taskId
            BudgetScope.PROVIDER -> r.call.providerId == (b.scopeKey.ifBlank { call.providerId })
            else -> true
        }
    }.sumOf { it.micro }

    private fun applies(b: Budget, c: CallInfo): Boolean = when (b.scope) {
        BudgetScope.MEETING -> c.meetingId != null && (b.scopeKey.isBlank() || b.scopeKey == c.meetingId)
        BudgetScope.TASK -> c.taskId != null && (b.scopeKey.isBlank() || b.scopeKey == c.taskId)
        BudgetScope.PROVIDER -> b.scopeKey.isBlank() || b.scopeKey == c.providerId
        else -> true
    }

    private fun spent(b: Budget, c: CallInfo, now: Long): Long = when (b.scope) {
        BudgetScope.DAILY, BudgetScope.WEEKLY, BudgetScope.MONTHLY -> usage.sumCost(b.currency, windowStart(b.scope, now), Long.MAX_VALUE)
        BudgetScope.MEETING -> usage.sumCost(b.currency, 0, Long.MAX_VALUE, meetingId = c.meetingId)
        BudgetScope.TASK -> usage.sumCost(b.currency, 0, Long.MAX_VALUE, taskId = c.taskId)
        BudgetScope.PROVIDER -> usage.sumCost(b.currency, 0, Long.MAX_VALUE, providerId = if (b.scopeKey.isBlank()) c.providerId else b.scopeKey)
    }

    /** Remaining headroom of every budget that applies to a meeting (window/meeting scopes), reservations included. */
    @Synchronized fun remaining(meetingId: String?): List<Pair<Budget, Long>> {
        val call = CallInfo("", "", "", "", false, meetingId = meetingId)
        val now = clock()
        return budgets.budgets().filter { it.scope != BudgetScope.PROVIDER && it.scope != BudgetScope.TASK && applies(it, call) }
            .map { it to it.limitMicro - spent(it, call, now) - reservedFor(it.currency, it.scope, it, call) }
    }

    /** Estimated money currently reserved by in-flight requests of a meeting, per currency (an estimate, not a charge). */
    @Synchronized fun reservedFor(meetingId: String): Map<String, Long> =
        reserved.values.filter { it.call.meetingId == meetingId && it.currency.isNotEmpty() }.groupBy { it.currency }.mapValues { e -> e.value.sumOf { it.micro } }

    /** Estimated cost from a media quantity with an explicit unit. */
    fun estimateMedia(call: CallInfo, mediaUnits: Long, unit: String): Pair<String, Long>? {
        if (mediaUnits < 0 || unit.isBlank()) return null
        val p = CostCalculator.priceAt(pricing.prices(), call.providerKind, call.model, clock()) ?: return null
        val sample = UsageSample(mediaUnits = mediaUnits, mediaUnit = unit, source = "estimate.media")
        return p.currency to (CostCalculator.costMicro(sample, p) ?: return null)
    }
    /** Rough upper-ish estimate used only for pre-checks. Never stored as spent money. */
    fun estimate(call: CallInfo, inputChars: Int, maxOutputTokens: Int): Pair<String, Long>? {
        val p = CostCalculator.priceAt(pricing.prices(), call.providerKind, call.model, clock()) ?: return null
        val s = UsageSample(inputTokens = (inputChars + 2) / 3L, outputTokens = maxOutputTokens.toLong(), source = "estimate")
        return p.currency to (CostCalculator.costMicro(s, p) ?: return null)
    }

    @Synchronized
    fun precheck(call: CallInfo, inputChars: Int, maxOutputTokens: Int): BudgetDecision =
        precheckWithEstimate(call) { estimate(call, inputChars, maxOutputTokens) }

    @Synchronized
    fun precheckMedia(call: CallInfo, mediaUnits: Long, unit: String): BudgetDecision =
        precheckWithEstimate(call) { estimateMedia(call, mediaUnits, unit) }

    private fun precheckWithEstimate(call: CallInfo, estimateCost: () -> Pair<String, Long>?): BudgetDecision {
        val token = UUID.randomUUID().toString()
        if (call.isLocal) return BudgetDecision.Allow(token)
        val now = clock()
        val applicable = budgets.budgets().filter { applies(it, call) }
        if (applicable.isEmpty()) { reserved[token] = Reservation(call, "", 0); return BudgetDecision.Allow(token) }
        val est = estimateCost()
        var warning: String? = null
        for (b in applicable) {
            if (b.limitMicro <= 0L) return BudgetDecision.Block("الحد ${b.scope.label} صفر: لا طلبات مدفوعة مسموحة")
            if (est == null || est.first != b.currency) {
                val why = if (est == null) "سعر ${call.model} غير مُدخَل فلا يمكن تقدير التكلفة" else "عملة السعر (${est.first}) تختلف عن عملة الميزانية (${b.currency})"
                return when (unknownPolicy()) {
                    UnknownCostPolicy.BLOCK -> BudgetDecision.Block("$why؛ السياسة المحافظة تمنع الطلب مع وجود ميزانية ${b.scope.label}")
                    UnknownCostPolicy.ASK -> BudgetDecision.NeedsOverride("$why؛ هل تسمح بطلب غير مقدَّر التكلفة؟")
                    UnknownCostPolicy.ALLOW -> { warning = "$why؛ الطلب مسموح بلا تقدير"; continue }
                }
            }
            val projected = spent(b, call, now) + reservedFor(b.currency, b.scope, b, call) + est.second
            if (projected > b.limitMicro)
                return BudgetDecision.NeedsOverride("الطلب قد يتجاوز الحد ${b.scope.label}: ${CostCalculator.format(projected, b.currency)} من ${CostCalculator.format(b.limitMicro, b.currency)}")
            if (projected * 100 >= b.limitMicro * b.warnPercent)
                warning = "اقتربت من الحد ${b.scope.label} (${projected * 100 / b.limitMicro}%)"
        }
        reserved[token] = Reservation(call, est?.first ?: "", est?.second ?: 0)
        return BudgetDecision.Allow(token, warning)
    }
    /** After the user explicitly approved going over a limit. The caller writes the audit event. */
    @Synchronized fun reserveOverride(call: CallInfo): String = UUID.randomUUID().toString().also { reserved[it] = Reservation(call, "", 0) }

    @Synchronized fun release(reservation: String) { reserved.remove(reservation) }

    /** Stores one row per provider response. [samples] empty => one row with usage unavailable. */
    fun record(
        reservation: String?, call: CallInfo, requestId: String, startedAt: Long, status: String,
        samples: List<UsageSample>, failureNote: String? = null,
    ) {
        synchronized(this) { reservation?.let { reserved.remove(it) } }
        val end = clock()
        val rows = if (samples.isEmpty()) listOf<UsageSample?>(null) else samples
        rows.forEachIndexed { i, s ->
            val rid = if (rows.size > 1) "$requestId#${i + 1}" else requestId
            val reason: String?; var basis: CostBasis; var currency: String? = null; var cost: Long? = null
            if (s == null || !s.available) {
                reason = s?.unavailableReason ?: ("$USAGE_UNAVAILABLE: " + (failureNote ?: "no response received") +
                    if (status != "OK") " — the request may still have been billed by the provider" else "")
                basis = if (call.isLocal) CostBasis.LOCAL_FREE else CostBasis.UNAVAILABLE
                if (call.isLocal) { cost = 0; currency = "—" }
            } else {
                val price = CostCalculator.priceAt(pricing.prices(), call.providerKind, call.model, startedAt)
                if (call.isLocal) { basis = CostBasis.LOCAL_FREE; cost = 0; currency = "—"; reason = null }
                else if (price == null) { basis = CostBasis.UNAVAILABLE; reason = "PRICE_UNAVAILABLE: no price entry for ${call.providerKind}/${call.model}" }
                else { basis = if (s.source.startsWith("openai.audio.transcriptions.duration_estimate")) CostBasis.ESTIMATED else CostBasis.COMPUTED; currency = price.currency; cost = CostCalculator.costMicro(s, price); reason = null
                    if (cost == null) { basis = CostBasis.UNAVAILABLE } }
            }
            usage.insertUsage(UsageRecord(
                requestId = rid, startedAt = startedAt, endedAt = end, providerId = call.providerId, providerName = call.providerName,
                providerKind = call.providerKind, model = call.model, conversationId = call.conversationId, meetingId = call.meetingId,
                taskId = call.taskId, status = status, inputTokens = s?.inputTokens, outputTokens = s?.outputTokens,
                cachedTokens = s?.cachedTokens, mediaUnits = s?.mediaUnits, currency = currency, costMicro = cost, costBasis = basis,
                usageSource = s?.source ?: "none", unavailableReason = reason, mediaUnit = s?.mediaUnit,
            ))
        }
    }
}
