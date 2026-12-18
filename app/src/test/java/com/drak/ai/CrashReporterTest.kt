package com.drak.ai

import com.drak.ai.diagnostics.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CrashReporterTest {
    private fun tmp() = File.createTempFile("crash", ".log").also { it.delete() }

    @Test fun recordsRedacted() {
        val r = CrashReporter(tmp())
        r.record(RuntimeException("boom key sk-abcdefghijklmnopqrstuvwxyz0123 ghp_abcdefghijklmnopqrstuvwx"))
        val t = r.read(); assertFalse(t.contains("sk-abcdefgh")); assertFalse(t.contains("ghp_abc")); assertTrue(t.contains("[REDACTED]"))
        assertTrue(r.hasCrash()); r.clear(); assertFalse(r.hasCrash()); assertEquals("", r.read())
    }

    @Test fun fileIsCapped() {
        val r = CrashReporter(tmp(), maxBytes = 2000)
        repeat(30) { r.record(RuntimeException("boom $it")) }
        assertTrue(r.read().length <= 2000)
    }

    @Test fun reportHasNoSecretsAndShowsNoneWhenClean() {
        val i = DiagnosticsReport.Input("0.2.0", 27, "X Y", 9, true, "ok", 2, 1, 3, 1, 0, 0, "", 1L)
        val s = DiagnosticsReport.build(i); assertTrue(s.contains("(none)")); assertTrue(s.contains("db_version: 9"))
        val s2 = DiagnosticsReport.build(i.copy(crashes = "Authorization: Bearer abcdefghijklmnop1234")); assertFalse(s2.contains("abcdefghijklmnop1234"))
    }
}
