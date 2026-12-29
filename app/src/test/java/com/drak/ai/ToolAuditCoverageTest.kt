package com.drak.ai

import com.drak.ai.brain.ToolAuditCoverage
import com.drak.ai.data.ToolLogRow
import com.drak.ai.tools.Risk
import com.drak.ai.tools.ToolSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolAuditCoverageTest {
    private val now = 9_000_000L
    private val specs = listOf(
        ToolSpec("safe_read", "read", "{}", Risk.LOW, readOnly = true),
        ToolSpec("prepare_email", "email", "{}", Risk.MEDIUM, requiresApproval = true),
        ToolSpec("not_used", "unused", "{}", Risk.LOW),
    )
    private fun row(id: Long, tool: String, status: String, age: Long = 0) =
        ToolLogRow(id, now - age, tool, "{}", status, "redacted output")

    @Test fun reportsObservedAndUnobservedToolsSeparately() {
        val report = ToolAuditCoverage.build(
            specs,
            listOf(row(1, "safe_read", "VERIFIED"), row(2, "prepare_email", "DENIED")),
            now,
        )
        assertEquals(3, report.registeredTools)
        assertEquals(2, report.toolsWithEvidence)
        assertEquals(1, report.toolsWithoutEvidence)
        assertEquals(0, report.rows.single { it.tool == "not_used" }.recordedRuns)
        assertFalse(report.rows.single { it.tool == "not_used" }.hasEvidence)
    }

    @Test fun userDenialIsNotCountedAsFailure() {
        val report = ToolAuditCoverage.build(specs, listOf(row(1, "prepare_email", "DENIED")), now)
        val email = report.rows.single { it.tool == "prepare_email" }
        assertEquals(1, email.deniedRuns)
        assertEquals(0, email.failedRuns)
        assertFalse(email.needsReview)
    }

    @Test fun failuresTimeoutsAndUnverifiedResultsAreReviewSignals() {
        val report = ToolAuditCoverage.build(specs, listOf(
            row(1, "safe_read", "FAILED"),
            row(2, "safe_read", "TIMEOUT"),
            row(3, "safe_read", "UNVERIFIED"),
        ), now)
        val result = report.rows.single { it.tool == "safe_read" }
        assertTrue(result.needsReview)
        assertEquals(1, result.failedRuns)
        assertEquals(1, result.timeoutRuns)
        assertEquals(1, result.unverifiedRuns)
    }

    @Test fun oldAndFutureLogsAreOutsideTheCoverageWindow() {
        val report = ToolAuditCoverage.build(specs, listOf(
            row(1, "safe_read", "FAILED", ToolAuditCoverage.DEFAULT_WINDOW_MS + 1),
            ToolLogRow(2, now + 1, "safe_read", "{}", "TIMEOUT", "redacted"),
        ), now)
        assertEquals(0, report.recordedRuns)
        assertEquals(3, report.toolsWithoutEvidence)
    }

    @Test fun unrecognizedStatusesAreCountedWithoutBeingLabeledVerified() {
        val report = ToolAuditCoverage.build(specs, listOf(row(1, "safe_read", "CANCELLED")), now)
        val result = report.rows.single { it.tool == "safe_read" }
        assertEquals(1, result.otherRuns)
        assertEquals(0, result.verifiedRuns)
    }
}
