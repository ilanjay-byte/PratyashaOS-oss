package com.agentos.app.media

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Real, callable control surface for whatever's currently playing — the piece that didn't
 * exist before this: AgentOS had 3 independent playback paths (Spotify hand-off, Jamendo
 * native audio, Pixabay native video) with nothing a pause/skip tool could call. Each
 * connector implements this directly and calls [NowPlayingRegistry.setActive]/[clearIfActive]
 * around its own play/stop, so PAUSE_MEDIA/RESUME_MEDIA/STOP_MEDIA/SKIP_MEDIA never need to
 * know which of the 3 mechanisms is actually live — see ToolNames.kt.
 */
interface NativeMediaControl {
    // suspend, not plain fun: SpotifyConnector's implementation is a genuine async App
    // Remote round-trip (suspendCancellableCoroutine, same pattern SpotifyConnector#playUri
    // already uses) — Jamendo/Pixabay's own implementations are synchronous ExoPlayer calls
    // and simply don't suspend, which is fine, but the interface has to accommodate whichever
    // one's actually active without blocking a calling thread either way.

    /** Each false return means "there was nothing to do" (already paused, nothing playing,
     *  no App Remote connection, etc.) — real, checkable outcomes, not just fire-and-forget. */
    suspend fun pause(): Boolean
    suspend fun resume(): Boolean
    suspend fun stop(): Boolean

    /** True only if there really was a next candidate to advance to (the next result from
     *  the connector's own last search, or — for Spotify — its own real queue). */
    suspend fun skip(): Boolean
}

/** [mediaType] is "music" or "video" — the UI mini-player (NowPlayingBar) only surfaces
 *  music; video already has its own full-screen VideoPlayerOverlay. [subtitle] is artist/
 *  creator, or a short static label ("Video", "Playing") when nothing more specific exists —
 *  never fabricated track info the connector doesn't actually have. [ended] is true once
 *  playback has finished naturally but the user hasn't closed the player yet — see
 *  [markEndedIfActive]. [errored] is the same "stays up until the user closes it" idea for a
 *  genuine playback failure (dead link, dropped connection) rather than a graceful end — see
 *  [markErroredIfActive]; distinct from [ended] so the UI can say something honest ("stream
 *  error") instead of "Finished" for a stream that never actually played to completion. Real
 *  gap this closes: live streams (IPTV) rarely reach ExoPlayer's STATE_ENDED at all — a dead
 *  channel raises `onPlayerError` instead, which nothing previously listened for, leaving the
 *  mini-player/video overlay reporting `isPlaying=true` on a stream that was actually dead. */
data class NowPlayingState(
    val providerLabel: String,
    val title: String,
    val subtitle: String,
    val mediaType: String,
    val isPlaying: Boolean,
    val ended: Boolean = false,
    val errored: Boolean = false,
)

object NowPlayingRegistry {
    @Volatile private var active: NativeMediaControl? = null

    @Volatile var activeProviderLabel: String? = null
        private set

    private val _nowPlaying = MutableStateFlow<NowPlayingState?>(null)

    /** What NowPlayingBar (AgentOSScreen) renders — null means nothing's playing. */
    val nowPlaying: StateFlow<NowPlayingState?> = _nowPlaying.asStateFlow()

    fun setActive(providerLabel: String, control: NativeMediaControl, title: String, subtitle: String, mediaType: String) {
        active = control
        activeProviderLabel = providerLabel
        _nowPlaying.value = NowPlayingState(providerLabel, title, subtitle, mediaType, isPlaying = true, ended = false)
    }

    /** A queue moved to its next track: new title/artist, still playing. Ignored if
     *  [control] is no longer the active one. */
    fun updateTrackIfActive(control: NativeMediaControl, title: String, subtitle: String) {
        if (active !== control) return
        _nowPlaying.value = _nowPlaying.value?.copy(title = title, subtitle = subtitle, isPlaying = true, ended = false)
    }

    /** Only clears if [control] is still the one registered — a connector that already lost
     *  the "active" slot to a different one starting up shouldn't clear that newer one out
     *  from under it. Used by every connector's real, explicit `stop()` — the UI (mini-player
     *  bar / video overlay close button) hides immediately, whether or not playback had
     *  already ended naturally (see [markEndedIfActive]). */
    fun clearIfActive(control: NativeMediaControl) {
        if (active === control) {
            active = null
            activeProviderLabel = null
            _nowPlaying.value = null
        }
    }

    /** Natural end (Player.STATE_ENDED) — unlike [clearIfActive], this deliberately does NOT
     *  hide the mini-player/video overlay: only [pause]/[resume]/[skip] stop being meaningful
     *  (there's nothing left to control), so the UI reflects that (`isPlaying=false,
     *  ended=true`) but stays visible until the user explicitly closes it via `stop()`
     *  (which still identity-matches [control] here, since it's deliberately left in [active] —
     *  only its own `pause()/resume()/skip()` need to become honest no-ops once ended, which is
     *  each connector's own responsibility, e.g. PixabayConnector checking
     *  `player?.playbackState == Player.STATE_ENDED`). Real hardware gap found 2026-08-24: the
     *  mini player/video overlay used to vanish the instant a track ended, defeating the whole
     *  point of having a persistent player — see AGENTOS_FEATURE_BACKLOG.md. */
    fun markEndedIfActive(control: NativeMediaControl) {
        if (active === control) {
            _nowPlaying.update { it?.copy(isPlaying = false, ended = true) }
        }
    }

    /** A genuine playback failure (ExoPlayer `onPlayerError` — a dead link, geo-block, or
     *  dropped connection), as opposed to [markEndedIfActive]'s graceful natural end. Same
     *  "stays visible until the user explicitly closes it via `stop()`" contract — see this
     *  class's own kdoc — deliberately does NOT hide the mini-player/video overlay, only
     *  marks it honestly instead of leaving it claiming `isPlaying=true` on a stream that's
     *  actually dead. [NowPlayingState.errored], not [NowPlayingState.ended]: the UI shows a
     *  different message for the two (see NowPlayingBar/VideoPlayerOverlay). */
    fun markErroredIfActive(control: NativeMediaControl) {
        if (active === control) {
            _nowPlaying.update { it?.copy(isPlaying = false, errored = true) }
        }
    }

    // pause()/resume() only flip the displayed isPlaying flag when the underlying call
    // actually succeeded — a failed pause (nothing active, connector-level failure) shouldn't
    // make the mini-player lie about playback state.
    suspend fun pause(): Boolean {
        val ok = active?.pause() ?: false
        if (ok) _nowPlaying.update { it?.copy(isPlaying = false) }
        return ok
    }

    suspend fun resume(): Boolean {
        val ok = active?.resume() ?: false
        if (ok) _nowPlaying.update { it?.copy(isPlaying = true) }
        return ok
    }

    // stop()'s own state clear happens via clearIfActive (each connector's stop()
    // implementation already calls it on itself) — no separate handling needed here.
    suspend fun stop(): Boolean = active?.stop() ?: false

    // skip() needs no special state handling either: each connector's own skip()
    // internally calls its own play(), which already re-invokes setActive with the new
    // track's real title/subtitle — the displayed state updates for free.
    suspend fun skip(): Boolean = active?.skip() ?: false

    fun hasActive(): Boolean = active != null
}
