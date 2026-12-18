package com.drak.ai

import com.drak.ai.workspace.WorkspaceCheckpointStore
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class WorkspaceCheckpointStoreTest {
    @Test fun createsListsAndReadsVerifiedCheckpoint() {
        val dir = Files.createTempDirectory("drak-checkpoints").toFile()
        try {
            var now = 100L
            val store = WorkspaceCheckpointStore(dir, clock = { now++ })
            val created = store.create("root/project/Main.kt", "Main.kt", "old content")
            assertEquals("old content", store.readContent(created.id, "root/project/Main.kt"))
            assertEquals(1, store.list("root/project/Main.kt").size)
            assertTrue(store.list("another-file").isEmpty())
        } finally { dir.deleteRecursively() }
    }

    @Test fun rejectsCrossFileRestoreAndTamperedPayload() {
        val dir = Files.createTempDirectory("drak-checkpoints").toFile()
        try {
            val store = WorkspaceCheckpointStore(dir)
            val cp = store.create("doc-1", "a.txt", "safe content")
            assertThrows(IllegalArgumentException::class.java) { store.readContent(cp.id, "doc-2") }
            File(dir, cp.id + ".txt").writeText("tampered")
            assertThrows(java.io.IOException::class.java) { store.readContent(cp.id, "doc-1") }
        } finally { dir.deleteRecursively() }
    }

    @Test fun enforcesRetentionLimitAndSafeIdentifiers() {
        val dir = Files.createTempDirectory("drak-checkpoints").toFile()
        try {
            var now = 1L
            val store = WorkspaceCheckpointStore(dir, maxEntries = 2, clock = { now++ })
            val a = store.create("doc", "a.txt", "one")
            store.create("doc", "a.txt", "two")
            store.create("doc", "a.txt", "three")
            assertEquals(2, store.list("doc").size)
            assertNull(store.get("../../bad"))
            assertNull(store.get(a.id))
        } finally { dir.deleteRecursively() }
    }
}