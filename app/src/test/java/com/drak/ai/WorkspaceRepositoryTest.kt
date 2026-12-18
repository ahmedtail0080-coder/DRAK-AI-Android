package com.drak.ai

import com.drak.ai.workspace.WorkspaceRepository
import org.junit.Assert.*
import org.junit.Test

class WorkspaceRepositoryTest {
    @Test fun acceptsCommonSafeProjectFileNames() {
        assertEquals("README.md", WorkspaceRepository.safeFileName("README.md"))
        assertEquals("MainActivity.kt", WorkspaceRepository.safeFileName(" MainActivity.kt "))
        assertTrue(WorkspaceRepository.isSupportedTextName("build.gradle.kts"))
    }

    @Test fun rejectsTraversalAndDangerousNames() {
        assertNull(WorkspaceRepository.safeFileName("../secret.txt"))
        assertNull(WorkspaceRepository.safeFileName("folder/file.kt"))
        assertNull(WorkspaceRepository.safeFileName(".."))
        assertNull(WorkspaceRepository.safeFileName(".hidden"))
        assertNull(WorkspaceRepository.safeFileName("bad:name.txt"))
    }

    @Test fun documentIdsCannotEscapeSelectedTree() {
        val root = "primary:Documents/Projects"
        assertTrue(WorkspaceRepository.isInsideTree(root, root))
        assertTrue(WorkspaceRepository.isInsideTree(root, "$root/DRAK/src/MainActivity.kt"))
        assertFalse(WorkspaceRepository.isInsideTree(root, "primary:Download/secret.txt"))
        assertFalse(WorkspaceRepository.isInsideTree(root, "$root/../secret.txt"))
        assertFalse(WorkspaceRepository.isInsideTree(root, "$root//secret.txt"))
    }
}
