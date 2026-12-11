package com.agentos.core.classify

import com.agentos.core.model.IPTV_CATEGORIES
import com.agentos.core.model.IPTV_COUNTRIES
import com.agentos.core.model.IPTV_LANGUAGES

/** Any slot left `null` means that facet wasn't present in the utterance — never an empty
 *  string, same convention [ArchiveFacets] uses. Unlike [ArchiveFacets.category] (raw,
 *  unvalidated — ArchiveOrgConnector owns deciding whether it's recognized), [category] here
 *  IS already validated against [IPTV_CATEGORIES]: an unrecognized leftover word has somewhere
 *  honest to fall through to instead — [channelName] — so validating here, not in
 *  `IptvConnector`, is what makes that fallback possible. */
data class IptvFacets(
    val category: String?,
    val country: String?,
    val language: String?,
    val channelName: String?,
)

private val COUNTRY_REGEX = Regex("""(?i)\bfrom\s+(.+)$""")
private val FILLER_WORDS = setOf("tv", "channel", "channels", "iptv", "live", "stream", "streaming", "on", "the", "some", "a", "an")

/**
 * Peels country/language/category off the raw phrase the play_iptv_media classifier rules
 * capture — the "iptv"/"live tv" trigger word itself is already stripped by each rule's own
 * regex, same division of labor [parseArchiveFacets] has with its own callers. **Order is not
 * arbitrary**: country must be peeled first — it's the only trailing-anchored ("from
 * <everything after>") clause, so scanning it before the leftover words are split keeps a
 * country name out of the category/channelName decision below (same "anchored clause before
 * leftover-word scanning" reasoning [parseArchiveFacets] documents for format/composer).
 * [category] wins over [channelName] when the leftover phrase is a single recognized category
 * word; anything else (a channel name like "bbc" or "cnn", which is never going to be in
 * [IPTV_CATEGORIES]) falls through to [channelName] instead of being silently dropped.
 */
fun parseIptvFacets(rawText: String): IptvFacets {
    var remaining = rawText.trim()

    val country = COUNTRY_REGEX.find(remaining)?.let { match ->
        val candidate = match.groupValues[1].trim().trimEnd('?', '.', '!').lowercase()
        if (candidate in IPTV_COUNTRIES) {
            remaining = remaining.removeRange(match.range).trim()
            candidate
        } else {
            // Not a real, recognized country name — leave the "from ..." clause in place
            // rather than guess; it'll just end up part of the category/channelName leftover
            // below (e.g. "cooking show from my favorite chef" isn't a country clause at all).
            null
        }
    }

    var language: String? = null
    val leftover = remaining.split(Regex("""\s+"""))
        .filter { it.isNotBlank() }
        .filter { word ->
            val lower = word.lowercase().trim(',', '.', '?', '!')
            when {
                language == null && lower in IPTV_LANGUAGES -> { language = lower; false }
                lower in FILLER_WORDS -> false
                else -> true
            }
        }
        .joinToString(" ")
        .trim()
        .ifBlank { null }

    val category = leftover?.lowercase()?.takeIf { it in IPTV_CATEGORIES }
    val channelName = leftover?.takeIf { category == null }

    return IptvFacets(category = category, country = country, language = language, channelName = channelName)
}
