package com.drak.ai

import com.drak.ai.storage.*
import org.junit.Assert.*
import org.junit.Test
import javax.crypto.KeyGenerator

private class Mem(var available: Boolean = true, var free: Long = Long.MAX_VALUE) : BlobStore {
    val m = LinkedHashMap<String, ByteArray>()
    override fun isAvailable() = available
    override fun freeBytes() = free
    override fun writeAtomic(name: String, data: ByteArray) { m[name] = data.copyOf() }
    override fun read(name: String) = if (!available) throw java.io.IOException("gone") else m[name]
    override fun delete(name: String) { if (!available) throw java.io.IOException("gone"); m.remove(name) }
    override fun list() = if (!available) throw java.io.IOException("gone") else m.keys.toList()
}

class MemorySnapshotsTest {
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val cipher = AesGcmCipher { key }
    private var t = 1L
    private var data = "{\"v\":1}"
    private var imported: String? = null
    private fun mk(p: Mem, f: Mem, keep: Int = 3) = MemorySnapshots(ResilientStore(p, f, 0), cipher, { data }, { imported = it }, keep, { t++ })

    @Test fun cipherRoundTripAndTamperAndWrongKey() {
        val e = cipher.encrypt("سلام".toByteArray())
        assertEquals("سلام", cipher.decrypt(e)!!.toString(Charsets.UTF_8))
        val bad = e.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertNull(cipher.decrypt(bad))
        assertNull(AesGcmCipher { KeyGenerator.getInstance("AES").apply { init(256) }.generateKey() }.decrypt(e))
        assertNull(cipher.decrypt(byteArrayOf(1, 2, 3)))
    }
    @Test fun cardContentIsNotPlaintext() {
        val p = Mem(); val s = mk(p, Mem()); data = "SECRET-CONVERSATION"
        assertEquals(SaveResult.SAVED_PRIMARY, s.save())
        assertFalse(String(p.m.values.first()).contains("SECRET"))
    }
    @Test fun rotationKeepsLatestN() {
        val p = Mem(); val s = mk(p, Mem(), keep = 3)
        repeat(6) { data = "d$it"; s.save() }
        assertEquals(3, s.snapshots().size)
        assertEquals(RestoreResult.Restored(s.snapshots().first(), 0), s.restoreLatest()); assertEquals("d5", imported)
    }
    @Test fun corruptNewestFallsBackToOlder() {
        val p = Mem(); val s = mk(p, Mem()); data = "old"; s.save(); data = "new"; s.save()
        val newest = s.snapshots().first(); p.m[newest] = ByteArray(40) { 7 }
        val r = s.restoreLatest() as RestoreResult.Restored
        assertEquals(1, r.skippedBad); assertEquals("old", imported)
    }
    @Test fun allCorruptAndEmpty() {
        val p = Mem(); val s = mk(p, Mem())
        assertEquals(RestoreResult.NothingFound, s.restoreLatest())
        s.save(); p.m.keys.forEach { p.m[it] = ByteArray(40) }
        assertEquals(RestoreResult.AllUnreadable(1), s.restoreLatest())
    }
    @Test fun removedCardSavesToFallbackThenSyncs() {
        val p = Mem(); val f = Mem(); val store = ResilientStore(p, f, 0)
        val s = MemorySnapshots(store, cipher, { data }, { imported = it }, 3, { t++ })
        p.available = false
        assertEquals(SaveResult.SAVED_FALLBACK_PENDING, s.save())
        assertEquals(1, s.snapshots().size)               // not lost, no crash
        assertTrue(s.restoreLatest() is RestoreResult.Restored)
        p.available = true; assertEquals(1, store.sync()); assertEquals(1, p.m.size)
    }
    @Test fun fullCardSavesToFallback() {
        val p = Mem(free = 5); val f = Mem(); val s = mk(p, f)
        assertEquals(SaveResult.SAVED_FALLBACK_PENDING, s.save()); assertTrue(p.m.isEmpty())
    }
    @Test fun importFailureIsReportedNotThrown() {
        val p = Mem(); val s = MemorySnapshots(ResilientStore(p, Mem(), 0), cipher, { data }, { throw IllegalStateException("bad") }, 3, { t++ })
        s.save(); assertTrue(s.restoreLatest() is RestoreResult.ImportFailed)
    }
}
