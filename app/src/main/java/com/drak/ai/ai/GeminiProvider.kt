package com.drak.ai.ai

import com.drak.ai.model.ChatTurn
import com.drak.ai.net.Http
import com.drak.ai.usage.UsageParsers
import com.drak.ai.usage.UsageReporter
import org.json.JSONArray
import org.json.JSONObject

/**
 * Google Gemini via the public REST API (generateContent). Format follows Google's function-calling docs:
 * header x-goog-api-key, functionDeclarations, functionResponse returned as a "user" turn.
 * NOTE: not yet verified against the live service (needs a real key); covered by a local-server shape test only.
 */
class GeminiProvider(
    override val id: String,
    private val apiKey: () -> String,
    private val model: () -> String,
    private val baseUrl: String = "https://generativelanguage.googleapis.com",
) : AiProvider {
    override suspend fun reply(system: String, turns: List<ChatTurn>, tools: ToolSession?): String {
        val contents = JSONArray()
        turns.forEach {
            contents.put(JSONObject().put("role", if (it.role == "assistant") "model" else "user")
                .put("parts", VisionJson.gemini(it)))
        }
        val decls = tools?.specs?.takeIf { it.isNotEmpty() }?.let { specs ->
            JSONArray().also { a ->
                specs.forEach {
                    val d = JSONObject().put("name", it.name).put("description", it.description)
                    val schema = JSONObject(it.schemaJson)
                    // Gemini rejects an empty properties object: omit parameters for no-argument tools.
                    if ((schema.optJSONObject("properties")?.length() ?: 0) > 0) {
                        if ((schema.optJSONArray("required")?.length() ?: 0) == 0) schema.remove("required")
                        d.put("parameters", schema)
                    }
                    a.put(d)
                }
            }
        }
        repeat(MAX_TOOL_STEPS) {
            val body = JSONObject().put("contents", contents)
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                .put("generationConfig", JSONObject().put("maxOutputTokens", 600))
            if (decls != null) body.put("tools", JSONArray().put(JSONObject().put("functionDeclarations", decls)))
            val resp = JSONObject(
                Http.postJson("$baseUrl/v1beta/models/${model()}:generateContent", mapOf("x-goog-api-key" to apiKey()), body.toString()),
            )
            UsageReporter.report(UsageParsers.gemini(resp))
            val cand = resp.optJSONArray("candidates")?.optJSONObject(0)
                ?: throw AiException("Gemini لم يُرجع ردًا" + (resp.optJSONObject("promptFeedback")?.let { ": $it" } ?: ""))
            val content = cand.optJSONObject("content") ?: JSONObject().put("parts", JSONArray())
            val parts = content.optJSONArray("parts") ?: JSONArray()
            val calls = (0 until parts.length()).map { parts.getJSONObject(it) }.filter { it.has("functionCall") }
            if (calls.isEmpty() || tools == null) {
                val sb = StringBuilder()
                for (i in 0 until parts.length()) parts.getJSONObject(i).optString("text").takeIf { t -> t.isNotEmpty() }?.let { t -> sb.append(t) }
                return sb.toString().trim()
            }
            contents.put(JSONObject().put("role", "model").put("parts", parts))
            val responses = JSONArray()
            for (p in calls) {
                val fc = p.getJSONObject("functionCall")
                val out = tools.call(fc.getString("name"), fc.optJSONObject("args") ?: JSONObject())
                val fr = JSONObject().put("name", fc.getString("name")).put("response", JSONObject().put("result", out))
                if (fc.has("id")) fr.put("id", fc.getString("id"))
                responses.put(JSONObject().put("functionResponse", fr))
            }
            contents.put(JSONObject().put("role", "user").put("parts", responses))
        }
        return "(توقفت بعد $MAX_TOOL_STEPS خطوات أدوات دون رد نهائي)"
    }
}
