package com.drak.ai

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.brain.BrainRelease
import com.drak.ai.brain.EvalReport
import com.drak.ai.brain.GateResult
import com.drak.ai.brain.REQUIRED_SUITES
import com.drak.ai.brain.ReleaseStatus
import com.drak.ai.data.DrakDb
import com.drak.ai.data.Migrations
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrainReleaseRepoTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "brain_release_${System.nanoTime()}.db"
    private lateinit var db: DrakDb
    private val digest = "a".repeat(64)

    @Before fun setUp() { db = DrakDb(context, name) }
    @After fun tearDown() { db.close(); context.deleteDatabase(name) }

    private fun release(version: String) = BrainRelease(version, "drak-transformer-from-scratch", "project-owned", digest)
    private fun evaluation(delta: Double = 0.0) = EvalReport(REQUIRED_SUITES.associateWith { 0.8 + delta }, weightsSha256 = digest, datasetSha256 = "b".repeat(64), evidenceSha256 = "c".repeat(64), evaluatorVersion = "drak-eval-review-v1", evaluatedAt = 1L)

    @Test fun candidateEvalActivationAndRollbackSurviveDatabaseReopen() {
        val registry = db.brainReleases.loadRegistry()
        assertTrue(registry.register(release("0.1.0")).isSuccess)
        registry.attachEval("0.1.0", evaluation())
        assertEquals(GateResult.Pass, registry.activate("0.1.0"))
        registry.register(release("0.2.0"))
        registry.attachEval("0.2.0", evaluation(0.05))
        assertEquals(GateResult.Pass, registry.activate("0.2.0"))
        assertEquals("0.2.0", registry.active()!!.version)
        assertEquals("0.1.0", registry.rollback().getOrThrow())

        db.close()
        db = DrakDb(context, name)
        val restored = db.brainReleases.loadRegistry()
        assertEquals("0.1.0", restored.active()!!.version)
        assertEquals(listOf("0.1.0"), restored.activationHistory())
        assertEquals(ReleaseStatus.ACTIVE, restored.all().first { it.version == "0.1.0" }.status)
        assertEquals(ReleaseStatus.RETIRED, restored.all().first { it.version == "0.2.0" }.status)
        val eval = restored.all().first { it.version == "0.1.0" }.eval!!
        assertEquals(REQUIRED_SUITES.toSet(), eval.scores.keys)
        assertEquals(digest, eval.weightsSha256)
        assertEquals("b".repeat(64), eval.datasetSha256)
        assertEquals("c".repeat(64), eval.evidenceSha256)
        assertEquals("drak-eval-review-v1", eval.evaluatorVersion)
    }

    @Test fun releaseTablesAreAddedWhenUpgradingFromCurrentBaseSchema() {
        val file = context.getDatabasePath(name).also { it.parentFile?.mkdirs() }
        val baseSchemaVersion = 10 // the integration branch had migrations v1..v10 before this feature
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            for (i in 0 until baseSchemaVersion) Migrations.steps[i].forEach { old.execSQL(it) }
            old.version = baseSchemaVersion
        }
        val upgraded = DrakDb(context, name)
        assertEquals(Migrations.LATEST, upgraded.readableDatabase.version)
        assertEquals(12, Migrations.LATEST)
        assertNotNull(upgraded.brainReleases.loadRegistry())
        upgraded.close()
        db = DrakDb(context, name)
    }

    @Test fun failedEvaluationDoesNotBecomeActiveAfterReopen() {
        val registry = db.brainReleases.loadRegistry()
        assertTrue(registry.register(release("bad-1")).isSuccess)
        registry.attachEval("bad-1", evaluation().copy(safetyFailures = 1))
        assertTrue(registry.activate("bad-1") is GateResult.Fail)
        db.close()
        db = DrakDb(context, name)
        val restored = db.brainReleases.loadRegistry()
        assertNull(restored.active())
        assertEquals(com.drak.ai.brain.ReleaseStatus.REJECTED, restored.all().single().status)
        assertEquals(1, restored.all().single().eval!!.safetyFailures)
    }
}

