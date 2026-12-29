package com.drak.ai.ui

import java.net.URI

internal sealed class MessageTextSegment {
    data class Plain(val text: String) : MessageTextSegment()
    data class Link(val label: String, val url: String) : MessageTextSegment()
}

/** Parses Markdown HTTP(S) links and bare URLs; all other URI schemes remain ordinary text. */
internal object MessageLinkParser {
    private val token = Regex(
        """\[([^\]\n]{1,240})\]\((https?://[^\s)]+)\)|https?://[^\s<>"']+""",
        RegexOption.IGNORE_CASE
    )
    private val trailingPunctuation = setOf('.', ',', ';', '!', '?', ':', ')', ']', '}', '،', '؛', '؟')

    fun parse(text: String): List<MessageTextSegment> {
        if (text.isEmpty()) return emptyList()
        val result = mutableListOf<MessageTextSegment>()
        var cursor = 0
        for (match in token.findAll(text)) {
            if (match.range.first > cursor) {
                result += MessageTextSegment.Plain(text.substring(cursor, match.range.first))
            }
            val markdownLabel = match.groups[1]?.value
            val rawUrl = match.groups[2]?.value ?: match.value
            val candidate = rawUrl.trimEnd { it in trailingPunctuation }
            val suffix = rawUrl.removePrefix(candidate)
            val safe = safeHttpUrl(candidate)
            if (safe == null) {
                result += MessageTextSegment.Plain(match.value)
            } else {
                result += MessageTextSegment.Link(markdownLabel ?: candidate, safe)
                if (suffix.isNotEmpty()) result += MessageTextSegment.Plain(suffix)
            }
            cursor = match.range.last + 1
        }
        if (cursor < text.length) result += MessageTextSegment.Plain(text.substring(cursor))
        return result
    }

    fun safeHttpUrl(raw: String): String? {
        val value = raw.trim()
        if (value.isEmpty() || value.any { it.isWhitespace() || it.isISOControl() }) return null
        val uri = runCatching { URI(value) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (uri.host.isNullOrBlank() || uri.rawUserInfo != null) return null
        if (uri.port != -1 && uri.port !in 1..65535) return null
        return uri.toASCIIString()
    }
}
