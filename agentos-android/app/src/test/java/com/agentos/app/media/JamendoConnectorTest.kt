package com.agentos.app.media

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class JamendoConnectorTest {

    @Test
    fun `extracts the first track from a real-shaped search response`() {
        val json = """
            {"headers":{"status":"success","code":0,"results_count":2},"results":[
                {"id":"1234","name":"Dangerous","artist_name":"Some Artist","duration":180,
                 "audio":"https://prod-1.storage.jamendo.com/track/1234/mp32/"},
                {"id":"5678","name":"Dangerous (Remix)","artist_name":"Other Artist","duration":200,
                 "audio":"https://prod-1.storage.jamendo.com/track/5678/mp32/"}
            ]}
        """.trimIndent()
        val track = parseFirstJamendoTrack(json)
        assertEquals("Dangerous", track?.name)
        assertEquals("Some Artist", track?.artistName)
        assertEquals("https://prod-1.storage.jamendo.com/track/1234/mp32/", track?.audioUrl)
    }

    @Test
    fun `returns null when there are no matching tracks`() {
        val json = """{"headers":{"status":"success","code":0,"results_count":0},"results":[]}"""
        assertNull(parseFirstJamendoTrack(json))
    }

    @Test
    fun `returns null on a malformed response instead of throwing`() {
        assertNull(parseFirstJamendoTrack("""{"headers":{"status":"failed","error_message":"invalid client_id"}}"""))
    }

    @Test
    fun `throws on input that isn't JSON at all, rather than silently guessing`() {
        // searchFirstTrack (the impure caller) is the one that catches this and turns
        // it into a clean null/failure — this pure function stays honest about
        // genuinely invalid input, same as SpotifyConnector#parseFirstTrackUri.
        assertThrows(JSONException::class.java) { parseFirstJamendoTrack("not json at all") }
    }

    @Test
    fun `decodes Jamendo's HTML-escaped names`() {
        val json = """{"results":[{"name":"Pop &amp; Deep House","artist_name":"Bessonn&amp;sa &#039;B&#039;","audio":"https://x/y.mp3"}]}"""
        val t = parseFirstJamendoTrack(json)!!
        assertEquals("Pop & Deep House", t.name)
        assertEquals("Bessonn&sa 'B'", t.artistName)
    }
}
