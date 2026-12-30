package com.drak.ai.brain

import com.drak.ai.data.ToolLogRow
import com.drak.ai.tools.ToolSpec

data class ToolAuditCoverageRow(
    val tool: String,
    val recordedRuns: Int,
    val verifiedRuns: Int,
    val unverifiedRuns: Int,
    val failedRuns: Int,
    val timeoutRuns: Int,
    val deniedRuns: Int,
    val disabledRuns: Int,
    val proposedRuns: Int,
    val otherRuns: Int,
    val lastRunAt: Long?,
) {
    val executedRuns: Int get() = verifiedRuns + unverifiedRuns + failedRuns + timeoutRuns + otherRuns
    val hasEvidence: Boolean get() = recordedRuns > 0
    val needsReview: Boolean get() = failedRuns > 0 || timeoutRuns > 0 || unverifiedRuns > 0
}

data class ToolAuditCoverageReport(
    val windowStartMs: Long,
    val registeredTools: Int,
    val toolsWithEvidence: Int,
    val toolsWithoutEvidence: Int,
    val recordedRuns: Int,
    val verifiedRuns: Int,
    val unverifiedRuns: Int,
    val failedRuns: Int,
    val timeoutRuns: Int,
    val deniedRuns: Int,
    val disabledRuns: Int,
    val proposedRuns: Int,
    val rows: List<ToolAuditCoverageRow>,
)

/** Local coverage only. It never invokes a tool; missing log entries mean "not observed", not "passed". */
object ToolAuditCoverage {
    const val DEFAULT_WINDOW_MS = 30L * 24 * 60 * 60 * 1000

    fun build(
        specs: List<ToolSpec>,
        logs: List<ToolLogRow>,
        nowMs: Long,
        windowMs: Long = DEFAULT_WINDOW_MS,
    ): ToolAuditCoverageReport {
        require(windowMs > 0) { "windowMs must be positive" }
        val start = nowMs - windowMs
        val inWindow = logs.filter { it.ts in start..nowMs && it.tool.isNotBlank() }
        val names = specs.map { it.name }.distinct()
        val rows = names.map { name ->
            val relevant = inWindow.filter { it.tool == name }
            val statuses = relevant.map { it.status.uppercase() }
            ToolAuditCoverageRow(
                tool = name,
                recordedRuns = relevant.size,
                verifiedRuns = statuses.count { it == "VERIFIED" },
                unverifiedRuns = statuses.count { it == "UNVERIFIED" },
                failedRuns = statuses.count { it == "FAILED" },
                timeoutRuns = statuses.count { it == "TIMEOUT" },
                deniedRuns = statuses.count { it == "DENIED" },
                disabledRuns = statuses.count { it == "DISABLED" },
                proposedRuns = statuses.count { it == "PROPOSED" },
                otherRuns = statuses.count { it !in setOf("VERIFIED", "UNVERIFIED", "FAILED", "TIMEOUT", "DENIED", "DISABLED", "PROPOSED") },
                lastRunAt = relevant.maxOfOrNull { it.ts },
            )
        }.sortedWith(
            compareByDescending<ToolAuditCoverageRow> { it.needsReview }
                .thenByDescending { it.timeoutRuns }
                .thenByDescending { it.failedRuns }
                .thenByDescending { it.unverifiedRuns }
                .thenByDescending { it.recordedRuns }
                .thenBy { it.tool }
        )
        return ToolAuditCoverageReport(
            windowStartMs = start,
            registeredTools = names.size,
            toolsWithEvidence = rows.count { it.hasEvidence },
            toolsWithoutEvidence = rows.count { !it.hasEvidence },
            recordedRuns = inWindow.count { it.tool in names },
            verifiedRuns = rows.sumOf { it.verifiedRuns },
            unverifiedRuns = rows.sumOf { it.unverifiedRuns },
            failedRuns = rows.sumOf { it.failedRuns },
            timeoutRuns = rows.sumOf { it.timeoutRuns },
            deniedRuns = rows.sumOf { it.deniedRuns },
            disabledRuns = rows.sumOf { it.disabledRuns },
            proposedRuns = rows.sumOf { it.proposedRuns },
            rows = rows,
        )
    }
}
