package com.agentos.app.media

import android.util.Log
import com.agentos.core.model.IPTV_CATEGORIES
import com.agentos.core.model.IPTV_COUNTRIES
import com.agentos.core.model.IPTV_LANGUAGES
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

private const val TAG = "IptvConnector"
// How many candidates from the chosen playlist file are kept as real skip() targets — same
// "cheap upper bound, not a hard catalog limit" role SEARCH_LIMIT plays for ArchiveOrgConnector/
// JamendoConnector/PixabayConnector; a real category playlist file can list hundreds of
// channels, most of which the user never asked about.
private const val SEARCH_LIMIT = 20
private const val BASE_URL = "https://iptv-org.github.io/iptv"

/** [streamUrl] is the real HLS (`.m3u8`) or progressive stream URL exactly as iptv-org ships
 *  it — no redirect/resolution step, unlike archive.org's `download/<id>/<file>` (there's
 *  nothing to resolve; the playlist entry already IS the playable URL). [groupTitle] is the
 *  raw, possibly `;`-separated category string iptv-org's own `group-title` attribute carries
 *  (e.g. "Music;Religious") — kept as shipped rather than split into a list, since the only
 *  thing that ever needs to test membership is [matchesCategory]. [countryCode] is the
 *  lowercase 2-letter code parsed from `tvg-id`'s real `.<cc>@<quality>` suffix convention
 *  (e.g. `"Bharat24.in@SD"` -> `"in"`) when present — iptv-org playlist lines carry no
 *  dedicated `tvg-country` attribute (confirmed live this session), so this suffix is the
 *  only per-line country signal that actually exists; null when a line doesn't follow the
 *  convention, never guessed. [referrer]/[userAgent] come from real `#EXTVLCOPT:http-referrer=`/
 *  `#EXTVLCOPT:http-user-agent=` lines (or the equivalent inline `#EXTINF` attributes) that a
 *  real, non-trivial fraction of iptv-org's own catalog actually needs to be reachable at all
 *  — see [JamendoConnector]/[PixabayConnector]'s own header plumbing. */
data class IptvChannel(
    val name: String,
    val streamUrl: String,
    val groupTitle: String?,
    val countryCode: String?,
    val referrer: String? = null,
    val userAgent: String? = null,
)

private fun IptvChannel.matchesCategory(id: String): Boolean =
    groupTitle?.split(";")?.any { it.trim().equals(id, ignoreCase = true) } ?: false

/**
 * Real IPTV integration against iptv-org's own public, DRM-free (Unlicense) catalog of
 * user-submitted live TV/radio stream URLs (github.com/iptv-org/iptv, mirrored as static
 * files at `iptv-org.github.io/iptv`) — no API key, no OAuth, same shape
 * [ArchiveOrgConnector] uses for archive.org. [IPTV_CATEGORIES]/[IPTV_COUNTRIES]/
 * [IPTV_LANGUAGES] are a curated menu confirmed against iptv-org's own published
 * `categories.json`/`countries.json`/`languages.json` reference data and the playlist
 * file-naming convention documented in `iptv-org/iptv`'s PLAYLISTS.md (2026-08-31) — real,
 * not guessed, though (unlike [ArchiveOrgConnector]'s 2026-08-21 entries) not yet verified
 * against a live device, since no F34 was attached this session; hardware playback
 * verification is still pending, see AGENTOS_FEATURE_BACKLOG.md.
 *
 * Unlike archive.org's Solr-backed `advancedsearch.php`, which can AND-compose arbitrary
 * query fragments into one request, iptv-org only publishes one *pre-filtered playlist file
 * per facet* (`categories/<id>.m3u`, `countries/<code>.m3u`, `languages/<code>.m3u`) — there's
 * no single endpoint that takes category+country+language all at once. [search] therefore
 * fetches exactly ONE of those files (priority: category, then country, then language — the
 * order most likely to be the most specific real narrowing for a spoken request), then applies
 * whichever OTHER facets were also given as local filters over the parsed result: category via
 * [IptvChannel.matchesCategory] (`group-title` is present on every playlist regardless of
 * which file it came from), country via [IptvChannel.countryCode] (parsed from `tvg-id`, same
 * reasoning). Language has no such per-line signal (see [IptvChannel]'s kdoc) — by the time
 * language is the deciding facet, category and country are necessarily both null (they'd have
 * won the priority order otherwise), so no secondary language filter is needed. [channelName]
 * is always just a local substring filter, never a fetch driver — iptv-org has no
 * catalog-wide free-text search endpoint to route it to.
 *
 * Streams are filtered to `https://` only: Android blocks cleartext (`http://`) traffic
 * app-wide by default, and unlike `network_security_config.xml`'s single deliberately-scoped
 * `apilayer.net` exception, IPTV stream hosts are arbitrary and unbounded (a different CDN per
 * channel) — there's no fixed domain list to allowlist. A real, observed minority of iptv-org's
 * catalog is plain `http://`; those channels are silently skipped rather than played (they'd
 * fail at the network layer anyway) or the app-wide cleartext policy loosened for all of them.
 *
 * Implements [NativeMediaControl] exactly like [ArchiveOrgConnector]: audio via
 * [JamendoPlaybackService] (already provider-agnostic), video via [PixabayConnector]'s player
 * (same). Unlike archive.org, where music/video are genuinely separate catalogs, IPTV's
 * [mediaType] is purely a *rendering* choice, not a search facet — the exact same
 * [IptvChannel.streamUrl] plays either as full video or as audio-only (e.g. "listen to the
 * news on iptv" instead of "watch"), so [search] never consults [mediaType] at all.
 */
class IptvConnector(private val jamendoConnector: JamendoConnector, private val pixabayConnector: PixabayConnector) : NativeMediaControl {
    private var activeMediaType: String = "video"
    private var lastResults: List<IptvChannel> = emptyList()
    private var lastIndex: Int = -1

    /** At least one of [category]/[country]/[language] must resolve to something real, or
     *  there's nothing to fetch a playlist by — [channelName] alone can't (see class kdoc).
     *  An unrecognized (but non-null) [category]/[country]/[language] fails the same way a
     *  missing one used to — never silently dropped, same contract [ArchiveOrgConnector.search]
     *  documents. */
    suspend fun search(category: String?, country: String?, language: String?, channelName: String?, mediaType: String): IptvChannel? {
        val categoryId = category?.let { cat ->
            cat.lowercase().takeIf { it in IPTV_CATEGORIES } ?: run {
                Log.w(TAG, "Unrecognized category \"$cat\"")
                return null
            }
        }
        val countryCode = country?.let { c ->
            IPTV_COUNTRIES[c.lowercase()] ?: run {
                Log.w(TAG, "Unrecognized country \"$c\"")
                return null
            }
        }
        val languageCode = language?.let { l ->
            IPTV_LANGUAGES[l.lowercase()] ?: run {
                Log.w(TAG, "Unrecognized language \"$l\"")
                return null
            }
        }
        if (categoryId == null && countryCode == null && languageCode == null) {
            Log.w(TAG, "No category, country, or language given — nothing to fetch a playlist by")
            return null
        }

        val path = when {
            categoryId != null -> "categories/$categoryId.m3u"
            countryCode != null -> "countries/$countryCode.m3u"
            else -> "languages/$languageCode.m3u"
        }
        val allChannels = withContext(Dispatchers.IO) { fetchPlaylist(path) }

        val filtered = allChannels.asSequence()
            .filter { it.streamUrl.startsWith("https://", ignoreCase = true) }
            .filter { categoryId == null || path == "categories/$categoryId.m3u" || it.matchesCategory(categoryId) }
            .filter { countryCode == null || path == "countries/$countryCode.m3u" || it.countryCode.equals(countryCode, ignoreCase = true) }
            .filter { channelName == null || it.name.contains(channelName, ignoreCase = true) }
            .take(SEARCH_LIMIT)
            .toList()

        activeMediaType = mediaType
        lastResults = filtered
        lastIndex = if (filtered.isEmpty()) -1 else 0
        return filtered.firstOrNull()
    }

    private fun fetchPlaylist(path: String): List<IptvChannel> {
        val url = URL("$BASE_URL/$path")
        val connection = url.openConnection() as HttpURLConnection
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                Log.e(TAG, "Playlist fetch failed for $path: HTTP ${connection.responseCode}")
                return emptyList()
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            parseIptvPlaylist(body)
        } catch (e: Exception) {
            Log.e(TAG, "Playlist request failed for $path", e)
            emptyList()
        } finally {
            connection.disconnect()
        }
    }

    suspend fun play(channel: IptvChannel, mediaType: String) {
        val subtitle = channel.groupTitle?.substringBefore(";") ?: "Live TV"
        if (mediaType == "video") {
            pixabayConnector.play(PixabayVideo(label = channel.name, videoUrl = channel.streamUrl, referrer = channel.referrer, userAgent = channel.userAgent))
            // Same "whoever registers active last also owns the end-listener" re-registration
            // ArchiveOrgConnector's own play() documents — see its kdoc. Live streams rarely
            // reach a graceful STATE_ENDED at all (a dead channel/dropped connection raises
            // onPlayerError instead), so the error listener matters at least as much as the
            // ended one here — see NowPlayingRegistry#markErroredIfActive.
            pixabayConnector.setOnPlaybackEndedListener { NowPlayingRegistry.markEndedIfActive(this) }
            pixabayConnector.setOnPlaybackErrorListener { NowPlayingRegistry.markErroredIfActive(this) }
        } else {
            jamendoConnector.play(JamendoTrack(name = channel.name, artistName = subtitle, audioUrl = channel.streamUrl, referrer = channel.referrer, userAgent = channel.userAgent))
            JamendoPlaybackService.setOnPlaybackEndedListener { NowPlayingRegistry.markEndedIfActive(this) }
            JamendoPlaybackService.setOnPlaybackErrorListener { NowPlayingRegistry.markErroredIfActive(this) }
        }
        NowPlayingRegistry.setActive("IPTV", this, title = channel.name, subtitle = subtitle, mediaType = mediaType)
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
        @Volatile private var instance: IptvConnector? = null

        fun get(jamendoConnector: JamendoConnector, pixabayConnector: PixabayConnector): IptvConnector =
            instance ?: synchronized(this) {
                instance ?: IptvConnector(jamendoConnector, pixabayConnector).also { instance = it }
            }
    }
}

private val EXTINF_ATTR_REGEX = Regex("""([\w-]+)="([^"]*)"""")
private val EXTVLCOPT_REGEX = Regex("""(?i)^#EXTVLCOPT:\s*([\w-]+)\s*=\s*(.*)$""")
private val TVG_ID_COUNTRY_SUFFIX_REGEX = Regex("""\.([A-Za-z]{2})@""")

/**
 * Pure, JVM-testable M3U8 parser — no network. Real iptv-org playlist shape (confirmed live
 * this session against `categories/music.m3u`/`languages/tam.m3u`/`countries/in.m3u`):
 * ```
 * #EXTM3U
 * #EXTINF:-1 tvg-id="Bharat24.in@SD" tvg-logo="..." group-title="News",Bharat 24 (576p)
 * #EXTVLCOPT:http-referrer=https://cdn.example.com/embed.html
 * #EXTVLCOPT:http-user-agent=Mozilla/5.0 ...
 * https://cdn.example.com/bharat24/index.m3u8
 * ```
 * `http-referrer`/`http-user-agent` may instead appear as inline `#EXTINF` attributes on some
 * entries — both forms are real and handled (`#EXTVLCOPT`, when present, wins, since it's the
 * more specific per-entry override in files that carry both). A stream URL line with no
 * preceding `#EXTINF` (malformed input) is dropped rather than guessed at.
 */
fun parseIptvPlaylist(m3uText: String): List<IptvChannel> {
    var pendingAttrs: Map<String, String>? = null
    var pendingName: String? = null
    var pendingReferrer: String? = null
    var pendingUserAgent: String? = null
    val channels = mutableListOf<IptvChannel>()

    for (rawLine in m3uText.lineSequence()) {
        val line = rawLine.trim()
        when {
            line.startsWith("#EXTINF:") -> {
                val attrs = EXTINF_ATTR_REGEX.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                pendingAttrs = attrs
                pendingName = line.substringAfterLast(",", missingDelimiterValue = "").trim().ifBlank { null }
                pendingReferrer = attrs["http-referrer"]
                pendingUserAgent = attrs["http-user-agent"]
            }
            line.startsWith("#EXTVLCOPT:") -> {
                EXTVLCOPT_REGEX.find(line)?.let { match ->
                    val value = match.groupValues[2].trim().ifBlank { null } ?: return@let
                    when (match.groupValues[1].lowercase()) {
                        "http-referrer" -> pendingReferrer = value
                        "http-user-agent" -> pendingUserAgent = value
                    }
                }
            }
            line.startsWith("#") || line.isBlank() -> { /* other directives/comments — ignored */ }
            else -> {
                val attrs = pendingAttrs
                val name = pendingName
                if (attrs != null && name != null) {
                    val tvgId = attrs["tvg-id"]
                    channels += IptvChannel(
                        name = name,
                        streamUrl = line,
                        groupTitle = attrs["group-title"],
                        countryCode = tvgId?.let { TVG_ID_COUNTRY_SUFFIX_REGEX.find(it)?.groupValues?.get(1)?.lowercase() },
                        referrer = pendingReferrer,
                        userAgent = pendingUserAgent,
                    )
                }
                pendingAttrs = null
                pendingName = null
                pendingReferrer = null
                pendingUserAgent = null
            }
        }
    }
    return channels
}
