package com.agentos.app.media

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveOrgConnectorTest {

    @Test
    fun `extracts identifiers from a real-shaped advancedsearch response`() {
        val json = """
            {"responseHeader":{"status":0},"response":{"numFound":2,"start":0,"docs":[
                {"identifier":"etree_show_1234"},
                {"identifier":"etree_show_5678"}
            ]}}
        """.trimIndent()
        assertEquals(listOf("etree_show_1234", "etree_show_5678"), parseArchiveOrgIdentifiers(json))
    }

    @Test
    fun `returns an empty list when the search has no hits`() {
        val json = """{"responseHeader":{"status":0},"response":{"numFound":0,"start":0,"docs":[]}}"""
        assertTrue(parseArchiveOrgIdentifiers(json).isEmpty())
    }

    @Test
    fun `returns an empty list on a malformed search response instead of throwing`() {
        assertTrue(parseArchiveOrgIdentifiers("""{"error":"invalid query"}""").isEmpty())
    }

    @Test
    fun `throws on search input that isn't JSON at all, rather than silently guessing`() {
        assertThrows(JSONException::class.java) { parseArchiveOrgIdentifiers("not json at all") }
    }

    @Test
    fun `picks the first recognizable audio file from a real-shaped metadata response`() {
        val json = """
            {"metadata":{"identifier":"etree_show_1234","title":"Live at the Fillmore","creator":"Some Band"},
             "files":[
                {"name":"etree_show_1234_meta.xml","format":"Metadata"},
                {"name":"etree_show_1234.mp3","format":"VBR MP3"},
                {"name":"etree_show_1234.flac","format":"Flac"}
             ]}
        """.trimIndent()
        val item = parseArchiveOrgMetadata("etree_show_1234", json)
        assertEquals("Live at the Fillmore", item?.title)
        assertEquals("Some Band", item?.creator)
        assertEquals("https://archive.org/download/etree_show_1234/etree_show_1234.mp3", item?.downloadUrl)
    }

    @Test
    fun `defaults to mp3 even when a larger flac file is listed first, with no format requested`() {
        // Real hardware regression (2026-08-21): file-list order isn't a quality signal, and
        // some real archive.org items list FLAC before MP3 — without this default, a user who
        // never mentioned "format" at all would silently get the ~5x-larger lossless file.
        val json = """
            {"metadata":{"title":"T","creator":"C"},"files":[
                {"name":"track.flac"},
                {"name":"track.mp3"}
            ]}
        """.trimIndent()
        val item = parseArchiveOrgMetadata("id", json)
        assertEquals("mp3", item?.format)
    }

    @Test
    fun `falls back to the identifier and Unknown creator when metadata fields are missing`() {
        val json = """{"metadata":{},"files":[{"name":"movie.mp4","format":"h.264"}]}"""
        val item = parseArchiveOrgMetadata("some_movie", json)
        assertEquals("some_movie", item?.title)
        assertEquals("Unknown", item?.creator)
        assertEquals("https://archive.org/download/some_movie/movie.mp4", item?.downloadUrl)
    }

    @Test
    fun `url-encodes a filename with spaces`() {
        val json = """{"metadata":{"title":"T","creator":"C"},"files":[{"name":"track one.mp3"}]}"""
        val item = parseArchiveOrgMetadata("id", json)
        assertEquals("https://archive.org/download/id/track%20one.mp3", item?.downloadUrl)
    }

    @Test
    fun `returns null when no file has a recognizable playable extension`() {
        val json = """{"metadata":{"title":"T"},"files":[{"name":"readme.txt"},{"name":"cover.jpg"}]}"""
        assertNull(parseArchiveOrgMetadata("id", json))
    }

    @Test
    fun `returns null on a malformed metadata response instead of throwing`() {
        assertNull(parseArchiveOrgMetadata("id", """{"error":"not found"}"""))
    }

    @Test
    fun `throws on metadata input that isn't JSON at all, rather than silently guessing`() {
        assertThrows(JSONException::class.java) { parseArchiveOrgMetadata("id", "not json at all") }
    }

    @Test
    fun `category map only exposes the curated categories, not free text`() {
        assertEquals(
            setOf(
                "live music", "live", "classical", "jazz", "rock", "electronic", "old time radio",
                "energetic workout", "rock workout", "upbeat workout", "calm workout",
            ),
            ArchiveOrgConnector.CATEGORIES.getValue("music").keys,
        )
        assertEquals(
            setOf("movies", "movie", "documentary", "documentaries", "classic cartoons", "nature", "educational"),
            ArchiveOrgConnector.CATEGORIES.getValue("video").keys,
        )
    }

    @Test
    fun `media type fragments are bare, uniformly applicable to any category`() {
        assertEquals("mediatype:audio", ArchiveOrgConnector.MEDIA_TYPE_QUERY.getValue("music"))
        assertEquals("mediatype:movies", ArchiveOrgConnector.MEDIA_TYPE_QUERY.getValue("video"))
    }

    @Test
    fun `prefers the requested format over file order when the item actually has it`() {
        val json = """
            {"metadata":{"title":"T","creator":"C"},"files":[
                {"name":"track.mp3"},
                {"name":"track.flac"}
            ]}
        """.trimIndent()
        val item = parseArchiveOrgMetadata("id", json, preferredFormat = "flac")
        assertEquals("flac", item?.format)
        assertEquals("https://archive.org/download/id/track.flac", item?.downloadUrl)
    }

    @Test
    fun `falls back to the first recognizable file when the requested format isn't present on this item`() {
        val json = """{"metadata":{"title":"T","creator":"C"},"files":[{"name":"track.mp3"}]}"""
        val item = parseArchiveOrgMetadata("id", json, preferredFormat = "flac")
        assertEquals("mp3", item?.format)
    }

    @Test
    fun `extracts real subject tag arrays from a scrape response`() {
        val json = """
            {"items":[
                {"identifier":"a","subject":["Bhagavad gita","tamil","Devotional"]},
                {"identifier":"b","subject":["tamil","Film Songs"]}
            ],"count":2,"total":2}
        """.trimIndent()
        assertEquals(
            listOf(listOf("Bhagavad gita", "tamil", "Devotional"), listOf("tamil", "Film Songs")),
            parseArchiveOrgSubjectLists(json),
        )
    }

    @Test
    fun `handles a bare-string subject field, a real archive_org quirk for single-value fields`() {
        val json = """{"items":[{"identifier":"a","subject":"tamil"}],"count":1,"total":1}"""
        assertEquals(listOf(listOf("tamil")), parseArchiveOrgSubjectLists(json))
    }

    @Test
    fun `items with no subject field at all contribute an empty tag list, not a crash`() {
        val json = """{"items":[{"identifier":"a"}],"count":1,"total":1}"""
        assertEquals(listOf(emptyList<String>()), parseArchiveOrgSubjectLists(json))
    }

    @Test
    fun `aggregateGenreTags excludes the searched language and boilerplate tags, sorted by frequency`() {
        val samples = listOf(
            listOf("tamil", "Devotional", "Music"),
            listOf("tamil", "Devotional", "Film Songs"),
            listOf("tamil", "Classical"),
        )
        val result = aggregateGenreTags(samples, excludeLanguage = "tamil")
        // Devotional appears twice (highest count, sorts first); Film Songs and Classical
        // are tied at 1 — stable sort preserves first-encountered order between ties, and
        // "Film Songs" is first encountered (in sample 2) before "Classical" (in sample 3).
        assertEquals(listOf("Devotional", "Film Songs", "Classical"), result)
    }

    @Test
    fun `aggregateGenreTags respects the limit`() {
        val samples = (1..15).map { listOf("tag$it") }
        assertEquals(10, aggregateGenreTags(samples, excludeLanguage = "none").size)
    }
}
