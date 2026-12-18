package com.drak.ai

import com.drak.ai.security.Redactor
import org.junit.Assert.*
import org.junit.Test

class RedactorTest {
    @Test fun removesOpenAiAndAnthropicKeys() {
        val t = "key sk-proj-abcdefghijklmnop1234 and sk-ant-api03-ABCDEFGH_1234 end"
        val r = Redactor.redact(t)
        assertFalse(r.contains("abcdefghijklmnop"))
        assertFalse(r.contains("ABCDEFGH_1234"))
        assertTrue(r.contains("[REDACTED]"))
    }
    @Test fun removesBearerAndHeaderForms() {
        assertFalse(Redactor.redact("Authorization: Bearer abcdef0123456789xyz").contains("abcdef0123456789xyz"))
        assertFalse(Redactor.redact("x-api-key: supersecretvalue123").contains("supersecretvalue123"))
    }
    @Test fun leavesNormalTextAlone() = assertEquals("مرحبا بالعالم hello", Redactor.redact("مرحبا بالعالم hello"))
}
