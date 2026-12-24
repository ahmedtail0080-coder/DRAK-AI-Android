package com.drak.ai.update

import org.json.JSONObject

data class UpdateInfo(
    val tag: String,
    val newer: Boolean,
    val pageUrl: String,
    val apkName: String?,
    val apkUrl: String?,
    val sha256: String?,
    val notes: String,
    val publishedAt: String? = null,
    val apkSize: Long? = null,
)
sealed class UpdateResult {
    data class Ok(val info: UpdateInfo) : UpdateResult()
    data class Unavailable(val reason: String) : UpdateResult()
}

/**
 * Checks the repository's latest GitHub Release. It never downloads or installs anything: the user opens the release page in the browser and
 * installs through Android's own installer (so no REQUEST_INSTALL_PACKAGES permission and no silent update). The SHA-256 shown is only what the release
 * text states; compare it with the downloaded file yourself. An APK is trusted only if signed with the same key as the installed app (Android enforces this).
 */
class UpdateChecker(private val fetch: suspend (String) -> Pair<Int, String>, private val repo: String = "ahmedtail0080-coder/DRAK-AI-Android") {
    companion object {
        /** Numeric compare of dotted versions with optional leading v and -suffix. Unparseable → null (never claim "newer"). */
        fun isNewer(candidate: String, current: String): Boolean? {
            fun parse(v: String): List<Int>? = v.trim().removePrefix("v").substringBefore('-').substringBefore('+').split('.').map { it.toIntOrNull() ?: return null }.takeIf { it.isNotEmpty() }
            val a = parse(candidate) ?: return null; val b = parse(current) ?: return null
            for (i in 0 until maxOf(a.size, b.size)) { val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }; if (x != y) return x > y }
            return false
        }
        private val sha = Regex("(?i)sha-?256[^0-9a-f]{0,20}([0-9a-f]{64})")
    }

    suspend fun check(currentVersion: String): UpdateResult {
        val (code, body) = try { fetch("https://api.github.com/repos/$repo/releases/latest") } catch (e: Exception) { return UpdateResult.Unavailable("تعذّر الاتصال (${e.javaClass.simpleName})") }
        if (code == 404) return UpdateResult.Unavailable("لا توجد إصدارات منشورة (أو المستودع خاص)")
        if (code != 200) return UpdateResult.Unavailable("HTTP $code")
        return try {
            val o = JSONObject(body); val tag = o.optString("tag_name", "")
            val newer = isNewer(tag, currentVersion) ?: return UpdateResult.Unavailable("رقم الإصدار «${tag.take(30)}» غير مفهوم")
            val assets = o.optJSONArray("assets")
            var apkName: String? = null
            var apkUrl: String? = null
            var apkSha: String? = null
            var apkSize: Long? = null
            if (assets != null) for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name")
                if (name.endsWith(".apk", ignoreCase = true) && name.contains("release", ignoreCase = true)) {
                    val url = a.optString("browser_download_url")
                    val uri = runCatching { java.net.URI(url) }.getOrNull()
                    if (uri?.scheme == "https" && uri.host == "github.com") {
                        apkName = name
                        apkUrl = url
                        apkSize = a.optLong("size").takeIf { it > 0 }
                        val assetDigest = a.optString("digest", "")
                        val digestValue = assetDigest.substringAfter("sha256:", "").takeIf {
                            it.matches(Regex("(?i)[0-9a-f]{64}"))
                        }
                        apkSha = digestValue?.lowercase()
                        break
                    }
                }
            }
            val notes = o.optString("body", "")
            val shaFromNotes = sha.find(notes)?.groupValues?.get(1)?.lowercase()
            val expectedSha = apkSha ?: shaFromNotes
            UpdateResult.Ok(UpdateInfo(
                tag = tag,
                newer = newer,
                pageUrl = o.optString("html_url", ""),
                apkName = apkName,
                apkUrl = apkUrl,
                sha256 = expectedSha,
                notes = notes.take(600),
                publishedAt = o.optString("published_at").takeIf { it.isNotBlank() },
                apkSize = apkSize,
            ))
        } catch (e: Exception) { UpdateResult.Unavailable("رد غير مفهوم من الخادم") }
    }
}
