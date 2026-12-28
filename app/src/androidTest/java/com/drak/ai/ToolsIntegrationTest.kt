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

/** Real tools against a real SQLite DB and real Android services on the emulator. */
@RunWith(AndroidJUnit4::class)
class ToolsIntegrationTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "tools_${System.nanoTime()}.db"
    private val db by lazy { DrakDb(ctx, name) }
    private val registry by lazy { ToolRegistry(defaultTools(), db, db, db, { ctx.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }) }
    private val tc by lazy { ToolContext(ctx, db, db, db, AndroidAppCatalog(ctx)) }
    private val yes: suspend (ToolSpec, JSONObject) -> Boolean = { _, _ -> true }
    private val no: suspend (ToolSpec, JSONObject) -> Boolean = { _, _ -> false }

    @After fun cleanup() { db.close(); ctx.deleteDatabase(name) }

    private fun run(tool: String, args: JSONObject, approve: suspend (ToolSpec, JSONObject) -> Boolean = yes) =
        runBlocking { registry.run(tool, args, tc, approve) }

    @Test fun noteIsCreatedAndVerified() {
        val r = run("create_note", JSONObject().put("title", "t").put("body", "جسم الملاحظة"))
        assertEquals(r.text, ToolStatus.VERIFIED, r.status)
        assertEquals(1, db.searchNotes("جسم").size)
        assertTrue(run("search_notes", JSONObject().put("query", "جسم")).text.contains("جسم الملاحظة"))
    }

    @Test fun taskIsCreatedAndListed() {
        assertEquals(ToolStatus.VERIFIED, run("create_task", JSONObject().put("title", "اشتري خبز")).status)
        assertTrue(run("list_tasks", JSONObject()).text.contains("اشتري خبز"))
    }

    @Test fun memoryNeedsApprovalAndIsVerified() {
        val args = JSONObject().put("content", "أفضل الرد المختصر")
        assertEquals(ToolStatus.DENIED, run("save_memory", args, no).status)
        assertTrue(db.listMemories().isEmpty())
        assertEquals(ToolStatus.VERIFIED, run("save_memory", args, yes).status)
        assertEquals(1, db.listMemories().size)
    }

    @Test fun smsIsNeverPreparedWithoutApproval() {
        val r = run("prepare_sms", JSONObject().put("number", "+201000000000").put("text", "hi"), no)
        assertEquals(ToolStatus.DENIED, r.status)
    }

    @Test fun deviceInfoReportsRealValues() {
        val r = run("device_info", JSONObject())
        assertEquals(ToolStatus.VERIFIED, r.status)
        assertTrue(r.text, r.text.contains("android=") && r.text.contains("storage_free=") && r.text.contains("ram_free=") && r.text.contains("sd_storage="))
    }

    @Test fun settingsPageOpensButIsNotClaimedVerified() {
        val r = run("open_settings", JSONObject().put("page", "about"))
        assertTrue(r.text, r.status == ToolStatus.UNVERIFIED)
        assertEquals(ToolStatus.FAILED, run("open_settings", JSONObject().put("page", "no_such_page")).status)
    }

    @Test fun disabledToolIsBlockedAndLogged() {
        registry.setEnabled("create_note", false)
        assertEquals(ToolStatus.DISABLED, run("create_note", JSONObject().put("title", "x").put("body", "y")).status)
        assertTrue(db.searchNotes("y").isEmpty())
        assertTrue(db.recentTools(5).any { it.tool == "create_note" && it.status == "DISABLED" })
    }

    @Test fun unknownToolAndShellAreRefused() {
        assertEquals(ToolStatus.FAILED, run("shell", JSONObject().put("cmd", "ls")).status)
        assertTrue(registry.all.none { it.spec.name.contains("shell") || it.spec.name.contains("exec") })
    }


    @Test fun publicPageReaderIsRegisteredReadOnlyAndRejectsPlainHttp() {
        val reader = registry.all.firstOrNull { it.spec.name == "read_web_page" }
        val spec = reader?.spec ?: error("public page reader must be wired into the default app registry")
        assertTrue(spec.readOnly)
        assertFalse(spec.requiresApproval)
        val rejected = run("read_web_page", JSONObject().put("url", "http://example.com"))
        assertEquals(ToolStatus.FAILED, rejected.status)
        assertTrue(rejected.text.contains("HTTPS"))
    }


    @Test fun alarmToolRequiresApprovalAndRejectsInvalidTime() {
        val spec = registry.all.firstOrNull { it.spec.name == "set_alarm" }?.spec
            ?: error("alarm tool must be wired into the default app registry")
        assertEquals(Risk.MEDIUM, spec.risk)
        assertTrue(spec.requiresApproval)
        val invalid = run("set_alarm", JSONObject().put("hour", 24).put("minute", 0))
        assertEquals(ToolStatus.FAILED, invalid.status)
        assertTrue(invalid.text.contains("وقت المنبّه"))
    }

    @Test fun appCatalogListsLauncherApps() {
        val apps = AndroidAppCatalog(ctx).all()
        assertTrue("emulator should have at least one launcher app", apps.isNotEmpty())
    }
}
