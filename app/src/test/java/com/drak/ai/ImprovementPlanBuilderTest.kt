package com.drak.ai

import com.drak.ai.ai.PlanStatus
import com.drak.ai.brain.ImprovementPlanBuilder
import com.drak.ai.brain.ToolImprovementFinding
import com.drak.ai.brain.ToolImprovementReport
import com.drak.ai.tools.Risk
import com.drak.ai.tools.ToolSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImprovementPlanBuilderTest {
    private val report = ToolImprovementReport(
        windowStartMs = 1,
        analyzedRuns = 9,
        executedRuns = 7,
        deniedRuns = 2,
        findings = listOf(ToolImprovementFinding("read_web_page", 4, 4, 2, 1, 1, 0, "راجع المهلات")),
    )
    private val specs = listOf(
        ToolSpec("github_list_workflow_runs", "list", "{}", Risk.LOW, readOnly = true),
        ToolSpec("github_run_details", "details", "{}", Risk.LOW, readOnly = true),
        ToolSpec("github_create_drak_branch", "branch", "{}", Risk.HIGH, requiresApproval = true),
        ToolSpec("github_read_file", "read", "{}", Risk.LOW, readOnly = true),
        ToolSpec("github_write_drak_file", "write", "{}", Risk.HIGH, requiresApproval = true),
        ToolSpec("github_dispatch_workflow", "dispatch", "{}", Risk.MEDIUM, requiresApproval = true),
        ToolSpec("github_open_drak_pull_request", "PR", "{}", Risk.HIGH, requiresApproval = true),
    )

    @Test fun createsAProposalOnlyPlanWithToolRiskCopiedFromAllowList() {
        val draft = ImprovementPlanBuilder.build(report, specs, "drak/self-review-20261229")
        assertEquals(PlanStatus.APPROVAL_REQUIRED, draft.status)
        assertEquals(8, draft.steps.size)
        assertEquals(listOf("github_list_workflow_runs", "github_run_details", "github_create_drak_branch",
            "github_read_file", "github_write_drak_file", "github_dispatch_workflow", "github_dispatch_workflow", "github_open_drak_pull_request"),
            draft.steps.mapNotNull { it.tool })
        assertTrue(draft.steps.filter { it.tool != null && it.tool in setOf("github_create_drak_branch", "github_write_drak_file",
            "github_dispatch_workflow", "github_open_drak_pull_request") }.all { it.needsApproval && it.risk != Risk.LOW })
        assertTrue(draft.summary.contains("9 سجلًا"))
        assertTrue(draft.summary.contains("read_web_page"))
        assertFalse(draft.summary.contains("تم إنشاء فرع"))
    }

    @Test fun missingOrUnsafeMutatingToolBecomesManualStep() {
        val unsafe = specs.map {
            if (it.name == "github_write_drak_file") it.copy(risk = Risk.LOW, requiresApproval = false) else it
        }.filterNot { it.name == "github_dispatch_workflow" }
        val draft = ImprovementPlanBuilder.build(report, unsafe, "drak/manual-review-20261229")
        val write = draft.steps.first { it.title.contains("تقديم إصلاح محدود") }
        assertNull(write.tool)
        assertFalse(write.needsApproval)
        assertTrue(write.title.contains("مراجعة يدوية"))
        assertTrue(draft.fallback)
    }

    @Test fun unsafeBranchNameIsRejected() {
        val result = runCatching { ImprovementPlanBuilder.build(report, specs, "main") }
        assertTrue(result.isFailure)
    }

    @Test fun noFindingsStillBuildsAnHonestGeneralReviewPlan() {
        val empty = report.copy(analyzedRuns = 0, executedRuns = 0, deniedRuns = 0, findings = emptyList())
        val draft = ImprovementPlanBuilder.build(empty, specs, "drak/general-review-20261229")
        assertTrue(draft.summary.contains("لا توجد أعطال متكررة مثبتة"))
        assertEquals(PlanStatus.APPROVAL_REQUIRED, draft.status)
    }
}
