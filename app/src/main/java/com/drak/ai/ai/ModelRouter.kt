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
        val scored = eligible.sortedWith(
            compareBy<Candidate> { if (it.id == preferredId) 0 else 1 }
                .thenBy { if (needs.preferSpeed) it.speedTier else if (needs.preferCheap) it.costTier else 0 }
                .thenBy { it.speedTier }.thenBy { it.id },
        )
        return scored
    }

    /**
     * A DRAK release is usable only when the persisted ACTIVE release fingerprint exactly matches
     * the fingerprint returned by the authenticated server probe in this app process.
     * An endpoint being configured, or having passed a probe for different weights, is insufficient.
     */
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
     * Core reasoning uses the activated owner-controlled DRAK release first.
     * Company/other provider fallback is included only when the owner explicitly enables cloudFallback.
     * The caller iterates this ordered list, so the opted-in fallback is attempted only after DRAK fails.
     */
    fun rankCoreBrain(
        all: List<Candidate>,
        drakId: String,
        cloudFallback: Boolean,
        drakApproved: Boolean = false,
        preferredId: String? = null,
        needs: TaskNeeds = TaskNeeds(tools = false),
    ): List<Candidate> {
        // A configured endpoint is not proof of an evaluated/activated DRAK release.
        val permitted = all.filter { it.id != drakId || drakApproved }
        val drakOnly = rank(permitted.filter { it.id == drakId }, needs, preferredId)
        val permittedFallback = if (cloudFallback) {
            rank(permitted.filter { it.id != drakId }, needs, preferredId)
        } else emptyList()
        return drakOnly + permittedFallback
    }
}
