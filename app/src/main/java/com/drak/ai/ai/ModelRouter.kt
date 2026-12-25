package com.drak.ai.ai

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
}
