package com.drak.ai

import com.drak.ai.update.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class UpdateCheckerTest {
    @Test fun versionCompare() {
        assertEquals(true, UpdateChecker.isNewer("v0.10.0", "0.2.0")); assertEquals(false, UpdateChecker.isNewer("0.2.0", "0.2.0")); assertEquals(false, UpdateChecker.isNewer("0.1.9", "0.2.0"))
        assertEquals(true, UpdateChecker.isNewer("1.0", "0.9.9")); assertNull(UpdateChecker.isNewer("nightly", "0.2.0")); assertEquals(true, UpdateChecker.isNewer("0.2.1-rc1", "0.2.0"))
    }

    private fun checker(code: Int, body: String) = UpdateChecker({ code to body })

    @Test fun parsesReleaseWithApkAndSha() = runBlocking {
        val sha = "a".repeat(64)
        val r = checker(200, """{"tag_name":"v0.3.0","html_url":"https://github.com/x/y/releases/v0.3.0","body":"SHA-256: $sha","assets":[{"name":"notes.txt"},{"name":"drak-release.apk","browser_download_url":"https://github.com/x/y/a.apk"}]}""").check("0.2.0")
        val i = (r as UpdateResult.Ok).info; assertTrue(i.newer); assertEquals("drak-release.apk", i.apkName); assertEquals(sha, i.sha256)
    }

    @Test fun notFoundErrorsAndGarbageAreUnavailableNeverNewer() = runBlocking {
        assertTrue(checker(404, "").check("0.2.0") is UpdateResult.Unavailable)
        assertTrue(checker(500, "x").check("0.2.0") is UpdateResult.Unavailable)
        assertTrue(checker(200, "not json").check("0.2.0") is UpdateResult.Unavailable)
        assertTrue(checker(200, """{"tag_name":"weird"}""").check("0.2.0") is UpdateResult.Unavailable)
        assertTrue(UpdateChecker({ throw java.io.IOException("x") }).check("0.2.0") is UpdateResult.Unavailable)
    }

    @Test fun prefersGitHubAssetDigestAndRetainsPublishedMetadata() = runBlocking {
        val releaseSha = "a".repeat(64)
        val assetSha = "b".repeat(64)
        val body = """{"tag_name":"v0.4.0","html_url":"https://github.com/x/y/releases/v0.4.0","published_at":"2026-12-24T12:00:00Z","body":"SHA-256: $releaseSha","assets":[{"name":"drak-release.apk","size":12345,"digest":"sha256:$assetSha","browser_download_url":"https://github.com/x/y/releases/download/v0.4.0/drak.apk"}]}"""
        val info = (checker(200, body).check("0.3.0") as UpdateResult.Ok).info
        assertEquals(assetSha, info.sha256)
        assertEquals(12345L, info.apkSize)
        assertEquals("2026-12-24T12:00:00Z", info.publishedAt)
    }

    @Test fun refusesNonHttpsOrNonGithubAssetUrls() = runBlocking {
        val body = """{"tag_name":"v0.4.0","html_url":"https://github.com/x/y/releases/v0.4.0","assets":[{"name":"drak-release.apk","browser_download_url":"http://evil.example/drak.apk"}]}"""
        val info = (checker(200, body).check("0.3.0") as UpdateResult.Ok).info
        assertNull(info.apkUrl)
        assertNull(info.apkName)
    }

    @Test fun ignoresDebugAndTestApksAndSelectsReleaseOnly() = runBlocking {
        val sha = "c".repeat(64)
        val body = """{"tag_name":"v0.4.0","html_url":"https://github.com/x/y/releases/v0.4.0","assets":[
            {"name":"DRAKAI-debug-abc1234.apk","browser_download_url":"https://github.com/x/y/debug.apk"},
            {"name":"DRAKAI-debug-test-package-abc1234.apk","browser_download_url":"https://github.com/x/y/test.apk"},
            {"name":"DRAKAI-release-abc1234.apk","size":9999,"digest":"sha256:$sha","browser_download_url":"https://github.com/x/y/release.apk"}
        ]}"""
        val info = (checker(200, body).check("0.3.0") as UpdateResult.Ok).info
        assertEquals("DRAKAI-release-abc1234.apk", info.apkName)
        assertEquals("https://github.com/x/y/release.apk", info.apkUrl)
        assertEquals(sha, info.sha256)
        assertEquals(9999L, info.apkSize)
    }
}
