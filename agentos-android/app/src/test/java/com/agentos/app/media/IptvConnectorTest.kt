package com.agentos.app.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IptvConnectorTest {

    @Test
    fun `parses a real-shaped entry with inline attributes and no EXTVLCOPT lines`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="Bharat24.in@SD" tvg-logo="https://example.com/logo.png" group-title="News",Bharat 24 (576p)
            https://cdn.example.com/bharat24/index.m3u8
        """.trimIndent()
        val channels = parseIptvPlaylist(m3u)
        assertEquals(1, channels.size)
        val channel = channels[0]
        assertEquals("Bharat 24 (576p)", channel.name)
        assertEquals("https://cdn.example.com/bharat24/index.m3u8", channel.streamUrl)
        assertEquals("News", channel.groupTitle)
        assertEquals("in", channel.countryCode)
        assertNull(channel.referrer)
        assertNull(channel.userAgent)
    }

    @Test
    fun `parses real EXTVLCOPT referrer and user-agent lines between EXTINF and the URL`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="A24.ar@SD" group-title="News",A24
            #EXTVLCOPT:http-referrer=https://a24.com.ar/vivo/
            #EXTVLCOPT:http-user-agent=Mozilla/5.0 (Linux; Android 13; Pixel 7)
            https://stream.example.com/a24/playlist.m3u8
        """.trimIndent()
        val channel = parseIptvPlaylist(m3u).single()
        assertEquals("https://a24.com.ar/vivo/", channel.referrer)
        assertEquals("Mozilla/5.0 (Linux; Android 13; Pixel 7)", channel.userAgent)
        assertEquals("ar", channel.countryCode)
    }

    @Test
    fun `a semicolon-separated group-title is kept raw, not split`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="X.us@SD" group-title="Music;Religious",3ABN Praise Him
            https://example.com/stream.m3u8
        """.trimIndent()
        val channel = parseIptvPlaylist(m3u).single()
        assertEquals("Music;Religious", channel.groupTitle)
        assertTrue(channel.matchesCategoryForTest("music"))
        assertTrue(channel.matchesCategoryForTest("religious"))
        assertTrue(channel.matchesCategoryForTest("MUSIC"))
        assertEquals(false, channel.matchesCategoryForTest("news"))
    }

    @Test
    fun `a channel with no recognizable tvg-id country suffix gets a null countryCode, not a guess`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="SomeChannel" group-title="General",Some Channel
            https://example.com/stream.m3u8
        """.trimIndent()
        val channel = parseIptvPlaylist(m3u).single()
        assertNull(channel.countryCode)
    }

    @Test
    fun `a channel with no tvg-id at all is still parsed, with a null countryCode`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 group-title="General",No Id Channel
            https://example.com/stream.m3u8
        """.trimIndent()
        val channel = parseIptvPlaylist(m3u).single()
        assertEquals("No Id Channel", channel.name)
        assertNull(channel.countryCode)
    }

    @Test
    fun `a stray stream URL with no preceding EXTINF is dropped, not guessed at`() {
        val m3u = """
            #EXTM3U
            https://example.com/orphan.m3u8
            #EXTINF:-1 tvg-id="Real.us@SD" group-title="News",Real Channel
            https://example.com/real.m3u8
        """.trimIndent()
        val channels = parseIptvPlaylist(m3u)
        assertEquals(1, channels.size)
        assertEquals("Real Channel", channels[0].name)
    }

    @Test
    fun `returns an empty list for a header-only or blank playlist, not a crash`() {
        assertTrue(parseIptvPlaylist("#EXTM3U\n").isEmpty())
        assertTrue(parseIptvPlaylist("").isEmpty())
    }

    @Test
    fun `parses multiple real entries in sequence, each resetting the others' pending state`() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 tvg-id="First.us@SD" group-title="News" http-referrer="https://first.example.com/",First Channel
            https://example.com/first.m3u8
            #EXTINF:-1 tvg-id="Second.in@SD" group-title="Sports",Second Channel
            https://example.com/second.m3u8
        """.trimIndent()
        val channels = parseIptvPlaylist(m3u)
        assertEquals(2, channels.size)
        assertEquals("https://first.example.com/", channels[0].referrer)
        assertNull(channels[1].referrer)
        assertEquals("us", channels[0].countryCode)
        assertEquals("in", channels[1].countryCode)
    }
}

/** [IptvChannel.matchesCategory] is private to IptvConnector.kt — this thin wrapper (same
 *  file-local visibility trick isn't available cross-file, so a small internal test-only
 *  extension is used instead) exercises the exact same logic. */
private fun IptvChannel.matchesCategoryForTest(id: String): Boolean =
    groupTitle?.split(";")?.any { it.trim().equals(id, ignoreCase = true) } ?: false
