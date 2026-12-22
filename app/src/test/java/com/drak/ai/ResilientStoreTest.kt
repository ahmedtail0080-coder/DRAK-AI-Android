package com.drak.ai

import com.drak.ai.storage.*
import org.junit.Assert.*
import org.junit.Test

private class MemStore(var available: Boolean = true, var free: Long = Long.MAX_VALUE, var failWrites: Boolean = false) : BlobStore {
    val m = LinkedHashMap<String, ByteArray>()
    override fun isAvailable() = available
    override fun freeBytes() = free
    override fun writeAtomic(name: String, data: ByteArray) { if (failWrites) throw java.io.IOException("io"); m[name] = data.copyOf() }
    override fun read(name: String) = if (!available) throw java.io.IOException("gone") else m[name]
    override fun delete(name: String) { m.remove(name) }
    override fun list() = m.keys.toList()
}

class ResilientStoreTest {
    @Test fun writesToPrimaryWhenHealthy() {
        val p = MemStore(); val f = MemStore(); val s = ResilientStore(p, f, 0)
        assertEquals(StoreWhere.PRIMARY, s.write("a", byteArrayOf(1)).where)
        assertTrue(f.m.isEmpty()); assertTrue(s.pendingNames().isEmpty())
    }
    @Test fun cardRemovedFallsBackAndSyncsBack() {
        val p = MemStore(); val f = MemStore(); val s = ResilientStore(p, f, 0)
        p.available = false
        val o = s.write("chat", byteArrayOf(1, 2, 3))
        assertEquals(StoreWhere.FALLBACK, o.where)
        assertArrayEquals(byteArrayOf(1, 2, 3), s.read("chat"))        // not lost, no crash
        assertEquals(0, s.sync())                                       // still missing
        p.available = true
        assertEquals(1, s.sync())
        assertArrayEquals(byteArrayOf(1, 2, 3), p.m["chat"]); assertTrue(s.pendingNames().isEmpty())
    }
    @Test fun fullCardUsesFallback() {
        val p = MemStore(free = 10); val f = MemStore(); val s = ResilientStore(p, f, 0)
        assertEquals(StoreWhere.FALLBACK, s.write("big", ByteArray(100)).where)
        assertTrue(p.m.isEmpty())
    }
    @Test fun failingPrimaryWriteFallsBackWithoutThrowing() {
        val p = MemStore(failWrites = true); val f = MemStore(); val s = ResilientStore(p, f, 0)
        assertEquals(StoreWhere.FALLBACK, s.write("x", byteArrayOf(9)).where)
        assertNotNull(f.m["x"])
    }
    @Test fun newerWriteToPrimaryClearsPending() {
        val p = MemStore(); val f = MemStore(); val s = ResilientStore(p, f, 0)
        p.available = false; s.write("n", byteArrayOf(1)); p.available = true
        assertEquals(StoreWhere.PRIMARY, s.write("n", byteArrayOf(2)).where)
        assertTrue(s.pendingNames().isEmpty()); assertArrayEquals(byteArrayOf(2), s.read("n"))
    }
    @Test fun readSurvivesCardVanishingMidway() {
        val p = MemStore(); val f = MemStore(); f.writeAtomic("k", byteArrayOf(5)); val s = ResilientStore(p, f, 0)
        p.available = false
        assertArrayEquals(byteArrayOf(5), s.read("k"))
    }
}
