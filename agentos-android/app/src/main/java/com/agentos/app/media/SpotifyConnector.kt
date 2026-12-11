package com.agentos.app.media

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.agentos.app.BuildConfig
import com.spotify.sdk.android.auth.AuthorizationClient
import com.spotify.sdk.android.auth.AuthorizationRequest
import com.spotify.sdk.android.auth.AuthorizationResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

private const val TAG = "SpotifyConnector"
private const val REDIRECT_URI = "agentos://spotify-callback"
const val SPOTIFY_AUTH_REQUEST_CODE = 0x5707

/**
 * Real Spotify connector — the one external connector `docs/ARCHITECTURE.md`'s trimmed
 * Prototype scope calls for. Two genuinely separate Spotify auth surfaces, both real:
 * - App Remote SDK ([connect]/[playUri]/[canPlayOnDemand]): playback control, own
 *   in-app login (`showAuthView`).
 * - `com.spotify.android:auth` ([launchWebApiLogin]/[onAuthResult]): a real browser-based
 *   OAuth flow (Custom Tabs) producing a bearer token for the Web API, needed because
 *   App Remote can only play an *exact* URI — it has no free-text search of its own.
 * [searchAndPlay] is the fully-automatic path once a token exists; [playQuery] (Spotify's
 * own `spotify:search:<query>` intent) is the graceful, already-working fallback when it
 * doesn't — see that function's own doc for why that's a real capability, not a stub.
 *
 * Implements [NativeMediaControl] using the same live [appRemote] connection [searchAndPlay]
 * already holds — [pause]/[resume]/[skip] are real `playerApi` calls, honest about the one
 * real constraint: the [playQuery] hand-off path (Spotify not installed, or no Web API token)
 * never has an App Remote session to control, so those return false rather than pretend.
 *
 * The App Remote calls live in [SpotifyAppRemoteBridge]: the real one when the App Remote
 * SDK AAR is in app/libs/, otherwise a stub that reports no connection, so [searchAndPlay]
 * returns false and callers fall back to [playQuery].
 */
class SpotifyConnector(private val appContext: Context) : NativeMediaControl {
    private val appRemote = SpotifyAppRemoteBridge(appContext)
    private var webApiToken: String? = null
    private var tokenExpiresAtMillis: Long = 0L

    /** True once real App Remote credentials exist and the Spotify app grants the connection. */
    suspend fun connect(): Boolean = appRemote.connect(BuildConfig.SPOTIFY_CLIENT_ID, REDIRECT_URI)

    fun disconnect() = appRemote.disconnect()

    /** Real on-demand-playback capability check — the future auto-detection hook (see class doc). */
    suspend fun canPlayOnDemand(): Boolean? = appRemote.canPlayOnDemand()

    /** Plays an exact Spotify URI via the live App Remote connection. */
    suspend fun playUri(uri: String): Boolean {
        val played = appRemote.play(uri)
        // No real track title/artist available at this call site (playUri only ever receives
        // a bare URI) — Spotify already has its own full player UI in the real Spotify app,
        // so a plain, honest placeholder here (not fabricated song info) is enough for the
        // mini-player to at least show *something* is active and controllable.
        if (played) NowPlayingRegistry.setActive("Spotify", this, title = "Spotify", subtitle = "Playing", mediaType = "music")
        return played
    }

    override suspend fun pause(): Boolean = appRemote.pause()
    override suspend fun resume(): Boolean = appRemote.resume()
    override suspend fun skip(): Boolean = appRemote.skipNext()

    /** No real hard-stop in App Remote's player API (only pause/resume) — the closest
     *  honest equivalent is pausing and releasing this connector's own claim on
     *  [NowPlayingRegistry], not [disconnect] (that would drop the whole App Remote session,
     *  requiring a fresh reconnect next time — too drastic for a routine "stop the music"). */
    override suspend fun stop(): Boolean {
        val paused = pause()
        NowPlayingRegistry.clearIfActive(this)
        return paused
    }

    /** Hands a free-text query to Spotify's own search UI — see class doc for why.
     *  Returns false (doesn't throw) if the Spotify app isn't installed — a real,
     *  expected condition on a fresh device/emulator, not a bug. */
    fun playQuery(query: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:$query"))
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            appContext.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            Log.e(TAG, "Spotify app isn't installed", e)
            false
        }
    }

    /** True while a real Web API token from [onAuthResult] hasn't yet expired. */
    fun hasValidWebApiToken(): Boolean = webApiToken != null && System.currentTimeMillis() < tokenExpiresAtMillis

    /** Opens Spotify's real login page (Custom Tabs) — must be called with a live Activity,
     *  since the response only comes back via that Activity's onActivityResult. No-ops with
     *  a log warning if no Client ID has been configured (see root build.gradle.kts). */
    fun launchWebApiLogin(activity: Activity) {
        if (BuildConfig.SPOTIFY_CLIENT_ID.isBlank()) {
            Log.w(TAG, "No SPOTIFY_CLIENT_ID configured (see local.properties) — can't log in")
            return
        }
        val request = AuthorizationRequest.Builder(BuildConfig.SPOTIFY_CLIENT_ID, AuthorizationResponse.Type.TOKEN, REDIRECT_URI)
            .setShowDialog(false)
            .setScopes(emptyArray())
            .build()
        AuthorizationClient.openLoginActivity(activity, SPOTIFY_AUTH_REQUEST_CODE, request)
    }

    /** Called from MainActivity.onActivityResult — the only way this library's browser-based
     *  flow reports back. Ignores anything that isn't our own request code. */
    fun onAuthResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != SPOTIFY_AUTH_REQUEST_CODE) return
        val response = AuthorizationClient.getResponse(resultCode, data)
        if (response.type == AuthorizationResponse.Type.TOKEN && !response.accessToken.isNullOrBlank()) {
            webApiToken = response.accessToken
            tokenExpiresAtMillis = System.currentTimeMillis() + response.expiresIn * 1000L
            Log.i(TAG, "Spotify Web API token acquired, expires in ${response.expiresIn}s")
        } else {
            Log.w(TAG, "Spotify login did not return a token: ${response.error}")
        }
    }

    /** The fully-automatic path: real Web API search for [query], then real App Remote
     *  playback of the first match. Returns false on any failure (no token, connect
     *  failed, no results, play failed) — callers should fall back to [playQuery]. */
    suspend fun searchAndPlay(query: String): Boolean {
        val token = webApiToken ?: return false
        if (!appRemote.isAvailable) return false
        if (!appRemote.isConnected && !connect()) return false
        val uri = withContext(Dispatchers.IO) { searchFirstTrackUri(token, query) } ?: return false
        return playUri(uri)
    }

    private fun searchFirstTrackUri(token: String, query: String): String? {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = URL("https://api.spotify.com/v1/search?q=$encoded&type=track&limit=1")
        val connection = url.openConnection() as HttpURLConnection
        return try {
            connection.setRequestProperty("Authorization", "Bearer $token")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                Log.e(TAG, "Search failed: HTTP ${connection.responseCode}")
                return null
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            parseFirstTrackUri(body)
        } catch (e: Exception) {
            Log.e(TAG, "Search request failed", e)
            null
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        // One instance per process — MainActivity.onActivityResult and the instance
        // NativeToolRegistry wires into PlayMediaExecutor must be the *same* object,
        // or a real token would have nowhere useful to land. Same pattern as
        // AgentDatabase/MiniLmEmbedder.
        @Volatile private var instance: SpotifyConnector? = null

        fun get(appContext: Context): SpotifyConnector =
            instance ?: synchronized(this) {
                instance ?: SpotifyConnector(appContext.applicationContext).also { instance = it }
            }
    }
}

/** Pure JSON parsing, no Android/network dependency — extracted for JVM testability
 *  (see SpotifyConnectorTest), same pattern as VectorCodec's pure functions. */
fun parseFirstTrackUri(searchResponseJson: String): String? {
    val items = JSONObject(searchResponseJson).optJSONObject("tracks")?.optJSONArray("items") ?: return null
    if (items.length() == 0) return null
    return items.getJSONObject(0).optString("uri").takeIf { it.isNotBlank() }
}
