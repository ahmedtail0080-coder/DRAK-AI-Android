package com.drak.ai.ai

import com.drak.ai.model.ChatTurn
import com.drak.ai.net.Http
import com.drak.ai.usage.UsageParsers
import com.drak.ai.usage.UsageReporter
import org.json.JSONArray
import org.json.JSONObject

class OpenAiProvider(
    override val id: String,
    private val apiKey: () -> String,
    private val model: () -> String,
    private val baseUrl: String = "https://api.openai.com",
) : AiProvider {
    override suspend fun reply(system: String, turns: List<ChatTurn>, tools: ToolSession?): String {
        val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", system))
        turns.forEach { msgs.put(JSONObject().put("role", it.role).put("content", VisionJson.openAi(it))) }
        val toolDefs = tools?.specs?.takeIf { it.isNotEmpty() }?.let { specs ->
            JSONArray().also { a ->
                specs.forEach {
                    a.put(JSONObject().put("type", "function").put(
                        "function",
                        JSONObject().put("name", it.name).put("description", it.description).put("parameters", JSONObject(it.schemaJson)),
                    ))
                }
            }
        }
        repeat(MAX_TOOL_STEPS) {
            val body = JSONObject().put("model", model()).put("messages", msgs).put("max_tokens", 500)
            if (toolDefs != null) body.put("tools", toolDefs)
            val k = apiKey()
            val resp = Http.postJson(
                "$baseUrl/v1/chat/completions",
                if (k.isBlank()) emptyMap() else mapOf("Authorization" to "Bearer $k"),
                body.toString(),
            )
            val root = JSONObject(resp)
            UsageReporter.report(UsageParsers.openAi(root))
            val m = root.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
            val calls = m.optJSONArray("tool_calls")
            if (calls == null || calls.length() == 0 || tools == null) return m.optString("content", "").trim()
            msgs.put(m)
            for (i in 0 until calls.length()) {
                val call = calls.getJSONObject(i)
                val fn = call.getJSONObject("function")
                val args = try { JSONObject(fn.optString("arguments", "{}").ifBlank { "{}" }) } catch (e: Exception) { JSONObject() }
                val out = tools.call(fn.getString("name"), args)
                msgs.put(JSONObject().put("role", "tool").put("tool_call_id", call.getString("id")).put("content", out))
            }
        }
        return "(توقفت بعد $MAX_TOOL_STEPS خطوات أدوات دون رد نهائي)"
    }
}
