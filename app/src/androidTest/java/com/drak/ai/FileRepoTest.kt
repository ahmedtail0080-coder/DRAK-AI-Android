package com.drak.ai

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.drak.ai.data.*
import com.drak.ai.files.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real SQLite: imported-file storage (text only), project detach, search over stored parts. */
@RunWith(AndroidJUnit4::class)
class FileRepoTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val names = mutableListOf<String>()
    private fun open() = DrakDb(ctx, "fr_${System.nanoTime()}.db".also { names += it })
    @After fun cleanup() = names.forEach { ctx.deleteDatabase(it) }

    @Test fun storesTextOnlyAndSearches() {
        val db = open(); val ex = FileExtract.extract("n.txt", null, "سطر أول\nline two keyword here\n".toByteArray())
        val id = db.files.add("n.txt", "text/plain", 30, ex, null, null)
        val f = db.files.get(id)!!; assertTrue(f.supported); assertEquals("TEXT", f.kind); assertTrue(f.text.contains("keyword"))
        assertEquals(1, FileSearch.find(f.parts, f.partLabel, "KEYWORD").size)
        assertEquals(listOf(id), db.files.list().map { it.id })
    }

    @Test fun unsupportedIsKeptWithHonestNote() {
        val db = open(); val ex = FileExtract.extract("x.exe", null, ByteArray(3)); val id = db.files.add("x.exe", null, 3, ex, null, null)
        val f = db.files.get(id)!!; assertFalse(f.supported); assertNotNull(f.note); assertTrue(f.parts.isEmpty())
    }

    @Test fun projectDeleteDetachesFilesAndDeleteRemovesText() {
        val db = open(); val p = db.projects.create("م", "", ""); val ex = FileExtract.extract("a.txt", null, "abc".toByteArray())
        val id = db.files.add("a.txt", null, 3, ex, p, null); assertEquals(listOf(id), db.files.list(p).map { it.id })
        db.projects.delete(p); assertNull(db.files.get(id)!!.projectId)
        db.files.delete(id); assertNull(db.files.get(id))
    }
}
