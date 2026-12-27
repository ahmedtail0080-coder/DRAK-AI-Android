package com.drak.ai.ai

import java.security.MessageDigest

/** What the router knows about a provider. Tiers are coarse, static heuristics (1 = cheapest / fastest). */
data class Candidate(
    val id: String, val enabled: Boolean, val hasKey: Boolean,
    val supportsTools: Boolean, val supportsImages: Boolean, val costTier: Int, val speedTier: Int,
)

data class TaskNeeds(val tools: Boolean = false, val images: Boolean = false, val preferSpeed: Boolean = false, val preferCheap: Boolean = true)

/**
 * Chooses providers for a request. Pure function: eligibility (enabled, key present, capability) first,
 * then the user's preferred id, then cost/speed. Returned order is also the fallback order.
 */
object ModelRouter {
    fun rank(all: List<Candidate>, needs: TaskNeeds, preferredId: String? = null): List<Candidate> {
        val eligible = all.filter { it.enabled && it.hasKey && (!needs.tools || it.supportsTools) && (!needs.images || it.supportsImages) }
        return eligible.sortedWith(
            compareBy<Candidate> { if (it.id == preferredId) 0 else 1 }
                .thenBy { if (needs.preferSpeed) it.speedTier else if (needs.preferCheap) it.costTier else 0 }
                .thenBy { it.speedTier }.thenBy { it.id },
        )
    }

    /** Both the checkpoint and its tokenizer define the actual inference artifact. */
    fun matchesApprovedModel(
        activeWeightsSha256: String?,
        testedWeightsSha256: String?,
        activeTokenizerSha256: String?,
        testedTokenizerSha256: String?,
    ): Boolean =
        matchesApprovedWeights(activeWeightsSha256, testedWeightsSha256) &&
            matchesApprovedWeights(activeTokenizerSha256, testedTokenizerSha256)

    /** Exact, case-insensitive SHA-256 equality; malformed/missing digests never approve a model. */
    fun matchesApprovedWeights(activeSha256: String?, testedSha256: String?): Boolean {
        val digest = Regex("^[0-9a-fA-F]{64}$")
        if (activeSha256 == null || testedSha256 == null ||
            !digest.matches(activeSha256) || !digest.matches(testedSha256)
        ) return false
        return MessageDigest.isEqual(
            activeSha256.lowercase().toByteArray(Charsets.US_ASCII),
            testedSha256.lowercase().toByteArray(Charsets.US_ASCII),
        )
    }

    /**
     * Core reasoning uses an active, evaluated, owner-controlled DRAK release first.
     * Other providers are appended only when the owner explicitly enables cloud fallback.
     */
    fun rankCoreBrain(
        all: List<Candidate>,
        drakId: String,
        cloudFallback: Boolean,
        drakApproved: Boolean,
        preferredId: String? = null,
        needs: TaskNeeds = TaskNeeds(tools = false),
    ): List<Candidate> {
        val permitted = all.filter { it.id != drakId || drakApproved }
        val drak = rank(permitted.filter { it.id == drakId }, needs, preferredId)
        val others = if (cloudFallback) rank(permitted.filter { it.id != drakId }, needs, preferredId) else emptyList()
        return drak + others
    }
}
