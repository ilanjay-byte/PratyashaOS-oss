package com.agentos.app.media

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PixabayConnectorTest {

    @Test
    fun `extracts the first video from a real-shaped search response`() {
        val json = """
            {"total":2,"totalHits":2,"hits":[
                {"id":1111,"tags":"waves, ocean, sea","duration":20,
                 "videos":{"large":{"url":"https://cdn.pixabay.com/video/large/1111.mp4"},
                           "medium":{"url":"https://cdn.pixabay.com/video/medium/1111.mp4"},
                           "small":{"url":"https://cdn.pixabay.com/video/small/1111.mp4"},
                           "tiny":{"url":"https://cdn.pixabay.com/video/tiny/1111.mp4"}}},
                {"id":2222,"tags":"beach, sand","duration":15,
                 "videos":{"medium":{"url":"https://cdn.pixabay.com/video/medium/2222.mp4"}}}
            ]}
        """.trimIndent()
        val video = parseFirstPixabayVideo(json)
        assertEquals("waves", video?.label)
        assertEquals("https://cdn.pixabay.com/video/medium/1111.mp4", video?.videoUrl)
    }

    @Test
    fun `returns null when there are no matching videos`() {
        val json = """{"total":0,"totalHits":0,"hits":[]}"""
        assertNull(parseFirstPixabayVideo(json))
    }

    @Test
    fun `returns null on a malformed response instead of throwing`() {
        assertNull(parseFirstPixabayVideo("""{"error":"invalid key"}"""))
    }

    @Test
    fun `throws on input that isn't JSON at all, rather than silently guessing`() {
        // searchFirstVideo (the impure caller) is the one that catches this and turns
        // it into a clean null/failure — this pure function stays honest about
        // genuinely invalid input, same as JamendoConnector#parseFirstJamendoTrack.
        assertThrows(JSONException::class.java) { parseFirstPixabayVideo("not json at all") }
    }
}
