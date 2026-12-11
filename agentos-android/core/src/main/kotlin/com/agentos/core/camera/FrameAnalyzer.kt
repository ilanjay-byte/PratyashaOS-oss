package com.agentos.core.camera

/**
 * AGENTOS_CAMERA_PLAN.md — per-frame statistics for the live camera assist, computed from the
 * preview's luma (Y) plane on a sparse grid (~0.5% of pixels), so it costs well under a
 * millisecond per frame and runs on every analysis frame without a GPU or ML model.
 */
data class FrameStats(
    /** Mean luma 0–255 over the whole frame. */
    val meanLuma: Double,
    /** Mean luma of the centre third (where the subject usually is). */
    val centerLuma: Double,
    /** Mean luma of the outer border (the frame minus its centre). */
    val edgeLuma: Double,
    val p05: Int,
    val p95: Int,
    /** Fraction of sampled pixels at ≥ 250 (blown highlights). */
    val clippedHighFraction: Double,
    /** Fraction of sampled pixels at ≤ 8 (crushed shadows). */
    val clippedLowFraction: Double,
    /** Mean absolute Laplacian over the centre third — higher is sharper. Scene-dependent; only
     *  meaningful relative to recent frames of the same scene. */
    val centerSharpness: Double,
    /** Mean chroma of the preview (YUV Cb/Cr, 128 = neutral) — the colour cast the camera's own
     *  auto white balance left in, used to suggest a white-balance preset. */
    val meanCb: Double = 128.0,
    val meanCr: Double = 128.0,
    /** [DocumentDetector]'s verdict for this frame (a page of text in view). */
    val document: Boolean = false,
)

object FrameAnalyzer {
    /**
     * [luma] is a Y plane of [width]×[height] with [rowStride] bytes per row (CameraX
     * ImageProxy plane 0). [step] is the sampling stride in pixels.
     */
    /** Mean of a subsampled chroma plane (U or V of YUV_420_888). */
    fun meanChroma(plane: ByteArray, width: Int, height: Int, rowStride: Int, pixelStride: Int, step: Int = 8): Double {
        var sum = 0L; var n = 0
        var y = 0
        while (y < height / 2) {
            var x = 0
            while (x < width / 2) {
                val i = y * rowStride + x * pixelStride
                if (i < plane.size) { sum += plane[i].toInt() and 0xFF; n++ }
                x += step / 2
            }
            y += step / 2
        }
        return if (n == 0) 128.0 else sum.toDouble() / n
    }

    fun analyze(luma: ByteArray, width: Int, height: Int, rowStride: Int = width, step: Int = 8): FrameStats {
        val hist = IntArray(256)
        var sum = 0L
        var n = 0
        var cSum = 0L
        var cN = 0
        var eSum = 0L
        var eN = 0
        var lapSum = 0L
        var lapN = 0
        val cx0 = width / 3
        val cx1 = width * 2 / 3
        val cy0 = height / 3
        val cy1 = height * 2 / 3
        fun at(x: Int, y: Int): Int = luma[y * rowStride + x].toInt() and 0xFF
        var y = step
        while (y < height - step) {
            var x = step
            while (x < width - step) {
                val v = at(x, y)
                hist[v]++
                sum += v
                n++
                val inCenter = x in cx0 until cx1 && y in cy0 until cy1
                if (inCenter) {
                    cSum += v; cN++
                    // 4-neighbour Laplacian at a 2-pixel offset (fine detail survives the sparse grid).
                    val lap = 4 * v - at(x - 2, y) - at(x + 2, y) - at(x, y - 2) - at(x, y + 2)
                    lapSum += kotlin.math.abs(lap)
                    lapN++
                } else {
                    eSum += v; eN++
                }
                x += step
            }
            y += step
        }
        if (n == 0) return FrameStats(0.0, 0.0, 0.0, 0, 0, 0.0, 0.0, 0.0)
        fun percentile(p: Double): Int {
            val target = (n * p).toInt()
            var acc = 0
            for (i in 0..255) {
                acc += hist[i]
                if (acc > target) return i
            }
            return 255
        }
        val high = (250..255).sumOf { hist[it] }
        val low = (0..8).sumOf { hist[it] }
        return FrameStats(
            meanLuma = sum.toDouble() / n,
            centerLuma = if (cN == 0) 0.0 else cSum.toDouble() / cN,
            edgeLuma = if (eN == 0) 0.0 else eSum.toDouble() / eN,
            p05 = percentile(0.05),
            p95 = percentile(0.95),
            clippedHighFraction = high.toDouble() / n,
            clippedLowFraction = low.toDouble() / n,
            centerSharpness = if (lapN == 0) 0.0 else lapSum.toDouble() / lapN,
        )
    }
}
