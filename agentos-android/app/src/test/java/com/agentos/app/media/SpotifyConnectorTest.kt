package com.agentos.app.media

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class SpotifyConnectorTest {

    @Test
    fun `extracts the first track uri from a real-shaped search response`() {
        val json = """
            {"tracks":{"items":[
                {"uri":"spotify:track:1301WleyT98MSxVHPZCA6M","name":"Dangerous"},
                {"uri":"spotify:track:other","name":"Dangerous (Remix)"}
            ]}}
        """.trimIndent()
        assertEquals("spotify:track:1301WleyT98MSxVHPZCA6M", parseFirstTrackUri(json))
    }

    @Test
    fun `returns null when there are no matching tracks`() {
        val json = """{"tracks":{"items":[]}}"""
        assertNull(parseFirstTrackUri(json))
    }

    @Test
    fun `returns null on a malformed response instead of throwing`() {
        assertNull(parseFirstTrackUri("""{"error": {"status": 401, "message": "invalid token"}}"""))
    }

    @Test
    fun `throws on input that isn't JSON at all, rather than silently guessing`() {
        // searchFirstTrackUri (the impure caller) is the one that catches this and
        // turns it into a clean null/failure — this pure function stays honest about
        // genuinely invalid input, same as VectorCodec#cosineSimilarity's size check.
        assertThrows(JSONException::class.java) { parseFirstTrackUri("not json at all") }
    }
}
