package com.drak.ai

import com.drak.ai.tools.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ToolWorkflowEngineTest {
    private val known = setOf("tool.generate", "tool.build", "tool.test")

    @Test fun verifiedOutputFlowsIntoNextToolAndCompletes() = runBlocking {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val engine = ToolWorkflowEngine(
            toolExists = { it in known },
            invoke = { name, args, _ ->
                calls += name to JSONObject(args.toString())
                when (name) {
                    "tool.generate" -> ToolResult(ToolStatus.VERIFIED, "project-source")
                    "tool.build" -> {
                        assertEquals("project-source", args.getString("source"))
                        ToolResult(ToolStatus.VERIFIED, "apk-sha256")
                    }
                    else -> ToolResult(ToolStatus.VERIFIED, "tests-passed")
                }
            },
        )
        val plan = ToolWorkflowPlan(
            id = "makeApp",
            title = "إنشاء وبناء تطبيق",
            steps = listOf(
                ToolWorkflowStep("generate", "tool.generate", mapOf("template" to WorkflowValue.Text("android"))),
                ToolWorkflowStep("build", "tool.build", mapOf("source" to WorkflowValue.FromStep("generate"))),
                ToolWorkflowStep("test", "tool.test", mapOf("artifact" to WorkflowValue.FromStep("build"))),
            ),
        )

        val result = engine.execute(plan, taskId = "task-42")

        assertEquals(WorkflowRunState.COMPLETED, result.state)
        assertEquals(3, result.verifiedCount)
        assertEquals(listOf("tool.generate", "tool.build", "tool.test"), calls.map { it.first })
        assertEquals("apk-sha256", calls.last().second.getString("artifact"))
    }

    @Test fun nonVerifiedResultStopsChainAndMarksRemainingStepsNotRun() = runBlocking {
        val called = mutableListOf<String>()
        val engine = ToolWorkflowEngine(
            toolExists = { it in known },
            invoke = { name, _, _ ->
                called += name
                ToolResult(ToolStatus.UNVERIFIED, "لم أتمكن من التحقق")
            },
        )
        val result = engine.execute(
            ToolWorkflowPlan("pipeline", "pipeline", listOf(
                ToolWorkflowStep("build", "tool.build"),
                ToolWorkflowStep("test", "tool.test"),
            )),
        )

        assertEquals(WorkflowRunState.NEEDS_ATTENTION, result.state)
        assertEquals(listOf("tool.build"), called)
        assertEquals(1, result.blockedCount)
        assertEquals(1, result.notRunCount)
    }

    @Test fun forwardReferenceIsRejectedBeforeAnyToolRuns() = runBlocking {
        var calls = 0
        val engine = ToolWorkflowEngine(toolExists = { it in known }, invoke = { _, _, _ ->
            calls++
            ToolResult(ToolStatus.VERIFIED, "unexpected")
        })
        val result = engine.execute(
            ToolWorkflowPlan("badPlan", "bad", listOf(
                ToolWorkflowStep("build", "tool.build", mapOf("source" to WorkflowValue.FromStep("generate"))),
                ToolWorkflowStep("generate", "tool.generate"),
            )),
        )

        assertEquals(WorkflowRunState.INVALID, result.state)
        assertTrue(result.validationErrors.any { it.contains("غير سابقة") })
        assertEquals(0, calls)
    }

    @Test fun duplicateIdsUnknownToolsAndInvalidNamesAreRejected() {
        val engine = ToolWorkflowEngine(toolExists = { it in known }, invoke = { _, _, _ ->
            ToolResult(ToolStatus.VERIFIED, "unused")
        })
        val errors = engine.validate(
            ToolWorkflowPlan("invalid plan", "", listOf(
                ToolWorkflowStep("same", "tool.missing"),
                ToolWorkflowStep("same", "tool.build", mapOf("not-valid!" to WorkflowValue.Text("x"))),
            )),
        )

        assertTrue(errors.any { it.contains("معرّف سير العمل") })
        assertTrue(errors.any { it.contains("عنوان سير العمل") })
        assertTrue(errors.any { it.contains("مكرر") })
        assertTrue(errors.any { it.contains("غير مسجلة") })
        assertTrue(errors.any { it.contains("اسم مدخل غير صالح") })
    }

    @Test fun scalarArgumentTypesArePreserved() = runBlocking {
        lateinit var received: JSONObject
        val engine = ToolWorkflowEngine(
            { it == "tool.build" },
            { _, args, _ -> received = args; ToolResult(ToolStatus.VERIFIED, "ok") },
        )
        val result = engine.execute(
            ToolWorkflowPlan("typed", "typed", listOf(
                ToolWorkflowStep("build", "tool.build", mapOf(
                    "dryRun" to WorkflowValue.Flag(true),
                    "attempts" to WorkflowValue.Whole(3),
                    "scale" to WorkflowValue.Decimal(0.5),
                    "optional" to WorkflowValue.Empty,
                )),
            )),
        )

        assertEquals(WorkflowRunState.COMPLETED, result.state)
        assertTrue(received.getBoolean("dryRun"))
        assertEquals(3L, received.getLong("attempts"))
        assertEquals(0.5, received.getDouble("scale"), 0.00001)
        assertTrue(received.isNull("optional"))
    }

    @Test fun outputReferencesMustUseValidStepIds() {
        val engine = ToolWorkflowEngine(toolExists = { it in known }, invoke = { _, _, _ ->
            ToolResult(ToolStatus.VERIFIED, "unused")
        })
        val errors = engine.validate(
            ToolWorkflowPlan("refs", "refs", listOf(
                ToolWorkflowStep("build", "tool.build", mapOf("source" to WorkflowValue.FromStep("../private"))),
            )),
        )
        assertTrue(errors.any { it.contains("مرجع خطوة غير صالح") })
    }

    @Test fun stepProgressCallbackReceivesFinalStepStates() = runBlocking {
        val progress = mutableListOf<WorkflowStepState>()
        val engine = ToolWorkflowEngine(toolExists = { it in known }, invoke = { _, _, _ ->
            ToolResult(ToolStatus.VERIFIED, "ok")
        })
        val result = engine.execute(
            ToolWorkflowPlan("progress", "progress", listOf(
                ToolWorkflowStep("one", "tool.generate"),
                ToolWorkflowStep("two", "tool.build"),
            )),
            onStep = { progress += it.state },
        )

        assertEquals(WorkflowRunState.COMPLETED, result.state)
        assertEquals(listOf(WorkflowStepState.VERIFIED, WorkflowStepState.VERIFIED), progress)
    }

    @Test fun ordinaryToolExceptionFailsTheWorkflowAndSkipsLaterSteps() = runBlocking {
        val called = mutableListOf<String>()
        val engine = ToolWorkflowEngine(
            toolExists = { it in known },
            invoke = { name, _, _ ->
                called += name
                if (name == "tool.build") throw IllegalStateException("broken")
                ToolResult(ToolStatus.VERIFIED, "unexpected")
            },
        )
        val result = engine.execute(
            ToolWorkflowPlan("exception", "exception", listOf(
                ToolWorkflowStep("build", "tool.build"),
                ToolWorkflowStep("test", "tool.test"),
            )),
        )
        assertEquals(WorkflowRunState.FAILED, result.state)
        assertEquals(listOf("tool.build"), called)
        assertEquals(1, result.failedCount)
        assertEquals(1, result.notRunCount)
    }

    @Test fun coroutineCancellationIsNeverConvertedIntoToolFailure() = runBlocking {
        val called = mutableListOf<String>()
        val engine = ToolWorkflowEngine(
            toolExists = { it in known },
            invoke = { name, _, _ ->
                called += name
                if (name == "tool.build") throw kotlinx.coroutines.CancellationException("cancelled")
                ToolResult(ToolStatus.VERIFIED, "unexpected")
            },
        )
        var cancelled = false
        try {
            engine.execute(
                ToolWorkflowPlan("cancel", "cancel", listOf(
                    ToolWorkflowStep("build", "tool.build"),
                    ToolWorkflowStep("test", "tool.test"),
                )),
            )
        } catch (_: kotlinx.coroutines.CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertEquals(listOf("tool.build"), called)
    }

    @Test fun configuredStepLimitIsEnforcedBeforeExecution() {
        val engine = ToolWorkflowEngine(
            toolExists = { it in known },
            invoke = { _, _, _ -> ToolResult(ToolStatus.VERIFIED, "unused") },
            maxSteps = 1,
        )
        val errors = engine.validate(
            ToolWorkflowPlan("limit", "limit", listOf(
                ToolWorkflowStep("one", "tool.build"),
                ToolWorkflowStep("two", "tool.test"),
            )),
        )
        assertTrue(errors.any { it.contains("يتجاوز الحد") })
    }
}
