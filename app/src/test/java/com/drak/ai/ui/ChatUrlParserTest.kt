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
    }

    @Test fun rejectsUnsupportedSchemesAndCredentialUrls() {
        assertNull(ChatUrlParser.normalize("javascript:alert(1)"))
        assertNull(ChatUrlParser.normalize("ftp://example.com/file"))
        assertNull(ChatUrlParser.normalize("https://user:secret@example.com/"))
    }

    @Test fun keepsLinksAtTheirExactTextRanges() {
        val text = "ابدأ https://example.com وبعده نص"
        val link = ChatUrlParser.find(text).single()
        assertEquals("https://example.com", text.substring(link.start, link.end))
    }
}
