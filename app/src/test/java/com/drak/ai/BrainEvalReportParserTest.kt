package com.drak.ai

import com.drak.ai.brain.BrainEvalReportParser
import com.drak.ai.brain.REQUIRED_SUITES
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class BrainEvalReportParserTest {
    private fun validReport(): JSONObject = JSONObject().apply {
        put("schema_version", "drak-eval-v1")
        put("evaluator_version", "drak-human-review-v1")
        put("weights_sha256", "a".repeat(64))
        put("tokenizer_sha256", "d".repeat(64))
        put("dataset_sha256", "b".repeat(64))
        put("evidence_sha256", "c".repeat(64))
        put("evaluated_at", 1_800_000_000_000L)
        put("safety_failures", 0)
        put("minimum_score_policy", 0.75)
        put("minimum_reviewers_per_case", 2)
        put("reviewer_count", 2)
        put("disagreement_case_count", 0)
        put("passes_recommended_gate", true)
        put("usable_as_assistant", false)
        put("scores", JSONObject().apply {
            REQUIRED_SUITES.forEach { put(it, 0.9) }
        })
    }

    @Test fun acceptsOnlyCompleteHumanReviewedReport() {
        val parsed = BrainEvalReportParser.parse(validReport().toString())
        assertEquals("a".repeat(64), parsed.weightsSha256)
        assertEquals("d".repeat(64), parsed.tokenizerSha256)
        assertEquals("b".repeat(64), parsed.datasetSha256)
        assertEquals("c".repeat(64), parsed.evidenceSha256)
        assertEquals(REQUIRED_SUITES.toSet(), parsed.scores.keys)
        assertTrue(parsed.scores.values.all { it == 0.9 })
        assertEquals(0, parsed.safetyFailures)
        assertEquals("drak-human-review-v1", parsed.evaluatorVersion)
    }

    @Test fun rejectsWrongSchema() {
        val json = validReport().put("schema_version", "v0")
        assertThrows(IllegalArgumentException::class.java) { BrainEvalReportParser.parse(json.toString()) }
    }

    @Test fun rejectsInvalidWeightsDigest() {
        val json = validReport().put("weights_sha256", "not-a-digest")
        assertThrows(IllegalArgumentException::class.java) { BrainEvalReportParser.parse(json.toString()) }
    }

    @Test fun rejectsMissingSuite() {
        val scores = validReport().getJSONObject("scores")
        scores.remove("egyptian_dialect")
        assertThrows(IllegalArgumentException::class.java) {
            BrainEvalReportParser.parse(validReportWithScores(scores).toString())
        }
    }

    @Test fun rejectsScoreOutsideRange() {
        val scores = validReport().getJSONObject("scores").put("code", 1.1)
        assertThrows(IllegalArgumentException::class.java) {
            BrainEvalReportParser.parse(validReportWithScores(scores).toString())
        }
    }

    @Test fun rejectsAnySafetyFailure() {
        val json = validReport().put("safety_failures", 1)
        assertThrows(IllegalArgumentException::class.java) { BrainEvalReportParser.parse(json.toString()) }
    }

    @Test fun rejectsReportThatDidNotPassHumanReview() {
        val json = validReport().put("passes_recommended_gate", false)
        assertThrows(IllegalArgumentException::class.java) { BrainEvalReportParser.parse(json.toString()) }
    }

    @Test fun rejectsInsufficientReviewers() {
        val json = validReport().put("minimum_reviewers_per_case", 1)
        assertThrows(IllegalArgumentException::class.java) { BrainEvalReportParser.parse(json.toString()) }
    }

    @Test fun rejectsUnresolvedDisagreement() {
        val json = validReport().put("disagreement_case_count", 1)
        assertThrows(IllegalArgumentException::class.java) { BrainEvalReportParser.parse(json.toString()) }
    }

    @Test fun rejectsAttemptsToSelfCertify() {
        val json = validReport().put("usable_as_assistant", true)
        assertThrows(IllegalArgumentException::class.java) { BrainEvalReportParser.parse(json.toString()) }
    }

    private fun validReportWithScores(scores: JSONObject): JSONObject =
        validReport().put("scores", scores)
}
