package com.agentos.app.native.executors

import android.content.Context
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

private val VIEWFINDER_RESOLUTION_BOUND = Size(1920, 1920)
private const val CAPTURE_TIMEOUT_MS = 15_000L

/**
 * Real, on-screen camera session for `camera_ocr`'s viewfinder — [CameraViewfinderScreen]
 * is the only caller. Deliberately a separate class from [CameraXStillCapture], not a
 * shared/parameterized one: that class's whole design is a single headless bind-capture-
 * unbind cycle against a fake manually-driven [androidx.lifecycle.LifecycleRegistry]
 * (see its own kdoc), which is wrong for this — a viewfinder needs to stay bound and
 * live for as long as the user is looking at the preview, against the *real* hosting
 * lifecycle, not a synthetic one-shot. Binding to the real lifecycle (and the user
 * visually confirming the frame before tapping capture) also sidesteps the auto-exposure
 * warm-up problem [CameraXStillCapture] needs an explicit delay for — a live preview
 * naturally shows a properly exposed frame before the user ever taps the shutter.
 */
class CameraViewfinderSession(private val appContext: Context) {
    private var provider: ProcessCameraProvider? = null
    private var imageCapture: ImageCapture? = null

    /** Binds preview + capture to [lifecycleOwner]. Call once when the viewfinder appears. */
    suspend fun bind(lifecycleOwner: LifecycleOwner, surfaceProvider: Preview.SurfaceProvider) {
        // NonCancellable: see CameraController.bindLocked — cancelling this await cancels CameraX's
        // one process-wide init future and hangs every later camera open.
        val cameraProvider = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { ProcessCameraProvider.getInstance(appContext).await() }
        val resolutionSelector = ResolutionSelector.Builder()
            .setResolutionStrategy(
                ResolutionStrategy(VIEWFINDER_RESOLUTION_BOUND, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
            )
            .build()
        val preview = Preview.Builder().build().apply { setSurfaceProvider(surfaceProvider) }
        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(resolutionSelector)
            // Real finding, 2026-09-18: flash mode was never set here at all, silently
            // defaulting to FLASH_MODE_OFF — the still capture never fires flash regardless
            // of ambient light. AUTO (not ON) so the camera's own metering decides, since
            // forcing flash on a close-up document photo risks a glare hotspot on glossy
            // paper that would hurt OCR on part of the page — a different failure mode, not
            // strictly better. This is one candidate fix for the preview-vs-capture exposure
            // mismatch found the same day (see this class's own kdoc); the other is a
            // preview/still-capture 3A-convergence bug independent of ambient light, still
            // being isolated.
            .setFlashMode(ImageCapture.FLASH_MODE_AUTO)
            .build()
        cameraProvider.unbindAll()
        cameraProvider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
        provider = cameraProvider
        imageCapture = capture
    }

    /** Captures on shutter tap. Same timeout-not-hang reasoning as [CameraXStillCapture.captureJpeg]. */
    suspend fun capture(): ByteArray {
        val capture = imageCapture ?: error("CameraViewfinderSession.capture() called before bind()")
        return withTimeoutOrNull(CAPTURE_TIMEOUT_MS) { captureToBytes(capture) }
            ?: error("Camera capture timed out after ${CAPTURE_TIMEOUT_MS}ms")
    }

    /** Releases the camera. Call when the viewfinder screen is dismissed (capture, cancel, or back). */
    fun unbind() {
        provider?.unbindAll()
        provider = null
        imageCapture = null
    }

    private suspend fun captureToBytes(imageCapture: ImageCapture): ByteArray =
        suspendCancellableCoroutine { cont ->
            imageCapture.takePicture(
                ContextCompat.getMainExecutor(appContext),
                object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val bytes = try {
                            val buffer = image.planes[0].buffer
                            ByteArray(buffer.remaining()).also(buffer::get)
                        } finally {
                            image.close()
                        }
                        if (cont.isActive) cont.resumeWith(Result.success(bytes))
                    }

                    override fun onError(exception: ImageCaptureException) {
                        if (cont.isActive) cont.resumeWith(Result.failure(exception))
                    }
                },
            )
        }
}
