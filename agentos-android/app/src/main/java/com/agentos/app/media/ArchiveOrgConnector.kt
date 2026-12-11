package com.agentos.app.media

import android.util.Log
import com.agentos.core.model.ARCHIVE_LANGUAGES
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

private const val TAG = "ArchiveOrgConnector"
private const val SEARCH_LIMIT = 5
// The scrape endpoint's own documented minimum (verified live 2026-08-21: count=1 was
// rejected with "count '1' is too small (min count=100)") — doubles as a reasonable genre
// sample size, so one page is enough, no need to paginate via cursor.
private const val GENRE_SAMPLE_SIZE = 100

/** [downloadUrl] is `https://archive.org/download/<identifier>/<filename>` — a stable,
 *  documented redirect to the real CDN file (verified live 2026-08-21: 302s straight to a
 *  playable URL, no auth, ExoPlayer follows it natively). Not the specific `ia*.archive.org`
 *  hostname a raw metadata call returns, which is an implementation detail that can change
 *  server to server — this URL shape is the one archive.org itself documents as stable.
 *  [format] is the real file extension actually selected (lowercase, no dot — "mp3"/"flac"/
 *  ...), not necessarily what the caller preferred; [formatFallback] is true only when a
 *  format WAS requested and none of the candidates archive.org returned actually had it, so
 *  the executor can say so honestly instead of silently substituting. */
data class ArchiveOrgItem(
    val title: String,
    val creator: String,
    val downloadUrl: String,
    val format: String,
    val formatFallback: Boolean = false,
)

/**
 * Real Internet Archive integration — no API key, no OAuth (the whole catalog this reaches is
 * public domain / openly licensed). Three real endpoints, all verified live this session:
 * search (`advancedsearch.php`, Solr-like query syntax) finds identifiers; metadata
 * (`metadata/<identifier>`) finds a real playable filename for the winning identifier;
 * `services/search/v1/scrape` (see [queryGenres]) samples real tags when `advancedsearch.php`'s
 * own faceting is broken (`facet.field=subject` and every naming variant tried returned
 * `UNSUPPORTED_VALUE`). A raw free-text search across all of archive.org is noisy
 * (`mediatype:audio AND subject:jazz` alone returned 138k results dominated by podcasts/radio
 * shows, not music) — [CATEGORIES] instead maps a fixed, curated menu to real, verified
 * collections/subjects (same "known options, not free-text guessing" pattern
 * [ResolveMediaProviderTool] already uses), so "jazz" means the actual Jazz subject tag, not
 * whatever a raw text match happens to surface. [ARCHIVE_LANGUAGES]/[com.agentos.core.classify.parseArchiveFacets]
 * extend that same idea to language, composer, and format — verified live too: `creator:(...)`
 * is a real, tokenized filter — not a forced exact phrase (the user's own "Ilayaraja" spelling
 * matched 9 real items with no quoting needed), but still literal-token matching, not
 * fuzzy/edit-distance: real archive.org items spell the same composer "Ilayaraja",
 * "Ilaiyaraja", and "Ilaiyaraaja" across different uploads, and only the exact spelling
 * actually present on an item's `creator` field will match it — a spelling not used by any
 * real item returns zero results rather than the nearest match. `subject:<Language>` is a
 * real filter (Tamil alone: 4,312 real items), and format is real but genuinely spotty per
 * item — see [search]'s `formatFallback` handling.
 *
 * Implements [NativeMediaControl] by routing audio to [JamendoPlaybackService] (already
 * provider-agnostic despite its name) and video to [PixabayConnector]'s player (already
 * provider-agnostic despite ITS name) — archive.org content is DRM-free like both, so it
 * plays through the exact same native paths rather than a third playback mechanism.
 */
class ArchiveOrgConnector(private val jamendoConnector: JamendoConnector, private val pixabayConnector: PixabayConnector) : NativeMediaControl {
    private var activeMediaType: String = "music"
    private var lastResults: List<ArchiveOrgItem> = emptyList()
    private var lastIndex: Int = -1

    /** [mediaType] is "music" or "video" — anything else falls back to "music" (the
     *  TaskGraphBuilder-level default too, see ToolNames.kt). At least one of
     *  [category]/[language]/[composer] must resolve to something real, or there's nothing to
     *  search by; an unrecognized (but non-null) [category]/[language] fails the same way a
     *  missing one used to — never silently dropped. [composer] is free text, forgivingly
     *  matched (verified live: the user's own spelling works, no forced exact phrase).
     *  [format] ("flac"/"mp3"/"ogg"/...), when given, is honored on a best-effort basis across
     *  the top [SEARCH_LIMIT] candidates — see the `formatFallback` field on the returned
     *  [ArchiveOrgItem] for whether it actually stuck. */
    suspend fun search(category: String?, language: String?, composer: String?, format: String?, mediaType: String): ArchiveOrgItem? {
        val mediaTypeFragment = MEDIA_TYPE_QUERY[mediaType] ?: MEDIA_TYPE_QUERY.getValue("music")

        val categoryFragment = category?.let { cat ->
            CATEGORIES[mediaType]?.get(cat.lowercase()) ?: run {
                Log.w(TAG, "Unrecognized category \"$cat\" for mediaType \"$mediaType\"")
                return null
            }
        }
        val languageFragment = language?.let { lang ->
            if (lang.lowercase() !in ARCHIVE_LANGUAGES) {
                Log.w(TAG, "Unrecognized language \"$lang\"")
                return null
            }
            "subject:${lang.lowercase().replaceFirstChar(Char::uppercase)}"
        }
        val composerFragment = composer?.let { "creator:($it)" }

        if (categoryFragment == null && languageFragment == null && composerFragment == null) {
            Log.w(TAG, "No category, language, or composer given — nothing to search by")
            return null
        }

        val query = listOfNotNull(mediaTypeFragment, categoryFragment, languageFragment, composerFragment).joinToString(" AND ")
        val identifiers = withContext(Dispatchers.IO) { searchIdentifiers(query) }
        // Fetched in parallel, not sequentially — [SEARCH_LIMIT] separate metadata round-trips
        // in series measured ~2 minutes to the first playable result on real hardware
        // (2026-08-21); concurrent requests bring that down to roughly one round-trip's worth
        // of latency, same "actually usable, not just technically correct" bar the rest of
        // this session has held every feature to.
        val items = coroutineScope {
            identifiers.map { async(Dispatchers.IO) { fetchPlayableItem(it, format) } }.awaitAll().filterNotNull()
        }
        activeMediaType = mediaType
        lastResults = items
        if (items.isEmpty()) {
            lastIndex = -1
            return null
        }

        // Prefer whichever candidate actually landed on the requested format — each already
        // tried to during its own metadata fetch (see fetchPlayableItem) — before falling back
        // to the first candidate and flagging the miss honestly rather than pretending the
        // request was satisfied.
        val chosenIndex = format?.let { pref -> items.indexOfFirst { it.format.equals(pref, ignoreCase = true) } }
            ?.takeIf { it >= 0 } ?: 0
        lastIndex = chosenIndex
        val chosen = items[chosenIndex]
        return if (format != null && !chosen.format.equals(format, ignoreCase = true)) {
            chosen.copy(formatFallback = true)
        } else {
            chosen
        }
    }

    /** "What genre of music is available in <language>" — archive.org's own faceting is
     *  broken (see class kdoc), so this samples [GENRE_SAMPLE_SIZE] real items' actual
     *  `subject` tags via the scrape endpoint and tallies them client-side
     *  ([aggregateGenreTags]). Honestly a "commonly tagged as" sample, not an authoritative
     *  genre taxonomy — there's no ground truth for that on a user-tagged corpus. Returns null
     *  only for an unrecognized language (never for "no results"; that's an empty list). */
    suspend fun queryGenres(language: String): List<String>? {
        if (language.lowercase() !in ARCHIVE_LANGUAGES) {
            Log.w(TAG, "Unrecognized language \"$language\" for genre query")
            return null
        }
        val query = "mediatype:audio AND subject:${language.lowercase().replaceFirstChar(Char::uppercase)}"
        val subjectLists = withContext(Dispatchers.IO) { scrapeSubjects(query) }
        return aggregateGenreTags(subjectLists, excludeLanguage = language.lowercase())
    }

    private fun scrapeSubjects(query: String): List<List<String>> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = URL("https://archive.org/services/search/v1/scrape?q=$encoded&fields=subject&count=$GENRE_SAMPLE_SIZE")
        val connection = url.openConnection() as HttpURLConnection
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                Log.e(TAG, "Genre scrape failed: HTTP ${connection.responseCode}")
                return emptyList()
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            parseArchiveOrgSubjectLists(body)
        } catch (e: Exception) {
            Log.e(TAG, "Genre scrape request failed", e)
            emptyList()
        } finally {
            connection.disconnect()
        }
    }

    private fun searchIdentifiers(query: String): List<String> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = URL(
            "https://archive.org/advancedsearch.php?q=$encoded" +
                // Most-downloaded first: archive.org's default relevance order surfaced fresh uploads
                // (a "jazz"-tagged podcast episode, 2026-11-06); downloads favour real releases.
                "&fl[]=identifier&rows=$SEARCH_LIMIT&sort[]=downloads+desc&output=json",
        )
        val connection = url.openConnection() as HttpURLConnection
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                Log.e(TAG, "Search failed: HTTP ${connection.responseCode}")
                return emptyList()
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            parseArchiveOrgIdentifiers(body)
        } catch (e: Exception) {
            Log.e(TAG, "Search request failed", e)
            emptyList()
        } finally {
            connection.disconnect()
        }
    }

    private fun fetchPlayableItem(identifier: String, preferredFormat: String?): ArchiveOrgItem? {
        val url = URL("https://archive.org/metadata/$identifier")
        val connection = url.openConnection() as HttpURLConnection
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                Log.e(TAG, "Metadata fetch failed for $identifier: HTTP ${connection.responseCode}")
                return null
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            parseArchiveOrgMetadata(identifier, body, preferredFormat)
        } catch (e: Exception) {
            Log.e(TAG, "Metadata request failed for $identifier", e)
            null
        } finally {
            connection.disconnect()
        }
    }

    suspend fun play(item: ArchiveOrgItem, mediaType: String) {
        if (mediaType == "video") {
            pixabayConnector.play(PixabayVideo(label = item.title, videoUrl = item.downloadUrl))
            // Jamendo/Pixabay's own on-natural-end listener defaults to marking
            // *themselves* ended — overwritten here so it marks THIS connector instead, since
            // we're re-registering as the active control right below. Same "whoever
            // registers active last also owns the end-listener" rule the pause/resume/skip/
            // stop routing already documents. Real hardware gap found 2026-08-21 while
            // adding the mini-player bar — see AGENTOS_FEATURE_BACKLOG.md. markEndedIfActive,
            // not clearIfActive, since 2026-08-24: a naturally-finished track/video should
            // leave the player UI up until the user closes it, see
            // NowPlayingRegistry#markEndedIfActive.
            pixabayConnector.setOnPlaybackEndedListener { NowPlayingRegistry.markEndedIfActive(this) }
            // Same re-registration, for a genuine playback failure instead of a graceful
            // end — see NowPlayingRegistry#markErroredIfActive.
            pixabayConnector.setOnPlaybackErrorListener { NowPlayingRegistry.markErroredIfActive(this) }
        } else {
            jamendoConnector.play(JamendoTrack(name = item.title, artistName = item.creator, audioUrl = item.downloadUrl))
            JamendoPlaybackService.setOnPlaybackEndedListener { NowPlayingRegistry.markEndedIfActive(this) }
            JamendoPlaybackService.setOnPlaybackErrorListener { NowPlayingRegistry.markErroredIfActive(this) }
        }
        // Both connectors' own play() already calls NowPlayingRegistry.setActive with
        // themselves — re-registering with `this` here so pause/resume/stop/skip route back
        // through THIS connector's own "next candidate" list (archive.org's own search
        // results), not Jamendo/Pixabay's (which searchTrack/searchVideo were never called
        // on for this play, so they'd have nothing to skip to). Real title/creator, not a
        // placeholder — this is the actual archive.org item metadata.
        NowPlayingRegistry.setActive("archive.org", this, title = item.title, subtitle = item.creator, mediaType = mediaType)
    }

    override suspend fun pause(): Boolean = if (activeMediaType == "video") pixabayConnector.pause() else jamendoConnector.pause()
    override suspend fun resume(): Boolean = if (activeMediaType == "video") pixabayConnector.resume() else jamendoConnector.resume()

    override suspend fun stop(): Boolean {
        val stopped = if (activeMediaType == "video") pixabayConnector.stop() else jamendoConnector.stop()
        NowPlayingRegistry.clearIfActive(this)
        return stopped
    }

    override suspend fun skip(): Boolean {
        val next = lastResults.getOrNull(lastIndex + 1) ?: return false
        lastIndex++
        play(next, activeMediaType)
        return true
    }

    companion object {
        /** Applied once, centrally, in [search] — [CATEGORIES]'s own fragments used to bake
         *  this in inconsistently (some had it, some didn't), which broke composing them with
         *  the new language/composer facets. */
        val MEDIA_TYPE_QUERY: Map<String, String> = mapOf("music" to "mediatype:audio", "video" to "mediatype:movies")

        /** Verified live 2026-08-21: collection:etree (303,189 items) and
         *  collection:feature_films (28,475 items) both confirmed real and non-empty via
         *  direct advancedsearch.php queries — not guessed collection names. Bare genre
         *  fragments only (no `mediatype:` prefix) — see [MEDIA_TYPE_QUERY]. */
        val CATEGORIES: Map<String, Map<String, String>> = mapOf(
            "music" to mapOf(
                // "live" (bare) is a real classifier output, not a defensive alias: the
                // "play X (music)? from the archive" rule's optional "music" swallows the
                // second word of "play live music from the archive", leaving category="live"
                // — confirmed missing on real hardware 2026-08-21, same class of gap as
                // "movie" below.
                "live music" to "collection:etree",
                "live" to "collection:etree",
                // Genres search Creative Commons label releases (netlabels) and, for classical,
                // Musopen's public-domain recordings — a bare subject:<genre> played a public-radio
                // hour for "jazz" and a commercial game soundtrack for "rock"/"classical"
                // (2026-11-06). Broadcast-style titles are excluded too.
                "classical" to "(collection:musopen OR (subject:classical AND collection:opensource_audio)) AND NOT title:(radio OR fm OR podcast OR broadcast)",
                "jazz" to "collection:netlabels AND subject:jazz AND NOT title:(radio OR fm OR podcast OR broadcast)",
                "rock" to "collection:netlabels AND subject:rock AND NOT title:(radio OR fm OR podcast OR broadcast)",
                "electronic" to "collection:netlabels AND subject:electronic AND NOT title:(radio OR fm OR podcast OR broadcast)",
                "old time radio" to "collection:oldtimeradio",
                // Health compound demo (workout → music, core WorkoutMusic). collection:netlabels
                // = Creative Commons label releases, i.e. actual music: bare subject:electronic
                // returned a talk-radio recording for "start a run with music" on 2026-11-05.
                "energetic workout" to "collection:netlabels AND subject:(electronic OR techno OR house OR \"drum and bass\") AND NOT title:(radio OR podcast OR show)",
                "rock workout" to "collection:netlabels AND subject:(rock OR \"hard rock\" OR punk) AND NOT title:(radio OR podcast OR show)",
                "upbeat workout" to "collection:netlabels AND subject:(jazz OR funk OR \"nu jazz\") AND NOT title:(radio OR podcast OR show)",
                "calm workout" to "collection:netlabels AND subject:(ambient OR chillout OR relaxing) AND NOT title:(radio OR podcast OR show)",
            ),
            "video" to mapOf(
                // "movie" (singular) is a real classifier output — "watch a movie from the
                // archive" only captures the single noun the user actually said — not just a
                // defensive alias; confirmed missing on real hardware 2026-08-21.
                "movies" to "collection:feature_films",
                "movie" to "collection:feature_films",
                "documentary" to "subject:documentary",
                "documentaries" to "subject:documentary",
                "classic cartoons" to "collection:animationandcartoons",
                "nature" to "subject:nature",
                "educational" to "collection:educational_films",
            ),
        )

        @Volatile private var instance: ArchiveOrgConnector? = null

        fun get(jamendoConnector: JamendoConnector, pixabayConnector: PixabayConnector): ArchiveOrgConnector =
            instance ?: synchronized(this) {
                instance ?: ArchiveOrgConnector(jamendoConnector, pixabayConnector).also { instance = it }
            }
    }
}

fun parseArchiveOrgIdentifiers(searchResponseJson: String): List<String> {
    val docs = JSONObject(searchResponseJson).optJSONObject("response")?.optJSONArray("docs") ?: return emptyList()
    val results = mutableListOf<String>()
    for (i in 0 until docs.length()) {
        docs.getJSONObject(i).optString("identifier").takeIf { it.isNotBlank() }?.let { results += it }
    }
    return results
}

/** archive.org's own file-list order isn't a quality signal — it reflects upload/derivative
 *  order, not preference (some items list a large lossless FLAC first, others list a small
 *  MP3 first) — confirmed on real hardware 2026-08-21 (a Tamil composer search picked a
 *  ~5x-larger FLAC file over an available MP3 purely because it happened to be listed
 *  first). Defaulting to the smaller, universally-supported, faster-to-start format when the
 *  caller didn't ask for anything specific is the data-friendly choice for a mobile device. */
private const val DEFAULT_AUDIO_FORMAT = "mp3"

/** Picks a playable file from the item's real file list — archive.org items routinely bundle
 *  multiple derivative formats (mp3 + ogg, or the original upload alongside a re-encode).
 *  [preferredFormat] wins when one of the recognized files actually matches it; otherwise
 *  (no preference given, or no match on THIS item) prefers [DEFAULT_AUDIO_FORMAT] when
 *  present, falling back to the first recognizable file only if even that isn't available
 *  (e.g. a video item, where none of the audio extensions apply). The returned item's own
 *  [ArchiveOrgItem.format] always reflects whichever file was actually picked — the caller
 *  (`ArchiveOrgConnector.search`) compares that against [preferredFormat] across all fetched
 *  candidates to decide whether an *explicit* format request was genuinely satisfied. */
fun parseArchiveOrgMetadata(identifier: String, metadataJson: String, preferredFormat: String? = null): ArchiveOrgItem? {
    val root = JSONObject(metadataJson)
    val meta = root.optJSONObject("metadata")
    val title = meta?.optString("title")?.takeIf { it.isNotBlank() } ?: identifier
    // "creator" is a string on most items but a JSON array on some (multi-composer releases).
    val creator = meta?.optJSONArray("creator")?.let { a -> (0 until a.length()).joinToString(", ") { a.optString(it) } }?.takeIf { it.isNotBlank() }
        ?: meta?.optString("creator")?.takeIf { it.isNotBlank() } ?: "Unknown"
    val files = root.optJSONArray("files") ?: return null
    val playableExtensions = listOf("mp3", "ogg", "flac", "mp4", "m4v", "webm")

    val candidates = (0 until files.length()).mapNotNull { i ->
        val name = files.getJSONObject(i).optString("name")
        val extension = playableExtensions.firstOrNull { name.endsWith(".$it", ignoreCase = true) }
        extension?.let { name to it }
    }
    val (name, extension) = candidates.firstOrNull { it.second.equals(preferredFormat, ignoreCase = true) }
        ?: candidates.firstOrNull { it.second.equals(DEFAULT_AUDIO_FORMAT, ignoreCase = true) }
        ?: candidates.firstOrNull()
        ?: return null

    val encodedName = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
    return ArchiveOrgItem(
        title = title,
        creator = creator,
        downloadUrl = "https://archive.org/download/$identifier/$encodedName",
        format = extension,
    )
}

/** Each entry is one item's real `subject` tags — archive.org's Solr schema serializes a
 *  single-value field as a bare string rather than a 1-element array (a real, observed
 *  quirk, not a defensive guess), so both shapes are handled. */
fun parseArchiveOrgSubjectLists(scrapeResponseJson: String): List<List<String>> {
    val items = JSONObject(scrapeResponseJson).optJSONArray("items") ?: return emptyList()
    val result = mutableListOf<List<String>>()
    for (i in 0 until items.length()) {
        val item = items.getJSONObject(i)
        val subjectArray = item.optJSONArray("subject")
        val subjects = if (subjectArray != null) {
            (0 until subjectArray.length()).mapNotNull { subjectArray.optString(it).takeIf { s -> s.isNotBlank() } }
        } else {
            item.optString("subject").takeIf { it.isNotBlank() }?.let { listOf(it) } ?: emptyList()
        }
        result += subjects
    }
    return result
}

/** Boilerplate tags that show up on almost every archive.org audio item regardless of genre —
 *  excluding them keeps the result actually informative rather than dominated by noise. */
private val GENRE_TAG_STOPLIST = setOf("audio", "music", "song", "songs", "album", "albums", "recording", "recordings", "mp3")

/** Pure aggregation — no network — so it's testable against a fixture. [excludeLanguage]
 *  strips the language tag itself (the caller searched `subject:<Language>`, so it's on
 *  every single item and tells the user nothing new). Case is folded for counting but the
 *  first real-cased spelling encountered is what's returned, so results read naturally. */
fun aggregateGenreTags(subjectListsPerItem: List<List<String>>, excludeLanguage: String, limit: Int = 10): List<String> {
    val counts = mutableMapOf<String, Int>()
    val displayNames = mutableMapOf<String, String>()
    val excludeKey = excludeLanguage.lowercase()
    for (subjects in subjectListsPerItem) {
        for (raw in subjects) {
            val normalized = raw.trim().trimStart('#').trim()
            if (normalized.isBlank()) continue
            val key = normalized.lowercase()
            if (key == excludeKey || key in GENRE_TAG_STOPLIST) continue
            counts[key] = (counts[key] ?: 0) + 1
            displayNames.putIfAbsent(key, normalized)
        }
    }
    return counts.entries.sortedByDescending { it.value }.take(limit).map { displayNames.getValue(it.key) }
}
