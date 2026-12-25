package com.drak.ai.security

/** Removes API keys and bearer tokens from any text before it is logged or stored. */
object Redactor {
    private val patterns = listOf(
        Regex("sk-ant-[A-Za-z0-9_\\-]{8,}"),
        Regex("sk-[A-Za-z0-9_\\-]{16,}"),
        Regex("AIza[0-9A-Za-z_\\-]{20,}"),
        Regex("gh[pousr]_[A-Za-z0-9]{20,}"),
        Regex("github_pat_[A-Za-z0-9_]{20,}"),
        Regex("ctx7sk-[A-Za-z0-9_\\-]{8,}"),
        Regex("(?i)bearer\\s+[A-Za-z0-9._\\-]{12,}"),
        Regex("(?i)(x-api-key|api[_-]?key)\\s*[:=]\\s*\\S{8,}"),
    )

    fun redact(text: String): String =
        patterns.fold(text) { acc, r -> r.replace(acc, "[REDACTED]") }
}
