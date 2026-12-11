package com.agentos.app.media

import android.content.Context
import android.util.Log
import com.spotify.android.appremote.api.ConnectionParams
import com.spotify.android.appremote.api.Connector
import com.spotify.android.appremote.api.PlayerApi
import com.spotify.android.appremote.api.SpotifyAppRemote
import com.spotify.protocol.client.CallResult
import com.spotify.protocol.types.Empty
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

private const val TAG = "SpotifyAppRemote"

/**
 * Real Spotify App Remote playback control. Compiled only when
 * `app/libs/spotify-app-remote-release-0.8.0.aar` is present (see app/build.gradle.kts);
 * otherwise the stub in `src/spotifyAppRemoteStub/` takes its place.
 */
internal class SpotifyAppRemoteBridge(private val appContext: Context) {
    private var appRemote: SpotifyAppRemote? = null

    val isAvailable: Boolean get() = true
    val isConnected: Boolean get() = appRemote != null

    suspend fun connect(clientId: String, redirectUri: String): Boolean = suspendCancellableCoroutine { cont ->
        SpotifyAppRemote.connect(
            appContext,
            ConnectionParams.Builder(clientId)
                .setRedirectUri(redirectUri)
                .showAuthView(true)
                .build(),
            object : Connector.ConnectionListener {
                override fun onConnected(spotifyAppRemote: SpotifyAppRemote) {
                    appRemote = spotifyAppRemote
                    if (cont.isActive) cont.resume(true)
                }

                override fun onFailure(error: Throwable) {
                    Log.e(TAG, "App Remote connect failed", error)
                    if (cont.isActive) cont.resume(false)
                }
            },
        )
    }

    fun disconnect() {
        SpotifyAppRemote.disconnect(appRemote)
        appRemote = null
    }

    suspend fun canPlayOnDemand(): Boolean? {
        val remote = appRemote ?: return null
        return suspendCancellableCoroutine { cont ->
            remote.userApi.capabilities
                .setResultCallback { capabilities -> if (cont.isActive) cont.resume(capabilities.canPlayOnDemand) }
                .setErrorCallback { error ->
                    Log.e(TAG, "getCapabilities failed", error)
                    if (cont.isActive) cont.resume(null)
                }
        }
    }

    suspend fun play(uri: String): Boolean = playerCall("play") { it.play(uri) }
    suspend fun pause(): Boolean = playerCall("pause") { it.pause() }
    suspend fun resume(): Boolean = playerCall("resume") { it.resume() }
    suspend fun skipNext(): Boolean = playerCall("skip") { it.skipNext() }

    private suspend fun playerCall(label: String, call: (PlayerApi) -> CallResult<Empty>): Boolean {
        val remote = appRemote ?: return false
        return suspendCancellableCoroutine { cont ->
            call(remote.playerApi)
                .setResultCallback { if (cont.isActive) cont.resume(true) }
                .setErrorCallback { error ->
                    Log.e(TAG, "$label failed", error)
                    if (cont.isActive) cont.resume(false)
                }
        }
    }
}
