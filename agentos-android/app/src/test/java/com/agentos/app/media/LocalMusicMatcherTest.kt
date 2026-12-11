package com.agentos.app.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalMusicMatcherTest {
    private fun t(title: String, artist: String = "", album: String = "", file: String = "$title.flac") =
        LocalTrack(title.hashCode().toLong(), "content://media/external/audio/media/${title.hashCode()}", title, artist, album, file, 200_000)

    private val library = listOf(
        t("Oru Kana", "Harris Jayaraj"),
        t("Oh Shanthi Shanthi", "Harris Jayaraj", "Vaaranam Aayiram"),
        t("Muththa Mazhai (Chinmayi Version)", "A.R. Rahman", "Thug Life"),
        t("Vera Level Sago", "A.R. Rahman", "Ayalaan"),
        t("Annul Maelae", "Harris Jayaraj", "Vaaranam Aayiram"),
        t("", file = "Mundhinam.flac"),
    )

    private fun titles(q: String) = LocalMusicMatcher.match(q, library).map { it.displayTitle() }

    @Test fun `exact title, any case or punctuation, wins`() {
        assertEquals("Oru Kana", titles("oru kana").first())
        assertEquals("Oru Kana", titles("Oru Kana song").first())
        assertEquals("Vera Level Sago", titles("vera level sago!").first())
    }

    @Test fun `title prefix and part of a title match`() {
        assertEquals("Muththa Mazhai (Chinmayi Version)", titles("muththa mazhai").first())
        assertEquals("Muththa Mazhai (Chinmayi Version)", titles("chinmayi").first())
    }

    @Test fun `artist or album returns all their songs, title matches first`() {
        assertEquals(setOf("Oru Kana", "Oh Shanthi Shanthi", "Annul Maelae"), titles("harris jayaraj songs").toSet())
        assertEquals(setOf("Oh Shanthi Shanthi", "Annul Maelae"), titles("Vaaranam Aayiram").toSet())
    }

    @Test fun `a file with no title tag is matched by its file name`() {
        assertEquals(listOf("Mundhinam"), titles("mundhinam"))
    }

    @Test fun `nothing matches an unrelated or blank query`() {
        assertTrue(titles("bohemian rhapsody").isEmpty())
        assertTrue(titles("  ").isEmpty())
        assertTrue(titles("songs").isEmpty())
    }

    @Test fun `download-site watermarks are dropped from titles`() {
        assertEquals("Oru Kana", cleanTitle("Oru Kana :: isaiwave.com"))
        assertEquals("Muththa Mazhai (Chinmayi Version)", cleanTitle("Muththa Mazhai (Chinmayi Version) :: isaiwave.com"))
        assertEquals("Song", cleanTitle("Song - masstamilan.in"))
        assertEquals("Song", cleanTitle("Song [www.site.com]"))
        assertEquals("Song", cleanTitle("Song | site.net"))
        assertEquals("Over the Horizon", cleanTitle("Over the Horizon"))
        assertEquals("Live (Remastered)", cleanTitle("Live (Remastered)"))
        assertEquals("isaiwave.com", cleanTitle("isaiwave.com")) // nothing else left: keep it
    }
}
