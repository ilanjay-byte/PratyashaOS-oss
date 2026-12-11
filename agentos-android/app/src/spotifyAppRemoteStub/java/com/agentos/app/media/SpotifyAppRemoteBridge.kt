package com.agentos.app.media

import android.content.Context

/**
 * Stand-in used when the Spotify App Remote SDK AAR isn't in `app/libs/` (see
 * app/build.gradle.kts and the README). Spotify playback control is unavailable, so
 * SpotifyConnector falls back to handing the query to the Spotify app's own search.
 */
@Suppress("UNUSED_PARAMETER")
internal class SpotifyAppRemoteBridge(appContext: Context) {
    val isAvailable: Boolean get() = false
    val isConnected: Boolean get() = false

    suspend fun connect(clientId: String, redirectUri: String): Boolean = false
    fun disconnect() {}
    suspend fun canPlayOnDemand(): Boolean? = null
    suspend fun play(uri: String): Boolean = false
    suspend fun pause(): Boolean = false
    suspend fun resume(): Boolean = false
    suspend fun skipNext(): Boolean = false
}
