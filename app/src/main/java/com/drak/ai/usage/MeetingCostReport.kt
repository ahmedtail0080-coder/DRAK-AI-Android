package com.drak.ai.usage

data class CostLine(
    val label: String, val requests: Int, val ok: Int, val failed: Int, val cancelled: Int,
    val inputTokens: Long, val outputTokens: Long,
    /** Requests whose provider gave no usage numbers: they are NOT counted as zero tokens. */
    val usageNotProvided: Int,
    val costByCurrency: Map<String, Long>,
    /** Paid requests whose cost cannot be known (no price entry, no usage, failed after send). */
    val unknownCost: Int, val localRequests: Int,
)

data class MeetingCost(val total: CostLine, val perParticipant: List<CostLine>, val perRound: List<CostLine>)

/** Aggregates usage rows of one meeting. Pure function over the Phase C records; invents nothing. */
object MeetingCostReport {
    fun roundLabel(requestId: String): String {
        val key = requestId.split("|").getOrNull(1) ?: return "غير محدد"
        return when {
            key == "plan" -> "التخطيط"
            key.startsWith("check") -> "كشف الخلاف ${key.removePrefix("check")}"
            key.startsWith("obj") -> "اعتراضات ${key.removePrefix("obj").substringBefore(':')}"
            key.startsWith("sum") -> "الخلاصة"
            key.startsWith("r") -> "جولة ${key.removePrefix("r").substringBefore(':')}"
            else -> key
        }
    }

    private fun line(label: String, rows: List<UsageRecord>): CostLine {
        val cost = rows.filter { it.costBasis == CostBasis.COMPUTED || it.costBasis == CostBasis.ACTUAL_PROVIDER }
            .filter { it.costMicro != null && it.currency != null }.groupBy { it.currency!! }.mapValues { e -> e.value.sumOf { it.costMicro!! } }
        return CostLine(
            label, rows.size, rows.count { it.status == "OK" }, rows.count { it.status == "FAILED" }, rows.count { it.status == "CANCELLED" },
            rows.sumOf { it.inputTokens ?: 0 }, rows.sumOf { it.outputTokens ?: 0 },
            rows.count { it.inputTokens == null && it.outputTokens == null },
            cost, rows.count { it.costMicro == null && it.costBasis != CostBasis.LOCAL_FREE }, rows.count { it.costBasis == CostBasis.LOCAL_FREE },
        )
    }

    fun build(all: List<UsageRecord>, meetingId: String, nameOf: (String) -> String = { it }): MeetingCost {
        val rows = all.filter { it.meetingId == meetingId }
        return MeetingCost(
            line("الإجمالي", rows),
            rows.groupBy { it.providerId }.map { (p, l) -> line(nameOf(p), l) }.sortedBy { it.label },
            rows.groupBy { roundLabel(it.requestId) }.map { (k, l) -> line(k, l) },
        )
    }
}
