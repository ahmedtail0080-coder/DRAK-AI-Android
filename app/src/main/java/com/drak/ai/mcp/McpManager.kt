package com.drak.ai.mcp

import com.drak.ai.data.AuditStore
import com.drak.ai.data.SettingsStore
import com.drak.ai.tools.ToolRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

data class McpServer(val id: String, val label: String, val url: String, val preset: Boolean = false)
data class McpStatus(val connected: Boolean = false, val tools: List<String> = emptyList(), val error: String? = null, val serverName: String = "")

/**
 * Registered MCP servers. Nothing connects automatically: the user presses Connect (network happens only then). Tokens live in the
 * Keystore-backed vault via [token]/[setToken] and are never written to settings, audit or backups. Every action is audited.
 */
class McpManager(
    private val settings: SettingsStore, private val registry: ToolRegistry, private val audit: AuditStore?,
    private val transport: McpTransport, private val token: (String) -> String, private val setToken: (String, String) -> Unit,
) {
    companion object {
        const val CONTEXT7_ID = "context7"
        const val CONTEXT7_URL = "https://mcp.context7.com/mcp"
        private const val KEY = "mcp.servers"
    }

    private val _status = MutableStateFlow<Map<String, McpStatus>>(emptyMap())
    val status: StateFlow<Map<String, McpStatus>> = _status
    private val clients = HashMap<String, McpClient>()

    fun servers(): List<McpServer> {
        val raw = settings.getSetting(KEY) ?: return emptyList()
        return try { val a = JSONArray(raw); List(a.length()) { a.getJSONObject(it).let { o -> McpServer(o.getString("id"), o.getString("label"), o.getString("url"), o.optBoolean("preset")) } } } catch (e: Exception) { emptyList() }
    }
    private fun save(list: List<McpServer>) = settings.setSetting(KEY, JSONArray(list.map { JSONObject().put("id", it.id).put("label", it.label).put("url", it.url).put("preset", it.preset) }).toString())
    private fun setStatus(id: String, s: McpStatus) { _status.value = _status.value + (id to s) }
    private fun slug(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(24).ifBlank { "server" }

    fun add(label: String, url: String, authToken: String, id: String? = null, preset: Boolean = false): Result<McpServer> {
        val u = url.trim()
        if (!McpClient.validUrl(u)) return Result.failure(IllegalArgumentException("العنوان يجب أن يبدأ بـ https:// ولا يحتوي مسافات"))
        if (label.isBlank()) return Result.failure(IllegalArgumentException("الاسم مطلوب"))
        val list = servers(); var sid = id ?: slug(label); var n = 2
        if (id != null && list.any { it.id == id }) return Result.failure(IllegalArgumentException("الخادم مضاف بالفعل"))
        while (id == null && list.any { it.id == sid }) sid = slug(label) + "-" + n++
        val s = McpServer(sid, label.trim().take(60), u, preset); save(list + s)
        if (authToken.isNotBlank()) setToken(sid, authToken)
        audit?.audit("mcp", "", sid, "user_action", "MCP_SERVER_ADDED", "host=" + (u.removePrefix("https://").substringBefore('/')))
        return Result.success(s)
    }

    /** Official Context7 remote MCP server (tools resolve-library-id / query-docs are discovered, not assumed). Token optional. */
    fun addContext7(authToken: String = ""): Result<McpServer> = add("Context7", CONTEXT7_URL, authToken, id = CONTEXT7_ID, preset = true)

    fun remove(id: String) {
        registry.unregisterPrefix(McpTool.PREFIX + id + "_"); clients.remove(id); setToken(id, "")
        save(servers().filter { it.id != id }); _status.value = _status.value - id
        audit?.audit("mcp", "", id, "user_action", "MCP_SERVER_REMOVED", "")
    }

    fun disconnect(id: String) {
        registry.unregisterPrefix(McpTool.PREFIX + id + "_"); clients.remove(id); setStatus(id, McpStatus())
        audit?.audit("mcp", "", id, "user_action", "MCP_DISCONNECTED", "")
    }

    /** Connects (initialize + tools/list) and registers the discovered tools — all disabled until the user enables each one. */
    suspend fun connect(id: String): McpStatus {
        val s = servers().firstOrNull { it.id == id } ?: return McpStatus(error = "خادم غير معروف")
        audit?.audit("mcp", "", id, "user_action", "MCP_CONNECT_REQUESTED", "host=" + s.url.removePrefix("https://").substringBefore('/'))
        val client = McpClient(s.url, transport, { token(id).ifBlank { null } })
        return try {
            client.connect(); val tools = client.listTools()
            registry.unregisterPrefix(McpTool.PREFIX + id + "_"); clients[id] = client
            val names = tools.mapNotNull { t -> McpTool(id, s.label, t, client).also { registry.register(it) }.spec.name }
            audit?.audit("mcp", "", id, "", "MCP_CONNECTED", "tools=${names.size}")
            McpStatus(true, names, null, client.serverName).also { setStatus(id, it) }
        } catch (e: McpException) {
            audit?.audit("mcp", "", id, "", "MCP_CONNECT_FAILED", (e.message ?: "").take(120))
            McpStatus(false, emptyList(), e.message).also { setStatus(id, it) }
        } catch (e: Exception) {
            McpStatus(false, emptyList(), "خطأ غير متوقع: ${e.javaClass.simpleName}").also { setStatus(id, it) }
        }
    }
}
