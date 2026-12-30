package com.drak.ai.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatUrlParserTest {
    @Test fun findsHttpAndWwwLinksAndRemovesSentencePunctuation() {
        val links = ChatUrlParser.find("افتح https://example.com/a?x=1، ثم www.openai.com.")
        assertEquals(2, links.size)
        assertEquals("https://example.com/a?x=1", links[0].url)
        assertEquals("https://www.openai.com", links[1].url)
        assertEquals("https://example.com/a?x=1", links[0].label)
        assertEquals("www.openai.com", links[1].label)
    }

    @Test fun rendersMarkdownLinkWithItsHumanReadableLabel() {
        val text = "راجع [مركز المساعدة](https://example.com/help)."
        val link = ChatUrlParser.find(text).single()
        assertEquals("مركز المساعدة", link.label)
        assertEquals("https://example.com/help", link.url)
        assertEquals("[مركز المساعدة](https://example.com/help)", text.substring(link.start, link.end))
    }

    @Test fun rejectsUnsupportedSchemesCredentialsAndUnsafePorts() {
        assertNull(ChatUrlParser.normalize("javascript:alert(1)"))
        assertNull(ChatUrlParser.normalize("ftp://example.com/file"))
        assertNull(ChatUrlParser.normalize("https://user:secret@example.com/"))
        assertNull(ChatUrlParser.normalize("https://example.com:0/"))
        assertNull(ChatUrlParser.normalize("https://example.com:99999/"))
        assertNull(ChatUrlParser.normalize("https://exa mple.com"))
    }

    @Test fun keepsLinksAtTheirExactTextRanges() {
        val text = "ابدأ https://example.com وبعده نص"
        val link = ChatUrlParser.find(text).single()
        assertEquals("https://example.com", text.substring(link.start, link.end))
    }

    @Test fun leavesUnsupportedAndUnlinkedTextUnchanged() {
        val text = "javascript:alert(1) example.com ftp://example.org"
        assertEquals(emptyList<ChatUrlMatch>(), ChatUrlParser.find(text))
    }
}
