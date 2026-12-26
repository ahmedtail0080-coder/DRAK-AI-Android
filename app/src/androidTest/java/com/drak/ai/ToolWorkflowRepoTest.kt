package com.drak.ai

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.data.DrakDb
import com.drak.ai.data.Migrations
import com.drak.ai.data.ToolWorkflowRepo
import com.drak.ai.tools.ToolWorkflowPlan
import com.drak.ai.tools.ToolWorkflowStep
import com.drak.ai.tools.WorkflowValue
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ToolWorkflowRepoTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val names = mutableListOf<String>()
    private fun open(name: String = "tw_${System.nanoTime()}.db"): DrakDb {
        names += name
        return DrakDb(context, name)
    }
    @After fun cleanup() { names.forEach { context.deleteDatabase(it) } }

    private fun plan(title: String = "إنشاء تطبيق") = ToolWorkflowPlan(
        id = "createApp",
        title = title,
        steps = listOf(
            ToolWorkflowStep(
                id = "generate",
                toolName = "project.generate",
                arguments = mapOf(
                    "brief" to WorkflowValue.Text("تطبيق ملاحظات"),
                    "offline" to WorkflowValue.Flag(true),
                    "maxFiles" to WorkflowValue.Whole(12),
                    "scale" to WorkflowValue.Decimal(0.75),
                    "optional" to WorkflowValue.Empty,
                ),
            ),
            ToolWorkflowStep(
                id = "build",
                toolName = "project.build",
                arguments = mapOf("source" to WorkflowValue.FromStep("generate")),
                dependsOn = setOf("generate"),
            ),
        ),
    )

    @Test fun workflowsAreSavedHashCheckedAndRoundTripTypedArguments() {
        val db = open()
        val repo = db.toolWorkflows
        val saved = repo.save("تطبيق جديد", "قالب بناء تطبيق", plan(), enableAfterSave = false, now = 100)

        assertEquals(1, saved.currentVersion)
        assertFalse(saved.enabled)
        assertNotNull(saved.sha256)
        assertEquals("تطبيق جديد", repo.get("createApp")!!.name)
        assertTrue(repo.list(includeDisabled = false).isEmpty())
        assertNull("disabled workflows cannot start", repo.beginRun("createApp"))

        val loaded = repo.loadPlan("createApp")!!
        assertEquals(plan(), loaded)
        assertTrue(repo.setEnabled("createApp", true, now = 101))
        assertEquals(1, repo.list(includeDisabled = false).size)

        val runId = repo.beginRun("createApp", now = 102)!!
        assertEquals("RUNNING", repo.run(runId)!!.state)
        repo.recordStep(runId, 0, "generate", "project.generate", "VERIFIED", "VERIFIED", "verified", now = 103)
        assertEquals("generate", repo.runSteps(runId).single().stepId)
        repo.finishRun(runId, "COMPLETED", """{"verified":2}""", now = 104)
        assertEquals("COMPLETED", repo.run(runId)!!.state)
        assertEquals(1, repo.runSteps(runId).size)
        db.close()
    }

    @Test fun versionsAreImmutableAndRollbackOnlyMovesTheActivePointer() {
        val db = open()
        val repo = db.toolWorkflows
        val v1 = repo.save("تطبيق", "", plan("v1"), enableAfterSave = true, now = 10)
        val v2 = repo.save("تطبيق مطور", "وصف", plan("v2"), enableAfterSave = true, now = 20)

        assertEquals(1, v1.currentVersion)
        assertEquals(2, v2.currentVersion)
        assertEquals(2, repo.get("createApp")!!.currentVersion)
        assertEquals("v1", repo.loadPlan("createApp", 1)!!.title)
        assertEquals("v2", repo.loadPlan("createApp", 2)!!.title)
        assertEquals(listOf(2, 1), repo.versions("createApp").map { it.version })

        assertTrue(repo.activateVersion("createApp", 1, now = 30))
        assertEquals(1, repo.get("createApp")!!.currentVersion)
        assertEquals("v2", repo.loadPlan("createApp", 2)!!.title)
        assertFalse(repo.activateVersion("createApp", 99))
        db.close()
    }

    @Test fun tamperedDefinitionCannotBeLoadedOrActivatedOrExecuted() {
        val db = open()
        val repo = db.toolWorkflows
        repo.save("تطبيق", "", plan(), enableAfterSave = true, now = 1)
        db.writableDatabase.execSQL(
            "UPDATE tool_workflow_versions SET definition_json=? WHERE workflow_id=? AND version=?",
            arrayOf("{}", "createApp", 1),
        )

        assertNull(repo.loadPlan("createApp"))
        assertFalse(repo.activateVersion("createApp", 1))
        assertNull("hash failure blocks run", repo.beginRun("createApp"))
        db.close()
    }

    @Test fun activeRunsCannotBeDeletedAndTerminalRunsCan() {
        val db = open()
        val repo = db.toolWorkflows
        repo.save("تطبيق", "", plan(), enableAfterSave = true, now = 1)
        val runId = repo.beginRun("createApp", now = 2)!!
        assertFalse(repo.delete("createApp"))
        repo.finishRun(runId, "CANCELLED", error = "user stopped", now = 3)
        assertEquals("CANCELLED", repo.run(runId)!!.state)
        assertTrue(repo.delete("createApp"))
        assertNull(repo.get("createApp"))
        assertTrue(repo.versions("createApp").isEmpty())
        assertNull(repo.run(runId))
        assertTrue(repo.runSteps(runId).isEmpty())
        db.close()
    }

    @Test fun secretLikeTextIsRejectedBeforeItIsStored() {
        val db = open()
        val bad = plan().copy(steps = listOf(
            ToolWorkflowStep("generate", "project.generate", mapOf("credential" to WorkflowValue.Text("api_key: sk-abcdefghijklmnopqrstuvwxyz1234"))),
        ))
        assertTrue(runCatching { db.toolWorkflows.save("سيئ", "", bad) }.isFailure)
        assertNull(db.toolWorkflows.get("createApp"))
        db.close()
    }

    @Test fun restartMarksPriorProcessRunsInterruptedAndNeverReplaysThem() {
        val db = open()
        val oldProcess = ToolWorkflowRepo(db, processSessionId = "process-before-restart")
        oldProcess.save("تطبيق", "", plan(), enableAfterSave = true, now = 1)
        val oldRun = oldProcess.beginRun("createApp", now = 2)!!
        oldProcess.recordStep(oldRun, 0, "generate", "project.generate", "VERIFIED", "VERIFIED", "step completed", now = 3)

        val newProcess = ToolWorkflowRepo(db, processSessionId = "process-after-restart")
        assertEquals(1, newProcess.recoverInterruptedRuns(now = 4))
        assertEquals("INTERRUPTED", newProcess.run(oldRun)!!.state)
        assertEquals("step completed", newProcess.runSteps(oldRun).single().detail)

        // A stale process cannot overwrite the interruption with a late completion callback.
        oldProcess.finishRun(oldRun, "COMPLETED", now = 5)
        assertEquals("INTERRUPTED", newProcess.run(oldRun)!!.state)
        assertTrue(runCatching {
            oldProcess.recordStep(oldRun, 1, "late", "project.test", "VERIFIED", "VERIFIED", "stale callback", now = 5)
        }.isFailure)
        assertEquals(1, newProcess.runSteps(oldRun).size)

        // The owner can explicitly review and start a fresh run; the previous step is never replayed.
        val freshRun = newProcess.beginRun("createApp", now = 6)!!
        assertNotEquals(oldRun, freshRun)
        assertEquals("RUNNING", newProcess.run(freshRun)!!.state)
        db.close()
    }

    @Test fun recoveryDoesNotInterruptRunsOwnedByCurrentProcessSession() {
        val db = open()
        val repo = ToolWorkflowRepo(db, processSessionId = "same-process")
        repo.save("تطبيق", "", plan(), enableAfterSave = true, now = 1)
        val runId = repo.beginRun("createApp", now = 2)!!
        assertEquals(0, repo.recoverInterruptedRuns(now = 3))
        assertEquals("RUNNING", repo.run(runId)!!.state)
        db.close()
    }
    @Test fun migrationFromVersionElevenMarksOldRunningWorkAsInterrupted() {
        val name = "tw_restart_migrate_${System.nanoTime()}.db"
        names += name
        val file = context.getDatabasePath(name).also { it.parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            for (i in 0 until 11) Migrations.steps[i].forEach { old.execSQL(it) }
            old.execSQL("INSERT INTO tool_workflows(id,name,description,current_version,enabled,created_at,updated_at) VALUES('createApp','app','',1,1,1,1)")
            old.execSQL("INSERT INTO tool_workflow_versions(workflow_id,version,definition_json,sha256,created_at) VALUES('createApp',1,'{}','legacy-hash',1)")
            old.execSQL("INSERT INTO tool_workflow_runs(workflow_id,version,state,created_at,updated_at) VALUES('createApp',1,'RUNNING',2,2)")
            old.version = 11
        }

        val upgraded = DrakDb(context, name)
        assertEquals(Migrations.LATEST, upgraded.readableDatabase.version)
        assertTrue(upgraded.readableDatabase.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='brain_eval_metadata'", null,
        ).use { it.moveToFirst() })
        assertTrue(upgraded.readableDatabase.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='index' AND name='idx_workflow_single_running'", null,
        ).use { it.moveToFirst() })
        val repo = ToolWorkflowRepo(upgraded, processSessionId = "new-process-after-upgrade")
        assertEquals(1, repo.recoverInterruptedRuns(now = 3))
        assertEquals("INTERRUPTED", repo.run(1)!!.state)
        upgraded.close()
    }
    @Test fun databaseConstraintRejectsTwoRunningRowsForOneWorkflow() {
        val db = open()
        val repo = ToolWorkflowRepo(db, processSessionId = "single-owner")
        repo.save("تطبيق", "", plan(), enableAfterSave = true, now = 1)
        val runId = repo.beginRun("createApp", now = 2)!!
        assertNotNull(repo.run(runId))
        assertTrue(runCatching {
            db.writableDatabase.execSQL(
                "INSERT INTO tool_workflow_runs(workflow_id,version,state,created_at,updated_at,active_session_id) VALUES(?,?,?,?,?,?)",
                arrayOf("createApp", 1, "RUNNING", 3, 3, "single-owner"),
            )
        }.isFailure)
        assertEquals(1, db.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM tool_workflow_runs WHERE workflow_id=? AND state='RUNNING'",
            arrayOf("createApp"),
        ).use { it.moveToFirst(); it.getInt(0) })
        db.close()
    }

    @Test fun migrationFromVersionTwelveReconcilesDuplicateRunningRowsBeforeUniqueIndex() {
        val name = "tw_v13_migrate_${System.nanoTime()}.db"
        names += name
        val file = context.getDatabasePath(name).also { it.parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            for (i in 0 until 12) Migrations.steps[i].forEach { old.execSQL(it) }
            old.execSQL("INSERT INTO tool_workflows(id,name,description,current_version,enabled,created_at,updated_at) VALUES('createApp','app','',1,1,1,1)")
            old.execSQL("INSERT INTO tool_workflow_versions(workflow_id,version,definition_json,sha256,created_at) VALUES('createApp',1,'{}','legacy-hash',1)")
            old.execSQL("INSERT INTO tool_workflow_runs(workflow_id,version,state,created_at,updated_at,active_session_id) VALUES('createApp',1,'RUNNING',2,2,'old-a')")
            old.execSQL("INSERT INTO tool_workflow_runs(workflow_id,version,state,created_at,updated_at,active_session_id) VALUES('createApp',1,'RUNNING',3,3,'old-b')")
            old.version = 12
        }

        val upgraded = DrakDb(context, name)
        assertEquals(Migrations.LATEST, upgraded.readableDatabase.version)
        assertTrue(upgraded.readableDatabase.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='brain_releases'", null,
        ).use { it.moveToFirst() })
        val states = upgraded.readableDatabase.rawQuery(
            "SELECT state FROM tool_workflow_runs ORDER BY id", null,
        ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        assertEquals(listOf("INTERRUPTED", "RUNNING"), states)
        upgraded.close()
    }
    @Test fun migrationFromVersionTenAddsWorkflowTablesWithoutLosingExistingTables() {
        val name = "tw_migrate_${System.nanoTime()}.db"
        names += name
        val file = context.getDatabasePath(name).also { it.parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            for (i in 0 until 10) Migrations.steps[i].forEach { old.execSQL(it) }
            old.execSQL("INSERT INTO settings(key,value) VALUES('keep','yes')")
            old.version = 10
        }

        val upgraded = DrakDb(context, name)
        assertEquals(Migrations.LATEST, upgraded.readableDatabase.version)
        assertEquals("yes", upgraded.getSetting("keep"))
        assertTrue(upgraded.toolWorkflows.list().isEmpty())
        assertNotNull(upgraded.plans)
        upgraded.close()
    }
}
