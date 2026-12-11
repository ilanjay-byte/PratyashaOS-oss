package com.agentos.core.camera

/**
 * Camera compound demo (document → scan text → act on it): "is a page of text in view?" from the
 * preview's luma plane alone. Pure statistics, no ML — the same budget as [FrameAnalyzer].
 *
 * The frame is cut into a coarse grid. A cell is *paper* when it's bright for this frame (at
 * least [PAPER_MIN_LUMA] and near the frame's own bright end, so exposure doesn't matter much),
 * and *inked* when some of its samples are much darker than the cell itself — dark strokes on a
 * light ground, i.e. text. A document is a large bright area (a page fills a good part of the
 * view) of which a meaningful share carries ink. A blank wall has paper but no ink; a dark or
 * busy scene has ink but no paper.
 *
 * Thresholds are first drafts; tune on device (AGENTOS_CAMERA_PLAN.md).
 */
data class DocumentStats(val paperFraction: Double, val inkedFraction: Double, val inkedCells: Int) {
    val looksLikeDocument: Boolean
        get() = paperFraction in MIN_PAPER..MAX_PAPER && inkedFraction >= MIN_INKED && inkedCells >= MIN_INKED_CELLS

    companion object {
        const val MIN_PAPER = 0.22
        const val MAX_PAPER = 0.97
        const val MIN_INKED = 0.18
        const val MIN_INKED_CELLS = 12
    }
}

object DocumentDetector {
    private const val GRID_X = 24
    private const val GRID_Y = 32
    const val PAPER_MIN_LUMA = 110
    /** A sample this much darker than its cell's mean counts as ink. */
    private const val INK_DROP = 45
    /** Share of a paper cell's samples that must be ink — text is sparse, a shadow isn't. */
    private const val INK_MIN_SHARE = 0.03
    private const val INK_MAX_SHARE = 0.45

    fun analyze(luma: ByteArray, width: Int, height: Int, rowStride: Int = width, step: Int = 4): DocumentStats {
        val cw = width / GRID_X
        val ch = height / GRID_Y
        if (cw < step * 2 || ch < step * 2) return DocumentStats(0.0, 0.0, 0)
        val means = DoubleArray(GRID_X * GRID_Y)
        val inkShare = DoubleArray(GRID_X * GRID_Y)
        val samples = IntArray(((cw / step) + 1) * ((ch / step) + 1))
        for (gy in 0 until GRID_Y) for (gx in 0 until GRID_X) {
            var n = 0
            var sum = 0L
            var y = gy * ch
            while (y < (gy + 1) * ch) {
                var x = gx * cw
                while (x < (gx + 1) * cw) {
                    val v = luma[y * rowStride + x].toInt() and 0xFF
                    samples[n++] = v
                    sum += v
                    x += step
                }
                y += step
            }
            val mean = sum.toDouble() / n
            var ink = 0
            for (i in 0 until n) if (samples[i] < mean - INK_DROP) ink++
            means[gy * GRID_X + gx] = mean
            inkShare[gy * GRID_X + gx] = ink.toDouble() / n
        }
        // "Bright for this frame": within reach of the 90th-percentile cell, and bright outright.
        val p90 = means.sorted()[(means.size * 0.9).toInt().coerceAtMost(means.size - 1)]
        val paperThreshold = maxOf(PAPER_MIN_LUMA.toDouble(), p90 * 0.72)
        var paper = 0
        var inked = 0
        for (i in means.indices) {
            if (means[i] < paperThreshold) continue
            paper++
            if (inkShare[i] in INK_MIN_SHARE..INK_MAX_SHARE) inked++
        }
        return DocumentStats(paper.toDouble() / means.size, if (paper == 0) 0.0 else inked.toDouble() / paper, inked)
    }
}
