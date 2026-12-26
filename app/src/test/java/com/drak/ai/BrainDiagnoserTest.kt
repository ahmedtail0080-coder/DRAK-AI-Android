package com.drak.ai

import com.drak.ai.brain.BrainDiagnoser
import com.drak.ai.brain.BrainProblem
import org.junit.Assert.*
import org.junit.Test

class BrainDiagnoserTest {
    @Test fun transportErrorsAreToldApart() {
        assertEquals(BrainProblem.SERVER_UNREACHABLE, BrainDiagnoser.classifyTransportError("failed to connect to /127.0.0.1:8080"))
        assertEquals(BrainProblem.SERVER_UNREACHABLE, BrainDiagnoser.classifyTransportError("Unable to resolve host \"x\""))
        assertEquals(BrainProblem.SERVER_UNREACHABLE, BrainDiagnoser.classifyTransportError("انتهت المهلة"))
        assertEquals(BrainProblem.AUTH_REJECTED, BrainDiagnoser.classifyTransportError("HTTP 401 Unauthorized"))
        assertEquals(BrainProblem.INFERENCE_FAILED, BrainDiagnoser.classifyTransportError("HTTP 500 model crashed"))
        assertEquals(BrainProblem.INFERENCE_FAILED, BrainDiagnoser.classifyTransportError(null))
    }

    @Test fun missingModelIsReportedOnlyWhenTheServerListsOthers() {
        val d = BrainDiagnoser.modelProblem(listOf("a", "b"), "drak")!!
        assertEquals(BrainProblem.MODEL_NOT_FOUND, d.problem); assertTrue(d.text.contains("drak") && d.text.contains("a"))
        assertNull(BrainDiagnoser.modelProblem(listOf("drak", "b"), "drak"))
        assertNull(BrainDiagnoser.modelProblem(emptyList(), "drak"))   // servers without /v1/models are not blamed
    }

    @Test fun answerIsNeverOverclaimed() {
        assertEquals(BrainProblem.INFERENCE_FAILED, BrainDiagnoser.fromAnswer("  ").problem)
        val ok = BrainDiagnoser.fromAnswer("القاهرة")
        assertEquals(BrainProblem.ANSWERED, ok.problem); assertEquals("القاهرة", ok.answer)
        assertTrue(ok.text.contains("ليس جودة التفكير"))
    }
}
