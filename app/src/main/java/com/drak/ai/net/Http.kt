package com.drak.ai.net

import com.drak.ai.ai.AiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

object Http {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS)
        // API calls never legitimately redirect; following one could re-send custom key headers (x-api-key, x-goog-api-key) to another host.
        .followRedirects(false).followSslRedirects(false)
        .build()

    const val MAX_RESPONSE_BYTES = 25L * 1024 * 1024

    /** Reads at most [max] bytes; a larger body is an error, never an OutOfMemory on a 2 GB phone. */
    fun readBounded(source: okio.BufferedSource, max: Long = MAX_RESPONSE_BYTES): ByteArray {
        val buf = okio.Buffer()
        while (buf.size <= max) { if (source.read(buf, 8192) < 0) return buf.readByteArray() }
        throw AiException("الرد أكبر من الحد المسموح (${max / 1024 / 1024} ميغابايت)", null)
    }
    private val JSON = "application/json".toMediaType()

    private fun execute(req: Request): ByteArray = client.newCall(req).execute().use { r ->
        val bytes = r.body?.source()?.let { readBounded(it) } ?: ByteArray(0)
        if (!r.isSuccessful) {
            // providers sometimes echo (part of) the key in auth errors: never let it reach UI/logs
            throw AiException("HTTP ${r.code}: ${com.drak.ai.security.Redactor.redact(bytes.decodeToString().take(300))}", r.code)
        }
        bytes
    }

    suspend fun postJson(url: String, headers: Map<String, String>, json: String): String =
        withContext(Dispatchers.IO) { postJsonForBytes(url, headers, json).decodeToString() }

    suspend fun getJson(url: String, headers: Map<String, String>): String = withContext(Dispatchers.IO) {
        val b = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> b.header(k, v) }
        execute(b.build()).decodeToString()
    }

    suspend fun postJsonBytes(url: String, headers: Map<String, String>, json: String): ByteArray =
        withContext(Dispatchers.IO) { postJsonForBytes(url, headers, json) }

    private fun postJsonForBytes(url: String, headers: Map<String, String>, json: String): ByteArray {
        val b = Request.Builder().url(url).post(json.toRequestBody(JSON))
        headers.forEach { (k, v) -> b.header(k, v) }
        return execute(b.build())
    }

    suspend fun postAudioTranscription(
        url: String,
        headers: Map<String, String>,
        audio: ByteArray,
        fileName: String,
        model: String,
        mimeType: String = "audio/mpeg",
    ): String = withContext(Dispatchers.IO) {
        require(audio.isNotEmpty()) { "ملف الصوت فارغ" }
        require(audio.size <= 25 * 1024 * 1024) { "الحد الأقصى لملف الصوت 25 ميجابايت" }
        val safeName = fileName.substringAfterLast('/').substringAfterLast('\\').filterNot { it.isISOControl() }.take(120)
        require(safeName.isNotBlank()) { "اسم ملف الصوت غير صالح" }
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", model)
            .addFormDataPart("response_format", "json")
            .addFormDataPart("file", safeName, audio.toRequestBody(mimeType.toMediaType()))
            .build()
        val b = Request.Builder().url(url).post(body)
        headers.forEach { (k, v) -> b.header(k, v) }
        execute(b.build()).decodeToString()
    }
}
