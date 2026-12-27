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
    private var activeDrakHash: String? = null
    private var activeDrakTokenizerHash: String? = null

    @Before fun setUp() {
        db = DrakDb(ctx, name); keys = KeyStore(ctx, KeystoreCrypto("drak_test_prov"))
        keys.deleteAllKeys()
        server = MockWebServer().also { it.start() }
        pm = ProviderManager(
            keys, db, db,
            baseUrls = mapOf(ProviderKind.OPENAI to "http://127.0.0.1:${server.port}"),
            activeDrakWeightsSha256 = { activeDrakHash },
            activeDrakTokenizerSha256 = { activeDrakTokenizerHash },
        )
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

    @Test fun activeBrainReleaseAndEvaluationPersistAcrossRegistryReload() {
        val registry = db.brainReleases.loadRegistry()
        val weights = "1".repeat(64)
        val tokenizer = "4".repeat(64)
        val dataset = "2".repeat(64)
        val evidence = "3".repeat(64)
        val score = com.drak.ai.brain.REQUIRED_SUITES.associateWith { 0.90 }
        val report = com.drak.ai.brain.EvalReport(
            scores = score,
            safetyFailures = 0,
            weightsSha256 = weights,
            tokenizerSha256 = tokenizer,
            datasetSha256 = dataset,
            evidenceSha256 = evidence,
            evaluatorVersion = "test-human-review-v1",
            evaluatedAt = System.currentTimeMillis(),
        )

        assertTrue(registry.register(com.drak.ai.brain.BrainRelease(
            version = "0.1.0", baseModel = "drak-transformer", license = "CC-BY-4.0",
            weightsSha256 = weights, tokenizerSha256 = tokenizer, quantization = "none",
        )).isSuccess)
        registry.attachEval("0.1.0", report)
        assertEquals(com.drak.ai.brain.GateResult.Pass, registry.activate("0.1.0"))

        val loaded = db.brainReleases.loadRegistry()
        assertEquals("0.1.0", loaded.active()?.version)
        assertEquals(weights, loaded.active()?.weightsSha256)
        assertEquals(tokenizer, loaded.active()?.tokenizerSha256)
        assertEquals(tokenizer, loaded.active()?.eval?.tokenizerSha256)
        assertEquals(dataset, loaded.active()?.eval?.datasetSha256)
        assertEquals(evidence, loaded.active()?.eval?.evidenceSha256)
        assertEquals(score, loaded.active()?.eval?.scores)
        assertEquals(listOf("0.1.0"), loaded.activationHistory())
    }

    @Test fun drakBrainConfigureTestAndClear() = runBlocking {
        val weightsSha = "a".repeat(64)
        val tokenizerSha = "b".repeat(64)
        val token = "tok-123456789012345678901234"

        assertNull(pm.brain())
        assertNotNull(pm.configureBrain("http://example.com", "drak-llm", token)) // remote cleartext HTTP is refused
        assertNotNull(pm.configureBrain("https://gpu.example.com", "", token)) // model name is required
        assertNotNull(pm.configureBrain("http://127.0.0.1:${server.port}", "drak-llm", "short"))
        assertNull(pm.configureBrain("http://127.0.0.1:${server.port}", "drak-llm", token))
        val config = pm.brain()!!
        assertEquals("drak-llm", config.id)
        assertTrue(pm.info("drak-llm")!!.hasKey)

        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"OK"}}]}"""))
        server.enqueue(MockResponse().setBody(
            """{"model_id":"drak-llm","format":"drak-llm-pytorch","weights_origin":"random-init","pretrained_weights_used":false,"third_party_model_outputs_used":false,"weights_sha256":"$weightsSha","tokenizer_sha256":"$tokenizerSha"}""",
        ))
        val tested = pm.test("drak-llm")
        assertTrue(tested, tested.contains("بصمة"))
        assertEquals(weightsSha, pm.verifiedDRAKWeightsSha256())
        assertEquals(tokenizerSha, pm.verifiedDRAKTokenizerSha256())
        assertEquals("OK", pm.brain()!!.lastStatus)

        val ping = server.takeRequest()
        assertTrue(ping.path!!.endsWith("/v1/chat/completions"))
        assertEquals("Bearer $token", ping.getHeader("Authorization"))
        val identity = server.takeRequest()
        assertEquals("/drak/status", identity.path)
        assertEquals("Bearer $token", identity.getHeader("Authorization"))

        // A previously verified endpoint is still blocked unless its hash is activated in SQLite.
        val noRelease = runCatching {
            pm.live("drak-llm").reply("system", listOf(com.drak.ai.model.ChatTurn("user", "hello")))
        }.exceptionOrNull()
        assertNotNull(noRelease)
        assertTrue(noRelease!!.message!!.contains("لا يوجد إصدار DRAK نشط"))
        assertEquals(2, server.requestCount)

        // A live server fingerprint mismatch blocks the request before a chat completion is sent.
        activeDrakHash = weightsSha
        activeDrakTokenizerHash = "d".repeat(64)
        server.enqueue(MockResponse().setBody(
            """{"model_id":"drak-llm","format":"drak-llm-pytorch","weights_origin":"random-init","pretrained_weights_used":false,"third_party_model_outputs_used":false,"weights_sha256":"$weightsSha","tokenizer_sha256":"$tokenizerSha"}""",
        ))
        val mismatch = runCatching {
            pm.live("drak-llm").reply("system", listOf(com.drak.ai.model.ChatTurn("user", "hello")))
        }.exceptionOrNull()
        assertNotNull(mismatch)
        assertTrue(mismatch!!.message!!.contains("لا تطابق"))
        assertEquals(3, server.requestCount)

        // Only the exact active digest allows inference; the live hash is re-probed for every call.
        activeDrakHash = weightsSha
        activeDrakTokenizerHash = tokenizerSha
        server.enqueue(MockResponse().setBody(
            """{"model_id":"drak-llm","format":"drak-llm-pytorch","weights_origin":"random-init","pretrained_weights_used":false,"third_party_model_outputs_used":false,"weights_sha256":"$weightsSha","tokenizer_sha256":"$tokenizerSha"}""",
        ))
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"رد عربي"}}]}"""))
        val answer = pm.live("drak-llm").reply("system", listOf(com.drak.ai.model.ChatTurn("user", "hello")))
        assertEquals("رد عربي", answer)
        assertEquals(5, server.requestCount)
        assertEquals("/drak/status", server.takeRequest().path)
        assertTrue(server.takeRequest().path!!.endsWith("/v1/chat/completions"))

        pm.clearBrain()
        assertNull(pm.brain())
        assertNull(pm.verifiedDRAKWeightsSha256())
        assertNull(pm.verifiedDRAKTokenizerSha256())
    }
}
