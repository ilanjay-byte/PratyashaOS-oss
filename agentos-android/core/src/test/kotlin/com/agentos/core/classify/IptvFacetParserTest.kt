package com.agentos.core.classify

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IptvFacetParserTest {

    @Test
    fun `a recognized category word classifies as category, not a channel name`() {
        val facets = parseIptvFacets("news")
        assertEquals("news", facets.category)
        assertNull(facets.channelName)
        assertNull(facets.country)
        assertNull(facets.language)
    }

    @Test
    fun `an unrecognized word falls through to channelName instead of being dropped`() {
        val facets = parseIptvFacets("cnn")
        assertEquals("cnn", facets.channelName)
        assertNull(facets.category)
    }

    @Test
    fun `a multi-word channel name is preserved whole`() {
        val facets = parseIptvFacets("star sports")
        assertEquals("star sports", facets.channelName)
        assertNull(facets.category)
    }

    @Test
    fun `country is peeled off a trailing 'from X' clause`() {
        val facets = parseIptvFacets("news from india")
        assertEquals("news", facets.category)
        assertEquals("india", facets.country)
    }

    @Test
    fun `an unrecognized 'from X' clause is left alone rather than guessed at as a country`() {
        val facets = parseIptvFacets("cooking show from my favorite chef")
        assertNull(facets.country)
        assertEquals("cooking show from my favorite chef", facets.channelName)
    }

    @Test
    fun `a bare language word extracts as language, not category or channelName`() {
        val facets = parseIptvFacets("tamil")
        assertEquals("tamil", facets.language)
        assertNull(facets.category)
        assertNull(facets.channelName)
    }

    @Test
    fun `language and category both survive in the same phrase`() {
        val facets = parseIptvFacets("hindi movies from india")
        assertEquals("hindi", facets.language)
        assertEquals("movies", facets.category)
        assertEquals("india", facets.country)
    }

    @Test
    fun `a leaked iptv-live-tv filler word is stripped, not treated as part of the leftover`() {
        // Belt-and-suspenders: the classifier rules already strip the trigger word via their
        // own regex before this parser ever sees the text, but FILLER_WORDS covers it too.
        val facets = parseIptvFacets("iptv news")
        assertEquals("news", facets.category)
    }

    @Test
    fun `a multi-word country name is matched in full`() {
        val facets = parseIptvFacets("bbc from united kingdom")
        assertEquals("bbc", facets.channelName)
        assertEquals("united kingdom", facets.country)
    }

    @Test
    fun `blank input produces every facet as null`() {
        val facets = parseIptvFacets("   ")
        assertNull(facets.category)
        assertNull(facets.country)
        assertNull(facets.language)
        assertNull(facets.channelName)
    }
}
