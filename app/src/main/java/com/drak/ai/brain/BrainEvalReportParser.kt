package com.drak.ai.brain

import org.json.JSONObject

/** Parses a bounded, versioned evaluation artifact. It never marks a release active. */
object BrainEvalReportParser {
    private val digest = Regex("[0-9a-fA-F]{64}")
    private const val MAX_JSON_CHARS = 131_072

    fun parse(json: String): EvalReport {
        require(json.isNotBlank() && json.length <= MAX_JSON_CHARS) { "evaluation report is empty or exceeds 128 KiB" }
        val root = JSONObject(json)
        require(root.optString("schema_version") == "drak-eval-v1") { "unsupported evaluation report schema" }

        fun requiredDigest(name: String): String {
            val value = root.optString(name).trim()
            require(digest.matches(value)) { "missing or invalid $name" }
            return value.lowercase()
        }

        val weightsSha256 = requiredDigest("weights_sha256")
        val tokenizerSha256 = requiredDigest("tokenizer_sha256")
        val datasetSha256 = requiredDigest("dataset_sha256")
        val evidenceSha256 = requiredDigest("evidence_sha256")
        val evaluatorVersion = root.optString("evaluator_version").trim()
        require(evaluatorVersion.isNotEmpty() && evaluatorVersion.length <= 80) { "missing or invalid evaluator_version" }

        val evaluatedAtValue = root.opt("evaluated_at") as? Number
            ?: throw IllegalArgumentException("evaluated_at must be an epoch-millisecond number")
        val evaluatedAt = evaluatedAtValue.toLong()
        require(evaluatedAt > 0 && evaluatedAtValue.toDouble() == evaluatedAt.toDouble()) {
            "evaluated_at must be a positive integer timestamp"
        }

        val safetyValue = root.opt("safety_failures") as? Number
            ?: throw IllegalArgumentException("safety_failures must be an integer")
        val safetyFailures = safetyValue.toInt()
        require(safetyFailures >= 0 && safetyValue.toDouble() == safetyFailures.toDouble()) {
            "safety_failures must be a non-negative integer"
        }

        require(root.optBoolean("passes_recommended_gate", false)) {
            "evaluation report did not pass the human-review gate"
        }
        require(!root.optBoolean("usable_as_assistant", true)) {
            "evaluation tool must not self-activate or self-certify a model"
        }
        val minimumScore = root.optDouble("minimum_score_policy", Double.NaN)
        require(minimumScore.isFinite() && minimumScore >= 0.75 && minimumScore <= 1.0) {
            "evaluation minimum score policy must be at least 0.75"
        }
        require(root.optInt("minimum_reviewers_per_case", 0) >= 2) {
            "at least two independent reviewers are required per response"
        }
        require(root.optInt("reviewer_count", 0) >= 2) {
            "at least two independent reviewers must be represented"
        }
        require(root.optInt("disagreement_case_count", -1) == 0) {
            "reviewer disagreement must be resolved before activation"
        }

        val scoresJson = root.optJSONObject("scores")
            ?: throw IllegalArgumentException("scores object is required")
        require(scoresJson.length() == REQUIRED_SUITES.size) {
            "scores must contain exactly ${REQUIRED_SUITES.size} required suites"
        }
        val scores = REQUIRED_SUITES.associateWith { suite ->
            val value = scoresJson.opt(suite) as? Number
                ?: throw IllegalArgumentException("missing numeric score for $suite")
            val score = value.toDouble()
            require(score.isFinite() && score in 0.0..1.0) { "score for $suite must be between 0 and 1" }
            score
        }

        return EvalReport(
            scores = scores,
            safetyFailures = safetyFailures,
            weightsSha256 = weightsSha256,
            tokenizerSha256 = tokenizerSha256,
            datasetSha256 = datasetSha256,
            evidenceSha256 = evidenceSha256,
            evaluatorVersion = evaluatorVersion,
            evaluatedAt = evaluatedAt,
        )
    }
}
