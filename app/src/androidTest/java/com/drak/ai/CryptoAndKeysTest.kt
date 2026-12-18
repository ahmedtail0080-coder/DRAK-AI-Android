package com.drak.ai

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.data.KeyStore
import com.drak.ai.security.KeystoreCrypto
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CryptoAndKeysTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun roundTrip() {
        val c = KeystoreCrypto("drak_test_alias")
        val enc = c.encrypt("sk-secret-123")
        assertNotEquals("sk-secret-123", enc)
        assertFalse(enc.contains("secret"))
        assertEquals("sk-secret-123", c.decrypt(enc))
        c.deleteKey()
    }

    @Test fun tamperedCiphertextIsRejected() {
        val c = KeystoreCrypto("drak_test_alias2")
        val enc = c.encrypt("value")
        val bytes = android.util.Base64.decode(enc, android.util.Base64.NO_WRAP)
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 1).toByte()
        assertNull(c.decrypt(android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)))
        assertNull(c.decrypt("garbage"))
        c.deleteKey()
    }

    @Test fun keysAreStoredEncryptedAndDeletable() {
        val crypto = KeystoreCrypto("drak_test_alias3")
        val ks = KeyStore(ctx, crypto)
        ks.openAiKey = "sk-test-aaaaaaaaaaaaaaaaaaaa"; ks.anthropicKey = "sk-ant-bbbbbbbbbbbbbbbb"
        assertEquals("sk-test-aaaaaaaaaaaaaaaaaaaa", ks.openAiKey)
        val raw = ctx.getSharedPreferences("drak_secure_v2", 0).all.values.joinToString()
        assertFalse("keys must not be stored in plain text", raw.contains("aaaaaaaa") || raw.contains("bbbbbbbb"))
        assertTrue(ks.ready)
        ks.deleteAllKeys()
        assertEquals("", ks.openAiKey); assertFalse(ks.hasAnthropic)
    }
}
