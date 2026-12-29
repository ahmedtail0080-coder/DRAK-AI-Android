package com.drak.ai

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.data.DrakDb
import com.drak.ai.tools.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Contract test over EVERY tool returned by defaultTools() (not just the ones with a dedicated test):
 * metadata is sane, sensitive tools never run without the user's approval, bad input fails honestly,
 * and nothing reports success it cannot back up.
 */
@RunWith(AndroidJUnit4::class)
class AllToolsContractTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "alltools_${System.nanoTime()}.db"
    private val db by lazy { DrakDb(ctx, name) }
    private val tools = defaultTools()
    private val registry by lazy { ToolRegistry(tools, db, db, db, { ctx.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }) }
    private val tc by lazy { ToolContext(ctx, db, db, db, AndroidAppCatalog(ctx)) }

    @After fun cleanup() { db.close(); ctx.deleteDatabase(name) }

    private fun run(tool: String, args: JSONObject, approve: Boolean, calls: IntArray? = null) =
        runBlocking { registry.run(tool, args, tc) { _, _ -> calls?.let { it[0]++ }; approve } }

    @Test fun fortyDistinctWellFormedTools() {
        assertEquals(40, tools.size)
        assertEquals("tool names must be unique", tools.size, tools.map { it.spec.name }.toSet().size)
        tools.forEach { t ->
            val s = t.spec
            assertTrue("bad name ${s.name}", Regex("[a-z][a-z0-9_]+").matches(s.name))
            assertTrue("${s.name}: empty description", s.description.length > 10)
            val schema = JSONObject(s.schemaJson)   // must parse
            assertEquals("${s.name}: schema type", "object", schema.optString("type"))
            assertTrue("${s.name}: verification statement missing", s.verification.isNotBlank())
        }
    }

    @Test fun everyNonLowRiskToolRequiresApproval() {
        tools.forEach { t ->
            if (t.spec.risk != Risk.LOW) assertTrue("${t.spec.name} is ${t.spec.risk} but needs no approval", t.spec.requiresApproval)
        }
    }

    @Test fun approvalRequiredToolsNeverExecuteWhenTheUserSaysNo() {
        val gated = tools.filter { it.spec.requiresApproval }
        assertTrue(gated.size >= 10)
        gated.forEach { t ->
            val calls = intArrayOf(0)
            val r = run(t.spec.name, JSONObject(), approve = false, calls = calls)
            assertEquals("${t.spec.name}: ${r.text}", ToolStatus.DENIED, r.status)
            assertNotEquals("${t.spec.name} must not report success", ToolStatus.VERIFIED, r.status)
        }
    }

    @Test fun badInputFailsHonestlyEvenWhenApproved() {
        fun bad(tool: String, args: JSONObject) {
            val r = run(tool, args, approve = true)
            assertTrue("$tool with bad input returned ${r.status}: ${r.text}", r.status == ToolStatus.FAILED || r.status == ToolStatus.DENIED)
        }
        bad("prepare_phone_call", JSONObject().put("number", "12"))
        bad("prepare_email", JSONObject().put("to", "not-an-email").put("subject", "s").put("body", "b"))
        bad("share_text", JSONObject().put("text", "  "))
        bad("create_calendar_event", JSONObject().put("title", "").put("start_ms", 1).put("end_ms", 2))
        bad("create_calendar_event", JSONObject().put("title", "past").put("start_ms", 1000).put("end_ms", 2000))
        bad("open_url", JSONObject().put("url", "ftp://example.com/x"))
        bad("open_url", JSONObject().put("url", "javascript:alert(1)"))
        bad("open_map", JSONObject().put("destination", ""))
        bad("web_search", JSONObject().put("query", "a"))
        bad("set_alarm", JSONObject().put("hour", 99).put("minute", 0))
        bad("read_web_page", JSONObject().put("url", "http://127.0.0.1/"))
        bad("read_web_page", JSONObject().put("url", "https://localhost/"))
        bad("open_app", JSONObject().put("app", "no.such.app.drak.test"))
    }

    @Test fun githubToolsDoNotFakeSuccessWithoutAToken() {
        tools.map { it.spec }.filter { it.name.startsWith("github_") && it.readOnly }.forEach { s ->
            val args = JSONObject().put("repository", "owner/repo").put("path", "README.md").put("runId", "1").put("ref", "main")
            val r = run(s.name, args, approve = true)
            assertNotEquals("${s.name} reported success with no GitHub token: ${r.text}", ToolStatus.VERIFIED, r.status)
            assertNotEquals("${s.name}: ${r.text}", ToolStatus.UNVERIFIED, r.status)
        }
    }

    @Test fun githubWritersAreDeniedWithoutApproval() {
        listOf("github_create_drak_branch", "github_write_drak_file", "github_open_drak_pull_request", "github_dispatch_workflow").forEach { n ->
            assertTrue("$n missing", tools.any { it.spec.name == n })
            assertEquals(n, ToolStatus.DENIED, run(n, JSONObject(), approve = false).status)
        }
    }

    @Test fun disabledToolDoesNotRun() {
        registry.setEnabled("device_info", false)
        assertEquals(ToolStatus.DISABLED, run("device_info", JSONObject(), approve = true).status)
        registry.setEnabled("device_info", true)
        assertEquals(ToolStatus.VERIFIED, run("device_info", JSONObject(), approve = true).status)
    }

    @Test fun unknownToolIsRefused() {
        assertEquals(ToolStatus.FAILED, run("rm_rf_everything", JSONObject(), approve = true).status)
        assertTrue("no generic shell tool may exist", tools.none { Regex("shell|exec|bash|root", RegexOption.IGNORE_CASE).containsMatchIn(it.spec.name) })
    }
}
