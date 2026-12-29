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
data class GitHubBranch(val name: String, val protected: Boolean, val commitSha: String = "")
data class GitHubWorkflow(val id: Long, val name: String, val path: String, val state: String)
data class GitHubRun(val id: Long, val name: String, val status: String, val conclusion: String?, val branch: String, val headSha: String, val htmlUrl: String, val createdAt: String)

data class GitHubCommit(val sha: String, val message: String, val author: String, val date: String)
data class GitHubPull(val number: Int, val title: String, val state: String, val author: String, val head: String, val base: String, val draft: Boolean)
data class GitHubEntry(val name: String, val type: String, val size: Long)
data class GitHubJob(val id: Long, val name: String, val status: String, val conclusion: String?, val failedSteps: List<String>)
data class GitHubArtifact(val id: Long, val name: String, val sizeBytes: Long, val expired: Boolean, val digestSha256: String?)
data class DownloadResult(val bytes: Long, val sha256: String, val matchesDigest: Boolean?)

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
        return (0 until array.length()).map { array.getJSONObject(it) }.map { GitHubBranch(it.getString("name"), it.optBoolean("protected"), it.optJSONObject("commit")?.optString("sha").orEmpty()) }.sortedBy { it.name }
    }

    /** Default branch for a repository; used as the protected target for reviewed DRAK pull requests. */
    suspend fun defaultBranch(fullName: String): String {
        val repo = splitRepo(fullName)
        return get(listOf("repos", repo.first, repo.second)).optString("default_branch").takeIf { it.isNotBlank() }
            ?: throw IOException("تعذّر تحديد الفرع الافتراضي")
    }

    /** Create only a namespaced DRAK work branch; never writes to the repository default branch. */
    suspend fun createDrakBranch(fullName: String, newBranch: String, fromBranch: String): String {
        validateDrakBranch(newBranch)
        val default = defaultBranch(fullName)
        require(newBranch != default) { "لا يمكن استخدام الفرع الافتراضي كفرع عمل" }
        val branches = branches(fullName)
        require(branches.none { it.name == newBranch }) { "الفرع موجود بالفعل: $newBranch" }
        val source = branches.firstOrNull { it.name == fromBranch } ?: throw IOException("الفرع الأساسي غير موجود: $fromBranch")
        require(source.commitSha.matches(Regex("[0-9a-fA-F]{40}"))) { "تعذّر قراءة commit الفرع الأساسي" }
        val repo = splitRepo(fullName)
        request("POST", listOf("repos", repo.first, repo.second, "git", "refs"),
            body = JSONObject().put("ref", "refs/heads/$newBranch").put("sha", source.commitSha))
        return source.commitSha
    }

    /**
     * Commit a bounded text file to a drak/<name> branch. Existing files require the exact current blob SHA,
     * preventing accidental overwrites after another actor changes the file.
     */
    suspend fun commitDrakFile(
        fullName: String,
        path: String,
        branch: String,
        content: String,
        message: String,
        expectedSha: String?,
    ): String {
        validateDrakBranch(branch)
        val default = defaultBranch(fullName)
        require(branch != default) { "الكتابة على الفرع الافتراضي ممنوعة؛ أنشئ فرع drak/<name> أولًا" }
        require(content.isNotBlank() && content.toByteArray(Charsets.UTF_8).size <= 20_000) { "المحتوى فارغ أو يتجاوز 20 كيلوبايت" }
        require(message.isNotBlank() && message.length <= 160) { "رسالة commit مطلوبة (حتى 160 حرفًا)" }
        val clean = path.trim().trim('/')
        val segs = clean.split('/')
        require(segs.isNotEmpty() && segs.all { it.isNotBlank() && it != "." && it != ".." && it.length <= 160 && it.none { ch -> ch.isISOControl() } }) { "مسار الملف غير صالح" }
        require(!clean.lowercase().contains("secrets") && !clean.lowercase().endsWith(".jks") &&
            !clean.lowercase().endsWith(".keystore") && !clean.substringAfterLast('/').startsWith(".env") &&
            clean.substringAfterLast('/') != "local.properties") { "هذا المسار مخصص لأسرار أو إعدادات محلية ولا يُسمح بتعديله من هذه الأداة" }
        val repo = splitRepo(fullName)
        val existingSha = try {
            val current = JSONObject(request("GET", contentsPath(fullName, clean), mapOf("ref" to branch)))
            if (current.optString("type") != "file") throw IOException("المسار ليس ملفًا")
            current.optString("sha").takeIf { it.isNotBlank() }
        } catch (e: IOException) {
            if (e.message.orEmpty().contains("HTTP 404")) null else throw e
        }
        when {
            existingSha != null && expectedSha != existingSha -> throw IOException("تغيّر الملف منذ قراءته أو لم تقدم SHA الحالية؛ أعد القراءة قبل التعديل")
            existingSha == null && !expectedSha.isNullOrBlank() -> throw IOException("الملف غير موجود على الفرع؛ لا يمكن استخدام SHA قديمة")
        }
        val payload = JSONObject()
            .put("message", message)
            .put("content", java.util.Base64.getEncoder().encodeToString(content.toByteArray(Charsets.UTF_8)))
            .put("branch", branch)
        if (existingSha != null) payload.put("sha", existingSha)
        val result = JSONObject(request("PUT", contentsPath(fullName, clean), body = payload))
        val commit = result.optJSONObject("commit")?.optString("sha").orEmpty()
        if (!commit.matches(Regex("[0-9a-fA-F]{40}"))) throw IOException("لم يُرجع GitHub commit SHA صالحًا")
        return commit
    }

    /** Open a pull request from a DRAK branch to the repository default branch; it never merges. */
    suspend fun openDrakPullRequest(fullName: String, head: String, title: String, bodyText: String): Pair<Int, String> {
        validateDrakBranch(head)
        val baseBranch = defaultBranch(fullName)
        require(title.isNotBlank() && title.length <= 160) { "عنوان Pull Request مطلوب (حتى 160 حرفًا)" }
        val repo = splitRepo(fullName)
        val result = JSONObject(request("POST", listOf("repos", repo.first, repo.second, "pulls"),
            body = JSONObject().put("title", title).put("head", head).put("base", baseBranch)
                .put("body", bodyText.take(8000)).put("draft", true)))
        return result.getInt("number") to result.optString("html_url")
    }

    private fun validateDrakBranch(branch: String) {
        require(branch.startsWith("drak/") && branch.length in 7..180 &&
            branch.split('/').drop(1).all { it.isNotBlank() && it != "." && it != ".." && it.matches(Regex("[A-Za-z0-9._-]{1,80}")) }) {
            "اسم فرع العمل يجب أن يبدأ بـ drak/ ويحتوي أحرفًا وأرقامًا وشرطة فقط"
        }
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

    suspend fun commits(fullName: String, branch: String?, limit: Int = 15): List<GitHubCommit> {
        val repo = splitRepo(fullName); val q = mutableMapOf("per_page" to limit.coerceIn(1, 50).toString())
        if (!branch.isNullOrBlank()) { requireRef(branch); q["sha"] = branch }
        val a = JSONArray(request("GET", listOf("repos", repo.first, repo.second, "commits"), q))
        return (0 until a.length()).map { a.getJSONObject(it) }.map { c ->
            val cm = c.getJSONObject("commit")
            GitHubCommit(c.getString("sha"), cm.optString("message").lineSequence().firstOrNull().orEmpty().take(200), cm.optJSONObject("author")?.optString("name").orEmpty(), cm.optJSONObject("author")?.optString("date").orEmpty())
        }
    }

    suspend fun pullRequests(fullName: String, state: String = "open", limit: Int = 20): List<GitHubPull> {
        require(state in setOf("open", "closed", "all")) { "حالة غير صالحة" }
        val repo = splitRepo(fullName)
        val a = JSONArray(request("GET", listOf("repos", repo.first, repo.second, "pulls"), mapOf("state" to state, "per_page" to limit.coerceIn(1, 50).toString())))
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            GitHubPull(it.getInt("number"), it.optString("title").take(200), it.optString("state"), it.optJSONObject("user")?.optString("login").orEmpty(),
                it.optJSONObject("head")?.optString("ref").orEmpty(), it.optJSONObject("base")?.optString("ref").orEmpty(), it.optBoolean("draft"))
        }
    }

    /** Current blob SHA for a text file. Used as an optimistic concurrency token before a write. */
    suspend fun fileSha(fullName: String, path: String, ref: String?): String {
        val obj = JSONObject(request("GET", contentsPath(fullName, path), refQuery(ref)))
        if (obj.optString("type") != "file") throw IOException("المسار ليس ملفًا")
        return obj.optString("sha").takeIf { it.isNotBlank() } ?: throw IOException("GitHub لم يُرجع blob SHA")
    }

    /** Directory listing. [path] is validated: no '..', no leading '/', no control characters. */
    suspend fun listDirectory(fullName: String, path: String, ref: String?): List<GitHubEntry> {
        val raw = request("GET", contentsPath(fullName, path), refQuery(ref)).trim()
        if (!raw.startsWith("[")) throw IOException("المسار ليس مجلدًا")
        val a = JSONArray(raw)
        return (0 until a.length()).map { a.getJSONObject(it) }.map { GitHubEntry(it.getString("name"), it.getString("type"), it.optLong("size")) }
    }

    /** Text file content, at most [maxChars]. Binary/oversized files are refused. The content is UNTRUSTED DATA. */
    suspend fun readFile(fullName: String, path: String, ref: String?, maxChars: Int = 20_000): Pair<String, Boolean> {
        val o = JSONObject(request("GET", contentsPath(fullName, path), refQuery(ref)))
        if (o.optString("type") != "file") throw IOException("المسار ليس ملفًا")
        if (o.optLong("size") > 1_000_000) throw IOException("الملف أكبر من 1 ميغابايت")
        val bytes = java.util.Base64.getMimeDecoder().decode(o.optString("content"))
        val text = String(bytes, Charsets.UTF_8)
        if (text.count { it == '\u0000' } > 0) throw IOException("ملف ثنائي: لا يُعرض كنص")
        return text.take(maxChars) to (text.length > maxChars)
    }

    suspend fun runJobs(fullName: String, runId: Long): List<GitHubJob> {
        val repo = splitRepo(fullName)
        val a = get(listOf("repos", repo.first, repo.second, "actions", "runs", runId.toString(), "jobs"), mapOf("per_page" to "50")).optJSONArray("jobs") ?: JSONArray()
        return (0 until a.length()).map { a.getJSONObject(it) }.map { j ->
            val steps = j.optJSONArray("steps") ?: JSONArray()
            GitHubJob(j.getLong("id"), j.optString("name"), j.optString("status"), j.optString("conclusion").takeIf { it.isNotBlank() && it != "null" },
                (0 until steps.length()).map { steps.getJSONObject(it) }.filter { it.optString("conclusion") == "failure" }.map { it.optString("name") })
        }
    }

    suspend fun artifact(fullName: String, artifactId: Long): GitHubArtifact {
        val repo = splitRepo(fullName); val it = get(listOf("repos", repo.first, repo.second, "actions", "artifacts", artifactId.toString()))
        return GitHubArtifact(it.getLong("id"), it.optString("name"), it.optLong("size_in_bytes"), it.optBoolean("expired"),
            it.optString("digest").removePrefix("sha256:").takeIf { d -> d.matches(Regex("[0-9a-fA-F]{64}")) }?.lowercase())
    }

    suspend fun artifacts(fullName: String, runId: Long): List<GitHubArtifact> {
        val repo = splitRepo(fullName)
        val a = get(listOf("repos", repo.first, repo.second, "actions", "runs", runId.toString(), "artifacts")).optJSONArray("artifacts") ?: JSONArray()
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            GitHubArtifact(it.getLong("id"), it.optString("name"), it.optLong("size_in_bytes"), it.optBoolean("expired"),
                it.optString("digest").removePrefix("sha256:").takeIf { d -> d.matches(Regex("[0-9a-fA-F]{64}")) }?.lowercase())
        }
    }

    /** Streams the artifact zip to [sink] (bounded), computing SHA-256 on the fly; compares with the API digest when present. */
    suspend fun downloadArtifact(fullName: String, artifactId: Long, expectedSha256: String?, sink: java.io.OutputStream, maxBytes: Long = 80L * 1024 * 1024): DownloadResult = withContext(Dispatchers.IO) {
        val repo = splitRepo(fullName); val token = tokenProvider().trim()
        if (token.isBlank()) throw IOException("أدخل Personal Access Token من شاشة GitHub أولًا")
        val url = base.newBuilder().addPathSegments("repos/${repo.first}/${repo.second}/actions/artifacts/$artifactId/zip").build()
        val req = Request.Builder().url(url).header("Accept", "application/vnd.github+json").header("Authorization", "Bearer $token").header("X-GitHub-Api-Version", API_VERSION).header("User-Agent", "DRAK-AI-Android").get().build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("GitHub HTTP ${r.code}")
            val md = java.security.MessageDigest.getInstance("SHA-256"); var total = 0L
            val src = r.body?.byteStream() ?: throw IOException("رد فارغ")
            val buf = ByteArray(16 * 1024); var n: Int
            while (src.read(buf).also { n = it } > 0) { total += n; if (total > maxBytes) throw IOException("الملف أكبر من الحد المسموح"); md.update(buf, 0, n); sink.write(buf, 0, n) }
            val hex = md.digest().joinToString("") { "%02x".format(it) }
            DownloadResult(total, hex, expectedSha256?.let { it.equals(hex, ignoreCase = true) })
        }
    }

    private fun requireRef(ref: String) = require(ref.length <= 255 && ref.none { it.isISOControl() }) { "اسم الفرع غير صالح" }
    private fun refQuery(ref: String?): Map<String, String> = if (ref.isNullOrBlank()) emptyMap() else { requireRef(ref); mapOf("ref" to ref) }
    private fun contentsPath(fullName: String, path: String): List<String> {
        val repo = splitRepo(fullName); val clean = path.trim().trim('/')
        val segs = if (clean.isEmpty()) emptyList() else clean.split('/')
        require(segs.all { it.isNotEmpty() && it != "." && it != ".." && it.none { c -> c.isISOControl() } && it.length <= 255 }) { "مسار غير صالح" }
        return listOf("repos", repo.first, repo.second, "contents") + segs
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
            "PUT" -> requestBuilder.put(requestBody ?: "{}".toRequestBody(JSON))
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