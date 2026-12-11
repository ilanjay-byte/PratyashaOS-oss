package com.agentos.core.classify

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Covers the 3 real user-requested phrasings this parser exists for, plus the regressions
 *  that motivated its design (order-dependent stripping, the "live"/"movie" filler-word
 *  interactions already fixed once in ArchiveOrgConnector's category map). */
class ArchiveFacetParserTest {

    @Test
    fun `extracts language, composer, and format from a fully-loaded phrase`() {
        val facets = parseArchiveFacets("tamil music composed by Ilaiyaraja in FLAC format")
        assertEquals("tamil", facets.language)
        assertEquals("Ilaiyaraja", facets.composer)
        assertEquals("flac", facets.format)
        assertNull(facets.category)
    }

    @Test
    fun `extracts language and a multi-word composer with no format`() {
        val facets = parseArchiveFacets("Tamil music composed by A R Rahman")
        assertEquals("tamil", facets.language)
        assertEquals("A R Rahman", facets.composer)
        assertNull(facets.format)
        assertNull(facets.category)
    }

    @Test
    fun `format must be stripped before composer, or composer would swallow it`() {
        // Composer's own capture is greedy to end-of-string — if format extraction ran
        // second, "composed by Ilaiyaraja in FLAC format" would all become the composer name.
        val facets = parseArchiveFacets("composed by Ilaiyaraja in FLAC format")
        assertEquals("Ilaiyaraja", facets.composer)
        assertEquals("flac", facets.format)
    }

    @Test
    fun `a plain genre phrase with no facets still classifies as a category, unchanged`() {
        val facets = parseArchiveFacets("jazz")
        assertEquals("jazz", facets.category)
        assertNull(facets.language)
        assertNull(facets.composer)
        assertNull(facets.format)
    }

    @Test
    fun `bare 'by X' without 'composed' still captures a composer`() {
        val facets = parseArchiveFacets("music by rahman")
        assertEquals("rahman", facets.composer)
    }

    @Test
    fun `'lossless' normalizes to the flac format value`() {
        val facets = parseArchiveFacets("jazz music in lossless format")
        assertEquals("flac", facets.format)
        assertEquals("jazz", facets.category)
    }

    @Test
    fun `mp3 is recognized as a format too, not just flac`() {
        val facets = parseArchiveFacets("hindi music in mp3 format")
        assertEquals("mp3", facets.format)
        assertEquals("hindi", facets.language)
    }

    @Test
    fun `a bare language word with no other facets still extracts as language, not category`() {
        val facets = parseArchiveFacets("telugu")
        assertEquals("telugu", facets.language)
        assertNull(facets.category)
    }

    @Test
    fun `filler words like 'music' never leak into category once a language is extracted`() {
        val facets = parseArchiveFacets("kannada songs")
        assertEquals("kannada", facets.language)
        assertNull(facets.category)
    }

    @Test
    fun `a genre category survives alongside a language`() {
        val facets = parseArchiveFacets("tamil classical music")
        assertEquals("tamil", facets.language)
        assertEquals("classical", facets.category)
    }
}
