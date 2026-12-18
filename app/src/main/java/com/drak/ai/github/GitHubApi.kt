package com.drak.ai.github

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

data class GitHubAccount(val login: String, val name: String?)
data class GitHubRepo(val fullName: String, val description: String?, val defaultBranch: String, val isPrivate: Boolean)
data class GitHubBranch(val name: String, val protected: Boolean)
data class GitHubWorkflow(val id: Long, val name: String, val path: String, val state: String)
data class GitHubRun(val id: Long, val name: String, val status: String, val conclusion: String?, val branch: String, val headSha: String, val htmlUrl: String, val createdAt: String)

/** User-token-scoped GitHub REST client. It can inspect repositories and dispatch a selected workflow; it cannot create commits. */
class GitHubApi(
    private val tokenProvider: () -> String,
    baseUrl: String = API_BASE,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).writeTimeout(20, TimeUnit.SECONDS).build(),
) {
    private val base = baseUrl.toHttpUrl()

    suspend fun account(): GitHubAccount {
        val json = get(listOf("user"))
        return GitHubAccount(json.getString("login"), json.optString("name").takeIf { it.isNotBlank() && it != "null" })
    }

    suspend fun repositories(): List<GitHubRepo> {
        val array = JSONArray(request("GET", listOf("user", "repos"), mapOf("per_page" to "100", "sort" to "updated")))
        return (0 until array.length()).map { array.getJSONObject(it) }.map { item ->
            GitHubRepo(item.getString("full_name"), item.optString("description").takeIf { it.isNotBlank() && it != "null" }, item.optString("default_branch").ifBlank { "main" }, item.optBoolean("private"))
        }.sortedBy { it.fullName.lowercase() }
    }

    suspend fun branches(fullName: String): List<GitHubBranch> {
        val repo = splitRepo(fullName)
        val array = JSONArray(request("GET", listOf("repos", repo.first, repo.second, "branches"), mapOf("per_page" to "100")))
        return (0 until array.length()).map { array.getJSONObject(it) }.map { GitHubBranch(it.getString("name"), it.optBoolean("protected")) }.sortedBy { it.name }
    }

    suspend fun workflows(fullName: String): List<GitHubWorkflow> {
        val repo = splitRepo(fullName)
        val json = get(listOf("repos", repo.first, repo.second, "actions", "workflows"), mapOf("per_page" to "100"))
        val array = json.optJSONArray("workflows") ?: JSONArray()
        return (0 until array.length()).map { array.getJSONObject(it) }.map {
            GitHubWorkflow(it.getLong("id"), it.getString("name"), it.getString("path"), it.optString("state"))
        }.sortedBy { it.name }
    }

    suspend fun runs(fullName: String, limit: Int = 20): List<GitHubRun> {
        val repo = splitRepo(fullName)
        val json = get(listOf("repos", repo.first, repo.second, "actions", "runs"), mapOf("per_page" to limit.coerceIn(1, 50).toString()))
        val array = json.optJSONArray("workflow_runs") ?: JSONArray()
        return (0 until array.length()).map { array.getJSONObject(it) }.map {
            GitHubRun(it.getLong("id"), it.optString("name", it.optString("display_title")), it.optString("status"),
                it.optString("conclusion").takeIf { value -> value.isNotBlank() && value != "null" }, it.optString("head_branch"),
                it.optString("head_sha"), it.optString("html_url"), it.optString("created_at"))
        }
    }

    /** GitHub returns HTTP 204 when the dispatch request is accepted. A run may appear shortly afterward. */
    suspend fun dispatchWorkflow(fullName: String, workflowId: String, ref: String) {
        val repo = splitRepo(fullName)
        require(workflowId.matches(Regex("[A-Za-z0-9_.-]{1,120}"))) { "معرف Workflow غير صالح" }
        require(ref.isNotBlank() && ref.length <= 255 && !ref.contains("\n") && !ref.contains("\r")) { "اسم الفرع غير صالح" }
        request("POST", listOf("repos", repo.first, repo.second, "actions", "workflows", workflowId, "dispatches"), body = JSONObject().put("ref", ref))
    }

    private suspend fun get(path: List<String>, query: Map<String, String> = emptyMap()): JSONObject = JSONObject(request("GET", path, query))

    private suspend fun request(method: String, path: List<String>, query: Map<String, String> = emptyMap(), body: JSONObject? = null): String = withContext(Dispatchers.IO) {
        val token = tokenProvider().trim()
        if (token.isBlank()) throw IOException("أدخل Personal Access Token من شاشة GitHub أولًا")
        val builder = base.newBuilder()
        path.forEach { builder.addPathSegment(it) }
        query.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        val requestBody = body?.toString()?.toRequestBody(JSON)
        val requestBuilder = Request.Builder().url(builder.build())
            .header("Accept", "application/vnd.github+json")
            .header("Authorization", "Bearer $token")
            .header("X-GitHub-Api-Version", API_VERSION)
            .header("User-Agent", "DRAK-AI-Android")
        when (method) {
            "GET" -> requestBuilder.get()
            "POST" -> requestBuilder.post(requestBody ?: "{}".toRequestBody(JSON))
            else -> throw IOException("طريقة HTTP غير مدعومة")
        }
        client.newCall(requestBuilder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val safe = text.replace(token, "[REDACTED]").take(300)
                throw IOException("GitHub HTTP ${response.code}: $safe")
            }
            text
        }
    }

    private fun splitRepo(fullName: String): Pair<String, String> {
        val pieces = fullName.trim().split("/")
        require(pieces.size == 2 && pieces.all { it.matches(Regex("[A-Za-z0-9_.-]{1,100}")) && it != "." && it != ".." }) {
            "اسم المستودع يجب أن يكون owner/repo"
        }
        return pieces[0] to pieces[1]
    }

    companion object {
        const val API_BASE = "https://api.github.com/"
        const val API_VERSION = "2022-11-28"
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
}