package com.drak.ai.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class ChatUrlMatch(
    val start: Int,
    val end: Int,
    val url: String,
    val label: String
)

/** Finds explicit HTTP(S) URLs and Markdown links, never arbitrary URI schemes or plain host-like text. */
internal object ChatUrlParser {
    private val pattern = Regex(
        """(?i)\\[([^\\]\\n]{1,240})\\]\\((https?://[^\\s)]+)\\)|(?:https?://|www\\.)[^\\s<>\\"']+"""
    )

    fun normalize(value: String): String? {
        if (value.isBlank() || value.any { it.isWhitespace() || it.isISOControl() }) return null
        val candidate = if (value.startsWith("www.", ignoreCase = true)) "https://$value" else value
        val uri = runCatching { java.net.URI(candidate) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (uri.host.isNullOrBlank() || uri.rawUserInfo != null) return null
        if (uri.port != -1 && uri.port !in 1..65535) return null
        return uri.toASCIIString()
    }

    fun find(text: String): List<ChatUrlMatch> = pattern.findAll(text).mapNotNull { match ->
        val markdownLabel = match.groups[1]?.value
        val rawUrl = match.groups[2]?.value ?: match.value
        val candidate = if (markdownLabel != null) rawUrl else {
            var value = rawUrl.trimEnd('.', ',', ';', ':', '!', '?', '،', '؛', '؟', '…')
            while (value.endsWith(")") && value.count { it == '(' } < value.count { it == ')' }) {
                value = value.dropLast(1)
            }
            while (value.endsWith("]") && value.count { it == '[' } < value.count { it == ']' }) {
                value = value.dropLast(1)
            }
            value
        }
        val safeUrl = normalize(candidate) ?: return@mapNotNull null
        val start = match.range.first
        val end = if (markdownLabel != null) match.range.last + 1 else start + candidate.length
        ChatUrlMatch(
            start = start,
            end = end,
            url = safeUrl,
            label = markdownLabel ?: candidate
        )
    }.toList()
}

@Composable
internal fun ChatMessageBody(
    text: String,
    color: Color,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    linkColor: Color,
    modifier: Modifier = Modifier,
    onOpenUrl: (String) -> Unit
) {
    val links = remember(text) { ChatUrlParser.find(text) }
    val annotated = remember(text, links) {
        buildAnnotatedString {
            var cursor = 0
            links.forEach { link ->
                if (link.start > cursor) append(text.substring(cursor, link.start))
                pushStringAnnotation(tag = "DRAK_CHAT_URL", annotation = link.url)
                withStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)) {
                    append(link.label)
                }
                pop()
                cursor = link.end
            }
            if (cursor < text.length) append(text.substring(cursor))
        }
    }
    ClickableText(
        text = annotated,
        modifier = modifier,
        style = TextStyle(color = color, fontSize = fontSize, lineHeight = lineHeight),
        onClick = { offset ->
            annotated.getStringAnnotations("DRAK_CHAT_URL", offset, offset)
                .firstOrNull()?.let { onOpenUrl(it.item) }
        }
    )
}

@Composable
internal fun ChatCopyButton(text: String, testTag: String) {
    val context = LocalContext.current
    var copied by remember(text) { mutableStateOf(false) }
    TextButton(
        onClick = {
            // Android 8.1 ClipboardManager may create its internal Handler on first use.
            // Resolve and write to the service on the main Looper for API 27 compatibility.
            Handler(Looper.getMainLooper()).post {
                val clipboard = context.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("DRAK AI message", text))
                copied = true
            }
        },
        modifier = Modifier.testTag(testTag),
        contentPadding = PaddingValues(horizontal = 7.dp, vertical = 1.dp)
    ) {
        Text(
            if (copied) "✓ تم النسخ" else "⧉ نسخ",
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium
        )
    }
}
