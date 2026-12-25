package com.drak.ai

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.ai.DrakAgent
import com.drak.ai.ai.ProviderKind
import com.drak.ai.ai.ProviderManager
import com.drak.ai.data.DrakDb
import com.drak.ai.data.KeyStore
import com.drak.ai.data.TaskStatus
import com.drak.ai.orb.CoreController
import com.drak.ai.orb.CoreState
import com.drak.ai.security.KeystoreCrypto
import com.drak.ai.tools.*
import kotlinx.coroutines.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Real DB + real tools + real Keystore; a LOCAL fake OpenAI-compatible server stands in for the vendor. */
@RunWith(AndroidJUnit4::class)
class AgentIntegrationTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val dbName = "agent_${System.nanoTime()}.db"
    private lateinit var db: DrakDb
    private lateinit var server: MockWebServer
    private lateinit var registry: ToolRegistry
    private lateinit var agent: DrakAgent
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val core = CoreController(scope)
    private var pid = ""

    private fun toolCall(name: String, args: String) =
        """{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"c1","type":"function","function":{"name":"$name","arguments":${org.json.JSONObject.quote(args)}}}]}}]}"""
    private fun text(t: String) = """{"choices":[{"message":{"role":"assistant","content":"$t"}}]}"""

    @Before fun setUp() {
        db = DrakDb(ctx, dbName)
        server = MockWebServer().also { it.start() }
        val keys = KeyStore(ctx, KeystoreCrypto("drak_test_agent")).also { it.deleteAllKeys(); it.openAiKey = "sk-test-agentagentagentagent" }
        val pm = ProviderManager(keys, db, db, baseUrls = mapOf(ProviderKind.OPENAI to "http://127.0.0.1:${server.port}"))
        pid = "chatgpt"
        registry = ToolRegistry(defaultTools(), db, db, db)
        agent = DrakAgent(pm, registry, ToolContext(ctx, db, db, db, AndroidAppCatalog(ctx)), db, core, online = { true })
    }

    @After fun tearDown() { server.shutdown(); db.close(); ctx.deleteDatabase(dbName); scope.cancel() }

    @Test fun toolIsExecutedVerifiedAndTaskCompleted() = runBlocking {
        server.enqueue(MockResponse().setBody(toolCall("create_note", """{"title":"t","body":"من الوكيل"}""")))
        server.enqueue(MockResponse().setBody(text("تمت الكتابة")))
        val r = agent.ask(pid, "اكتب ملاحظة")
        assertTrue(r.text, r.ok)
        assertEquals(1, db.searchNotes("من الوكيل", 5).size)
        assertEquals(TaskStatus.COMPLETED.name, db.listAgentTasks(5).first().status)
        server.takeRequest()
        assertTrue(server.takeRequest().body.readUtf8().contains("STATUS: VERIFIED"))
    }

    @Test fun proposeModeExecutesNothing() = runBlocking {
        registry.executionMode = ExecutionMode.PROPOSE
        server.enqueue(MockResponse().setBody(toolCall("create_note", """{"title":"t","body":"لن تُكتب"}""")))
        server.enqueue(MockResponse().setBody(text("اقتراح فقط")))
        agent.ask(pid, "اكتب ملاحظة")
        assertTrue(db.searchNotes("لن تُكتب", 5).isEmpty())
        assertTrue(db.recentTools(5).any { it.tool == "create_note" && it.status == "PROPOSED" })
    }

    @Test fun deniedApprovalPreventsSensitiveTool() = runBlocking {
        server.enqueue(MockResponse().setBody(toolCall("save_memory", """{"content":"سر"}""")))
        server.enqueue(MockResponse().setBody(text("لم أحفظ")))
        val job = async(Dispatchers.Default) { agent.ask(pid, "احفظ هذا") }
        withTimeout(20_000) { while (agent.pending.value == null) delay(50) }
        agent.decide(false)
        job.await()
        assertTrue(db.listMemories(5).isEmpty())
        assertTrue(db.recentTools(5).any { it.tool == "save_memory" && it.status == "DENIED" })
    }

    @Test fun providerFailureMarksTaskFailed() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":"boom"}"""))
        val r = agent.ask(pid, "x")
        assertFalse(r.ok)
        assertEquals(TaskStatus.FAILED.name, db.listAgentTasks(5).first().status)
    }

    @Test fun interruptedTasksAreMarkedAfterRestart() {
        val id = db.createAgentTask("قيد التنفيذ", "EXECUTE", "auto")
        db.setAgentTaskStatus(id, TaskStatus.RUNNING)
        assertEquals(1, db.markRunningAsInterrupted())
        assertEquals(TaskStatus.INTERRUPTED.name, db.getAgentTask(id)!!.status)
    }
}
