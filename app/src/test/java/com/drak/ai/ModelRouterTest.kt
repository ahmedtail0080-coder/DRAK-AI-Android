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

    @Test fun approvedModelRequiresBothCheckpointAndTokenizerHashes() {
        val weights = "a".repeat(64)
        val tokenizer = "b".repeat(64)
        assertTrue(ModelRouter.matchesApprovedModel(weights, weights.uppercase(), tokenizer, tokenizer))
        assertFalse(ModelRouter.matchesApprovedModel(weights, weights, tokenizer, "c".repeat(64)))
        assertFalse(ModelRouter.matchesApprovedModel(weights, "c".repeat(64), tokenizer, tokenizer))
        assertFalse(ModelRouter.matchesApprovedModel(weights, weights, null, tokenizer))
        assertFalse(ModelRouter.matchesApprovedModel(weights, weights, tokenizer, null))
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

    @Test fun coreRouteBlocksUnapprovedDrakWithoutCloudFallback() {
        val drak = Candidate("drak-llm", true, true, supportsTools = false, supportsImages = false, costTier = 1, speedTier = 3)
        val cloud = Candidate("chatgpt", true, true, supportsTools = true, supportsImages = true, costTier = 1, speedTier = 1)
        assertTrue(
            ModelRouter.rankCoreBrain(
                listOf(drak, cloud), "drak-llm", cloudFallback = false, drakApproved = false,
            ).isEmpty(),
        )
    }

    @Test fun coreRouteUsesApprovedDrakFirstAndOnlyOptsIntoCloudFallback() {
        val drak = Candidate("drak-llm", true, true, supportsTools = false, supportsImages = false, costTier = 1, speedTier = 3)
        val cloud = Candidate("chatgpt", true, true, supportsTools = true, supportsImages = true, costTier = 1, speedTier = 1)
        val privateLocal = Candidate("private-local", true, true, supportsTools = false, supportsImages = false, costTier = 1, speedTier = 2)

        assertEquals(
            listOf("drak-llm"),
            ModelRouter.rankCoreBrain(
                listOf(cloud, drak, privateLocal), "drak-llm",
                cloudFallback = false, drakApproved = true,
            ).map { it.id },
        )
        assertEquals(
            listOf("drak-llm", "chatgpt", "private-local"),
            ModelRouter.rankCoreBrain(
                listOf(cloud, drak, privateLocal), "drak-llm",
                cloudFallback = true, drakApproved = true,
            ).map { it.id },
        )
        assertEquals(
            listOf("chatgpt", "private-local"),
            ModelRouter.rankCoreBrain(
                listOf(cloud, drak, privateLocal), "drak-llm",
                cloudFallback = true, drakApproved = false,
            ).map { it.id },
        )
    }
}
