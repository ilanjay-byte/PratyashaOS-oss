package com.agentos.core.model

/**
 * The single source of truth for which category/country/language words IPTV browsing
 * recognizes — shared between [com.agentos.core.classify.parseIptvFacets] (which needs to
 * know a leftover word is a *country* or *language*, not a channel name, while parsing a raw
 * utterance) and the app module's `IptvConnector` (which needs the exact same ids to build a
 * real `iptv-org.github.io/iptv/<facet>/<id>.m3u` playlist URL and to validate the incoming
 * slot). Confirmed this session against iptv-org's own published reference data
 * (`iptv-org.github.io/api/{categories,countries,languages}.json`) and the playlist
 * file-naming convention documented in `iptv-org/iptv`'s own PLAYLISTS.md — not guessed;
 * unlike [ARCHIVE_LANGUAGES]'s 2026-08-21 entries this wasn't verified against a live device
 * (no F34 attached this session, see AGENTOS_FEATURE_BACKLOG.md), only against the repo's own
 * documentation and JSON — real hardware playback verification is still pending.
 */

/** Curated subset of iptv-org's real category ids (`categories.json`) — deliberately excludes
 *  "xxx" (adult) and lower-value-for-voice ids (auto/interactive/legislative/outdoor/public/
 *  relax/series/shop/travel/weather/culture/cooking/classic/family), the same "known options,
 *  not the whole raw taxonomy" curation [ArchiveOrgConnector.CATEGORIES] already does for
 *  archive.org. Each entry IS the exact path segment used at
 *  `iptv-org.github.io/iptv/categories/<id>.m3u`. */
val IPTV_CATEGORIES: Set<String> = setOf(
    "news", "sports", "movies", "music", "kids", "entertainment", "documentary",
    "general", "comedy", "science", "religious", "animation", "lifestyle", "business", "education",
)

/** lowercase spoken country name -> iptv-org's own 2-letter path segment
 *  (`iptv-org.github.io/iptv/countries/<code>.m3u`), confirmed against `countries.json` — note
 *  "uk" (not the ISO 3166 "gb") is iptv-org's own real code for the United Kingdom. */
val IPTV_COUNTRIES: Map<String, String> = mapOf(
    "united states" to "us", "usa" to "us", "america" to "us",
    "united kingdom" to "uk", "uk" to "uk", "britain" to "uk",
    "india" to "in",
    "france" to "fr",
    "germany" to "de",
    "spain" to "es",
    "japan" to "jp",
    "south korea" to "kr",
    "brazil" to "br",
    "canada" to "ca",
    "australia" to "au",
    "russia" to "ru",
    "china" to "cn",
    "italy" to "it",
    "mexico" to "mx",
)

/** Same spoken language vocabulary as [ARCHIVE_LANGUAGES] — deliberately reused rather than a
 *  second, differently-worded list, so the same word ("tamil", "hindi", ...) is recognized
 *  identically across both media sources — mapped to iptv-org's own 3-letter (ISO 639-2/B)
 *  file-naming codes (`iptv-org.github.io/iptv/languages/<code>.m3u`), confirmed against
 *  `languages.json`. */
val IPTV_LANGUAGES: Map<String, String> = mapOf(
    "tamil" to "tam",
    "hindi" to "hin",
    "telugu" to "tel",
    "malayalam" to "mal",
    "kannada" to "kan",
    "english" to "eng",
)
