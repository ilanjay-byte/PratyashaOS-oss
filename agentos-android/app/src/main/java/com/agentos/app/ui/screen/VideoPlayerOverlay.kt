package com.agentos.app.ui.screen

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.ui.PlayerView
import com.agentos.app.media.PixabayConnector
import com.agentos.app.media.PixabayVideo
import com.agentos.app.ui.theme.AgentColors
import com.agentos.app.ui.theme.AgentFonts

/**
 * Real native video playback (Pixabay/archive.org, no other app opened) — the ExoPlayer
 * instance itself lives in [PixabayConnector], not here: this Composable just attaches a
 * `PlayerView` to whatever [PixabayConnector.player] already is, so pause/resume/stop tools
 * calling the connector directly control the exact same player this view is showing, and
 * playback survives this Composable being torn down/recreated across recompositions. See
 * PixabayConnector.kt for how `video` (nowPlaying) gets set/cleared — since 2026-08-24, a
 * naturally-finished video does NOT clear it any more, so this overlay deliberately stays up
 * (showing "Finished") until [onClose] is tapped, the only thing that still calls the real
 * `stop()` — see AGENTOS_FEATURE_BACKLOG.md. Since 2026-08-31, a real playback failure (dead
 * link, geo-block, dropped connection — most relevant to IPTV live streams, which rarely
 * reach a graceful end at all) behaves the same way but shows a distinct "Couldn't play"
 * message instead of "Finished" — see [PixabayConnector.errored].
 *
 * Since 2026-09-01: fullscreen landscape on physical rotation. The rest of the app stays
 * portrait-locked (MainActivity's manifest default, matching CLAUDE.md's fixed portrait
 * design system) — only unlocked for exactly as long as this overlay is actually composed,
 * via [ActivityInfo.SCREEN_ORIENTATION_USER] (honors the device's own auto-rotate/rotation-lock
 * setting, same as any other video app respecting it, rather than forcing rotation regardless).
 * MainActivity's own `android:configChanges` entry is what makes this safe: without it, the
 * OS would recreate the whole Activity (and every AI-runtime singleton, and this ExoPlayer)
 * on every rotation instead of just relaying the new [Configuration] here.
 */
@Composable
fun VideoPlayerOverlay(video: PixabayVideo, onClose: () -> Unit) {
    val context = LocalContext.current
    val connector = PixabayConnector.get(context)
    val exoPlayer = connector.player
    val ended by connector.ended.collectAsState()
    val errored by connector.errored.collectAsState()

    val activity = context as? Activity
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    // Unlocked for the overlay's whole lifetime (not just while isLandscape), so rotating
    // INTO landscape from here actually turns the screen rather than staying pinned portrait.
    DisposableEffect(activity) {
        val previous = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER
        onDispose {
            activity?.requestedOrientation = previous ?: ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    // True fullscreen (status/nav bars hidden) only while actually in landscape — portrait
    // playback keeps the normal chrome, same as before this change. A swipe from the edge
    // still reveals the bars transiently (BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE), not a hard
    // lock-out of the system UI.
    DisposableEffect(activity, isLandscape) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (isLandscape) {
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // Video surface stays truly edge-to-edge in both orientations, unchanged from
        // before — only the overlay controls below (Close button, status text) need to
        // avoid a real cutout/status-bar area, so the inset padding is scoped to just them,
        // not the player itself.
        AndroidView(
            factory = { PlayerView(it).apply { player = exoPlayer } },
            update = { it.player = exoPlayer },
            modifier = Modifier.fillMaxSize(),
        )
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            if (errored) {
                Text(
                    "Couldn't play — stream error",
                    color = AgentColors.Error,
                    fontFamily = AgentFonts.Body,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else if (ended) {
                Text(
                    "Finished",
                    color = Color.White,
                    fontFamily = AgentFonts.Body,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier.align(Alignment.TopEnd).padding(24.dp).size(40.dp),
            ) {
                Icon(Icons.Default.Close, contentDescription = "Close video", tint = Color.White)
            }
        }
    }
}
