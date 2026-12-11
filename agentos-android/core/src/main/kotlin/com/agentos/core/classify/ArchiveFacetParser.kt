package com.agentos.core.classify

import com.agentos.core.model.ARCHIVE_LANGUAGES

/** Any slot left `null` means that facet wasn't present in the utterance — never an empty
 *  string, so callers can `?.let` cleanly. [category] is the raw leftover text (unvalidated,
 *  same as before this parser existed) — `ArchiveOrgConnector` still owns deciding whether
 *  it's a recognized genre. */
data class ArchiveFacets(
    val category: String?,
    val language: String?,
    val composer: String?,
    val format: String?,
)

private val FORMAT_REGEX = Regex("""(?i)\bin\s+(flac|mp3|ogg|lossless)(?:\s+format)?\b""")
private val COMPOSER_REGEX = Regex("""(?i)\b(?:composed\s+by|by)\s+(.+)$""")
// Articles too: "play a Tamil songs" / "play a video" searched for a category literally named "a"
// and failed (2026-11-06).
private val FILLER_WORDS = setOf("music", "song", "songs", "track", "tracks", "a", "an", "the", "some", "any", "me", "video", "videos")

/**
 * Peels facets off the raw middle phrase the 2 archive.org classifier rules already capture
 * (e.g. "tamil music composed by Ilaiyaraaja in FLAC format") — one pure function instead of
 * cramming language/composer/format/category into an unreadable single regex. **Order is not
 * arbitrary**: format must be stripped before composer, or composer's own greedy
 * "capture everything to the end of the string" would swallow a trailing format clause too
 * (hand-traced: "composed by Ilaiyaraaja in FLAC format" run through COMPOSER_REGEX first
 * would capture "Ilaiyaraaja in FLAC format" as the composer name).
 */
fun parseArchiveFacets(rawText: String): ArchiveFacets {
    var remaining = rawText.trim()

    val format = FORMAT_REGEX.find(remaining)?.let { match ->
        remaining = remaining.removeRange(match.range).trim()
        match.groupValues[1].lowercase().let { if (it == "lossless") "flac" else it }
    }

    val composer = COMPOSER_REGEX.find(remaining)?.let { match ->
        remaining = remaining.removeRange(match.range).trim()
        match.groupValues[1].trim().ifBlank { null }
    }

    var language: String? = null
    val leftoverWords = remaining.split(Regex("""\s+""")).filter { it.isNotBlank() }
    val categoryWords = leftoverWords.filter { word ->
        val lower = word.lowercase()
        when {
            language == null && lower in ARCHIVE_LANGUAGES -> { language = lower; false }
            lower in FILLER_WORDS -> false
            else -> true
        }
    }

    return ArchiveFacets(
        category = categoryWords.joinToString(" ").trim().ifBlank { null },
        language = language,
        composer = composer,
        format = format,
    )
}
