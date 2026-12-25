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

    private fun checker(code: Int, body: String) = UpdateChecker({ code to body }, "x/y")

    @Test fun parsesReleaseWithApkAndSha() = runBlocking {
        val sha = "a".repeat(64)
        val r = checker(200, """{"tag_name":"v0.3.0","html_url":"https://github.com/x/y/releases/v0.3.0","body":"SHA-256: $sha","assets":[{"name":"notes.txt"},{"name":"drak.apk","browser_download_url":"https://github.com/x/y/a.apk"}]}""").check("0.2.0")
        val i = (r as UpdateResult.Ok).info; assertTrue(i.newer); assertEquals("drak.apk", i.apkName); assertEquals(sha, i.sha256)
    }

    @Test fun notFoundErrorsAndGarbageAreUnavailableNeverNewer() = runBlocking {
        assertTrue(checker(404, "").check("0.2.0") is UpdateResult.Unavailable)
        assertTrue(checker(500, "x").check("0.2.0") is UpdateResult.Unavailable)
        assertTrue(checker(200, "not json").check("0.2.0") is UpdateResult.Unavailable)
        assertTrue(checker(200, """{"tag_name":"weird"}""").check("0.2.0") is UpdateResult.Unavailable)
        assertTrue(UpdateChecker({ throw java.io.IOException("x") }).check("0.2.0") is UpdateResult.Unavailable)
    }

    @Test fun linksOutsideTheProjectRepoAreNeverOffered() = runBlocking {
        val bad = checker(200, """{"tag_name":"v0.3.0","html_url":"https://evil.example/x/y/releases/1","assets":[]}""").check("0.2.0")
        assertTrue(bad is UpdateResult.Unavailable)
        val r = checker(200, """{"tag_name":"v0.3.0","html_url":"https://github.com/x/y/releases/v0.3.0","assets":[{"name":"a.apk","browser_download_url":"https://evil.example/a.apk"}]}""").check("0.2.0")
        val i = (r as UpdateResult.Ok).info; assertNull(i.apkUrl); assertNull(i.apkName)
        assertTrue(UpdateChecker.trusted("https://github.com/x/y/releases/1", "x/y")); assertFalse(UpdateChecker.trusted("https://github.com/x/yz/a", "x/y"))
        assertFalse(UpdateChecker.trusted("http://github.com/x/y/a", "x/y"))
    }
}
