package com.drak.ai

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.data.DrakDb
import com.drak.ai.security.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Real SQLite, real Android Keystore HMAC key, real SharedPreferences. Emulator only. */
@RunWith(AndroidJUnit4::class)
class AuditIntegrationTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val stamp = System.nanoTime()
    private val dbName = "audit_$stamp.db"
    private val alias = "drak_test_hmac_$stamp"
    private val prefs = "drak_test_anchor_$stamp"
    private lateinit var key: KeystoreMacKey
    private lateinit var db: DrakDb

    private fun open() = DrakDb(ctx, dbName, AuditAnchor(key, PrefsAnchorStorage(ctx, prefs)))

    @Before fun setUp() { key = KeystoreMacKey(alias); db = open() }
    @After fun tearDown() { db.close(); ctx.deleteDatabase(dbName); key.delete(); ctx.deleteSharedPreferences(prefs) }

    private fun add(n: Int) = repeat(n) { db.audit("tool", "1", "t$it", "", "EXECUTION_SUCCEEDED", "key sk-proj-abcdefghijklmnopqrstu") }
    private fun sql(q: String) = db.writableDatabase.execSQL(q)

    @Test fun appendVerifyAndRedact() {
        add(4)
        val r = db.verifyAudit()
        assertTrue(r.chain.ok); assertEquals(AnchorStatus.OK, r.anchor); assertTrue(r.ok)
        assertFalse(db.auditEntries().any { it.detail.contains("abcdefghijklmnop") })
    }

    @Test fun modificationDetected() { add(4); sql("UPDATE audit_log SET result='FAILED' WHERE seq=2"); assertFalse(db.verifyAudit().chain.ok) }
    @Test fun middleDeletionDetected() { add(5); sql("DELETE FROM audit_log WHERE seq=3"); assertFalse(db.verifyAudit().chain.ok) }
    @Test fun firstDeletionDetected() { add(5); sql("DELETE FROM audit_log WHERE seq=1"); assertFalse(db.verifyAudit().chain.ok) }

    @Test fun newestAndMultipleDeletionDetectedByProtectedAnchor() {
        add(6); sql("DELETE FROM audit_log WHERE seq=6")
        assertTrue(db.verifyAudit().chain.ok)
        assertEquals(AnchorStatus.TRUNCATED, db.verifyAudit().anchor)
        sql("DELETE FROM audit_log WHERE seq>2")
        assertEquals(AnchorStatus.TRUNCATED, db.verifyAudit().anchor)
    }

    @Test fun anchorLivesOutsideSqliteAndIsAuthenticated() {
        add(3)
        // SQLite has no anchor row/setting to edit
        assertNull(db.getSetting("audit.anchor"))
        val p = ctx.getSharedPreferences(prefs, 0)
        p.edit().putString("mac", "00".repeat(32)).commit()
        assertEquals(AnchorStatus.ANCHOR_TAMPERED, db.verifyAudit().anchor)
    }

    @Test fun fullRewriteOfDatabaseIsDetected() {
        add(3)
        // attacker rewrites every row with recomputed hashes
        db.writableDatabase.execSQL("DELETE FROM audit_log")
        var prev = AuditChain.GENESIS
        for (i in 1..3) {
            val h = AuditChain.hash(i.toLong(), 9L, "evil", "", "", "", "", "x", prev)
            sql("INSERT INTO audit_log VALUES($i,9,'evil','','','','','x','$prev','$h')"); prev = h
        }
        val r = db.verifyAudit()
        assertTrue(r.chain.ok); assertEquals(AnchorStatus.REWRITTEN, r.anchor); assertFalse(r.ok)
    }

    @Test fun survivesReopenAndContinuesChain() {
        add(2); db.close(); db = open(); add(2)
        val r = db.verifyAudit(); assertEquals(4, r.chain.checked); assertTrue(r.ok)
    }

    @Test fun parallelWritersKeepChainValid() {
        val pool = Executors.newFixedThreadPool(4)
        repeat(40) { i -> pool.execute { db.audit("tool", "task${i % 4}", "t", "", "EXECUTION_STARTED", "d$i") } }
        pool.shutdown(); assertTrue(pool.awaitTermination(60, TimeUnit.SECONDS))
        val r = db.verifyAudit(); assertEquals(40, r.chain.checked); assertTrue(r.ok)
    }

    @Test fun failedWriteIsReportedNotHidden() {
        add(2)
        sql("DROP TABLE audit_log")
        assertFalse("audit() must say it failed", db.audit("tool", "1", "t", "", "X", "d"))
        val h = db.auditHealth.value
        assertTrue(h.degraded); assertEquals(1, h.lostEvents); assertNotNull(h.lastError)
        assertTrue(db.recentEvents(10).any { it.message.contains("AUDIT_DEGRADED") })
        assertFalse(db.verifyAudit().ok)
        db.acknowledgeAuditDegraded(); assertFalse(db.auditHealth.value.degraded)
    }

    @Test fun lostKeyIsVisibleAndResetIsAudited() {
        add(3)
        key.delete()                                           // reinstall / keystore wipe
        assertEquals(AnchorStatus.KEY_LOST, db.verifyAudit().anchor)
        db.audit("tool", "1", "t", "", "X", "after key loss")  // must not silently create a new key
        assertEquals(AnchorStatus.KEY_LOST, db.verifyAudit().anchor)
        assertTrue(db.auditHealth.value.anchorStale)
        db.resetAuditAnchor()
        val r = db.verifyAudit(); assertEquals(AnchorStatus.OK, r.anchor); assertTrue(r.chain.ok)
        assertEquals("ANCHOR_RESET", db.auditEntries().last().result)
    }

    @Test fun reinstallWithFreshDataStartsCleanAndCorruptTableIsReported() {
        val fresh = DrakDb(ctx, "fresh_$stamp.db", AuditAnchor(KeystoreMacKey("${alias}_f"), PrefsAnchorStorage(ctx, "${prefs}_f")))
        assertEquals(AnchorStatus.EMPTY_LOG, fresh.verifyAudit().anchor)
        fresh.writableDatabase.execSQL("DROP TABLE audit_log")
        val r = fresh.verifyAudit(); assertFalse(r.chain.ok)
        fresh.close(); ctx.deleteDatabase("fresh_$stamp.db"); KeystoreMacKey("${alias}_f").delete(); ctx.deleteSharedPreferences("${prefs}_f")
    }
}
