package com.agentos.app.native.executors

import android.Manifest
import android.content.Context
import android.graphics.BitmapFactory
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.app.photos.PhotoStore
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Merged take_photo + ocr_image [MERGED — eliminates NodeOutputRef
 * dependency and partial-failure state]. See AgentOS Tool Registry.dc.html.
 * CONFIRM_ONCE auth level (gates the first use only) is enforced by
 * SafetyEvaluator upstream (Layer 4, not built) — this executor has no
 * awareness of that state, it only executes once already approved.
 */
class CameraOcrExecutor(private val appContext: Context) : ToolExecutor {
    private val camera = CameraXStillCapture(appContext)
    private val ocrEngine = TesseractOcrEngine(appContext)

    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.CAMERA_OCR,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.CAMERA),
    ) {
        // Real end-user runs go through CameraViewfinderScreen — the user sees the
        // live preview and taps the shutter themselves, staging the result here
        // (PendingCameraCapture) before this executor ever runs. Falling back to
        // CameraXStillCapture's headless self-capture only when nothing is staged
        // keeps the adb-triggered debug audit harness (no UI, no user in the loop)
        // working exactly as before.
        val jpegBytes = PendingCameraCapture.take() ?: camera.captureJpeg()
        val bitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
            ?: error("failed to decode captured image")
        val (text, confidence) = withContext(Dispatchers.Default) { ocrEngine.recognize(bitmap) }
        // Every completed capture is saved, not just ones with usable OCR text — "view my
        // photos" should show what the camera actually captured, not just successful scans.
        // See PhotoStore/ViewPhotosExecutor.
        PhotoStore.save(appContext, jpegBytes, text)
        mapOf(
            "text" to text.asParam(),
            "confidence" to confidence.toDouble().asParam(),
        )
    }
}
