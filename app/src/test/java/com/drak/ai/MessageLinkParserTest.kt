package com.drak.ai

import com.drak.ai.ui.MessageLinkParser
import com.drak.ai.ui.MessageTextSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageLinkParserTest {
    @Test fun parsesBareHttpsAndPreservesArabicPunctuation() {
        val parts = MessageLinkParser.parse("افتح https://example.com/page?x=1، ثم أخبرني.")
        val link = parts.filterIsInstance<MessageTextSegment.Link>().single()
        assertEquals("https://example.com/page?x=1", link.url)
        assertTrue(parts.last() is MessageTextSegment.Plain)
        assertTrue((parts.last() as MessageTextSegment.Plain).text.endsWith("، ثم أخبرني."))
    }

    @Test fun parsesMarkdownLinkUsingItsLabel() {
        val link = MessageLinkParser.parse("راجع [موقع المشروع](https://example.org/docs).")
            .filterIsInstance<MessageTextSegment.Link>().single()
        assertEquals("موقع المشروع", link.label)
        assertEquals("https://example.org/docs", link.url)
    }

    @Test fun supportsHttpAndHttpsOnly() {
        assertEquals("http://example.com", MessageLinkParser.safeHttpUrl("http://example.com"))
        assertEquals("https://example.com", MessageLinkParser.safeHttpUrl("https://example.com"))
        assertNull(MessageLinkParser.safeHttpUrl("javascript:alert(1)"))
        assertNull(MessageLinkParser.safeHttpUrl("file:///etc/passwd"))
        assertNull(MessageLinkParser.safeHttpUrl("intent://example.com"))
    }

    @Test fun rejectsMalformedUrlsCredentialsAndInvalidPorts() {
        assertNull(MessageLinkParser.safeHttpUrl("https://"))
        assertNull(MessageLinkParser.safeHttpUrl("https://user:pass@example.com"))
        assertNull(MessageLinkParser.safeHttpUrl("https://example.com:99999"))
        assertNull(MessageLinkParser.safeHttpUrl("https://exa mple.com"))
    }

    @Test fun plainTextWithoutLinksIsUnchanged() {
        assertEquals(
            listOf(MessageTextSegment.Plain("رسالة عادية بلا روابط")),
            MessageLinkParser.parse("رسالة عادية بلا روابط")
        )
    }
}
