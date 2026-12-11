package com.agentos.core.web

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebAddressTest {
    private fun ddg(name: String) = "https://duckduckgo.com/?q=" + java.net.URLEncoder.encode("\\" + name, "UTF-8")

    @Test
    fun `domains get https`() {
        assertEquals("https://bbc.com", WebAddress.resolve("bbc.com"))
        assertEquals("https://amazon.in", WebAddress.resolve("amazon dot in"))
        assertEquals("https://bbc.co.uk", WebAddress.resolve("BBC dot co dot UK"))
        assertEquals("https://news.ycombinator.com/item?id=1", WebAddress.resolve("news.ycombinator.com/item?id=1"))
        assertEquals("https://example.org", WebAddress.resolve("example . org."))
    }

    @Test
    fun `a url with a scheme is kept, plain http included`() {
        assertEquals("https://x.org/a", WebAddress.resolve("https://x.org/a"))
        assertEquals("http://neverssl.com", WebAddress.resolve("http://neverssl.com"))
        assertEquals("http://neverssl.com", WebAddress.resolve("http colon slash slash neverssl dot com"))
    }

    @Test
    fun `a bare site name goes to the first-result redirect`() {
        assertEquals(ddg("wikipedia"), WebAddress.resolve("wikipedia"))
        assertEquals(ddg("IRCTC"), WebAddress.resolve("the IRCTC website"))
        assertEquals(ddg("times of india"), WebAddress.resolve("times of india"))
        // Numbers with a dot are not domains.
        assertEquals(ddg("version 3.5"), WebAddress.resolve("version 3.5"))
    }

    @Test
    fun `typed text that isn't an address is searched`() {
        assertEquals("https://bbc.com", WebAddress.resolveTyped("bbc.com"))
        assertEquals("https://duckduckgo.com/?q=wikipedia", WebAddress.resolveTyped("wikipedia"))
        assertEquals("https://duckduckgo.com/?q=best+dosa+in+chennai", WebAddress.resolveTyped("best dosa in chennai"))
        assertNull(WebAddress.resolveTyped("  "))
    }

    @Test
    fun `nothing usable is null`() {
        assertNull(WebAddress.resolve(""))
        assertNull(WebAddress.resolve("  .  "))
        assertNull(WebAddress.resolve("the website"))
    }

    @Test
    fun `search, host and http helpers`() {
        assertEquals("https://duckduckgo.com/?q=monsoon+forecast", WebAddress.searchUrl(" monsoon forecast "))
        assertEquals("bbc.com", WebAddress.hostOf("https://www.BBC.com:443/news?x=1"))
        assertNull(WebAddress.hostOf("about:blank"))
        assertTrue(WebAddress.isPlainHttp("HTTP://a.com"))
        assertFalse(WebAddress.isPlainHttp("https://a.com"))
        assertEquals("DuckDuckGo", WebAddress.displayName(WebAddress.searchUrl("x")))
    }
}
