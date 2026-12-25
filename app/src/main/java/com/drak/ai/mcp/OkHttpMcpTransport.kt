package com.drak.ai.mcp

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Real transport. https only (enforced by McpClient.validUrl), no redirects to other hosts, bounded body. */
class OkHttpMcpTransport : McpTransport {
    private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build()
    override suspend fun post(url: String, headers: Map<String, String>, body: String): McpHttpResult = withContext(Dispatchers.IO) {
        val b = Request.Builder().url(url).post(body.toRequestBody("application/json".toMediaType()))
        headers.forEach { (k, v) -> b.header(k, v) }
        client.newCall(b.build()).execute().use { r ->
            val src = r.body?.source(); val buf = okio.Buffer()
            if (src != null) { src.request((McpClient.MAX_BODY + 1).toLong()); buf.write(src.buffer, minOf(src.buffer.size, (McpClient.MAX_BODY + 1).toLong())) }
            McpHttpResult(r.code, r.headers.toMultimap().mapKeys { it.key.lowercase() }.mapValues { it.value.firstOrNull() ?: "" }, r.header("Content-Type") ?: "", buf.readUtf8())
        }
    }
}
