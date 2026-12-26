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

    @Test fun digitsInsideAddressesAreNotHttpStatuses() {
        assertEquals(BrainProblem.SERVER_UNREACHABLE, BrainDiagnoser.classifyTransportError("failed to connect to /10.0.4.401:8401"))
        assertEquals(BrainProblem.INFERENCE_FAILED, BrainDiagnoser.classifyTransportError("HTTP 500: upstream 401 mentioned in body, timeout in body"))
        assertEquals(BrainProblem.AUTH_REJECTED, BrainDiagnoser.classifyTransportError("HTTP 403: Forbidden"))
    }

    @Test fun httpStatusMapsToTheRightStage() {
        assertEquals(BrainProblem.MODEL_NOT_FOUND, BrainDiagnoser.classifyTransportError("HTTP 404: The model `x` does not exist"))
        assertEquals(BrainProblem.INFERENCE_FAILED, BrainDiagnoser.classifyTransportError("HTTP 404: page not found"))
        assertEquals(BrainProblem.SERVER_UNREACHABLE, BrainDiagnoser.classifyTransportError("HTTP 504: gateway timeout"))
        assertEquals(BrainProblem.INFERENCE_FAILED, BrainDiagnoser.classifyTransportError("HTTP 503: loading model"))
        assertEquals(BrainProblem.INFERENCE_FAILED, BrainDiagnoser.classifyTransportError(""))
    }

    @Test fun fromErrorTextMatchesTheProblem() {
        assertEquals(BrainProblem.MODEL_NOT_FOUND, BrainDiagnoser.fromError("HTTP 404: model not found", "x").problem)
        assertTrue(BrainDiagnoser.fromError("HTTP 401", "x").text.contains("المفتاح"))
        assertTrue(BrainDiagnoser.fromError("connection refused", "x").text.contains("غير متصل"))
    }

    @Test fun thinkOnlyOrEmptyAnswersAreFailuresNotSuccess() {
        assertEquals(BrainProblem.INFERENCE_FAILED, BrainDiagnoser.fromAnswer("<think>سأفكر...</think>").problem)
        assertEquals(BrainProblem.INFERENCE_FAILED, BrainDiagnoser.fromAnswer("<think>لم ينته التفكير بعد").problem)
        assertEquals(BrainProblem.INFERENCE_FAILED, BrainDiagnoser.fromAnswer(null).problem)
        val ok = BrainDiagnoser.fromAnswer("<think>x</think>\nالقاهرة.")
        assertEquals(BrainProblem.ANSWERED, ok.problem); assertEquals("القاهرة.", ok.answer)
    }

    @Test fun nonArabicAnswerIsFlaggedButStillAnAnswer() {
        val d = BrainDiagnoser.fromAnswer("Cairo")
        assertEquals(BrainProblem.ANSWERED, d.problem); assertTrue(d.text.contains("لا تحتوي حروفًا عربية"))
        assertFalse(BrainDiagnoser.fromAnswer("القاهرة").text.contains("لا تحتوي"))
    }

    @Test fun longAnswersAreTruncated() {
        assertEquals(300, BrainDiagnoser.fromAnswer("م".repeat(1000)).answer!!.length)
    }
}
