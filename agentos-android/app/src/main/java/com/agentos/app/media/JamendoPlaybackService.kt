package com.agentos.app.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val TAG = "JamendoPlaybackService"

/**
 * Real native audio playback — a single ExoPlayer wrapped in a MediaSession, which is what
 * lets MediaSessionService auto-generate the system foreground notification (title/artist/
 * play-pause) once playback actually starts. Unlike Spotify, nothing here ever hands off to
 * another app: AgentOS stays the foreground app for the whole track. Despite the name, nothing
 * here is Jamendo-specific — it just plays whatever audio URL it's given — so
 * ArchiveOrgConnector reuses it as-is for archive.org audio, not a second service.
 *
 * Exposes real transport control (see [pause]/[resume]/[stop]) via a companion reference to
 * whichever instance is currently live — MediaSessionService runs as a singleton per app, so
 * there's only ever at most one to control. [JamendoConnector]/`ArchiveOrgConnector` delegate
 * their own [com.agentos.app.media.NativeMediaControl] implementation to these.
 */
class JamendoPlaybackService : MediaSessionService() {
    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null

    // Shared across every play() in this service's lifetime, not rebuilt per track: a
    // DefaultHttpDataSource.Factory reads its current fields lazily, once per
    // createDataSource() call (i.e. once per real network connection ExoPlayer opens), so
    // updating [setUserAgent]/[setDefaultRequestProperties] right before each setMediaItem()+
    // prepare() (see onStartCommand) takes effect for that specific track without needing a
    // new ExoPlayer instance — real IPTV streams (see IptvConnector) are a meaningful fraction
    // of what needs this; plain Jamendo/archive.org tracks just get an empty properties map.
    private val httpDataSourceFactory = DefaultHttpDataSource.Factory()

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, httpDataSourceFactory)))
            .build()
        exoPlayer.addListener(
            object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) {
                        // Without this, NowPlayingRegistry (and the mini-player bar it feeds)
                        // would linger showing a track that's actually finished, with
                        // pause/skip/stop buttons that silently no-op — a real gap only
                        // exposed once the mini player existed to display it. See
                        // [onPlaybackEndedListener]'s own kdoc for why it's registered per
                        // play() call, not once, and stopSelf() below (unchanged) still
                        // tears down the foreground notification/session for the same
                        // single-track-turn reason it always did.
                        onPlaybackEndedListener?.invoke()
                        stopSelf()
                    }
                }

                // A queue of the user's own songs (LocalMusicPlayer) moving to its next track,
                // on its own or from the notification's next button.
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    val meta = mediaItem?.mediaMetadata ?: return
                    onTrackChangedListener?.invoke(meta.title?.toString().orEmpty(), meta.artist?.toString().orEmpty())
                }

                override fun onPlayerError(error: PlaybackException) {
                    // Real gap this closes: a live stream (see IptvConnector) rarely reaches
                    // STATE_ENDED at all — a dead link/dropped connection raises this instead,
                    // which nothing previously listened for, leaving NowPlayingRegistry (and
                    // the mini-player it feeds) reporting isPlaying=true on a stream that's
                    // actually dead. Same "tear the foreground service down, the listener
                    // marks the UI honestly instead of hiding it" shape as the STATE_ENDED
                    // branch above — errored, not ended, so the UI says something different
                    // (see NowPlayingBar).
                    Log.e(TAG, "Playback error", error)
                    onPlaybackErrorListener?.invoke()
                    stopSelf()
                }
            },
        )
        player = exoPlayer
        mediaSession = MediaSession.Builder(this, exoPlayer).build()
        instance = this
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Must post a real foreground notification synchronously, before any slow work —
        // confirmed on real hardware 2026-08-21: relying on MediaSessionService's own
        // internal, playback-state-driven notification to call startForeground() missed
        // Android's 5-second window when the requested archive.org audio URL took longer than
        // that to start buffering, crashing with ForegroundServiceDidNotStartInTimeException.
        // A placeholder posted immediately satisfies the deadline regardless of network
        // speed; a later startForeground() call (MediaSessionService's own, once playback
        // actually starts) just replaces this notification with the real title/artist/
        // play-pause one — repeat calls don't re-trigger the 5-second requirement, only the
        // very first one after startForegroundService() does.
        startForeground(NOTIFICATION_ID, buildPlaceholderNotification())
        val queue = intent?.getStringArrayListExtra(EXTRA_QUEUE_URIS)
        if (queue != null && queue.isNotEmpty()) {
            // Songs stored on the phone: content:// URIs, which DefaultDataSource reads directly.
            val titles = intent.getStringArrayListExtra(EXTRA_QUEUE_TITLES).orEmpty()
            val artists = intent.getStringArrayListExtra(EXTRA_QUEUE_ARTISTS).orEmpty()
            val items = queue.mapIndexed { i, uri ->
                MediaItem.Builder()
                    .setUri(uri)
                    .setMediaMetadata(MediaMetadata.Builder().setTitle(titles.getOrNull(i)).setArtist(artists.getOrNull(i)).build())
                    .build()
            }
            player?.setMediaItems(items)
            player?.prepare()
            player?.play()
            return START_NOT_STICKY
        }
        // Anything else is a single streamed track: a queue's track-change listener no longer applies.
        onTrackChangedListener = null
        val audioUrl = intent?.getStringExtra(EXTRA_AUDIO_URL)
        if (audioUrl != null) {
            // Reset on every play, not just set when present — a plain (non-IPTV) track after
            // an IPTV one must not inherit the previous track's Referer/User-Agent.
            httpDataSourceFactory.setUserAgent(intent.getStringExtra(EXTRA_USER_AGENT) ?: DEFAULT_USER_AGENT)
            httpDataSourceFactory.setDefaultRequestProperties(
                intent.getStringExtra(EXTRA_REFERRER)?.let { mapOf("Referer" to it) } ?: emptyMap(),
            )
            val mediaItem = MediaItem.Builder()
                .setUri(audioUrl)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(intent.getStringExtra(EXTRA_TITLE))
                        .setArtist(intent.getStringExtra(EXTRA_ARTIST))
                        .build(),
                )
                .build()
            player?.setMediaItem(mediaItem)
            player?.prepare()
            player?.play()
        }
        return START_NOT_STICKY
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(NOTIFICATION_CHANNEL_ID, "AgentOS media playback", NotificationManager.IMPORTANCE_LOW)
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
    }

    private fun buildPlaceholderNotification(): Notification =
        NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setContentTitle("AgentOS")
            .setContentText("Loading audio…")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .build()

    override fun onDestroy() {
        instance = null
        mediaSession?.run {
            player?.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_AUDIO_URL = "audio_url"
        const val EXTRA_QUEUE_URIS = "queue_uris"
        const val EXTRA_QUEUE_TITLES = "queue_titles"
        const val EXTRA_QUEUE_ARTISTS = "queue_artists"
        const val EXTRA_TITLE = "title"
        const val EXTRA_ARTIST = "artist"
        const val EXTRA_REFERRER = "referrer"
        const val EXTRA_USER_AGENT = "user_agent"
        private const val DEFAULT_USER_AGENT = "AgentOS/1.0 (Android; +https://github.com/iptv-org/iptv)"
        private const val NOTIFICATION_CHANNEL_ID = "agentos_media_playback"
        private const val NOTIFICATION_ID = 421

        @Volatile private var instance: JamendoPlaybackService? = null

        /** Whoever most recently called play() through this service — [JamendoConnector] or
         *  `ArchiveOrgConnector` (audio path) — re-registers this right before/after its own
         *  [com.agentos.app.media.NowPlayingRegistry.setActive] call, so that whichever
         *  connector is *actually* the currently-registered active control is the one that
         *  gets cleared when the current track ends naturally — not whichever one happened
         *  to start the service originally. A single slot is correct, not a bug: only one
         *  connector can be the real active control at a time, and each new play() call
         *  overwrites this along with re-registering itself as active, keeping the two in
         *  lockstep. Real hardware gap found 2026-08-21 while adding the mini-player bar —
         *  see AGENTOS_FEATURE_BACKLOG.md. */
        @Volatile private var onPlaybackEndedListener: (() -> Unit)? = null

        fun setOnPlaybackEndedListener(listener: () -> Unit) {
            onPlaybackEndedListener = listener
        }

        /** Same "last one to register wins, in lockstep with the active control" slot as
         *  [onPlaybackEndedListener] above, for a real playback failure instead of a graceful
         *  end — see [onPlayerError]/[NowPlayingRegistry.markErroredIfActive]. */
        @Volatile private var onPlaybackErrorListener: (() -> Unit)? = null

        fun setOnPlaybackErrorListener(listener: () -> Unit) {
            onPlaybackErrorListener = listener
        }

        /** True while a real instance is live — [JamendoConnector.play] checks this to decide
         *  whether a new playback request can go through a plain [android.content.Context.startService]
         *  instead of [androidx.core.content.ContextCompat.startForegroundService]: calling the
         *  latter again on an already-foreground service starts a fresh "must call
         *  Service.startForeground() within 5s" timer — [onStartCommand]'s own immediate
         *  `startForeground()` call satisfies that timer reliably now, but avoiding the
         *  redundant re-elevation call entirely is still the more correct behavior when the
         *  service is already running (confirmed on real hardware 2026-08-21 — a skip() while
         *  a track was already playing crashed with ForegroundServiceDidNotStartInTimeException
         *  before this existed). */
        @Volatile private var onTrackChangedListener: ((title: String, artist: String) -> Unit)? = null

        fun setOnTrackChangedListener(listener: ((title: String, artist: String) -> Unit)?) {
            onTrackChangedListener = listener
        }

        fun isActive(): Boolean = instance != null

        // ExoPlayer enforces single-thread (the thread it was built on, here onCreate()'s main
        // thread) access and throws IllegalStateException otherwise — confirmed on real hardware
        // 2026-08-21 calling these from a background coroutine dispatcher. suspend + withContext
        // (Main) hops back before touching [player], same fix shape as any other cross-thread
        // Android API; callers (JamendoConnector) already suspend all the way up.
        //
        // [instance] itself is read *inside* withContext(Main), not before it, and briefly
        // polled — a real, separate race found 2026-08-21 while testing natural-playback-end
        // cleanup: startForegroundService()/startService() only *enqueue* the service's
        // onCreate() on the main thread's Looper, they don't run it synchronously. A caller
        // on a background dispatcher (as this debug harness's tests are) that checks
        // [instance] immediately after play() returns, with no other real-world delay in
        // between, can genuinely observe it still null — the main thread just hasn't
        // processed the pending creation yet. In real voice/text usage a later "pause" is a
        // separate user turn, so there's always been enough natural delay to mask this; the
        // poll here makes it correct even without that.
        private suspend fun <T> withLiveInstance(default: T, block: suspend (JamendoPlaybackService) -> T): T = withContext(Dispatchers.Main) {
            var service = instance
            var attempts = 0
            while (service == null && attempts < 20) {
                delay(250L)
                service = instance
                attempts++
            }
            service?.let { block(it) } ?: default
        }

        /** True only if a real instance was actually live to act on. */
        suspend fun pauseActive(): Boolean = withLiveInstance(false) { it.player?.pause(); true }
        suspend fun resumeActive(): Boolean = withLiveInstance(false) { it.player?.play(); true }
        suspend fun stopActive(): Boolean = withLiveInstance(false) { it.stopSelf(); true }
        /** Next track of a queue; false when there isn't one. */
        suspend fun skipToNextActive(): Boolean = withLiveInstance(false) { service ->
            val p = service.player ?: return@withLiveInstance false
            if (!p.hasNextMediaItem()) return@withLiveInstance false
            p.seekToNextMediaItem(); true
        }

        /** Plays forward at [speed]x — lets the debug harness reach a genuine
         *  [Player.STATE_ENDED] within a bounded real-time window instead of waiting out a
         *  full real track, to verify [onPlaybackEndedListener]'s cleanup fires for real
         *  rather than just reading the code. Not otherwise used by any real product flow —
         *  playback here is always a single "play X" turn with no speed control UI. Plays
         *  through genuinely (fast, not simulated) rather than seeking near a presumed end —
         *  confirmed on real hardware 2026-08-21 that some archive.org progressive streams
         *  never report a known duration at all despite playing back completely normally, so
         *  a seek past the (unknown) real end just hangs in STATE_BUFFERING forever instead
         *  of reaching STATE_ENDED; real playback reaches the genuine end regardless of
         *  whether that boundary was ever queryable as [ExoPlayer.getDuration]. */
        suspend fun setPlaybackSpeedForTesting(speed: Float): Boolean = withLiveInstance(false) { service ->
            service.player?.setPlaybackParameters(androidx.media3.common.PlaybackParameters(speed)) != null
        }
    }
}
