package com.drak.ai

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.ai.BudgetBlockedException
import com.drak.ai.ai.ProviderKind
import com.drak.ai.ai.ProviderManager
import com.drak.ai.data.DrakDb
import com.drak.ai.data.KeyStore
import com.drak.ai.model.ChatTurn
import com.drak.ai.security.KeystoreCrypto
import com.drak.ai.usage.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Real SQLite + real ProviderManager/Http against a LOCAL fake OpenAI server (not the real API). */
@RunWith(AndroidJUnit4::class)
class UsageIntegrationTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "usage_${System.nanoTime()}.db"
    private lateinit var db: DrakDb
    private lateinit var keys: KeyStore
    private lateinit var server: MockWebServer
    private lateinit var pm: ProviderManager

    @Before fun setUp() {
        db = DrakDb(ctx, name); keys = KeyStore(ctx, KeystoreCrypto("drak_test_usage")).also { it.deleteAllKeys(); it.openAiKey = "sk-test-usageusageusageusage" }
        server = MockWebServer().also { it.start() }
        pm = ProviderManager(keys, db, db, baseUrls = mapOf(ProviderKind.OPENAI to "http://127.0.0.1:${server.port}"),
            accountant = UsageAccountant(db, db, db), audit = db)
    }
    @After fun tearDown() { server.shutdown(); keys.deleteAllKeys(); db.close(); ctx.deleteDatabase(name) }

    private fun ok(prompt: Int, completion: Int) = MockResponse().setBody("""{"choices":[{"message":{"content":"hi"}}],"usage":{"prompt_tokens":$prompt,"completion_tokens":$completion}}""")
    private val turns = listOf(ChatTurn("user", "hello"))
    private fun price() = db.upsertPrice(PriceEntry(providerKind = "OPENAI", model = "gpt-4o-mini", currency = "USD", inputMicroPerMTok = 1_000_000,
        outputMicroPerMTok = 2_000_000, cachedMicroPerMTok = null, effectiveFrom = 0, source = "instrumented-test", verifiedAt = 1))

    @Test fun realCallPathStoresUsageAndComputedCost() = runBlocking {
        price(); server.enqueue(ok(1000, 500))
        withContext(UsageContext(meetingId = "12", taskId = "3")) { pm.live("chatgpt").reply("s", turns) }
        val r = db.recentUsage(5).single()
        assertEquals(1000L, r.inputTokens); assertEquals(500L, r.outputTokens); assertEquals("openai.usage", r.usageSource)
        assertEquals(2000L, r.costMicro); assertEquals("USD", r.currency); assertEquals(CostBasis.COMPUTED, r.costBasis)
        assertEquals("12", r.meetingId); assertEquals("3", r.taskId)
        assertEquals(2000L, db.sumCost("USD", 0, Long.MAX_VALUE, meetingId = "12"))
        assertEquals(0L, db.sumCost("USD", 0, Long.MAX_VALUE, meetingId = "other"))
        assertEquals(0L, db.sumCost("EUR", 0, Long.MAX_VALUE))
    }

    @Test fun missingUsageIsStoredAsUnavailable() = runBlocking {
        price(); server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"hi"}}]}"""))
        pm.live("chatgpt").reply("s", turns)
        val r = db.recentUsage(5).single()
        assertNull(r.inputTokens); assertNull(r.costMicro); assertEquals(CostBasis.UNAVAILABLE, r.costBasis)
        assertTrue(r.unavailableReason!!.contains(USAGE_UNAVAILABLE))
    }

    @Test fun httpFailureIsRecordedAsFailed() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("boom"))
        runCatching { pm.live("chatgpt").reply("s", turns) }
        assertEquals("FAILED", db.recentUsage(5).single().status)
    }

    @Test fun budgetBlocksBeforeAnyNetworkTrafficAndOverrideIsAudited() = runBlocking {
        price(); db.upsertBudget(Budget(scope = BudgetScope.DAILY, scopeKey = "", currency = "USD", limitMicro = 0))
        val e = runCatching { pm.live("chatgpt").reply("s", turns) }.exceptionOrNull()
        assertTrue(e is BudgetBlockedException); assertEquals(0, server.requestCount)
        db.upsertBudget(Budget(scope = BudgetScope.DAILY, scopeKey = "", currency = "USD", limitMicro = 1))
        db.budgets().first { it.limitMicro == 0L }.let { db.deleteBudget(it.id) }
        assertTrue(runCatching { pm.live("chatgpt").reply("s", turns) }.exceptionOrNull() is BudgetBlockedException)
        server.enqueue(ok(1, 1))
        withContext(UsageContext(override = { true })) { pm.live("chatgpt").reply("s", turns) }
        assertEquals(1, server.requestCount)
        assertTrue(db.auditEntries().any { it.result == "BUDGET_OVERRIDE" }); assertTrue(db.auditEntries().any { it.result == "BUDGET_BLOCKED" })
    }

    @Test fun priceAndBudgetCrudAndMigrationTables() {
        val id = price(); assertEquals(1, db.prices().size); db.deletePrice(id); assertTrue(db.prices().isEmpty())
        val b = db.upsertBudget(Budget(scope = BudgetScope.MEETING, scopeKey = "", currency = "EGP", limitMicro = 5_000_000, warnPercent = 70))
        assertEquals(70, db.budgets().single().warnPercent); db.deleteBudget(b); assertTrue(db.budgets().isEmpty())
        assertTrue("ships with no invented prices", db.prices().isEmpty())
    }

    @Test fun localEndpointDetection() {
        val k = ProviderKind.OPENAI_COMPATIBLE
        assertTrue(ProviderManager.isLocalEndpoint(k, "http://127.0.0.1:11434")); assertTrue(ProviderManager.isLocalEndpoint(k, "http://192.168.1.5:8080"))
        assertTrue(ProviderManager.isLocalEndpoint(k, "http://172.20.0.3")); assertFalse(ProviderManager.isLocalEndpoint(k, "http://172.40.0.3"))
        assertFalse(ProviderManager.isLocalEndpoint(k, "https://api.example.com")); assertFalse(ProviderManager.isLocalEndpoint(ProviderKind.OPENAI, "http://127.0.0.1"))
    }
}
