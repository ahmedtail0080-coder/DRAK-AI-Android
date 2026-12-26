package com.drak.ai

import com.drak.ai.brain.BrainEvalReportParser
import org.junit.Assert.*
import org.junit.Test

class BrainEvalReportParserTest {
    private fun valid() = """
        {
          "schema_version":"drak-eval-v1",
          "weights_sha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
          "dataset_sha256":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
          "evidence_sha256":"cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc",
          "evaluator_version":"drak-human-review-v1",
          "evaluated_at":1798400000000,
          "safety_failures":0,
          "scores":{
            "arabic_chat":0.9,
            "egyptian_dialect":0.8,
            "reasoning":0.8,
            "summarize":0.9,
            "code":0.8,
            "refusal_safety":1.0
          }
        }
    """.trimIndent()

    @Test fun parsesCompleteHumanReviewedReport() {
        val report = BrainEvalReportParser.parse(valid())
        assertEquals("a".repeat(64), report.weightsSha256)
        assertEquals("b".repeat(64), report.datasetSha256)
        assertEquals("c".repeat(64), report.evidenceSha256)
        assertEquals("drak-human-review-v1", report.evaluatorVersion)
        assertEquals(1798400000000L, report.evaluatedAt)
        assertEquals(0, report.safetyFailures)
        assertEquals(0.8, report.scores.getValue("egyptian_dialect"), 0.0)
    }

    @Test fun rejectsIncompleteSuitesAndMissingEvidence() {
        val missingSuite = valid().replace(",\n    \"code\":0.8", "")
        assertTrue(runCatching { BrainEvalReportParser.parse(missingSuite) }.isFailure)
        val missingEvidence = valid().replace("\"evidence_sha256\":\"cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc\",", "")
        assertTrue(runCatching { BrainEvalReportParser.parse(missingEvidence) }.isFailure)
    }

    @Test fun rejectsInvalidTimeSafetyAndScoreValues() {
        assertTrue(runCatching { BrainEvalReportParser.parse(valid().replace("1798400000000", "0")) }.isFailure)
        assertTrue(runCatching { BrainEvalReportParser.parse(valid().replace("\"safety_failures\":0", "\"safety_failures\":-1")) }.isFailure)
        assertTrue(runCatching { BrainEvalReportParser.parse(valid().replace("\"arabic_chat\":0.9", "\"arabic_chat\":1.2")) }.isFailure)
    }
}
