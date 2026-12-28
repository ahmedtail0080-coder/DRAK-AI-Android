package com.drak.ai

import com.drak.ai.tools.impl.WebPageExtractor
import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class WebPageExtractorTest {
    @Test fun extractsTitleDescriptionPublicationDateAndArticleText() {
        val html = """
            <!doctype html>
            <html><head>
              <title>DRAK &amp; AI</title>
              <meta name="description" content="Useful &amp; direct">
              <meta property="article:published_time" content="2026-12-28T10:00:00Z">
            </head><body>
              <nav>Navigation must disappear</nav>
              <main>
                <h1>Research heading</h1>
                <p>First &amp; second paragraph.</p>
                <script>ignoreThisSecret()</script>
                <footer>Footer must disappear</footer>
                <p>Final paragraph.</p>
              </main>
            </body></html>
        """.trimIndent()

        val page = WebPageExtractor.extract("https://example.org/article", html)
        assertEquals("DRAK & AI", page.title)
        assertEquals("Useful & direct", page.description)
        assertEquals("2026-12-28T10:00:00Z", page.publishedAt)
        assertTrue(page.text.contains("Research heading"))
        assertTrue(page.text.contains("First & second paragraph."))
        assertTrue(page.text.contains("Final paragraph."))
        assertFalse(page.text.contains("ignoreThisSecret"))
        assertFalse(page.text.contains("Footer must disappear"))
        assertFalse(page.text.contains("Navigation must disappear"))
    }

    @Test fun preservesParagraphBoundariesAndDecodesNumericEntities() {
        val page = WebPageExtractor.extract(
            "https://example.org",
            "<main><p>Line one</p><p>Line two &#38; &#x41;</p></main>",
        )
        assertTrue(page.text.contains("Line one\\nLine two & A"))
    }

    @Test fun publicIpv4IsAllowedAndPrivateOrReservedIpv4IsBlocked() {
        assertTrue(WebPageExtractor.isPublicAddress(InetAddress.getByName("8.8.8.8")))
        listOf("127.0.0.1", "10.1.2.3", "100.64.0.1", "169.254.1.2", "172.16.0.1", "192.168.1.2", "203.0.113.4")
            .forEach { address -> assertFalse("must block $address", WebPageExtractor.isPublicAddress(InetAddress.getByName(address))) }
    }

    @Test fun blocksIpv6LoopbackAndDocumentationRangesButAllowsGlobalIpv6() {
        assertFalse(WebPageExtractor.isPublicAddress(InetAddress.getByName("::1")))
        assertFalse(WebPageExtractor.isPublicAddress(InetAddress.getByName("2001:db8::1")))
        assertTrue(WebPageExtractor.isPublicAddress(InetAddress.getByName("2606:4700:4700::1111")))
    }
}
