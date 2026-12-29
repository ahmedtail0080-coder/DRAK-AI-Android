package com.drak.ai.brain

import com.drak.ai.data.ToolLogRow

data class ToolImprovementFinding(
    val tool: String,
    val recordedRuns: Int,
    val executedRuns: Int,
    val failedRuns: Int,
    val timeoutRuns: Int,
    val unverifiedRuns: Int,
    val deniedRuns: Int,
    val recommendation: String,
)

data class ToolImprovementReport(
    val windowStartMs: Long,
    val analyzedRuns: Int,
    val executedRuns: Int,
    val deniedRuns: Int,
    val findings: List<ToolImprovementFinding>,
)

/**
 * Deterministic, local-only review of the redacted tool log. It proposes diagnostics; it never
 * invokes a tool, edits a file, changes settings, or treats a user denial as a tool defect.
 */
object ImprovementAdvisor {
    const val DEFAULT_WINDOW_MS = 7L * 24 * 60 * 60 * 1000

    fun analyze(
        rows: List<ToolLogRow>,
        nowMs: Long,
        windowMs: Long = DEFAULT_WINDOW_MS,
    ): ToolImprovementReport {
        require(windowMs > 0) { "windowMs must be positive" }
        val start = nowMs - windowMs
        val recent = rows.filter { it.ts in start..nowMs && it.tool.isNotBlank() }
        val executed = recent.filterNot { it.status.uppercase() in setOf("DENIED", "DISABLED", "PROPOSED") }
        val denied = recent.count { it.status.uppercase() == "DENIED" || it.status.uppercase() == "DISABLED" }
        val findings = recent.groupBy { it.tool }.mapNotNull { (tool, group) ->
            val normalized = group.map { it.status.uppercase() }
            val failures = normalized.count { it == "FAILED" || it == "TIMEOUT" }
            val timeouts = normalized.count { it == "TIMEOUT" }
            val unverified = normalized.count { it == "UNVERIFIED" }
            val denials = normalized.count { it == "DENIED" || it == "DISABLED" }
            val ran = normalized.count { it !in setOf("DENIED", "DISABLED", "PROPOSED") }
            val recommendation = when {
                timeouts > 0 -> "راجع زمن الاستجابة وحجم المدخلات وحدود الشبكة؛ لا تُعد المحاولة تلقائيًا إذا كانت نتيجة الإجراء غير معروفة."
                failures >= 2 && ran > 0 && failures.toDouble() / ran >= 0.4 ->
                    "راجع سبب الفشل المتكرر ومدخلات الأداة والتحقق اللاحق قبل اقتراح أي تعديل."
                unverified > 0 ->
                    "أضف تحققًا مستقلًا من الأثر أو وضّح للمستخدم أن التنفيذ لم يُتحقق منه."
                else -> null
            } ?: return@mapNotNull null
            ToolImprovementFinding(
                tool = tool,
                recordedRuns = group.size,
                executedRuns = ran,
                failedRuns = failures,
                timeoutRuns = timeouts,
                unverifiedRuns = unverified,
                deniedRuns = denials,
                recommendation = recommendation,
            )
        }.sortedWith(compareByDescending<ToolImprovementFinding> { it.timeoutRuns }
            .thenByDescending { it.failedRuns }
            .thenByDescending { it.unverifiedRuns }
            .thenBy { it.tool })
        return ToolImprovementReport(start, recent.size, executed.size, denied, findings)
    }
}
