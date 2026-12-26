package com.drak.ai

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.ai.ProviderKind
import com.drak.ai.ai.ProviderManager
import com.drak.ai.data.DrakDb
import com.drak.ai.data.KeyStore
import com.drak.ai.security.KeystoreCrypto
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProvidersTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "prov_${System.nanoTime()}.db"
    private lateinit var db: DrakDb
    private lateinit var keys: KeyStore
    private lateinit var pm: ProviderManager
    private lateinit var server: MockWebServer

    @Before fun setUp() {
        db = DrakDb(ctx, name); keys = KeyStore(ctx, KeystoreCrypto("drak_test_prov"))
        keys.deleteAllKeys()
        server = MockWebServer().also { it.start() }
        pm = ProviderManager(keys, db, db, baseUrls = mapOf(ProviderKind.OPENAI to "http://127.0.0.1:${server.port}"))
    }
    @After fun tearDown() { server.shutdown(); keys.deleteAllKeys(); db.close(); ctx.deleteDatabase(name) }

    @Test fun builtInsAreSeededAndNeedKeys() {
        val l = pm.list()
        assertEquals(setOf("chatgpt", "claude", "gemini"), l.filter { it.builtIn }.map { it.config.id }.toSet())
        assertTrue(l.none { it.hasKey })
    }

    @Test fun keyMakesProviderUsableAndDisableIsRespected() {
        keys.geminiKey = "AIza-test-key-0000000000000000"
        assertTrue(pm.info("gemini")!!.hasKey)
        pm.setEnabled("gemini", false)
        assertFalse(pm.candidates().first { it.id == "gemini" }.enabled)
        val e = runCatching { runBlocking { pm.live("gemini").reply("s", emptyList()) } }.exceptionOrNull()
        assertTrue(e!!.message!!.contains("معطّل"))
    }

    @Test fun customProviderValidationAndNormalization() {
        assertNotNull(pm.addCustom("", "https://x", "m", ""))
        assertNotNull(pm.addCustom("bad", "ftp://x", "m", ""))
        assertNotNull(pm.addCustom("Insecure Remote", "http://example.com", "m", ""))
        assertNull(pm.addCustom("Local Model", "http://127.0.0.1:11434/v1", "llama", ""))
        assertNull(pm.addCustom("My Server", "https://example.com/v1/", "llama", "secret-key-123"))
        val c = pm.list().first { it.config.displayName == "My Server" }
        assertEquals("custom_my_server", c.config.id)
        assertEquals("llama", c.config.model)
        assertNotNull(pm.addCustom("My Server", "https://example.com", "m", ""))   // duplicate
        pm.remove(c.config.id); assertNull(pm.info(c.config.id))
        assertEquals("https://example.com", ProviderManager.normalizeBase("https://example.com/v1/"))
    }

    @Test fun connectionTestRecordsSuccessWithRealRoundTrip() = runBlocking {
        keys.openAiKey = "sk-test-aaaaaaaaaaaaaaaaaaaa"
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"OK"}}]}"""))
        val msg = pm.test("chatgpt")
        assertTrue(msg, msg.contains("متصل"))
        val c = db.getProvider("chatgpt")!!
        assertEquals("OK", c.lastStatus); assertNotNull(c.lastOkAt)
        val req = server.takeRequest()
        assertEquals("Bearer sk-test-aaaaaaaaaaaaaaaaaaaa", req.getHeader("Authorization"))
    }

    @Test fun connectionTestRecordsAuthFailureAndRedactsKey() = runBlocking {
        keys.openAiKey = "sk-test-bbbbbbbbbbbbbbbbbbbb"
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"bad key sk-test-bbbbbbbbbbbbbbbbbbbb"}"""))
        val msg = pm.test("chatgpt")
        assertTrue(msg.contains("فشل"))
        val c = db.getProvider("chatgpt")!!
        assertEquals("FAILED", c.lastStatus)
        assertFalse(c.lastError!!.contains("bbbbbbbbbbbb"))
        assertTrue(db.recentEvents(10).none { it.message.contains("bbbbbbbbbbbb") })
    }

    @Test fun modelListIsFetchedAndParsed() = runBlocking {
        keys.openAiKey = "sk-test-cccccccccccccccccccc"
        server.enqueue(MockResponse().setBody("""{"data":[{"id":"gpt-b"},{"id":"gpt-a"}]}"""))
        assertEquals(listOf("gpt-a", "gpt-b"), pm.listModels("chatgpt"))
        assertEquals(listOf("g-1"), pm.parseModelIds(ProviderKind.GEMINI,
            """{"models":[{"name":"models/g-1","supportedGenerationMethods":["generateContent"]},{"name":"models/emb","supportedGenerationMethods":["embedContent"]}]}"""))
    }

    @Test fun missingKeyIsReportedWithoutNetwork() = runBlocking {
        assertTrue(pm.test("claude").contains("لا يوجد"))
        assertEquals(0, server.requestCount)
    }

    @Test fun drakBrainConfigureTestAndClear() {
        assertNull(pm.brain())
        assertNotNull(pm.configureBrain("http://example.com", "drak-llm", ""))              // plain HTTP to a remote host is refused
        assertNotNull(pm.configureBrain("https://gpu.example.com", "", ""))              // model name required
        assertNotNull(pm.configureBrain("http://127.0.0.1:${server.port}", "drak-llm", "tok-123456"))
        assertNull(pm.brain())
        assertFalse(pm.info("drak-llm")?.hasKey ?: false)
        assertNull(pm.configureBrain("http://127.0.0.1:${server.port}", "drak-llm", "tok-123456789012345678901234"))
        val c = pm.brain()!!
        assertEquals("drak-llm", c.id); assertTrue(pm.info("drak-llm")!!.hasKey)
        assertNotNull(pm.configureBrain("http://127.0.0.1:${server.port}", "drak-llm", "short")) // invalid replacement must not overwrite saved token
        assertTrue(pm.info("drak-llm")!!.hasKey)
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"OK"}}]}"""))
        server.enqueue(MockResponse().setBody("""{"model_id":"drak-llm","format":"drak-llm-pytorch","weights_sha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","tokenizer_sha256":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","pretrained_weights_used":false,"third_party_model_outputs_used":false}"""))
        // not routed through the OPENAI base-url override: the brain uses its own configured address
        val r = runBlocking { pm.test("drak-llm") }
        assertTrue(r, r.startsWith("متصل"))
        assertEquals("OK", pm.brain()!!.lastStatus)
        assertEquals("a".repeat(64), pm.verifiedDRAKWeightsSha256())
        pm.setModel("drak-llm", "different-model")
        assertNull(pm.verifiedDRAKWeightsSha256()) // model changes invalidate the tested weights identity
        pm.setModel("drak-llm", "drak-llm")
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"OK"}}]}"""))
        server.enqueue(MockResponse().setBody("""{"model_id":"drak-llm","format":"drak-llm-pytorch","weights_sha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","tokenizer_sha256":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","pretrained_weights_used":false,"third_party_model_outputs_used":false}"""))
        assertTrue(runBlocking { pm.test("drak-llm") }.startsWith("متصل"))
        assertEquals("a".repeat(64), pm.verifiedDRAKWeightsSha256())
        val req = server.takeRequest()
        assertTrue(req.path!!.endsWith("/chat/completions")); assertEquals("Bearer tok-123456789012345678901234", req.getHeader("Authorization"))
        val statusReq = server.takeRequest()
        assertEquals("/drak/status", statusReq.path)
        assertEquals("Bearer tok-123456789012345678901234", statusReq.getHeader("Authorization"))
        pm.clearBrain(); assertNull(pm.brain()); assertNull(pm.verifiedDRAKWeightsSha256())
    }
}
