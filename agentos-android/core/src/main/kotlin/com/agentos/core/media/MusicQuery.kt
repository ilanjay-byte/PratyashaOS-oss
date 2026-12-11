package com.agentos.core.media

/**
 * Free-text music requests ("play Michael Jackson songs", "play melody songs") the archive.org
 * genre list can't serve — searched on Jamendo instead. Jamendo's free-text search is loose: for
 * "michael jackson" it returns Michael *Ellis*. So a track only counts when every word the user
 * said appears in its name, artist, album or tags; otherwise AgentOS says the music isn't in its
 * free catalogs rather than playing something else under the requested name.
 */
object MusicQuery {
    private val filler = setOf(
        "play", "some", "songs", "song", "music", "tracks", "track", "tunes", "please", "the", "a", "an",
        "by", "of", "from", "me", "for", "my", "few", "any",
    )

    /** "Play Michael Jackson songs" → "michael jackson"; blank when nothing meaningful is left. */
    fun clean(text: String): String =
        text.lowercase().replace(Regex("""[^\p{L}\p{N}\s'-]"""), " ").split(Regex("""\s+"""))
            .filter { it.isNotBlank() && it !in filler }.joinToString(" ")

    private fun tokens(s: String) = s.lowercase().split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length > 1 }.toSet()

    private val vague = setOf("something", "anything", "good", "nice", "random", "any", "some", "new", "latest", "favourite", "favorite")

    /** "play a song" / "some music" / "something nice": no genre, artist or mood to search for. */
    fun isGeneric(text: String?): Boolean {
        val c = clean(text ?: "")
        return c.isBlank() || c.split(' ').all { it in vague }
    }

    /** The choices offered when a music request is too vague — each known to return real music. */
    val CHOICES: List<Triple<String, String, String>> = listOf(
        Triple("Pop", "pop", "Popular independent tracks"),
        Triple("Melody", "melody", "Melodic songs"),
        Triple("Chill", "chillout", "Calm, relaxing music"),
        Triple("Hip hop", "hip hop", "Beats and hip hop"),
        Triple("Jazz", "jazz", "From archive.org label releases"),
        Triple("Rock", "rock", "From archive.org label releases"),
        Triple("Classical", "classical", "Public-domain recordings"),
        Triple("Electronic", "electronic", "From archive.org label releases"),
    )

    /** Video choices — archive.org's curated video categories (ArchiveOrgConnector.CATEGORIES). */
    val VIDEO_CHOICES: List<Triple<String, String, String>> = listOf(
        Triple("Movies", "movies", "Public-domain feature films"),
        Triple("Documentaries", "documentary", "Documentary films"),
        Triple("Nature", "nature", "Nature and wildlife"),
        Triple("Classic cartoons", "classic cartoons", "Animation and cartoons"),
        Triple("Educational", "educational", "Educational films"),
    )

    /** True when every word of [cleanedQuery] appears among the track's own words. */
    fun matches(cleanedQuery: String, name: String, artist: String, album: String, tags: List<String>): Boolean {
        val want = tokens(cleanedQuery)
        if (want.isEmpty()) return false
        val have = tokens("$name $artist $album ${tags.joinToString(" ")}")
        return want.all { w -> have.any { it == w || (w.length >= 4 && it.startsWith(w)) } }
    }
}
