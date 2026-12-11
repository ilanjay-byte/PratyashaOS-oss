package com.agentos.app.native.executors

import android.Manifest
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraExtensionCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam

/**
 * Reports real Camera2 Extensions support (Bokeh/Portrait, HDR, Night, Face
 * Retouch, Auto — API 31+, and not every device supports any of them), falling
 * back to raw CameraCharacteristics (aperture, minimum focus distance) when the
 * device is below API 31 or supports zero extensions. There is no "Video mode"
 * here — Camera2 Extensions are a still-photo-only concept, not a stand-in for
 * every camera-app UI mode. Metadata-only query, no camera session ever opened —
 * unlike CameraOcrExecutor this doesn't capture an image.
 */
class CameraCapabilitiesExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.CAMERA_CAPABILITIES,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.CAMERA),
    ) {
        val cameraManager = appContext.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
            cameraManager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                CameraCharacteristics.LENS_FACING_BACK
        } ?: error("No back camera found")
        val characteristics = cameraManager.getCameraCharacteristics(cameraId)

        val modes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            cameraManager.getCameraExtensionCharacteristics(cameraId).supportedExtensions.mapNotNull(::extensionName)
        } else {
            emptyList()
        }

        if (modes.isNotEmpty()) {
            mapOf(
                "modes" to modes.joinToString(", ").asParam(),
                "usingFallback" to false.asParam(),
            )
        } else {
            val aperture = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)
                ?.firstOrNull()
                ?.let { "f/$it" } ?: "unknown"
            val focusDiopters = characteristics.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
            mapOf(
                "modes" to "".asParam(),
                "usingFallback" to true.asParam(),
                "aperture" to aperture.asParam(),
                "minFocusDistanceDiopters" to focusDiopters.toDouble().asParam(),
            )
        }
    }
}

/** No entry for a "video" mode — Camera2 Extensions cover still-photo enhancement
 *  only (bokeh/HDR/night/face-retouch/auto); there's no video-mode extension type. */
fun extensionName(extension: Int): String? = when (extension) {
    CameraExtensionCharacteristics.EXTENSION_BOKEH -> "Portrait (Bokeh)"
    CameraExtensionCharacteristics.EXTENSION_HDR -> "HDR"
    CameraExtensionCharacteristics.EXTENSION_NIGHT -> "Night"
    CameraExtensionCharacteristics.EXTENSION_FACE_RETOUCH -> "Face Retouch"
    CameraExtensionCharacteristics.EXTENSION_AUTOMATIC -> "Auto"
    else -> null
}
