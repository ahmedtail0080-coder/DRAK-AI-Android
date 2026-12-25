package com.drak.ai

import com.drak.ai.ai.GeminiProvider
import com.drak.ai.ai.ToolSession
import com.drak.ai.model.ChatTurn
import com.drak.ai.tools.Risk
import com.drak.ai.tools.ToolSpec
import com.drak.ai.tools.objectSchema
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Request/response shapes against a local fake server (NOT the live Google API). */
class GeminiProviderTest {
    private val withArgs = ToolSpec("create_note", "n", objectSchema(Triple("title", "string", "t"), required = listOf("title")), Risk.LOW)
    private val noArgs = ToolSpec("list_tasks", "l", objectSchema(), Risk.LOW)

    @Test fun toolLoopAndHeaders() = runTest {
        MockWebServer().use { s ->
            s.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"role":"model","parts":[{"functionCall":{"id":"f1","name":"create_note","args":{"title":"x"}}}]}}]}"""))
            s.enqueue(MockResponse().setBody("""{"candidates":[{"content":{"role":"model","parts":[{"text":"تمت"}]}}]}"""))
            s.start()
            var seen: JSONObject? = null
            val p = GeminiProvider("g", { "KEY" }, { "m1" }, s.url("/").toString().trimEnd('/'))
            val out = p.reply("sys", listOf(ChatTurn("user", "hi"), ChatTurn("assistant", "yo"), ChatTurn("user", "note")),
                ToolSession(listOf(withArgs, noArgs)) { _, a -> seen = a; "STATUS: VERIFIED\nok" })
            assertEquals("تمت", out); assertEquals("x", seen!!.getString("title"))

            val r1 = s.takeRequest()
            assertEquals("KEY", r1.getHeader("x-goog-api-key"))
            assertTrue(r1.path!!.contains("/v1beta/models/m1:generateContent"))
            val b1 = JSONObject(r1.body.readUtf8())
            assertEquals("model", b1.getJSONArray("contents").getJSONObject(1).getString("role"))
            assertEquals("sys", b1.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text"))
            val decls = b1.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
            assertTrue(decls.getJSONObject(0).has("parameters"))
            assertFalse("no-arg tools must omit parameters", decls.getJSONObject(1).has("parameters"))

            val b2 = JSONObject(s.takeRequest().body.readUtf8())
            val last = b2.getJSONArray("contents").let { it.getJSONObject(it.length() - 1) }
            assertEquals("user", last.getString("role"))
            val fr = last.getJSONArray("parts").getJSONObject(0).getJSONObject("functionResponse")
            assertEquals("create_note", fr.getString("name")); assertEquals("f1", fr.getString("id"))
        }
    }

    @Test fun blockedPromptGivesClearError() = runTest {
        MockWebServer().use { s ->
            s.enqueue(MockResponse().setBody("""{"promptFeedback":{"blockReason":"SAFETY"}}"""))
            s.start()
            val p = GeminiProvider("g", { "k" }, { "m" }, s.url("/").toString().trimEnd('/'))
            val e = runCatching { p.reply("s", listOf(ChatTurn("user", "x"))) }.exceptionOrNull()
            assertNotNull(e); assertTrue(e!!.message!!.contains("SAFETY"))
        }
    }
}
