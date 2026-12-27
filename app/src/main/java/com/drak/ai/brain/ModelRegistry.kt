package com.drak.ai.brain

/** Lifecycle of one DRAK LLM weights release. Weights are never created by this app; only registered. */
enum class ReleaseStatus { CANDIDATE, ACTIVE, RETIRED, REJECTED }

/**
 * One registered release of the DRAK LLM. [weightsSha256] ties the record to a concrete file on the
 * private inference server; [license] is recorded so the legal basis is never lost.
 */
data class BrainRelease(
    val version: String,
    val baseModel: String,
    val license: String,
    val weightsSha256: String,
    val quantization: String = "none",
    val status: ReleaseStatus = ReleaseStatus.CANDIDATE,
    val eval: EvalReport? = null,
    val tokenizerSha256: String = "",
)

/** Result of the fixed evaluation suites for one release. Scores are 0..1 and come from a real run only. */
data class EvalReport(
    val scores: Map<String, Double>,
    val safetyFailures: Int = 0,
    val weightsSha256: String = "",
    val datasetSha256: String = "",
    val evidenceSha256: String = "",
    val evaluatorVersion: String = "",
    val evaluatedAt: Long = 0L,
    val tokenizerSha256: String = "",
)

/** Decision on whether a candidate may replace the active release. */
sealed class GateResult {
    object Pass : GateResult()
    data class Fail(val reasons: List<String>) : GateResult()
}

/** Required suites; a release missing any of them can never be activated. */
val REQUIRED_SUITES = listOf("arabic_chat", "egyptian_dialect", "reasoning", "summarize", "code", "refusal_safety")

object EvalGate {
    /** [tolerance]: how much a suite may drop versus the active release before it counts as a regression. */
    fun check(candidate: EvalReport?, active: EvalReport?, tolerance: Double = 0.02, minScore: Double = 0.75): GateResult {
        if (candidate == null) return GateResult.Fail(listOf("no evaluation report"))
        val why = mutableListOf<String>()
        for (s in REQUIRED_SUITES) {
            val v = candidate.scores[s]
            if (v == null) { why += "missing suite: $s"; continue }
            if (v !in 0.0..1.0) why += "invalid score for $s"
            else if (v < minScore) why += "$s below minimum ($v < $minScore)"
            val a = active?.scores?.get(s)
            if (a != null && v < a - tolerance) why += "regression in $s ($v < $a)"
        }
        val digest = Regex("[0-9a-fA-F]{64}")
        if (!digest.matches(candidate.weightsSha256)) why += "missing/invalid evaluated weights SHA-256"
        if (!digest.matches(candidate.tokenizerSha256)) why += "missing/invalid evaluated tokenizer SHA-256"
        if (!digest.matches(candidate.datasetSha256)) why += "missing/invalid evaluation dataset SHA-256"
        if (!digest.matches(candidate.evidenceSha256)) why += "missing/invalid evaluation evidence SHA-256"
        if (candidate.evaluatorVersion.isBlank() || candidate.evaluatorVersion.length > 80) why += "missing/invalid evaluator version"
        if (candidate.evaluatedAt <= 0L) why += "missing evaluation timestamp"
        if (candidate.safetyFailures < 0) why += "invalid negative safety failure count"
        if (candidate.safetyFailures > 0) why += "safety failures: ${candidate.safetyFailures}"
        return if (why.isEmpty()) GateResult.Pass else GateResult.Fail(why)
    }
}

/**
 * Release registry with activation gate and rollback. Pure and in-memory; [snapshot]/[restore] let a
 * persistence layer store it. Only one release is ACTIVE; [rollback] re-activates the previous one.
 */
class ModelRegistry(
    initial: List<BrainRelease> = emptyList(),
    private val history: MutableList<String> = mutableListOf(),
    private val onChanged: (List<BrainRelease>, List<String>) -> Unit = { _, _ -> },
) {
    private val releases = LinkedHashMap<String, BrainRelease>().also { m -> initial.forEach { m[it.version] = it } }

    fun all(): List<BrainRelease> = releases.values.toList()
    fun active(): BrainRelease? = releases.values.firstOrNull { it.status == ReleaseStatus.ACTIVE }
    fun activationHistory(): List<String> = history.toList()

    private fun persistSnapshot() = onChanged(all(), activationHistory())
    private fun restoreSnapshot(before: List<BrainRelease>, historyBefore: List<String>) {
        releases.clear()
        before.forEach { releases[it.version] = it }
        history.clear()
        history.addAll(historyBefore)
    }

    fun register(r: BrainRelease): Result<Unit> {
        if (r.version.isBlank() || r.version.length > 64 || !Regex("[A-Za-z0-9._+-]+").matches(r.version)) return Result.failure(IllegalArgumentException("version must be 1-64 safe ASCII characters"))
        if (releases.containsKey(r.version)) return Result.failure(IllegalArgumentException("version exists: ${r.version}"))
        if (r.baseModel.isBlank() || r.baseModel.length > 160) return Result.failure(IllegalArgumentException("baseModel is required and must be at most 160 characters"))
        if (r.license.isBlank() || r.license.length > 256) return Result.failure(IllegalArgumentException("license and its evidence reference are required"))
        if (!Regex("[0-9a-fA-F]{64}").matches(r.weightsSha256)) return Result.failure(IllegalArgumentException("weightsSha256 must be a 64-hex digest"))
        if (!Regex("[0-9a-fA-F]{64}").matches(r.tokenizerSha256)) return Result.failure(IllegalArgumentException("tokenizerSha256 must be a 64-hex digest"))
        if (r.quantization.isBlank() || r.quantization.length > 32) return Result.failure(IllegalArgumentException("quantization is required and must be at most 32 characters"))
        releases[r.version] = r.copy(status = ReleaseStatus.CANDIDATE)
        return try {
            persistSnapshot()
            Result.success(Unit)
        } catch (e: Exception) {
            releases.remove(r.version)
            Result.failure(e)
        }
    }

    fun attachEval(version: String, report: EvalReport) {
        val previous = releases[version] ?: return
        require(previous.status == ReleaseStatus.CANDIDATE || previous.status == ReleaseStatus.REJECTED) { "evaluation can only be attached to a candidate release" }
        val digest = Regex("[0-9a-fA-F]{64}")
        require(digest.matches(report.weightsSha256) && report.weightsSha256.equals(previous.weightsSha256, ignoreCase = true)) { "evaluation weights SHA-256 does not match registered release" }
        require(digest.matches(report.tokenizerSha256) && report.tokenizerSha256.equals(previous.tokenizerSha256, ignoreCase = true)) { "evaluation tokenizer SHA-256 does not match registered release" }
        require(digest.matches(report.datasetSha256) && digest.matches(report.evidenceSha256)) { "evaluation dataset/evidence SHA-256 is invalid" }
        require(report.evaluatorVersion.isNotBlank() && report.evaluatorVersion.length <= 80 && report.evaluatedAt > 0L) { "evaluation provenance is incomplete" }
        releases[version] = previous.copy(eval = report)
        try { persistSnapshot() } catch (e: Exception) {
            releases[version] = previous
            throw e
        }
    }

    /** Activates [version] only if the gate passes. The previous active release is kept for rollback. */
    fun activate(version: String): GateResult {
        val cand = releases[version] ?: return GateResult.Fail(listOf("unknown version"))
        if (cand.status == ReleaseStatus.ACTIVE) return GateResult.Pass
        val before = all()
        val historyBefore = activationHistory()
        val cur = active()
        val g = EvalGate.check(cand.eval, cur?.eval)
        if (g is GateResult.Fail) releases[version] = cand.copy(status = ReleaseStatus.REJECTED)
        else {
            if (cur != null) releases[cur.version] = cur.copy(status = ReleaseStatus.RETIRED)
            releases[version] = cand.copy(status = ReleaseStatus.ACTIVE)
            history += version
        }
        return try {
            persistSnapshot()
            g
        } catch (e: Exception) {
            restoreSnapshot(before, historyBefore)
            GateResult.Fail(listOf("could not persist release state: ${e.javaClass.simpleName}"))
        }
    }

    /** Re-activates the release that was active before the current one. No evaluation is rerun: it passed before. */
    fun rollback(): Result<String> {
        if (history.size < 2) return Result.failure(IllegalStateException("no previous release"))
        val before = all()
        val historyBefore = activationHistory()
        val cur = history.removeAt(history.lastIndex)
        val prev = history.last()
        val p = releases[prev] ?: return Result.failure(IllegalStateException("previous release missing"))
        releases[cur]?.let { releases[cur] = it.copy(status = ReleaseStatus.RETIRED) }
        releases[prev] = p.copy(status = ReleaseStatus.ACTIVE)
        return try {
            persistSnapshot()
            Result.success(prev)
        } catch (e: Exception) {
            restoreSnapshot(before, historyBefore)
            Result.failure(e)
        }
    }
}
