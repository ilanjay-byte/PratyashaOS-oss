package com.agentos.core.model

/**
 * The single source of truth for which language words archive.org search recognizes —
 * shared between [com.agentos.core.classify.parseArchiveFacets] (which needs to know a
 * leftover word is a *language*, not a genre category, while parsing a raw utterance) and
 * the app module's `ArchiveOrgConnector` (which needs the exact same names to build a real
 * `subject:<Capitalized>` query fragment and to validate the incoming slot). Lowercase
 * canonical names only — matching/capitalization is each side's own concern.
 *
 * Each entry verified live against `advancedsearch.php` before inclusion (2026-08-21):
 * tamil=4312, hindi=5505, telugu=1964, malayalam=1393, kannada=1132, english=263459 real
 * `mediatype:audio AND subject:<Name>` hits — real, non-trivial catalogs, not a guessed list.
 */
val ARCHIVE_LANGUAGES: Set<String> = setOf("tamil", "hindi", "telugu", "malayalam", "kannada", "english")
