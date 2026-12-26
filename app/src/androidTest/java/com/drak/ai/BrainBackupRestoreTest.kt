package com.drak.ai

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.brain.BrainRelease
import com.drak.ai.brain.EvalReport
import com.drak.ai.brain.GateResult
import com.drak.ai.brain.REQUIRED_SUITES
import com.drak.ai.brain.ReleaseStatus
import com.drak.ai.data.BackupCodec
import com.drak.ai.data.BackupManager
import com.drak.ai.data.DrakDb
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BrainBackupRestoreTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val databases = mutableListOf<Pair<String, DrakDb>>()
    private fun database(label: String): DrakDb {
        val name = "brain_backup_${label}_${System.nanoTime()}.db"
        return DrakDb(context, name).also { databases += name to it }
    }

    @After fun cleanup() {
        databases.forEach { (name, db) -> runCatching { db.close() }; context.deleteDatabase(name) }
    }

    private fun activate(db: DrakDb, version: String, digest: String) {
        val registry = db.brainReleases.loadRegistry()
        registry.register(
            BrainRelease(
                version = version,
                baseModel = "drak-transformer-from-scratch",
                license = "CC-BY-4.0; https://researchdata.se/en/catalogue/dataset/2024-145/1",
                weightsSha256 = digest,
                quantization = "none",
            ),
        ).getOrThrow()
        registry.attachEval(
            version,
            EvalReport(
                scores = REQUIRED_SUITES.associateWith { 0.8 },
                safetyFailures = 0,
                weightsSha256 = digest,
                datasetSha256 = "b".repeat(64),
                evidenceSha256 = "c".repeat(64),
                evaluatorVersion = "drak-human-review-v1",
                evaluatedAt = 1798400000000L,
            ),
        )
        assertEquals(GateResult.Pass, registry.activate(version))
    }

    @Test fun restoreKeepsBrainProvenanceButNeverRestoresActiveApproval() {
        val source = database("source")
        activate(source, "0.0.9", "e".repeat(64))
        activate(source, "0.1.0", "a".repeat(64))
        val original = source.brainReleases.loadRegistry()
        assertEquals("0.1.0", original.active()!!.version)
        assertEquals(listOf("0.0.9", "0.1.0"), original.activationHistory())

        val backup = BackupManager(source).export()
        assertFalse("weights files must not be embedded", backup.contains("modelState"))
        assertFalse("provider credentials must not be embedded", backup.contains("apiToken"))

        val restored = database("restored")
        BackupManager(restored).restore(backup)
        val after = restored.brainReleases.loadRegistry()
        assertNull("restore must not re-activate a brain without a fresh current-device probe", after.active())
        assertEquals(listOf("0.0.9"), after.activationHistory())
        val candidate = after.all().single { it.version == "0.1.0" }
        assertEquals(ReleaseStatus.CANDIDATE, candidate.status)
        assertEquals("a".repeat(64), candidate.weightsSha256)
        assertEquals("b".repeat(64), candidate.eval!!.datasetSha256)
        assertEquals(0, candidate.eval!!.safetyFailures)
        assertEquals(ReleaseStatus.RETIRED, after.all().single { it.version == "0.0.9" }.status)

        // After a fresh owner review, the candidate can be reactivated and rollback returns to the older release.
        assertEquals(GateResult.Pass, after.activate("0.1.0"))
        assertEquals("0.0.9", after.rollback().getOrThrow())
        assertEquals("0.0.9", restored.brainReleases.loadRegistry().active()!!.version)
    }

    @Test fun legacyBackupWithoutBrainRegistryPreservesCurrentBrainRecords() {
        val current = database("legacy_target")
        activate(current, "0.2.0", "d".repeat(64))
        val legacySource = database("legacy_source")
        val root = JSONObject(BackupManager(legacySource).export())
        val payload = JSONObject(root.getString("payload")).apply { remove("brainRegistry") }.toString()
        root.put("version", 4).put("payload", payload).put("sha256", BackupCodec.sha256(payload))

        BackupManager(current).restore(root.toString())
        val registry = current.brainReleases.loadRegistry()
        assertEquals("0.2.0", registry.active()!!.version)
        assertEquals("d".repeat(64), registry.active()!!.weightsSha256)
    }
}
