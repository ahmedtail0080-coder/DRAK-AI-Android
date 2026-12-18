package com.drak.ai.ai

import com.drak.ai.model.ChatTurn
import com.drak.ai.net.Http
import com.drak.ai.usage.UsageParsers
import com.drak.ai.usage.UsageReporter
import org.json.JSONArray
import org.json.JSONObject

class AnthropicProvider(
    override val id: String,
    private val apiKey: () -> String,
    private val model: () -> String,
    private val baseUrl: String = "https://api.anthropic.com",
) : AiProvider {
    override suspend fun reply(system: String, turns: List<ChatTurn>, tools: ToolSession?): String {
        val msgs = JSONArray()
        turns.forEach { msgs.put(JSONObject().put("role", it.role).put("content", VisionJson.anthropic(it))) }
        val toolDefs = tools?.specs?.takeIf { it.isNotEmpty() }?.let { specs ->
            JSONArray().also { a ->
                specs.forEach {
                    a.put(JSONObject().put("name", it.name).put("description", it.description).put("input_schema", JSONObject(it.schemaJson)))
                }
            }
        }
        repeat(MAX_TOOL_STEPS) {
            val body = JSONObject().put("model", model()).put("max_tokens", 600).put("system", system).put("messages", msgs)
            if (toolDefs != null) body.put("tools", toolDefs)
            val resp = JSONObject(
                Http.postJson(
                    "$baseUrl/v1/messages",
                    mapOf("x-api-key" to apiKey(), "anthropic-version" to "2023-06-01"),
                    body.toString(),
                ),
            )
            UsageReporter.report(UsageParsers.anthropic(resp))
            val content = resp.getJSONArray("content")
            if (resp.optString("stop_reason") != "tool_use" || tools == null) {
                val sb = StringBuilder()
                for (i in 0 until content.length()) {
                    val b = content.getJSONObject(i)
                    if (b.optString("type") == "text") sb.append(b.getString("text"))
                }
                return sb.toString().trim()
            }
            msgs.put(JSONObject().put("role", "assistant").put("content", content))
            val results = JSONArray()
            for (i in 0 until content.length()) {
                val b = content.getJSONObject(i)
                if (b.optString("type") != "tool_use") continue
                val out = tools.call(b.getString("name"), b.optJSONObject("input") ?: JSONObject())
                results.put(JSONObject().put("type", "tool_result").put("tool_use_id", b.getString("id")).put("content", out))
            }
            msgs.put(JSONObject().put("role", "user").put("content", results))
        }
        return "(توقفت بعد $MAX_TOOL_STEPS خطوات أدوات دون رد نهائي)"
    }
}
