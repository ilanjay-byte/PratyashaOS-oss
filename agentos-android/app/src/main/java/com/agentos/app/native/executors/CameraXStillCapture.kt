package com.agentos.app.native.executors

import android.content.Context
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

// F34's 50MP main sensor with no resolution constraint here was the actual cause of
// camera_ocr's measured 63.5s latency (AGENTOS_F34_DEVICE_PLAN.md Phase 2 audit) —
// Tesseract was running full-resolution recognition on a ~50MP bitmap. OCR doesn't
// need sensor-max resolution: Tesseract's own guidance targets ~300 DPI-equivalent
// text, which a ~1920px-bound capture comfortably covers for anything held at a
// normal reading distance, at a fraction of the pixel count (~25x fewer pixels than
// 50MP). CameraOcrExecutor is this class's only caller today (see its "merged
// take_photo + ocr_image" kdoc), so constraining capture resolution here is safe —
// revisit if a non-OCR photo-capture use ever reuses this class.
private val OCR_RESOLUTION_BOUND = Size(1920, 1920)

// Real hang, observed firsthand (not theorized) during the resolution-fix retest above:
// if the app is backgrounded when takePicture() is called, Android blocks camera access
// at the CameraDevice level (ERROR_CAMERA_DISABLED — "cannot open camera from
// background") *below* where ImageCapture.OnImageCapturedCallback gets notified, so
// neither onCaptureSuccess nor onError ever fires and captureToBytes's
// suspendCancellableCoroutine hangs with no bound — one observed instance only
// resolved ~147s later, once the app was foregrounded again. A foreground check before
// calling wouldn't fully close this (the state can still flip between the check and the
// actual camera-open), so bounding the wait itself is the real fix.
private const val CAPTURE_TIMEOUT_MS = 15_000L

// Root-caused via a debug capture pulled off real hardware and inspected directly
// (AGENTOS_F34_DEVICE_PLAN.md Phase 2 — the fix above made OCR *fast*, but the frame
// itself was solid black regardless of what the camera was pointed at): this pipeline
// binds only ImageCapture, no Preview, so the sensor stream has had zero time to run
// auto-exposure/auto-white-balance convergence before takePicture() fires — a classic
// headless-capture pitfall, made worse by CAPTURE_MODE_MINIMIZE_LATENCY specifically
// prioritizing speed over waiting for that convergence. Fixed two ways: switched to
// CAPTURE_MODE_MAXIMIZE_QUALITY (waits for AE/AWB to settle before capturing), plus an
// explicit warm-up delay after the camera resumes — belt-and-suspenders, since a
// content-blind capture pipeline like this one can't visually confirm convergence the
// way a real viewfinder would. Both cost time; given camera_ocr went from 63.5s to
// 6-8s in this same phase, there's ample budget to spend some of it on a non-black
// image instead.
private const val CAMERA_WARMUP_DELAY_MS = 800L

/**
 * Headless single-frame capture — CameraX (the AndroidX Jetpack wrapper
 * around Camera2, Apache-2.0), not hand-rolled Camera2 plumbing. This is a
 * deliberate deviation from the design doc's literal "Camera2" wording: same
 * underlying stack, far less lifecycle/threading risk. Uses a manually-driven
 * LifecycleOwner since there's no visible Activity UI to bind to.
 */
class CameraXStillCapture(private val appContext: Context) {

    private class ManualLifecycleOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
        fun moveTo(state: Lifecycle.State) {
            registry.currentState = state
        }
    }

    // ManualLifecycleOwner.moveTo -> LifecycleRegistry.setCurrentState requires the main
    // thread, but nothing about this class's public API signals that — a caller invoking
    // it from a background dispatcher (the natural choice for a "background executor",
    // and exactly what surfaced this during AGENTOS_F34_DEVICE_PLAN.md's Phase 2 audit)
    // gets an opaque IllegalStateException instead of a working capture. Today's only
    // real caller (AgentOSScreen's rememberCoroutineScope, which defaults to Main)
    // happens not to hit this, which is exactly the kind of implicit contract that
    // breaks silently on the next refactor rather than being enforced. Wrapping the
    // whole thing in withContext(Dispatchers.Main) makes the function correct for any
    // caller, not just the one that happens to already be on the right thread.
    suspend fun captureJpeg(): ByteArray = withContext(Dispatchers.Main) {
        // NonCancellable: see CameraController.bindLocked — cancelling this await cancels CameraX's
        // one process-wide init future and hangs every later camera open.
        val provider = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { ProcessCameraProvider.getInstance(appContext).await() }
        val lifecycleOwner = ManualLifecycleOwner().apply { moveTo(Lifecycle.State.INITIALIZED) }
        val resolutionSelector = ResolutionSelector.Builder()
            .setResolutionStrategy(
                ResolutionStrategy(OCR_RESOLUTION_BOUND, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
            )
            .build()
        val imageCapture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(resolutionSelector)
            .build()
        try {
            provider.unbindAll()
            provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, imageCapture)
            lifecycleOwner.moveTo(Lifecycle.State.RESUMED)
            delay(CAMERA_WARMUP_DELAY_MS)
            // withTimeoutOrNull, not withTimeout: the latter throws
            // TimeoutCancellationException, a CancellationException subtype that
            // executeGuarded (CameraOcrExecutor's caller) deliberately re-throws instead
            // of converting to a clean ToolResult failure — using it here would look like
            // "this coroutine was cancelled" rather than "the capture failed", and could
            // cancel the calling scope instead of just failing this one tool call.
            // Converting the null case to a plain exception keeps it a normal, recoverable
            // failure.
            withTimeoutOrNull(CAPTURE_TIMEOUT_MS) { captureToBytes(imageCapture) }
                ?: error("Camera capture timed out after ${CAPTURE_TIMEOUT_MS}ms — " +
                    "possibly backgrounded (Android blocks camera access from background " +
                    "processes) or the camera is otherwise unavailable")
        } finally {
            provider.unbindAll()
            lifecycleOwner.moveTo(Lifecycle.State.DESTROYED)
        }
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
