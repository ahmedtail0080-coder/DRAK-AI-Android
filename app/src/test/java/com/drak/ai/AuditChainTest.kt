package com.drak.ai

import com.drak.ai.security.*
import com.drak.ai.security.AuditEntry
import org.junit.Assert.*
import org.junit.Test

class AuditChainTest {
    private fun chain(n: Int): List<AuditEntry> {
        var prev = AuditChain.GENESIS
        return (1..n).map { i ->
            val h = AuditChain.hash(i.toLong(), 1000L + i, "agent", "t$i", "tool$i", "approved", "VERIFIED", "d$i", prev)
            AuditEntry(i.toLong(), 1000L + i, "agent", "t$i", "tool$i", "approved", "VERIFIED", "d$i", prev, h).also { prev = h }
        }
    }

    @Test fun intactChainVerifies() { val v = AuditChain.verify(chain(5)); assertTrue(v.ok); assertEquals(5, v.checked) }
    @Test fun emptyChainIsValid() = assertTrue(AuditChain.verify(emptyList()).ok)

    @Test fun modifiedRecordIsDetected() {
        val c = chain(5).toMutableList(); c[2] = c[2].copy(result = "FAILED")
        val v = AuditChain.verify(c); assertFalse(v.ok); assertEquals(3L, v.brokenAtSeq)
    }
    @Test fun deletedMiddleRecordIsDetected() {
        val c = chain(5).toMutableList(); c.removeAt(2)
        val v = AuditChain.verify(c); assertFalse(v.ok); assertEquals(4L, v.brokenAtSeq)
    }
    @Test fun deletedFirstRecordIsDetected() = assertFalse(AuditChain.verify(chain(4).drop(1)).ok)
    @Test fun truncationIsDetectedOnlyWithAnchor() {
        val c = chain(5)
        assertTrue("without anchor truncation is not detectable", AuditChain.verify(c.take(3)).ok)
        assertFalse(AuditChain.verify(c.take(3), anchor = c.last().hash).ok)
        assertTrue(AuditChain.verify(c, anchor = c.last().hash).ok)
    }
    @Test fun fieldBoundariesCannotBeShifted() {
        val a = AuditChain.hash(1, 1, "ab", "c", "t", "a", "r", "d", AuditChain.GENESIS)
        val b = AuditChain.hash(1, 1, "a", "bc", "t", "a", "r", "d", AuditChain.GENESIS)
        assertNotEquals(a, b)
    }

    // ---- anchor ---------------------------------------------------------------------------------------
    private class FakeKey(var secret: ByteArray? = null) : MacKey {
        override fun exists() = secret != null
        override fun create() { secret = "k-${System.nanoTime()}".toByteArray() }
        override fun mac(data: ByteArray): ByteArray? = secret?.let { s ->
            javax.crypto.Mac.getInstance("HmacSHA256").apply { init(javax.crypto.spec.SecretKeySpec(s, "HmacSHA256")) }.doFinal(data)
        }
        override fun delete() { secret = null }
    }
    private class MemStore : AnchorStorage {
        var a: StoredAnchor? = null
        override fun read() = a
        override fun write(a: StoredAnchor) { this.a = a }
        override fun clear() { a = null }
    }
    private fun anchored(n: Int): Triple<AuditAnchor, List<AuditEntry>, MemStore> {
        val st = MemStore(); val an = AuditAnchor(FakeKey(), st); val c = chain(n)
        c.forEach { an.update(it.seq, it.hash) }
        return Triple(an, c, st)
    }

    @Test fun anchorOkOnIntactChain() = assertEquals(AnchorStatus.OK, anchored(4).let { (a, c, _) -> a.check(c) })
    @Test fun emptyLogNeedsNoAnchor() = assertEquals(AnchorStatus.EMPTY_LOG, AuditAnchor(FakeKey(), MemStore()).check(emptyList()))
    @Test fun entriesWithoutAnchorAreFlagged() = assertEquals(AnchorStatus.NO_ANCHOR, AuditAnchor(FakeKey(), MemStore()).check(chain(2)))

    @Test fun deletingNewestOneOrManyIsDetectedWithoutManualAnchor() {
        val (a, c, _) = anchored(6)
        assertTrue("chain alone is fine", AuditChain.verify(c.take(5)).ok)
        assertEquals(AnchorStatus.TRUNCATED, a.check(c.take(5)))
        assertEquals(AnchorStatus.TRUNCATED, a.check(c.take(2)))
        assertEquals(AnchorStatus.TRUNCATED, a.check(emptyList()))
    }

    @Test fun editingTheStoredAnchorIsDetected() {
        val (a, c, st) = anchored(3)
        st.a = st.a!!.copy(seq = 2, hash = c[1].hash)         // attacker rewinds anchor but cannot forge its MAC
        assertEquals(AnchorStatus.ANCHOR_TAMPERED, a.check(c.take(2)))
        st.a = st.a!!.copy(mac = "00".repeat(32))
        assertEquals(AnchorStatus.ANCHOR_TAMPERED, a.check(c))
    }

    @Test fun fullChainRewriteIsDetectedByProtectedAnchor() {
        val (a, _, _) = anchored(4)
        // attacker recomputes every hash with different content: chain is internally valid but head differs
        var prev = AuditChain.GENESIS
        val forged = (1..4).map { i ->
            val h = AuditChain.hash(i.toLong(), 5L, "evil", "", "", "", "", "x$i", prev)
            AuditEntry(i.toLong(), 5L, "evil", "", "", "", "", "x$i", prev, h).also { prev = h }
        }
        assertTrue(AuditChain.verify(forged).ok)
        assertEquals(AnchorStatus.REWRITTEN, a.check(forged))
    }

    @Test fun lostKeyIsReportedAndNeverSilentlyRegenerated() {
        val key = FakeKey(); val st = MemStore(); val a = AuditAnchor(key, st); val c = chain(3)
        c.forEach { a.update(it.seq, it.hash) }
        key.secret = null                                      // reinstall / key wiped
        assertEquals(AnchorStatus.KEY_LOST, a.check(c))
        assertFalse("must not auto-create a new key over an existing anchor", a.update(4, "h"))
        assertFalse(key.exists())
        a.reset(c.last())                                      // explicit user action
        assertEquals(AnchorStatus.OK, a.check(c))
    }

    @Test fun anotherKeyCannotValidateAnchor() {
        val (_, c, st) = anchored(3)
        assertEquals(AnchorStatus.ANCHOR_TAMPERED, AuditAnchor(FakeKey("other".toByteArray()), st).check(c))
    }
}
