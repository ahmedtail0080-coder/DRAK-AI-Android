package com.drak.ai

import com.drak.ai.ai.AnthropicProvider
import com.drak.ai.ai.OpenAiProvider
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

/** Checks request/response shapes of the tool loop against a local fake server (NOT the real vendor APIs). */
class ProviderToolLoopTest {
    private val spec = ToolSpec("create_note", "make a note", objectSchema(Triple("title", "string", "t"), required = listOf("title")), Risk.LOW)

    @Test fun openAiToolLoop() = runTest {
        MockWebServer().use { s ->
            s.enqueue(MockResponse().setBody("""{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"c1","type":"function","function":{"name":"create_note","arguments":"{\"title\":\"hi\"}"}}]}}]}"""))
            s.enqueue(MockResponse().setBody("""{"choices":[{"message":{"role":"assistant","content":"تم"}}]}"""))
            s.start()
            var seen: JSONObject? = null
            val p = OpenAiProvider("o", { "k" }, { "m" }, s.url("/").toString().trimEnd('/'))
            val out = p.reply("sys", listOf(ChatTurn("user", "note")), ToolSession(listOf(spec)) { n, a -> seen = a; assertEquals("create_note", n); "STATUS: VERIFIED\nok" })
            assertEquals("تم", out); assertEquals("hi", seen!!.getString("title"))
            val first = JSONObject(s.takeRequest().body.readUtf8())
            assertEquals("function", first.getJSONArray("tools").getJSONObject(0).getString("type"))
            val second = JSONObject(s.takeRequest().body.readUtf8())
            val last = second.getJSONArray("messages").let { it.getJSONObject(it.length() - 1) }
            assertEquals("tool", last.getString("role")); assertEquals("c1", last.getString("tool_call_id"))
            assertTrue(last.getString("content").startsWith("STATUS: VERIFIED"))
        }
    }

    @Test fun anthropicToolLoop() = runTest {
        MockWebServer().use { s ->
            s.enqueue(MockResponse().setBody("""{"stop_reason":"tool_use","content":[{"type":"text","text":"ok"},{"type":"tool_use","id":"tu1","name":"create_note","input":{"title":"yo"}}]}"""))
            s.enqueue(MockResponse().setBody("""{"stop_reason":"end_turn","content":[{"type":"text","text":"تمت"}]}"""))
            s.start()
            var seen: JSONObject? = null
            val p = AnthropicProvider("a", { "k" }, { "m" }, s.url("/").toString().trimEnd('/'))
            val out = p.reply("sys", listOf(ChatTurn("user", "note")), ToolSession(listOf(spec)) { _, a -> seen = a; "STATUS: UNVERIFIED\nx" })
            assertEquals("تمت", out); assertEquals("yo", seen!!.getString("title"))
            val first = JSONObject(s.takeRequest().body.readUtf8())
            assertEquals("create_note", first.getJSONArray("tools").getJSONObject(0).getString("name"))
            val second = JSONObject(s.takeRequest().body.readUtf8())
            val last = second.getJSONArray("messages").let { it.getJSONObject(it.length() - 1) }
            assertEquals("user", last.getString("role"))
            val block = last.getJSONArray("content").getJSONObject(0)
            assertEquals("tool_result", block.getString("type")); assertEquals("tu1", block.getString("tool_use_id"))
        }
    }

    @Test fun noToolsMeansPlainReply() = runTest {
        MockWebServer().use { s ->
            s.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"hello"}}]}"""))
            s.start()
            val p = OpenAiProvider("o", { "k" }, { "m" }, s.url("/").toString().trimEnd('/'))
            assertEquals("hello", p.reply("sys", listOf(ChatTurn("user", "x"))))
            assertFalse(JSONObject(s.takeRequest().body.readUtf8()).has("tools"))
        }
    }
}
