package com.drak.ai

import com.drak.ai.workspace.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChangeGateTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeStore(val files: MutableMap<String, String>, var corruptWrites: Boolean = false, var writes: Int = 0) : TextStore {
        override fun displayName(documentId: String) = documentId.substringAfterLast('/')
        override fun read(documentId: String) = files[documentId] ?: throw java.io.IOException("missing")
        override fun write(documentId: String, content: String) {
            writes++
            files[documentId] = if (corruptWrites && content.startsWith("NEW")) "garbled" else content
        }
    }

    private val id = "root/a.txt"
    private fun gate(store: FakeStore) = ChangeGate(store, WorkspaceCheckpointStore(tmp.newFolder()))

    @Test fun proposalNeverTouchesTheFile() {
        val s = FakeStore(mutableMapOf(id to "one\ntwo\nthree"))
        val p = gate(s).propose(id, "one\nTWO\nthree")
        assertEquals("one\ntwo\nthree", s.files[id])
        assertEquals(0, s.writes)
        assertTrue(p.changed); assertEquals(1, p.added); assertEquals(1, p.removed)
        assertTrue(p.preview().contains("- two")); assertTrue(p.preview().contains("+ TWO"))
    }

    @Test fun originalStaysUntilApplyThenBackupAndRestoreWork() {
        val s = FakeStore(mutableMapOf(id to "old"))
        val cps = WorkspaceCheckpointStore(tmp.newFolder())
        val g = ChangeGate(s, cps)
        val p = g.propose(id, "new")
        assertEquals("old", s.files[id]) // before approval
        val applied = g.apply(p)
        assertEquals("new", s.files[id])
        assertEquals("old", cps.readContent(applied.checkpoint.id, id))
        val back = g.proposeRestore(id, applied.checkpoint.id)
        assertEquals("new", s.files[id]) // restore is also previewed first
        g.apply(back)
        assertEquals("old", s.files[id])
        assertEquals(2, cps.list(id).size)
    }

    @Test fun staleProposalIsRejectedAndWritesNothing() {
        val s = FakeStore(mutableMapOf(id to "v1"))
        val g = gate(s)
        val p = g.propose(id, "agent version")
        s.files[id] = "user edited meanwhile"
        assertThrows(StaleProposalException::class.java) { g.apply(p) }
        assertEquals("user edited meanwhile", s.files[id])
        assertEquals(0, s.writes)
    }

    @Test fun proposalCannotBeReplayedAfterApply() {
        val s = FakeStore(mutableMapOf(id to "a"))
        val g = gate(s)
        val p = g.propose(id, "b")
        g.apply(p)
        s.files[id] = "c"
        assertThrows(StaleProposalException::class.java) { g.apply(p) }
        assertEquals("c", s.files[id])
    }

    @Test fun backupIsCreatedEvenForEmptyFile() {
        val s = FakeStore(mutableMapOf(id to ""))
        val cps = WorkspaceCheckpointStore(tmp.newFolder())
        ChangeGate(s, cps).let { it.apply(it.propose(id, "hello")) }
        assertEquals(1, cps.list(id).size)
        assertEquals("", cps.readContent(cps.list(id).first().id, id))
    }

    @Test fun failedReadbackRollsBackToOriginal() {
        val s = FakeStore(mutableMapOf(id to "orig"), corruptWrites = true)
        val g = gate(s)
        val p = g.propose(id, "NEW content")
        assertThrows(java.io.IOException::class.java) { g.apply(p) }
        assertEquals("orig", s.files[id])
    }

    @Test fun backupFailureBlocksTheWrite() {
        val big = FakeStore(mutableMapOf(id to "y".repeat(WorkspaceCheckpointStore.MAX_FILE_BYTES + 1)))
        val g2 = ChangeGate(big, WorkspaceCheckpointStore(tmp.newFolder()))
        val p2 = g2.propose(id, "small")
        assertThrows(IllegalArgumentException::class.java) { g2.apply(p2) }
        assertEquals(WorkspaceCheckpointStore.MAX_FILE_BYTES + 1, big.files[id]!!.length)
        assertEquals(0, big.writes)
    }

    @Test fun identicalContentIsNotAChange() {
        val s = FakeStore(mutableMapOf(id to "same\n"))
        val p = gate(s).propose(id, "same\n")
        assertFalse(p.changed)
    }

    @Test fun diffHandlesInsertAppendAndEmpty() {
        assertEquals(listOf(DiffKind.ADDED), DiffEngine.diff("", "x").map { it.kind })
        val d = DiffEngine.diff("a\nb", "a\nb\nc")
        assertEquals(1, d.count { it.kind == DiffKind.ADDED }); assertEquals(0, d.count { it.kind == DiffKind.REMOVED })
        assertEquals("(لا يوجد أي تغيير)", DiffEngine.render(DiffEngine.diff("q", "q")))
    }

    @Test fun proposalStoreExpiresAndIsBounded() {
        ProposalStore.clear()
        val s = FakeStore(mutableMapOf(id to "a"))
        val p = gate(s).propose(id, "b")
        ProposalStore.put(p)
        assertNotNull(ProposalStore.get(p.id, p.createdAt + 1000))
        assertNull(ProposalStore.get(p.id, p.createdAt + 31 * 60 * 1000))
    }

    @Test fun failedRollbackIsReportedHonestly() {
        val s = object : TextStore {
            val files = mutableMapOf(id to "orig")
            override fun displayName(documentId: String) = "a.txt"
            override fun read(documentId: String) = files[documentId]!!
            override fun write(documentId: String, content: String) { if (content == "orig") throw java.io.IOException("disk gone") else files[documentId] = "garbled" }
        }
        val g = ChangeGate(s, WorkspaceCheckpointStore(tmp.newFolder()))
        val e = assertThrows(java.io.IOException::class.java) { g.apply(g.propose(id, "new")) }
        assertTrue(e.message!!.contains("تعذّرت إعادة"))
    }

    @Test fun truncatedPreviewSaysHowManyChangesAreHidden() {
        val old = (1..2000).joinToString("\n") { "line $it" }
        val new = (1..2000).joinToString("\n") { "LINE $it" }
        val txt = DiffEngine.render(DiffEngine.diff(old, new))
        assertTrue(txt.contains("المعاينة مقتطعة"))
        assertTrue(txt.contains("4000"))
    }

    @Test fun invalidUtf8IsNeverRewritten() {
        assertThrows(java.io.IOException::class.java) { WorkspaceRepository.decodeStrictUtf8(byteArrayOf(0x68, 0xE9.toByte(), 0x6C)) }
        assertEquals("héllo", WorkspaceRepository.decodeStrictUtf8("héllo".toByteArray()))
    }

    @Test fun appliedChangeReportsBothHashes() {
        val s = FakeStore(mutableMapOf(id to "a"))
        val g = gate(s)
        val r = g.apply(g.propose(id, "b"))
        assertNotEquals(r.oldVersion.sha256, r.newVersion.sha256)
        assertEquals(ContentVersion.of("b"), r.newVersion)
    }
}
