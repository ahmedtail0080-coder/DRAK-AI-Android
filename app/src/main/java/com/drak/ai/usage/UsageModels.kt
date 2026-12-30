package com.drak.ai.usage

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

const val USAGE_UNAVAILABLE = "USAGE_UNAVAILABLE"

/** What one provider HTTP response said about its own consumption. Null = the provider did not say. */
data class UsageSample(
    val inputTokens: Long? = null,
    val outputTokens: Long? = null,
    val cachedTokens: Long? = null,
    val mediaUnits: Long? = null,
    val source: String = "",                 // where the numbers came from, e.g. "openai.usage"
    val unavailableReason: String? = null,   // set when the response had no usage block
    val mediaUnit: String? = null,            // e.g. AUDIO_SECOND
) {
    val available get() = inputTokens != null || outputTokens != null || mediaUnits != null
}

/** How a stored cost was obtained. Estimates are never shown as spent money. */
enum class CostBasis(val label: String) {
    ACTUAL_PROVIDER("تكلفة أبلغ بها المزود"),
    COMPUTED("محسوبة: استهلاك فعلي × سعر مُدخَل (ليست فاتورة)"),
    ESTIMATED("تقديرية"),
    LOCAL_FREE("خادم محلي (لا تكلفة من DRAK)"),
    UNAVAILABLE("غير متاحة"),
}

/** Identifiers that tie provider calls to what caused them. Carried in the coroutine context. */
class UsageContext(
    val conversationId: String? = null,
    val meetingId: String? = null,
    val taskId: String? = null,
    val samples: MutableList<UsageSample> = java.util.Collections.synchronizedList(mutableListOf()),
    /** Asked when a request would exceed a budget. Null = no way to ask, so the request is refused. */
    val override: (suspend (String) -> Boolean)? = null,
    val onWarning: ((String) -> Unit)? = null,
    /** Identifies the logical call (e.g. a meeting round) so usage rows can be grouped per participant and round. */
    val callKey: String? = null,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<UsageContext>
}

/** Called by provider implementations after each HTTP response. No context = nobody is measuring: no-op. */
object UsageReporter {
    suspend fun report(s: UsageSample) { coroutineContext[UsageContext]?.samples?.add(s) }
}

data class UsageRecord(
    val id: Long = 0, val requestId: String, val startedAt: Long, val endedAt: Long,
    val providerId: String, val providerName: String, val providerKind: String, val model: String,
    val conversationId: String?, val meetingId: String?, val taskId: String?,
    val status: String,                       // OK | FAILED | CANCELLED
    val inputTokens: Long?, val outputTokens: Long?, val cachedTokens: Long?, val mediaUnits: Long?,
    val currency: String?, val costMicro: Long?, val costBasis: CostBasis,
    val usageSource: String, val unavailableReason: String?,
    val mediaUnit: String? = null,
)

/** Prices use micro-units of [currency]. Unit is TOKENS_1M or an explicit media unit such as AUDIO_SECOND. */
data class PriceEntry(
    val id: Long = 0, val providerKind: String, val model: String, val currency: String,
    val inputMicroPerMTok: Long, val outputMicroPerMTok: Long, val cachedMicroPerMTok: Long?,
    val effectiveFrom: Long, val source: String, val verifiedAt: Long?,
    val unit: String = "TOKENS_1M",
    /** Micro-currency per media unit when unit is AUDIO_SECOND. */
    val mediaMicroPerUnit: Long? = null,
)

enum class BudgetScope(val label: String) {
    DAILY("يومي"), WEEKLY("أسبوعي"), MONTHLY("شهري"), MEETING("لكل اجتماع"), TASK("لكل مهمة"), PROVIDER("لكل مزود"),
}

data class Budget(val id: Long = 0, val scope: BudgetScope, val scopeKey: String, val currency: String, val limitMicro: Long, val warnPercent: Int = 80)

interface UsageStore {
    fun insertUsage(r: UsageRecord): Long
    fun recentUsage(limit: Int = 100, since: Long = 0): List<UsageRecord>
    /** Sum of computed, provider-reported and duration-estimated media costs for budget enforcement. */
    fun sumCost(currency: String, since: Long, until: Long, providerId: String? = null, meetingId: String? = null, taskId: String? = null): Long
}

interface PricingStore {
    fun upsertPrice(p: PriceEntry): Long
    fun prices(): List<PriceEntry>
    fun deletePrice(id: Long)
}

interface BudgetStore {
    fun upsertBudget(b: Budget): Long
    fun budgets(): List<Budget>
    fun deleteBudget(id: Long)
}
