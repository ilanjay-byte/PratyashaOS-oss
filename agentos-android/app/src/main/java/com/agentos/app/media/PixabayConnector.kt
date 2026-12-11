package com.agentos.app.media

import android.content.Context
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.agentos.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

private const val TAG = "PixabayConnector"
private const val SEARCH_LIMIT = 5
private const val DEFAULT_USER_AGENT = "AgentOS/1.0 (Android; +https://github.com/iptv-org/iptv)"

/** [referrer]/[userAgent] are only ever non-null for IPTV playback (see [IptvConnector]'s own
 *  kdoc) — Pixabay's own videos never carry either. */
data class PixabayVideo(val label: String, val videoUrl: String, val referrer: String? = null, val userAgent: String? = null)

/**
 * Pixabay's catalog is royalty-free stock footage, DRM-free like Jamendo's — so
 * playback is genuinely native, no other app involved. The ExoPlayer instance lives here
 * (not in VideoPlayerOverlay, which used to create its own per-composition) specifically so
 * it survives recomposition and is controllable from outside the UI layer — real pause/
 * resume/stop needs a player that outlives a single Composable's lifecycle.
 * [VideoPlayerOverlay] just attaches a `PlayerView` to [player]; it never creates one.
 *
 * Implements [NativeMediaControl] for the same reason [JamendoConnector] does — [skip] plays
 * the next candidate from the *same* search (Pixabay has no real playlist concept either),
 * so [searchVideo] fetches [SEARCH_LIMIT] results up front for skip to have something real to
 * advance to.
 */
class PixabayConnector(private val appContext: Context) : NativeMediaControl {
    private val _nowPlaying = MutableStateFlow<PixabayVideo?>(null)
    val nowPlaying: StateFlow<PixabayVideo?> = _nowPlaying.asStateFlow()

    // True once the current video has reached Player.STATE_ENDED but the user hasn't closed
    // the overlay yet — VideoPlayerOverlay reads this to show a "Finished" state instead of
    // dead play/pause/skip controls. Reset on every new play(). See stop()/onClose wiring in
    // AgentOSScreen for the only thing that actually clears [_nowPlaying] once this is true.
    private val _ended = MutableStateFlow(false)
    val ended: StateFlow<Boolean> = _ended.asStateFlow()

    // Same idea as [_ended], for a genuine playback failure (onPlayerError — a dead link,
    // geo-block, or dropped connection) rather than a graceful end. Real gap this closes: a
    // live stream (see IptvConnector) rarely reaches STATE_ENDED at all, so without this
    // VideoPlayerOverlay would keep showing a frozen frame with no indication anything went
    // wrong. Distinct StateFlow from [_ended] (not reused) so the overlay can say something
    // different for the two — see VideoPlayerOverlay. Reset on every new play(), same as
    // [_ended].
    private val _errored = MutableStateFlow(false)
    val errored: StateFlow<Boolean> = _errored.asStateFlow()

    /** Created lazily on first [play] — a real player any attached PlayerView can render,
     *  not recreated per video (reused across skip/replace). */
    var player: ExoPlayer? = null
        private set

    // Same shared, lazily-read-per-request factory JamendoPlaybackService uses for the exact
    // same reason — see its kdoc on this field.
    private val httpDataSourceFactory = DefaultHttpDataSource.Factory()

    private var lastResults: List<PixabayVideo> = emptyList()
    private var lastIndex: Int = -1

    /** Whoever most recently called [play] — this connector itself, or `ArchiveOrgConnector`
     *  (video path) — re-registers this right after its own
     *  [com.agentos.app.media.NowPlayingRegistry.setActive] call, mirroring
     *  [JamendoPlaybackService]'s own listener slot for the exact same reason: whichever
     *  connector is *actually* the currently-registered active control is the one that
     *  should be cleared when the video ends naturally, not whichever one started it. Real
     *  hardware gap found 2026-08-21 while adding the mini-player bar — see
     *  AGENTOS_FEATURE_BACKLOG.md. */
    private var onPlaybackEndedListener: (() -> Unit)? = null

    fun setOnPlaybackEndedListener(listener: () -> Unit) {
        onPlaybackEndedListener = listener
    }

    /** Same "last one to register wins, in lockstep with the active control" slot as
     *  [onPlaybackEndedListener], for a real playback failure instead of a graceful end. */
    private var onPlaybackErrorListener: (() -> Unit)? = null

    fun setOnPlaybackErrorListener(listener: () -> Unit) {
        onPlaybackErrorListener = listener
    }

    suspend fun searchVideo(query: String): PixabayVideo? {
        if (BuildConfig.PIXABAY_API_KEY.isBlank()) {
            Log.w(TAG, "No PIXABAY_API_KEY configured (see local.properties) — can't search")
            return null
        }
        val results = withContext(Dispatchers.IO) { searchVideos(query) }
        lastResults = results
        lastIndex = 0
        return results.firstOrNull()
    }

    private fun searchVideos(query: String): List<PixabayVideo> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = URL(
            "https://pixabay.com/api/videos/?key=${BuildConfig.PIXABAY_API_KEY}" +
                "&q=$encoded&per_page=$SEARCH_LIMIT",
        )
        val connection = url.openConnection() as HttpURLConnection
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                Log.e(TAG, "Search failed: HTTP ${connection.responseCode}")
                return emptyList()
            }
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            parsePixabayVideos(body)
        } catch (e: Exception) {
            Log.e(TAG, "Search request failed", e)
            emptyList()
        } finally {
            connection.disconnect()
        }
    }

    // ExoPlayer.Builder().build() must run on a thread with a Looper (the thread it's built on
    // becomes its "application thread" — every later call is checked against that same
    // thread), so every touch of [player] hops to Dispatchers.Main first — confirmed on real
    // hardware 2026-08-21: calling play() from a background coroutine dispatcher (the shape
    // ArchiveOrgConnector's classify->plan->execute path actually uses, unlike the original
    // UI-button call sites this connector was first written for) threw immediately with
    // "Player is accessed on the wrong thread." play() is suspend for the same reason
    // JamendoPlaybackService's pause/resume/stop became suspend.
    suspend fun play(video: PixabayVideo) = withContext(Dispatchers.Main) {
        // Reset on every play, not just set when present — a plain (non-IPTV) video after an
        // IPTV one must not inherit the previous video's Referer/User-Agent. See
        // JamendoPlaybackService's identical fields for why updating the shared factory here,
        // rather than only at construction, is correct.
        httpDataSourceFactory.setUserAgent(video.userAgent ?: DEFAULT_USER_AGENT)
        httpDataSourceFactory.setDefaultRequestProperties(video.referrer?.let { mapOf("Referer" to it) } ?: emptyMap())
        val exoPlayer = player ?: ExoPlayer.Builder(appContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(appContext, httpDataSourceFactory)))
            .build().also { newPlayer ->
                player = newPlayer
                newPlayer.addListener(
                    object : Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState == Player.STATE_ENDED) {
                                // Deliberately does NOT release the player or null
                                // _nowPlaying — that used to make VideoPlayerOverlay vanish
                                // the instant a video ended, defeating the point of a
                                // persistent player (real hardware gap found 2026-08-24, see
                                // AGENTOS_FEATURE_BACKLOG.md). The overlay now stays mounted
                                // (showing a "Finished" state via [ended]) until the user
                                // taps its close button, which calls the real stop() below —
                                // the only path that now tears this down.
                                onPlaybackEndedListener?.invoke()
                                _ended.value = true
                            }
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            // Real gap this closes: a live stream (see IptvConnector) rarely
                            // reaches STATE_ENDED at all — a dead link/dropped connection
                            // raises this instead, which nothing previously listened for,
                            // leaving the overlay showing a frozen frame with isPlaying=true.
                            // Deliberately does NOT release the player either — same "stays
                            // up until the user closes it" reasoning as STATE_ENDED above,
                            // just a different displayed state ([_errored], not [_ended]).
                            Log.e(TAG, "Playback error", error)
                            onPlaybackErrorListener?.invoke()
                            _errored.value = true
                        }
                    },
            )
        }
        exoPlayer.setMediaItem(MediaItem.fromUri(video.videoUrl))
        exoPlayer.prepare()
        exoPlayer.play()
        _nowPlaying.value = video
        _ended.value = false
        _errored.value = false
        // Registered fresh on every play() — see this connector's own onPlaybackEndedListener
        // kdoc for why "last one to register wins" is correct here, not racy. markEndedIfActive,
        // not clearIfActive — see NowPlayingRegistry#markEndedIfActive.
        onPlaybackEndedListener = { NowPlayingRegistry.markEndedIfActive(this@PixabayConnector) }
        onPlaybackErrorListener = { NowPlayingRegistry.markErroredIfActive(this@PixabayConnector) }
        NowPlayingRegistry.setActive("Pixabay", this@PixabayConnector, title = video.label, subtitle = "Video", mediaType = "video")
    }

    // Both guard against an already-ended OR errored player — once STATE_ENDED, ExoPlayer.
    // play() doesn't meaningfully "resume" anything (it stays ended until a seek back to 0,
    // which nothing here offers); an errored player is the same story (onPlayerError doesn't
    // move it to STATE_ENDED, it drops to STATE_IDLE — checked via [_errored] instead of a
    // playbackState comparison, since IDLE is also the player's legitimate pre-prepare()
    // state). Either way, honestly report false rather than let the UI think the video
    // resumed/paused something that isn't really playing.
    override suspend fun pause(): Boolean = withContext(Dispatchers.Main) {
        player?.takeIf { it.playbackState != Player.STATE_ENDED && !_errored.value }?.let { it.pause(); true } ?: false
    }
    override suspend fun resume(): Boolean = withContext(Dispatchers.Main) {
        player?.takeIf { it.playbackState != Player.STATE_ENDED && !_errored.value }?.let { it.play(); true } ?: false
    }

    // The only path that actually tears the player/overlay down now — called both while
    // genuinely still playing (explicit voice/UI "stop") and after a natural end (the
    // overlay's own close button, since ended playback deliberately isn't auto-cleared any
    // more, see the STATE_ENDED listener above).
    override suspend fun stop(): Boolean {
        val wasPlaying = withContext(Dispatchers.Main) {
            val hadPlayer = player != null
            player?.release()
            player = null
            hadPlayer
        }
        _nowPlaying.value = null
        _ended.value = false
        _errored.value = false
        NowPlayingRegistry.clearIfActive(this)
        return wasPlaying
    }

    override suspend fun skip(): Boolean {
        if (player?.playbackState == Player.STATE_ENDED) return false
        val next = lastResults.getOrNull(lastIndex + 1) ?: return false
        lastIndex++
        play(next)
        return true
    }

    companion object {
        @Volatile private var instance: PixabayConnector? = null

        fun get(appContext: Context): PixabayConnector =
            instance ?: synchronized(this) {
                instance ?: PixabayConnector(appContext.applicationContext).also { instance = it }
            }
    }
}

fun parsePixabayVideos(searchResponseJson: String): List<PixabayVideo> {
    val hits = JSONObject(searchResponseJson).optJSONArray("hits") ?: return emptyList()
    val results = mutableListOf<PixabayVideo>()
    for (i in 0 until hits.length()) {
        val hit = hits.getJSONObject(i)
        val videoUrl = hit.optJSONObject("videos")
            ?.optJSONObject("medium")
            ?.optString("url")
            ?.takeIf { it.isNotBlank() }
            ?: continue
        results += PixabayVideo(
            label = hit.optString("tags", "video").substringBefore(","),
            videoUrl = videoUrl,
        )
    }
    return results
}

/** Kept for JVM test compatibility with existing call sites — same result
 *  [parsePixabayVideos] itself returns, first item only. */
fun parseFirstPixabayVideo(searchResponseJson: String): PixabayVideo? = parsePixabayVideos(searchResponseJson).firstOrNull()
