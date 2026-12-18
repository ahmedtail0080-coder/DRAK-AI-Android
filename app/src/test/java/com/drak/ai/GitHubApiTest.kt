package com.drak.ai

import com.drak.ai.github.GitHubApi
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class GitHubApiTest {
    @Test fun accountUsesBearerTokenAndApiVersion() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"login":"drak-user","name":"DRAK User"}"""))
            server.start()
            val account = GitHubApi({ "ghp_test_secret" }, server.url("/").toString()).account()
            assertEquals("drak-user", account.login)
            assertEquals("DRAK User", account.name)
            val request = server.takeRequest()
            assertEquals("Bearer ghp_test_secret", request.getHeader("Authorization"))
            assertEquals("2022-11-28", request.getHeader("X-GitHub-Api-Version"))
        }
    }

    @Test fun parsesRepositoriesAndBranches() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""[{"full_name":"owner/repo","description":"test","default_branch":"main","private":true}]"""))
            server.enqueue(MockResponse().setBody("""[{"name":"main","protected":true},{"name":"dev","protected":false}]"""))
            server.start()
            val api = GitHubApi({ "token" }, server.url("/").toString())
            assertEquals("owner/repo", api.repositories().single().fullName)
            val branches = api.branches("owner/repo")
            assertTrue(branches.single { it.name == "main" }.protected)
        }
    }

    @Test fun workflowDispatchUsesSelectedBranchAndWorkflowId() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(204))
            server.start()
            GitHubApi({ "token" }, server.url("/").toString()).dispatchWorkflow("owner/repo", "android.yml", "drak-ai-meeting-room")
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/repos/owner/repo/actions/workflows/android.yml/dispatches", request.path)
            assertTrue(request.body.readUtf8().contains("\"ref\":\"drak-ai-meeting-room\""))
        }
    }

    @Test fun errorsNeverExposeTheToken() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"message":"bad token ghp_secret_value"}"""))
            server.start()
            val error = runCatching { GitHubApi({ "ghp_secret_value" }, server.url("/").toString()).account() }.exceptionOrNull()
            assertNotNull(error)
            assertFalse(error!!.message.orEmpty().contains("ghp_secret_value"))
        }
    }

    @Test fun rejectsMalformedRepositoryAndWorkflowNamesBeforeNetwork() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val api = GitHubApi({ "token" }, server.url("/").toString())
            assertThrows(IllegalArgumentException::class.java) { runBlocking { api.branches("../secret") } }
            assertThrows(IllegalArgumentException::class.java) { runBlocking { api.dispatchWorkflow("owner/repo", "../workflow", "main") } }
            assertEquals(0, server.requestCount)
        }
    }
}