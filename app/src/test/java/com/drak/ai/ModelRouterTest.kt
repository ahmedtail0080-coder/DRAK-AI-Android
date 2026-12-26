package com.drak.ai

import com.drak.ai.ai.Candidate
import com.drak.ai.ai.ModelRouter
import com.drak.ai.ai.TaskNeeds
import org.junit.Assert.*
import org.junit.Test

class ModelRouterTest {
    private val a = Candidate("a", true, true, supportsTools = true, supportsImages = true, costTier = 1, speedTier = 2)
    private val b = Candidate("b", true, true, supportsTools = true, supportsImages = false, costTier = 2, speedTier = 1)
    private val c = Candidate("c", true, true, supportsTools = false, supportsImages = false, costTier = 1, speedTier = 3)

    @Test fun excludesDisabledAndKeylessProviders() {
        val r = ModelRouter.rank(listOf(a.copy(enabled = false), b.copy(hasKey = false), c), TaskNeeds())
        assertEquals(listOf("c"), r.map { it.id })
    }

    @Test fun respectsCapabilityNeeds() {
        assertEquals(listOf("a", "b"), ModelRouter.rank(listOf(a, b, c), TaskNeeds(tools = true)).map { it.id })
        assertEquals(listOf("a"), ModelRouter.rank(listOf(a, b, c), TaskNeeds(images = true)).map { it.id })
    }

    @Test fun preferredWinsThenCostThenSpeed() {
        assertEquals("b", ModelRouter.rank(listOf(a, b, c), TaskNeeds(), preferredId = "b").first().id)
        assertEquals("a", ModelRouter.rank(listOf(a, b, c), TaskNeeds(preferCheap = true)).first().id)
        assertEquals("b", ModelRouter.rank(listOf(a, b, c), TaskNeeds(preferSpeed = true)).first().id)
    }

    @Test fun nobodyEligibleGivesEmptyList() {
        assertTrue(ModelRouter.rank(listOf(c), TaskNeeds(images = true)).isEmpty())
    }

    @Test fun approvedWeightsRequireExactValidSha256Match() {
        val digest = "a".repeat(64)
        assertTrue(ModelRouter.matchesApprovedWeights(digest, digest))
        assertTrue(ModelRouter.matchesApprovedWeights(digest.uppercase(), digest))
        assertFalse(ModelRouter.matchesApprovedWeights(digest, "b".repeat(64)))
        assertFalse(ModelRouter.matchesApprovedWeights(null, digest))
        assertFalse(ModelRouter.matchesApprovedWeights(digest, null))
        assertFalse(ModelRouter.matchesApprovedWeights("not-a-hash", digest))
        assertFalse(ModelRouter.matchesApprovedWeights(digest, "a".repeat(63)))
    }

    @Test fun coreBrainUsesPrivateDrakOnlyByDefaultAndNeverSilentlyFallsBack() {
        val drak = Candidate("drak-llm", true, true, supportsTools = false, supportsImages = false, costTier = 1, speedTier = 3)
        val commercial = Candidate("chatgpt", true, true, supportsTools = true, supportsImages = true, costTier = 1, speedTier = 1)
        val blocked = ModelRouter.rankCoreBrain(listOf(commercial, drak), "drak-llm", cloudFallback = false)
        assertTrue(blocked.isEmpty()) // no release has been approved
        val ranked = ModelRouter.rankCoreBrain(listOf(commercial, drak), "drak-llm", cloudFallback = false, drakApproved = true)
        assertEquals(listOf("drak-llm"), ranked.map { it.id })
        assertTrue(ModelRouter.rankCoreBrain(listOf(commercial), "drak-llm", cloudFallback = false, drakApproved = true).isEmpty())
        assertEquals(listOf("chatgpt"), ModelRouter.rankCoreBrain(listOf(commercial, drak), "drak-llm", cloudFallback = true).map { it.id })
    }

    @Test fun explicitCloudFallbackFollowsApprovedDrakInsteadOfReplacingIt() {
        val drak = Candidate("drak-llm", true, true, supportsTools = false, supportsImages = false, costTier = 1, speedTier = 3)
        val commercial = Candidate("chatgpt", true, true, supportsTools = true, supportsImages = true, costTier = 1, speedTier = 1)
        val other = Candidate("private-local", true, true, supportsTools = false, supportsImages = false, costTier = 1, speedTier = 2)
        val ranked = ModelRouter.rankCoreBrain(
            listOf(commercial, other, drak), "drak-llm", cloudFallback = true, drakApproved = true,
        )
        assertEquals(listOf("drak-llm", "private-local", "chatgpt"), ranked.map { it.id })
    }

    @Test fun disabledOrKeylessPrivateBrainIsNotUsed() {
        val drak = Candidate("drak-llm", true, false, supportsTools = false, supportsImages = false, costTier = 1, speedTier = 3)
        val commercial = Candidate("chatgpt", true, true, supportsTools = true, supportsImages = true, costTier = 1, speedTier = 1)
        assertTrue(ModelRouter.rankCoreBrain(listOf(drak, commercial), "drak-llm", cloudFallback = false).isEmpty())
        assertEquals(listOf("chatgpt"), ModelRouter.rankCoreBrain(listOf(drak, commercial), "drak-llm", cloudFallback = true).map { it.id })
    }
}
