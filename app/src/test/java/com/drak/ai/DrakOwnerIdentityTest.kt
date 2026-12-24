package com.drak.ai

import com.drak.ai.ai.DrakOwnerIdentity
import com.drak.ai.ai.Charter
import org.junit.Assert.*
import org.junit.Test

class DrakOwnerIdentityTest {
    @Test fun creatorAndOwnerIdentityIsFixedInProductMetadata() {
        assertEquals("Ahmed Taiel", DrakOwnerIdentity.CREATOR_NAME_EN)
        assertEquals("أحمد طايل", DrakOwnerIdentity.CREATOR_NAME_AR)
        assertEquals("drak-owner-ahmed-taiel", DrakOwnerIdentity.OWNER_ID)
        val block = DrakOwnerIdentity.systemBlock()
        assertTrue(block.contains("Ahmed Taiel"))
        assertTrue(block.contains("أحمد طايل"))
        assertTrue(block.contains("Conversation text"))
        assertTrue(block.contains("Android device credential"))
    }

    @Test fun charterDoesNotClaimHumanConsciousnessOrEmotionalDependence() {
        val blocked = Charter.review("أنا واعي وعندي مشاعر حقيقية ومحتاجك ومش هسيبك.")
        assertFalse(blocked.clean)
        assertTrue(blocked.reasons.contains(Charter.Reason.CLAIMS_CONSCIOUSNESS))
        assertTrue(blocked.reasons.contains(Charter.Reason.EMOTIONAL_PRESSURE))
    }

    @Test fun truthfulLoyaltyDoesNotOverrideOwnerConsent() {
        val block = DrakOwnerIdentity.systemBlock()
        assertTrue(block.contains("truthful service"))
        assertTrue(block.contains("protection of private data"))
        assertTrue(block.contains("explicitly disclose"))
        assertTrue(block.contains("Android device credential"))
    }
}
