package com.drak.ai.mcp

import com.drak.ai.security.Redactor
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong

data class McpHttpResult(val code: Int, val headers: Map<String, String>, val contentType: String, val body: String)

/** Transport seam: the real one is OkHttp; tests use a scripted fake. Implementations must throw java.io.IOException on network failure. */
interface McpTransport { suspend fun post(url: String, headers: Map<String, String>, body: String): McpHttpResult }

/** [unknownOutcome] is true only when a request may have reached the server (e.g. read timeout after send): callers must not auto-resend it. */
class McpException(message: String, val unknownOutcome: Boolean = false, val code: Int? = null) : Exception(message)

data class McpToolInfo(val name: String, val description: String, val schemaJson: String, val readOnlyHint: Boolean)
data class McpCallResult(val isError: Boolean, val text: String)

/**
 * Minimal MCP client over Streamable HTTP (POST JSON-RPC; JSON or SSE replies).
 * Era handling (verified against the MCP spec pages, NOT against live servers):
 *  - legacy (2025-xx): `initialize` + `notifications/initialized`, optional `Mcp-Session-Id`, `MCP-Protocol-Version` = negotiated version.
 *  - modern (2026-07-28): no handshake; every request carries `_meta` protocol version + `Mcp-Method` / `Mcp-Name` headers.
 * Everything the server returns is untrusted data.
 */
class McpClient(
    private val url: String,
    private val transport: McpTransport,
    private val token: () -> String? = { null },
    private val clientName: String = "DRAK-AI",
    private val clientVersion: String = "0.2.0",
) {
    companion object {
        const val LEGACY_VERSION = "2025-11-25"
        const val MODERN_VERSION = "2026-07-28"
        const val MAX_BODY = 2_000_000
        const val MAX_TOOLS = 100
        const val MAX_RESULT_CHARS = 20_000
        const val MAX_SCHEMA_CHARS = 8_000
        fun validUrl(u: String): Boolean = u.startsWith("https://") && u.length < 500 && !u.contains(' ')
    }

    private val ids = AtomicLong(1)
    @Volatile private var sessionId: String? = null
    @Volatile var protocolVersion: String = LEGACY_VERSION; private set
    @Volatile var serverName: String = ""; private set
    @Volatile private var modern = false
    @Volatile var connected = false; private set

    private fun headers(method: String, name: String?): Map<String, String> = buildMap {
        put("Content-Type", "application/json"); put("Accept", "application/json, text/event-stream")
        put("MCP-Protocol-Version", protocolVersion); put("Mcp-Method", method)
        if (name != null && name.all { it.code in 0x21..0x7e }) put("Mcp-Name", name)
        sessionId?.let { put("Mcp-Session-Id", it) }
        token()?.takeIf { it.isNotBlank() }?.let { put("Authorization", "Bearer $it") }
    }

    private fun meta(): JSONObject = JSONObject().put("io.modelcontextprotocol/protocolVersion", MODERN_VERSION)
        .put("io.modelcontextprotocol/clientInfo", JSONObject().put("name", clientName).put("version", clientVersion))
        .put("io.modelcontextprotocol/clientCapabilities", JSONObject())

    /** Extracts the JSON-RPC message with [id] from a JSON or SSE body. */
    internal fun parse(res: McpHttpResult, id: Long): JSONObject {
        val ct = res.contentType.lowercase()
        if (res.body.length > MAX_BODY) throw McpException("رد الخادم كبير جدًا")
        val candidates = mutableListOf<String>()
        if (ct.contains("text/event-stream")) {
            val ev = StringBuilder()
            (res.body.lines() + "").forEach { line ->
                if (line.startsWith("data:")) ev.append(line.removePrefix("data:").trimStart()).append('\n')
                else if (line.isBlank() && ev.isNotEmpty()) { candidates += ev.toString().trim(); ev.setLength(0) }
            }
        } else candidates += res.body
        for (c in candidates) {
            val o = try { JSONObject(c) } catch (e: Exception) { continue }
            if (o.has("id") && o.opt("id").toString() == id.toString() && (o.has("result") || o.has("error"))) return o
        }
        throw McpException("لا يوجد رد JSON-RPC صالح لهذا الطلب")
    }

    private suspend fun rpc(method: String, params: JSONObject?, name: String? = null, mayHaveReachedServer: Boolean = false): JSONObject {
        val id = ids.getAndIncrement()
        val p = (params ?: JSONObject()).also { if (modern) it.put("_meta", meta()) }
        val body = JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).put("params", p).toString()
        val res = try { transport.post(url, headers(method, name), body) } catch (e: java.io.IOException) {
            throw McpException("تعذّر الاتصال بالخادم (${e.javaClass.simpleName})", unknownOutcome = mayHaveReachedServer)
        }
        res.headers["mcp-session-id"]?.let { if (!modern) sessionId = it }
        if (res.code == 401 || res.code == 403) throw McpException("الخادم رفض التوثيق (HTTP ${res.code})", code = res.code)
        if (res.code !in 200..299) throw McpException("HTTP ${res.code}: ${Redactor.redact(res.body.take(200))}", code = res.code)
        val msg = parse(res, id)
        msg.optJSONObject("error")?.let { throw McpException("خطأ من الخادم: ${Redactor.redact(it.optString("message", "?").take(200))} (${it.optInt("code")})", code = it.optInt("code")) }
        return msg.getJSONObject("result")
    }

    suspend fun connect() {
        connected = false; sessionId = null; modern = false; protocolVersion = LEGACY_VERSION
        val init = JSONObject().put("protocolVersion", LEGACY_VERSION).put("capabilities", JSONObject())
            .put("clientInfo", JSONObject().put("name", clientName).put("version", clientVersion))
        try {
            val r = rpc("initialize", init)
            val negotiated = r.optString("protocolVersion", LEGACY_VERSION)
            if (negotiated !in setOf("2024-11-05", "2025-03-26", "2025-06-18", "2025-11-25", MODERN_VERSION)) throw McpException("إصدار بروتوكول غير مدعوم: ${negotiated.take(20)}")
            protocolVersion = negotiated; modern = negotiated == MODERN_VERSION
            serverName = r.optJSONObject("serverInfo")?.optString("name", "")?.take(80) ?: ""
            if (!modern) try { notify("notifications/initialized") } catch (_: McpException) { /* some servers reject it; initialize already succeeded */ }
        } catch (e: McpException) {
            // a modern-only server rejects `initialize` with 400 and a JSON-RPC error: try the handshake-less flow
            if (e.code == null || e.code == 401 || e.code == 403) throw e
            modern = true; protocolVersion = MODERN_VERSION
            try { listTools(1) } catch (e2: McpException) { modern = false; throw e }
        }
        connected = true
    }

    private suspend fun notify(method: String) {
        val body = JSONObject().put("jsonrpc", "2.0").put("method", method).toString()
        val res = try { transport.post(url, headers(method, null), body) } catch (e: java.io.IOException) { throw McpException("تعذّر الاتصال") }
        if (res.code !in listOf(200, 202, 204)) throw McpException("HTTP ${res.code}", code = res.code)
    }

    suspend fun listTools(maxPages: Int = 10): List<McpToolInfo> {
        val out = mutableListOf<McpToolInfo>(); var cursor: String? = null; var pages = 0
        do {
            val r = rpc("tools/list", JSONObject().also { if (cursor != null) it.put("cursor", cursor) })
            val arr = r.optJSONArray("tools") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue; val name = t.optString("name", "")
                if (name.isBlank() || name.length > 128 || out.size >= MAX_TOOLS) continue
                val schema = t.optJSONObject("inputSchema")?.toString()?.takeIf { it.length <= MAX_SCHEMA_CHARS } ?: """{"type":"object"}"""
                out += McpToolInfo(name, t.optString("description", "").take(400), schema, t.optJSONObject("annotations")?.optBoolean("readOnlyHint", false) ?: false)
            }
            cursor = r.optString("nextCursor", "").ifBlank { null }; pages++
        } while (cursor != null && pages < maxPages)
        return out
    }

    /** A failure after the request was sent is OUTCOME-UNKNOWN: the tool may have run. */
    suspend fun callTool(name: String, args: JSONObject): McpCallResult {
        val r = rpc("tools/call", JSONObject().put("name", name).put("arguments", args), name, mayHaveReachedServer = true)
        val content = r.optJSONArray("content") ?: JSONArray(); val sb = StringBuilder()
        for (i in 0 until content.length()) {
            val c = content.optJSONObject(i) ?: continue
            when (c.optString("type")) { "text" -> sb.append(c.optString("text")).append('\n'); else -> sb.append("[محتوى من نوع ${c.optString("type", "?").take(20)} لم يُعرض]\n") }
        }
        var t = Redactor.redact(sb.toString().trim()); if (t.length > MAX_RESULT_CHARS) t = t.take(MAX_RESULT_CHARS) + "\n…(قُطع)"
        return McpCallResult(r.optBoolean("isError", false), t)
    }
}
