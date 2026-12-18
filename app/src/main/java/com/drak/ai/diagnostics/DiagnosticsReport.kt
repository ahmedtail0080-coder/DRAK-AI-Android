package com.drak.ai.diagnostics

import com.drak.ai.security.Redactor

/** Builds a plain-text report that is safe to share: no keys, no message/file contents, only counts and states. All lines pass through the redactor. */
object DiagnosticsReport {
    data class Input(
        val appVersion: String, val sdk: Int, val device: String, val dbVersion: Int, val auditOk: Boolean, val auditDetail: String,
        val providersEnabled: Int, val providersWithKey: Int, val conversations: Int, val projects: Int, val files: Int, val meetings: Int,
        val crashes: String, val generatedAt: Long,
    )

    fun build(i: Input): String = Redactor.redact(buildString {
        appendLine("DRAK AI diagnostics")
        appendLine("generated_at_ms: ${i.generatedAt}")
        appendLine("app_version: ${i.appVersion}")
        appendLine("android_api: ${i.sdk}")
        appendLine("device: ${i.device}")
        appendLine("db_version: ${i.dbVersion}")
        appendLine("audit_ok: ${i.auditOk} (${i.auditDetail})")
        appendLine("providers_enabled: ${i.providersEnabled}; with_key: ${i.providersWithKey} (keys are never included)")
        appendLine("counts: conversations=${i.conversations} projects=${i.projects} files=${i.files} meetings=${i.meetings}")
        appendLine("--- crash log (redacted, local) ---")
        appendLine(if (i.crashes.isBlank()) "(none)" else i.crashes.takeLast(6000))
    })
}
