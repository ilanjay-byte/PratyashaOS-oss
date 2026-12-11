package com.agentos.app.native.executors

/**
 * Side-channel between [com.agentos.app.ui.screen.CameraViewfinderScreen] (captures the
 * photo the user actually saw and approved) and [CameraOcrExecutor] (runs OCR on it) —
 * deliberately not threaded through [com.agentos.core.execution.TaskGraphExecution]'s
 * generic `ToolCall` params, since those are typed string slots, not a place for a raw
 * image byte array, and the core execution engine has no reason to know cameras exist.
 * Single-slot by design: `camera_ocr` never runs two captures concurrently.
 *
 * [CameraOcrExecutor] checks [take] first and only falls back to
 * [CameraXStillCapture]'s headless self-capture when nothing was staged here — that
 * fallback is what keeps the debug audit harness (`HardwareAuditDebugReceiver`, adb-
 * triggered, no UI in the loop) working unchanged.
 */
object PendingCameraCapture {
    @Volatile private var pending: ByteArray? = null

    fun stage(jpegBytes: ByteArray) {
        pending = jpegBytes
    }

    /** Returns and clears the staged capture, or null if none is staged. */
    fun take(): ByteArray? {
        val bytes = pending
        pending = null
        return bytes
    }
}
