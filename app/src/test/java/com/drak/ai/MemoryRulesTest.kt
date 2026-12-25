package com.drak.ai

import com.drak.ai.data.MemoryRepo
import org.junit.Assert.*
import org.junit.Test

class MemoryRulesTest {
    @Test fun secretsAreRecognised() {
        assertTrue(MemoryRepo.looksSecret("my password: hunter2"))
        assertTrue(MemoryRepo.looksSecret("كلمة المرور 12345abc"))
        assertTrue(MemoryRepo.looksSecret("key sk-abcdefghijklmnopqrstuvwxyz123456"))
        assertTrue(MemoryRepo.looksSecret("AIzaSyA-abcdefghijklmnopqrstuvwxyz"))
        assertTrue("valid Luhn card number", MemoryRepo.looksSecret("card 4111 1111 1111 1111"))
    }

    @Test fun ordinaryFactsAreNotFlagged() {
        assertFalse(MemoryRepo.looksSecret("يحب الشاي بدون سكر"))
        assertFalse(MemoryRepo.looksSecret("my phone has 2GB RAM and Android 8.1"))
        assertFalse("not a Luhn number", MemoryRepo.looksSecret("order 1234 5678 9012 3456"))
    }

    @Test fun rejectionCodesHaveReasons() {
        listOf(MemoryRepo.DISABLED, MemoryRepo.BLOCKED, MemoryRepo.SECRET, MemoryRepo.EMPTY).forEach { assertTrue(MemoryRepo.reason(it).isNotBlank()); assertTrue(it < 0) }
    }
}
