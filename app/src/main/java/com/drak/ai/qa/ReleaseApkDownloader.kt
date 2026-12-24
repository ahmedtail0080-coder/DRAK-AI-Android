package com.drak.ai.qa

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class DownloadedReleaseApk(val file: File, val sha256: String, val bytes: Long)

/**
 * Downloads only the exact GitHub release asset supplied by UpdateChecker.
 * A published SHA-256 is mandatory. No install, launch, extraction or execution occurs here.
 */
class ReleaseApkDownloader(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build(),
    private val maxBytes: Long = ApkCandidateValidator.DEFAULT_MAX_BYTES,
) {
    fun download(url: String, expectedSha256: String, destination: File): DownloadedReleaseApk {
        val expected = expectedSha256.filter { it.isLetterOrDigit() }.lowercase()
        require(expected.matches(Regex("[0-9a-f]{64}"))) {
            "لا يمكن تنزيل التحديث تلقائيًا دون SHA-256 موثوق منشور من GitHub."
        }
        val uri = runCatching { URI(url) }.getOrNull()
            ?: throw IllegalArgumentException("رابط تنزيل غير صالح")
        require(uri.scheme == "https" && uri.host == "github.com") {
            "يُسمح فقط بروابط HTTPS الرسمية من github.com."
        }

        destination.parentFile?.mkdirs()
        val temp = File(destination.parentFile, destination.name + ".part")
        temp.delete()
        try {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/octet-stream")
                .header("User-Agent", "DRAK-AI-Android-Update")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IllegalStateException("فشل تنزيل GitHub: HTTP \${response.code}")
                val finalUri = URI(response.request.url.toString())
                val allowedHost = finalUri.host == "github.com" ||
                    finalUri.host == "release-assets.githubusercontent.com" ||
                    finalUri.host == "objects.githubusercontent.com"
                require(finalUri.scheme == "https" && allowedHost) {
                    "وجهة إعادة التوجيه ليست من نطاقات تنزيل GitHub المعتمدة."
                }
                val body = response.body ?: throw IllegalStateException("رد GitHub بدون ملف")
                val declared = body.contentLength()
                if (declared > maxBytes) throw IllegalArgumentException("حجم ملف APK يتجاوز الحد المسموح.")
                var written = 0L
                body.byteStream().use { input ->
                    FileOutputStream(temp).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            if (n == 0) continue
                            written += n
                            if (written > maxBytes) throw IllegalArgumentException("حجم ملف APK تجاوز الحد أثناء التنزيل.")
                            output.write(buffer, 0, n)
                        }
                        output.fd.sync()
                    }
                }
                if (written <= 0) throw IllegalStateException("ملف GitHub فارغ.")
            }

            val actual = sha256(temp)
            if (!MessageDigest.isEqual(actual.toByteArray(Charsets.US_ASCII), expected.toByteArray(Charsets.US_ASCII))) {
                throw SecurityException("SHA-256 للملف المنزّل لا يطابق بصمة إصدار GitHub.")
            }
            if (destination.exists() && !destination.delete()) throw IllegalStateException("تعذّر استبدال ملف التحديث القديم.")
            if (!temp.renameTo(destination)) throw IllegalStateException("تعذّر حفظ ملف التحديث بعد التحقق.")
            return DownloadedReleaseApk(destination, actual, destination.length())
        } catch (failure: Exception) {
            temp.delete()
            destination.delete()
            throw failure
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (n > 0) digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
