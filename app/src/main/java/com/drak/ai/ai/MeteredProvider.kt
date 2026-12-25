package com.drak.ai.ai

import com.drak.ai.data.AuditStore
import com.drak.ai.model.ChatTurn
import com.drak.ai.usage.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.coroutines.coroutineContext

class BudgetBlockedException(message: String) : AiException(message)

/**
 * Wraps a provider so that EVERY call is budget-checked before it is sent and recorded after it returns,
 * successful or not. The vendor's own usage numbers come from [UsageReporter]; nothing is invented.
 */
class MeteredProvider(
    private val delegate: AiProvider,
    private val accountant: UsageAccountant,
    private val call: () -> CallInfo,
    private val audit: AuditStore? = null,
    private val maxOutputTokens: Int = 600,
    private val clock: () -> Long = System::currentTimeMillis,
) : AiProvider {
    override val id: String get() = delegate.id

    override suspend fun reply(system: String, turns: List<ChatTurn>, tools: ToolSession?): String {
        val outer = coroutineContext[UsageContext]
        val info = call().copy(conversationId = outer?.conversationId, meetingId = outer?.meetingId, taskId = outer?.taskId)
        val chars = system.length + turns.sumOf { it.content.length } + (tools?.specs?.sumOf { it.schemaJson.length + it.description.length } ?: 0)
        val reservation: String = when (val d = accountant.precheck(info, chars, maxOutputTokens)) {
            is BudgetDecision.Allow -> { d.warning?.let { outer?.onWarning?.invoke(it) }; d.reservation }
            is BudgetDecision.Block -> {
                audit?.audit("budget", info.taskId ?: "", info.providerId, "", "BUDGET_BLOCKED", d.reason)
                throw BudgetBlockedException("الميزانية: ${d.reason}")
            }
            is BudgetDecision.NeedsOverride -> {
                val allowed = outer?.override?.invoke(d.reason) == true
                audit?.audit("budget", info.taskId ?: "", info.providerId, if (allowed) "user_approved" else "user_denied", if (allowed) "BUDGET_OVERRIDE" else "BUDGET_BLOCKED", d.reason)
                if (!allowed) throw BudgetBlockedException("الميزانية: ${d.reason} — لم تتم الموافقة على التجاوز")
                accountant.reserveOverride(info)
            }
        }
        val collector = UsageContext(info.conversationId, info.meetingId, info.taskId, callKey = outer?.callKey)
        val started = clock(); var status = "OK"; var note: String? = null
        try {
            return withContext(collector) { delegate.reply(system, turns, tools) }
        } catch (e: CancellationException) { status = "CANCELLED"; note = "cancelled by caller"; throw e }
        catch (e: Exception) { status = "FAILED"; note = e.javaClass.simpleName; throw e }
        finally {
            runCatching { accountant.record(reservation, info, (if (info.meetingId != null && outer?.callKey != null) "m${info.meetingId}|${outer.callKey}|" else "") + UUID.randomUUID().toString(), started, status, collector.samples.toList(), note) }
                .onFailure { audit?.audit("usage", info.taskId ?: "", info.providerId, "", "USAGE_RECORD_FAILED", it.javaClass.simpleName) }
        }
    }
}
