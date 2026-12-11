package com.agentos.core.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MusicQueryTest {
    @Test
    fun `filler words are dropped`() {
        assertEquals("michael jackson", MusicQuery.clean("play Michael Jackson songs "))
        assertEquals("melody", MusicQuery.clean("Play melody songs."))
        assertEquals("love", MusicQuery.clean("some love songs please"))
        assertEquals("", MusicQuery.clean("play some music"))
    }

    @Test
    fun `a track must carry every requested word`() {
        // Jamendo's real top hit for "michael jackson" is Michael Ellis — not a match.
        assertFalse(MusicQuery.matches("michael jackson", "Summer", "Michael Ellis", "Summer", listOf("pop")))
        assertTrue(MusicQuery.matches("melody", "Grand daddy", "Victoria Caffè", "Busy Days", listOf("rock", "pop", "melody")))
        assertTrue(MusicQuery.matches("hip hop", "Lofi Chillout Hip Hop Beat", "X", "Y", emptyList()))
        assertTrue(MusicQuery.matches("romantic", "Do You Still Dream", "Z", "W", listOf("romantic", "love")))
        assertFalse(MusicQuery.matches("", "a", "b", "c", emptyList()))
    }
}
