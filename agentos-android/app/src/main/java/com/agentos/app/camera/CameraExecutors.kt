package com.agentos.app.camera

import android.Manifest
import android.content.Context
import com.agentos.app.gallery.Album
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.camera.CameraMode
import com.agentos.core.camera.Lens
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

private fun Map<String, ParamValue>.str(key: String): String? = (this[key] as? ParamValue.StringValue)?.value

/** "open the camera in macro mode", "take a selfie", "record a video". */
class OpenCameraExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.OPEN_CAMERA, appContext, listOf(Manifest.permission.CAMERA)) {
            val mode = CameraMode.parse(parameters.str("mode")) ?: CameraMode.PHOTO
            val lens = parameters.str("lens")?.let { runCatching { Lens.valueOf(it) }.getOrNull() } ?: Lens.MAIN
            // Night isn't built (no vendor extension on the F34) and Panorama is parked (see
            // AGENTOS_FEATURE_BACKLOG.md › Camera); say so instead of silently opening Photo.
            val requested = parameters.str("requestedMode")
            val notice = requested?.let {
                "${it.replaceFirstChar { c -> c.uppercase() }} mode isn't available yet — opened Photo mode"
            }
            SurfaceRequests.openCamera(mode, lens, notice)
            val what = when {
                notice != null -> notice
                lens == Lens.FRONT -> "Opened the selfie camera"
                lens == Lens.ULTRAWIDE -> "Opened the ultra-wide camera"
                else -> "Opened the camera in ${mode.label} mode"
            }
            mapOf("summary" to what.asParam(), "subtitle" to "".asParam(), "mode" to mode.name.asParam(), "lens" to lens.name.asParam())
        }
}

/** "open my gallery", "show my videos". The gallery itself asks for media-read permission. */
class OpenGalleryExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.OPEN_GALLERY, appContext) {
            val album = parameters.str("album")?.let { runCatching { Album.valueOf(it) }.getOrNull() } ?: Album.ALL
            SurfaceRequests.openGallery(album)
            val summary = if (album == Album.ALL) "Opened your gallery" else "Opened your gallery — ${album.label}"
            mapOf("summary" to summary.asParam(), "subtitle" to "".asParam(), "album" to album.name.asParam())
        }
}
