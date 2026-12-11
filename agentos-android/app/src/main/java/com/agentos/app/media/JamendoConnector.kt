package com.agentos.app.media

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.agentos.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

private const val TAG = "JamendoConnector"
private const val MOOD_LIMIT = 20
private const val SEARCH_LIMIT = 5

/** [referrer]/[userAgent] are only ever non-null for IPTV playback (see [IptvConnector]) — a
 *  real, non-trivial fraction of iptv-org's own catalog needs a specific Referer/User-Agent to
 *  be accepted by the origin server at all (`#EXTVLCOPT:http-referrer=`/`http-user-agent=`
 *  lines, confirmed live this session); Jamendo's own tracks never carry either. */
data class JamendoTrack(val name: String, val artistName: String, val audioUrl: String, val referrer: String? = null, val userAgent: String? = null)

/**
 * Jamendo's catalog is Creative Commons / DRM-free, unlike Spotify's — so playback
 * here is genuinely native (JamendoPlaybackService, no other app involved at all),
 * and there's no OAuth round-trip: a client_id is all the read-only catalog needs.
 *
 * Implements [NativeMediaControl] — [pause]/[resume]/[stop] delegate to
 * [JamendoPlaybackService]'s companion (there's only ever one live instance); [skip] plays
 * the next candidate from the *same* search rather than a real playlist/queue (Jamendo's API
 * has no such concept here) — [searchTrack] fetches [SEARCH_LIMIT] results up front
 * specifically so a later skip has something real to advance to, not just the first result
 * over and over.
 */
class JamendoConnector(private val appContext: Context) : NativeMediaControl {
    private var lastResults: List<JamendoTrack> = emptyList()
    private var lastIndex: Int = -1

    suspend fun searchTrack(query: String): JamendoTrack? {
        if (BuildConfig.JAMENDO_CLIENT_ID.isBlank()) {
            Log.w(TAG, "No JAMENDO_CLIENT_ID configured (see local.properties) — can't search")
            return null
        }
        val results = withContext(Dispatchers.IO) { searchTracks(query) }
        lastResults = results
        lastIndex = 0
        return results.firstOrNull()
    }

    val isConfigured: Boolean get() = BuildConfig.JAMENDO_CLIENT_ID.isNotBlank()

    /**
     * Mood/tempo search (health compound demo: workout → music): tracks tagged with any of
     * [tags] within Jamendo's [speeds] buckets, popular this month, shuffled so repeat workouts
     * don't always open with the same song. Keeps the list for [skip].
     */
    suspend fun searchByMood(tags: List<String>, speeds: List<String>): JamendoTrack? {
        if (!isConfigured) return null
        val query = "&fuzzytags=" + URLEncoder.encode(tags.joinToString(" "), "UTF-8") +
            "&speed=" + URLEncoder.encode(speeds.joinToString(" "), "UTF-8") +
            "&order=popularity_month&audioformat=mp32&limit=$MOOD_LIMIT"
        val results = withContext(Dispatchers.IO) { fetch(query) }.shuffled()
        lastResults = results
        lastIndex = 0
        return results.firstOrNull()
    }

    /**
     * Free-text search for requests the archive.org genres can't serve. Only tracks whose own
     * name/artist/album/tags contain every requested word are kept (core MusicQuery) — Jamendo's
     * loose matching would otherwise answer "michael jackson" with Michael Ellis.
     */
    suspend fun searchText(cleanedQuery: String): JamendoTrack? {
        if (!isConfigured || cleanedQuery.isBlank()) return null
        val body = withContext(Dispatchers.IO) {
            fetchRaw("&search=" + URLEncoder.encode(cleanedQuery, "UTF-8") + "&include=musicinfo&order=popularity_total&audioformat=mp32&limit=$MOOD_LIMIT")
        } ?: return null
        val items = JSONObject(body).optJSONArray("results") ?: return null
        val results = (0 until items.length()).mapNotNull { i ->
            val item = items.getJSONObject(i)
            val audio = item.optString("audio").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val info = item.optJSONObject("musicinfo")?.optJSONObject("tags")
            val tags = listOf("genres", "vartags", "instruments").flatMap { k ->
                info?.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            }
            val name = unescapeHtml(item.optString("name", "Unknown track"))
            val artist = unescapeHtml(item.optString("artist_name", "Unknown artist"))
            if (!com.agentos.core.media.MusicQuery.matches(cleanedQuery, name, artist, unescapeHtml(item.optString("album_name")), tags)) return@mapNotNull null
            JamendoTrack(name = name, artistName = artist, audioUrl = audio)
        }
        lastResults = results
        lastIndex = 0
        return results.firstOrNull()
    }

    private fun fetchRaw(queryParams: String): String? {
        val url = URL("https://api.jamendo.com/v3.0/tracks/?client_id=${BuildConfig.JAMENDO_CLIENT_ID}&format=json$queryParams")
        val connection = url.openConnection() as HttpURLConnection
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) { Log.e(TAG, "Search failed: HTTP ${connection.responseCode}"); null }
            else connection.inputStream.bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            Log.e(TAG, "Search request failed", e); null
        } finally {
            connection.disconnect()
        }
    }

    private fun searchTracks(query: String): List<JamendoTrack> =
        fetch("&limit=$SEARCH_LIMIT&namesearch=" + URLEncoder.encode(query, "UTF-8"))

    private fun fetch(queryParams: String): List<JamendoTrack> {
        val url = URL("https://api.jamendo.com/v3.0/tracks/?client_id=${BuildConfig.JAMENDO_CLIENT_ID}&format=json$queryParams")
        val connection = url.openConnection() as HttpURLConnection
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                Log.e(TAG, "Search failed: HTTP ${connection.responseCode}")
                return emptyList()
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            // Jamendo reports a bad client_id as HTTP 200 with headers.status = "failed".
            JSONObject(body).optJSONObject("headers")?.takeIf { it.optString("status") == "failed" }
                ?.let { Log.e(TAG, "Jamendo API error: ${it.optString("error_message")}") }
            parseJamendoTracks(body)
        } catch (e: Exception) {
            Log.e(TAG, "Search request failed", e)
            emptyList()
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Fire-and-forget, same as SpotifyConnector#playQuery — starts the foreground
     * service and returns without awaiting playback actually starting.
     *
     * Only goes through [ContextCompat.startForegroundService] when the service isn't already
     * running: a second `startForegroundService()` call to an instance that's already in the
     * foreground state (e.g. [skip] replaying with the next candidate) starts a fresh "must
     * call Service.startForeground() within 5s" timer that MediaSessionService's own internal
     * notification machinery doesn't necessarily satisfy again — see
     * [JamendoPlaybackService.isActive]. A plain [android.content.Context.startService] still
     * reaches the live instance's `onStartCommand` with the new track, no re-elevation needed.
     */
    fun play(track: JamendoTrack) {
        val intent = Intent(appContext, JamendoPlaybackService::class.java).apply {
            putExtra(JamendoPlaybackService.EXTRA_AUDIO_URL, track.audioUrl)
            putExtra(JamendoPlaybackService.EXTRA_TITLE, track.name)
            putExtra(JamendoPlaybackService.EXTRA_ARTIST, track.artistName)
            track.referrer?.let { putExtra(JamendoPlaybackService.EXTRA_REFERRER, it) }
            track.userAgent?.let { putExtra(JamendoPlaybackService.EXTRA_USER_AGENT, it) }
        }
        if (JamendoPlaybackService.isActive()) {
            appContext.startService(intent)
        } else {
            ContextCompat.startForegroundService(appContext, intent)
        }
        // Registered fresh on every play() — see JamendoPlaybackService's kdoc on the
        // listener slot for why "last one to register wins" is correct here, not racy.
        // markEndedIfActive, not clearIfActive: a naturally-finished track should leave the
        // mini player up (showing "ended") until the user closes it — see
        // NowPlayingRegistry#markEndedIfActive.
        JamendoPlaybackService.setOnPlaybackEndedListener { NowPlayingRegistry.markEndedIfActive(this) }
        JamendoPlaybackService.setOnPlaybackErrorListener { NowPlayingRegistry.markErroredIfActive(this) }
        NowPlayingRegistry.setActive("Jamendo", this, title = track.name, subtitle = track.artistName, mediaType = "music")
    }

    override suspend fun pause(): Boolean = JamendoPlaybackService.pauseActive()
    override suspend fun resume(): Boolean = JamendoPlaybackService.resumeActive()

    override suspend fun stop(): Boolean {
        val stopped = JamendoPlaybackService.stopActive()
        NowPlayingRegistry.clearIfActive(this)
        return stopped
    }

    override suspend fun skip(): Boolean {
        val next = lastResults.getOrNull(lastIndex + 1) ?: return false
        lastIndex++
        play(next)
        return true
    }

    companion object {
        @Volatile private var instance: JamendoConnector? = null

        fun get(appContext: Context): JamendoConnector =
            instance ?: synchronized(this) {
                instance ?: JamendoConnector(appContext.applicationContext).also { instance = it }
            }
    }
}

fun parseJamendoTracks(searchResponseJson: String): List<JamendoTrack> {
    val items = JSONObject(searchResponseJson).optJSONArray("results") ?: return emptyList()
    val results = mutableListOf<JamendoTrack>()
    for (i in 0 until items.length()) {
        val item = items.getJSONObject(i)
        val audioUrl = item.optString("audio").takeIf { it.isNotBlank() } ?: continue
        results += JamendoTrack(
            name = unescapeHtml(item.optString("name", "Unknown track")),
            artistName = unescapeHtml(item.optString("artist_name", "Unknown artist")),
            audioUrl = audioUrl,
        )
    }
    return results
}

/** Jamendo HTML-escapes names ("Pop &amp; Deep House"). */
internal fun unescapeHtml(s: String): String =
    s.replace("&quot;", "\"").replace("&#039;", "'").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

/** Kept for JVM test compatibility with existing call sites (SpotifyConnectorTest-style
 *  pure-parsing tests) — same result [parseJamendoTracks] itself returns, first item only. */
fun parseFirstJamendoTrack(searchResponseJson: String): JamendoTrack? = parseJamendoTracks(searchResponseJson).firstOrNull()
