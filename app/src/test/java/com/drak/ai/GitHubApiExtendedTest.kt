package com.drak.ai

import com.drak.ai.github.GitHubApi
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.security.MessageDigest

/** MOCK server: verifies request shapes and parsing only. Not evidence of a real GitHub connection. */
class GitHubApiExtendedTest {
    private fun api(s: MockWebServer) = GitHubApi({ "tok" }, s.url("/").toString())

    @Test fun commitsAndPullRequests() = runBlocking {
        MockWebServer().use { s ->
            s.enqueue(MockResponse().setBody("""[{"sha":"abcdef1234567","commit":{"message":"fix: x\n\nbody","author":{"name":"A","date":"2026-01-01"}}}]"""))
            s.enqueue(MockResponse().setBody("""[{"number":7,"title":"T","state":"open","user":{"login":"u"},"head":{"ref":"f"},"base":{"ref":"main"},"draft":true}]"""))
            s.start(); val a = api(s)
            val c = a.commits("o/r", "main").single(); assertEquals("fix: x", c.message); assertTrue(s.takeRequest().path!!.contains("sha=main"))
            val p = a.pullRequests("o/r").single(); assertEquals(7, p.number); assertTrue(p.draft)
        }
    }

    @Test fun pathTraversalAndBadRefsAreRejectedBeforeAnyRequest() = runBlocking {
        MockWebServer().use { s ->
            s.start(); val a = api(s)
            for (bad in listOf("../secret", "a/../b", "a//b".let { "a/./b" })) assertTrue(bad, runCatching { a.listDirectory("o/r", bad, null) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { a.commits("o/r", "main\nx") }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { a.pullRequests("o/r", "everything") }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(0, s.requestCount)
        }
    }

    @Test fun readFileDecodesAndRefusesBinaryAndLarge() = runBlocking {
        MockWebServer().use { s ->
            val b64 = java.util.Base64.getEncoder().encodeToString("hello\nworld".toByteArray())
            s.enqueue(MockResponse().setBody("""{"type":"file","size":11,"content":"$b64"}"""))
            s.enqueue(MockResponse().setBody("""{"type":"file","size":11,"content":"${java.util.Base64.getEncoder().encodeToString(byteArrayOf(65, 0, 66))}"}"""))
            s.enqueue(MockResponse().setBody("""{"type":"file","size":5000000,"content":""}"""))
            s.enqueue(MockResponse().setBody("""{"type":"dir"}"""))
            s.start(); val a = api(s)
            assertEquals("hello\nworld", a.readFile("o/r", "README.md", null).first)
            assertTrue(runCatching { a.readFile("o/r", "b.bin", null) }.isFailure)
            assertTrue(runCatching { a.readFile("o/r", "big", null) }.isFailure)
            assertTrue(runCatching { a.readFile("o/r", "dir", null) }.isFailure)
        }
    }

    @Test fun jobsArtifactsAndDigest() = runBlocking {
        MockWebServer().use { s ->
            s.enqueue(MockResponse().setBody("""{"jobs":[{"id":1,"name":"build","status":"completed","conclusion":"failure","steps":[{"name":"Test","conclusion":"failure"},{"name":"Setup","conclusion":"success"}]}]}"""))
            s.enqueue(MockResponse().setBody("""{"artifacts":[{"id":9,"name":"apk","size_in_bytes":10,"expired":false,"digest":"sha256:${"a".repeat(64)}"},{"id":10,"name":"x","size_in_bytes":1,"expired":true}]}"""))
            s.start(); val a = api(s)
            assertEquals(listOf("Test"), a.runJobs("o/r", 5).single().failedSteps)
            val arts = a.artifacts("o/r", 5); assertEquals("a".repeat(64), arts[0].digestSha256); assertNull(arts[1].digestSha256)
        }
    }

    @Test fun downloadVerifiesSha256AndBoundsSize() = runBlocking {
        MockWebServer().use { s ->
            val data = ByteArray(50_000) { (it % 251).toByte() }
            val sha = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
            repeat(3) { s.enqueue(MockResponse().setBody(Buffer().write(data))) }
            s.start(); val a = api(s)
            val ok = a.downloadArtifact("o/r", 9, sha, ByteArrayOutputStream()); assertEquals(true, ok.matchesDigest); assertEquals(sha, ok.sha256)
            assertEquals(false, a.downloadArtifact("o/r", 9, "0".repeat(64), ByteArrayOutputStream()).matchesDigest)
            assertTrue(runCatching { a.downloadArtifact("o/r", 9, null, ByteArrayOutputStream(), maxBytes = 1000) }.isFailure)
        }
    }
}
