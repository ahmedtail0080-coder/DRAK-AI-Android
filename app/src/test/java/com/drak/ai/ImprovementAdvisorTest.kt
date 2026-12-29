package com.drak.ai

import com.drak.ai.brain.ImprovementAdvisor
import com.drak.ai.data.ToolLogRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImprovementAdvisorTest {
    private val now = 10_000_000L
    private fun row(id: Long, tool: String, status: String, age: Long = 0) =
        ToolLogRow(id, now - age, tool, "{}", status, "redacted")

    @Test fun repeatedFailuresProduceLocalActionableFinding() {
        val report = ImprovementAdvisor.analyze(listOf(
            row(1, "read_web_page", "FAILED"),
            row(2, "read_web_page", "TIMEOUT"),
            row(3, "read_web_page", "DENIED"),
        ), now)
        assertEquals(3, report.analyzedRuns)
        assertEquals(2, report.executedRuns)
        assertEquals(1, report.deniedRuns)
        val f = report.findings.single()
        assertEquals("read_web_page", f.tool)
        assertEquals(2, f.failedRuns)
        assertEquals(1, f.timeoutRuns)
        assertTrue(f.recommendation.contains("زمن الاستجابة"))
    }

    @Test fun aUserDenialIsNotReportedAsAnApplicationDefect() {
        val report = ImprovementAdvisor.analyze(listOf(row(1, "prepare_email", "DENIED")), now)
        assertTrue(report.findings.isEmpty())
        assertEquals(1, report.deniedRuns)
    }

    @Test fun oldAndFutureRowsAreExcludedFromTheAnalysisWindow() {
        val report = ImprovementAdvisor.analyze(listOf(
            row(1, "tool", "FAILED", ImprovementAdvisor.DEFAULT_WINDOW_MS + 1),
            ToolLogRow(2, now + 1, "tool", "{}", "TIMEOUT", "redacted"),
        ), now)
        assertEquals(0, report.analyzedRuns)
        assertTrue(report.findings.isEmpty())
    }

    @Test fun verifiedRunsDoNotCreateImprovementWarnings() {
        val report = ImprovementAdvisor.analyze(listOf(row(1, "device_info", "VERIFIED")), now)
        assertTrue(report.findings.isEmpty())
        assertEquals(1, report.executedRuns)
    }
}
