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
        fun appendPlain(value: String) {
            if (value.isEmpty()) return
            val previous = result.lastOrNull() as? MessageTextSegment.Plain
            if (previous == null) result += MessageTextSegment.Plain(value)
            else result[result.lastIndex] = MessageTextSegment.Plain(previous.text + value)
        }

        var cursor = 0
        for (match in token.findAll(text)) {
            if (match.range.first > cursor) {
                appendPlain(text.substring(cursor, match.range.first))
            }
            val markdownLabel = match.groups[1]?.value
            val rawUrl = match.groups[2]?.value ?: match.value
            val candidate = rawUrl.trimEnd { it in trailingPunctuation }
            val suffix = rawUrl.removePrefix(candidate)
            val safe = safeHttpUrl(candidate)
            if (safe == null) {
                appendPlain(match.value)
            } else {
                result += MessageTextSegment.Link(markdownLabel ?: candidate, safe)
                appendPlain(suffix)
            }
            cursor = match.range.last + 1
        }
        if (cursor < text.length) appendPlain(text.substring(cursor))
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
