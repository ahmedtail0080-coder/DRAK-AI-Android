package com.drak.ai.diagnostics

import com.drak.ai.security.Redactor
import java.io.File

/**
 * Local-only crash log. Nothing is ever uploaded. Stack traces are redacted (keys/tokens) and the file is capped,
 * so it cannot grow without bound. The user may view, export or clear it from the Diagnostics screen.
 */
class CrashReporter(private val file: File, private val maxBytes: Int = 64 * 1024, private val clock: () -> Long = System::currentTimeMillis) {
    fun record(t: Throwable, thread: String = "?") {
        try {
            val entry = buildString {
                append("=== ").append(clock()).append(" thread=").append(thread).append('\n')
                append(Redactor.redact(t.javaClass.name + ": " + (t.message ?: ""))).append('\n')
                t.stackTrace.take(40).forEach { append("  at ").append(it).append('\n') }
                t.cause?.let { c -> append("Caused by: ").append(Redactor.redact(c.javaClass.name + ": " + (c.message ?: ""))).append('\n') }
            }
            file.parentFile?.mkdirs()
            val old = if (file.exists()) file.readText() else ""
            var all = old + entry
            if (all.length > maxBytes) all = all.substring(all.length - maxBytes)
            file.writeText(all)
        } catch (_: Throwable) { /* never throw from a crash handler */ }
    }

    fun read(): String = try { if (file.exists()) file.readText() else "" } catch (_: Exception) { "" }
    fun clear() { try { file.delete() } catch (_: Exception) {} }
    fun hasCrash() = file.exists() && file.length() > 0

    /** Installs a handler that records and then hands over to the previous one, so Android's normal crash behaviour is unchanged. */
    fun install() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, e -> record(e, th.name); prev?.uncaughtException(th, e) }
    }
}
