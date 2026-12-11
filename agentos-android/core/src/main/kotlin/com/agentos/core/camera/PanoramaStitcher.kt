package com.agentos.core.camera

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.tan

/**
 * AGENTOS_CAMERA_PLAN.md phase 2 — on-device panorama stitching for a left-to-right sweep with
 * the phone held upright. Each upright frame is
 *  1. warped onto a cylinder of radius [focalPx] (removes the perspective stretch of a rotating
 *     camera, so neighbouring frames differ by a near-pure horizontal shift),
 *  2. aligned to the previous frame by phase correlation on a 1/4-scale luma copy (whole-overlap,
 *     brightness-invariant — finds large shifts a local search misses), checked against the
 *     gyro prediction (dx ≈ pxPerRad · Δyaw, with pxPerRad learned from confident matches),
 *     falling back to a wide SAD search around the prediction, then refined at full scale,
 *  3. gain-compensated (per-channel, over the overlap) so exposure/colour steps don't show,
 *  4. pasted into a running canvas with a linear feather across ~40% of the overlap.
 * [finish] crops to the rows every frame covered. Pure Kotlin; no OpenCV.
 */
class PanoramaStitcher(
    private val frameW: Int,
    private val frameH: Int,
    private val focalPx: Float,
    private val maxCanvasW: Int = frameW * 10,
    private val blendPx: Int = 200,
    private val searchPx: Int = 48,
    private val searchDyPx: Int = 24,
) {
    data class Placement(val x: Int, val y: Int, val score: Double)

    companion object {
        /** Mean |Δluma| above which an alignment is treated as weak (F34 sweeps: clean joins 8–14,
         *  imperfect 18–23, ghosted 36–39) and gets a narrow seam instead of a wide feather. */
        const val WEAK_MATCH = 17.0
        /** Below this a join fits well enough that no roll search is needed. */
        const val GOOD_MATCH = 14.0
        const val NARROW_BLEND = 32
        /** Feather width across the optimal seam. */
        const val SEAM_FEATHER = 10
    }
    data class Panorama(val argb: IntArray, val width: Int, val height: Int, val frames: Int)

    // Room for the sweep to drift up/down by ~±13° of pitch before frames would be clamped
    // (±96 px clamped a real F34 sweep and broke its last joins).
    private val margin = maxOf(searchDyPx * 4, frameH / 5)
    private val canvasH = frameH + 2 * margin
    private val canvas = IntArray(maxCanvasW * canvasH)
    private val filled = BooleanArray(maxCanvasW * canvasH)
    private var lastWarped: IntArray? = null
    private var lastPlacement: Placement? = null
    private var lastYaw = 0f
    /** Pixels per radian of yaw — starts at the focal length, learned from confident matches. */
    var pxPerRad = focalPx
        private set
    /** How each frame was placed: "phase" (phase correlation) or "gyro" (fallback search). */
    val methods = mutableListOf<String>()
    /** Phase-correlation peak confidence of the latest alignment (for logging/tuning). */
    var lastPhaseConfidence = 0.0
        private set
    private var lastAlignMethod = "gyro"
    private var warpedChosen: IntArray? = null
    /** Roll correction (degrees) applied to each frame relative to the previous one. */
    val rollCorrections = mutableListOf<Double>()
    private var rightEdge = 0
    private var minY = 0
    private var maxY = 0
    val placements = mutableListOf<Placement>()

    // Precomputed cylindrical inverse map: output (x,y) → source (sx,sy), shared by every frame.
    private val cx = (frameW - 1) / 2f
    private val cy = (frameH - 1) / 2f
    private val mapX = FloatArray(frameW * frameH)
    private val mapY = FloatArray(frameW * frameH)
    private val valid = BooleanArray(frameW * frameH)

    init {
        for (y in 0 until frameH) for (x in 0 until frameW) {
            val theta = (x - cx) / focalPx
            val hgt = (y - cy) / focalPx
            val sx = focalPx * tan(theta) + cx
            val sy = focalPx * hgt / cos(theta) + cy
            val i = y * frameW + x
            mapX[i] = sx; mapY[i] = sy
            valid[i] = sx >= 0 && sx <= frameW - 1 && sy >= 0 && sy <= frameH - 1
        }
    }

    val frameCount get() = placements.size
    val canvasFull get() = rightEdge + frameW > maxCanvasW

    fun warp(frame: IntArray): IntArray {
        val out = IntArray(frameW * frameH)
        for (i in out.indices) {
            if (!valid[i]) continue
            val sx = mapX[i]; val sy = mapY[i]
            val x0 = sx.toInt(); val y0 = sy.toInt()
            val x1 = minOf(x0 + 1, frameW - 1); val y1 = minOf(y0 + 1, frameH - 1)
            out[i] = ImageOps.bilerp(frame[y0 * frameW + x0], frame[y0 * frameW + x1], frame[y1 * frameW + x0], frame[y1 * frameW + x1], sx - x0, sy - y0)
        }
        return out
    }

    /** Adds an upright frame taken at [yawRad] (increasing to the right). Returns its placement,
     *  or null if the canvas is full. */
    fun add(frame: IntArray, yawRad: Float): Placement? {
        require(frame.size == frameW * frameH)
        if (canvasFull) return null
        val warped = warp(frame)
        warpedChosen = warped
        val prev = lastWarped
        val prevPlace = lastPlacement
        val placement = if (prev == null || prevPlace == null) {
            Placement(0, margin, 0.0)
        } else {
            val dYaw = yawRad - lastYaw
            val predicted = (pxPerRad * dYaw).roundToInt().coerceIn(1, frameW - 16)
            // Translation first; if the join doesn't fit well, the phone probably rolled a little
            // between frames (a vertical offset that varies across the frame — seen on the F34 as a
            // half-doubled poster). Try small rotations of the new frame and keep the best fit.
            var best = align(prev, warped, predicted)
            var bestMethod = lastAlignMethod
            var bestAngle = 0.0
            if (best.third > WEAK_MATCH) {
                // Cheap screening at ¼ scale around the translation already found; only the winning
                // angle gets a full re-alignment (a full align per angle tripled stitch time on the
                // F34 and made the sweep drop frames).
                // Block-averaged luma: resampling a rotated frame smooths its noise, which would make
                // any rotation "fit better" against a noisy (high-ISO) reference. Averaging 4×4
                // blocks removes that bias for every candidate alike.
                val start = best
                val prevSmall = lumaAvg(prev, 4)
                fun coarse(img: IntArray): Double {
                    val sw = frameW / 4; val sh = frameH / 4
                    val small = lumaAvg(img, 4)
                    var b = Double.MAX_VALUE
                    for (dx in start.first / 4 - 2..start.first / 4 + 2) for (dy in start.second / 4 - 2..start.second / 4 + 2) {
                        if (dx < 1 || dx >= sw - 4) continue
                        b = minOf(b, sad(prevSmall, small, sw, sh, dx, dy, step = 1))
                    }
                    return b
                }
                val baseCoarse = coarse(warped)
                var bestCoarse = baseCoarse
                var candidate: IntArray? = null
                fun screen(deg: Double) {
                    val rotated = ImageOps.rotateSmall(warped, frameW, frameH, Math.toRadians(deg))
                    val sc = coarse(rotated)
                    // A real roll must win clearly, not by noise.
                    if (sc < bestCoarse && sc < baseCoarse * 0.92) { bestCoarse = sc; bestAngle = deg; candidate = rotated }
                }
                // Measure the tilt directly: a roll shifts the top of the overlap sideways relative
                // to the bottom. Fixed 0.8° steps left up to ~0.4° uncorrected — still ~4 px of
                // doubling at the top of a 1200 px frame (seen on the F34's poster wall).
                val est = estimateRollDeg(prev, warped, start.first, start.second)
                if (est >= 0.15) {
                    screen(-est); screen(est)
                    if (bestAngle != 0.0) { val a = bestAngle; screen(a * 0.75); screen(a * 1.25) }
                } else {
                    screen(-0.8); screen(0.8)
                }
                candidate?.let { rotated ->
                    val r = align(prev, rotated, predicted)
                    if (r.third < best.third * 1.15) { best = r; bestMethod = lastAlignMethod; warpedChosen = rotated } else bestAngle = 0.0
                }
            }
            methods += bestMethod
            rollCorrections += bestAngle
            val (dx, dy, score) = best
            // Learn the real px/rad from good matches (the computed focal can be off by the
            // analysis stream's crop, and the gyro by its own scale error).
            if (bestMethod == "phase" && pxPerRad * dYaw > 20f) {
                val measured = dx / dYaw
                if (measured in pxPerRad * 0.5f..pxPerRad * 2f) pxPerRad = 0.5f * pxPerRad + 0.5f * measured
            }
            Placement(prevPlace.x + dx, (prevPlace.y + dy).coerceIn(0, 2 * margin), score)
        }
        val chosen = warpedChosen ?: warped
        if (placements.isEmpty()) { methods += "first"; rollCorrections += 0.0 }
        paste(chosen, placement)
        placements += placement
        lastWarped = chosen
        lastPlacement = placement
        lastYaw = yawRad
        return placement
    }

    /**
     * Best (dx, dy) of [next] relative to [prev]: prev(x+dx, y+dy) ≈ next(x, y). Phase correlation
     * first; accepted if confident and within 45% of the gyro prediction (a rightward sweep can't
     * jump backwards or wildly ahead). Otherwise a wide SAD search around the prediction. Then a
     * ±3 px full-scale refinement.
     */
    internal fun align(prev: IntArray, next: IntArray, predictedDx: Int): Triple<Int, Int, Double> {
        val s = 4
        val sw = frameW / s; val sh = frameH / s
        val pa = lumaSmall(prev, s, sw, sh)
        val pb = lumaSmall(next, s, sw, sh)
        val pc = PhaseCorrelation.shift(FloatArray(pa.size) { pa[it].toFloat() }, FloatArray(pb.size) { pb[it].toFloat() }, sw, sh)
        lastPhaseConfidence = pc.confidence
        val pcDx = pc.dx * s; val pcDy = pc.dy * s
        val tolerance = maxOf(searchPx, (predictedDx * 0.45f).toInt())

        // Candidate A: phase correlation (if it found a plausible rightward shift at all — a
        // disagreement with the gyro alone no longer disqualifies it; found on the F34, where a
        // confident phase match was discarded and the gyro search then doubled a poster).
        val candidates = mutableListOf<Pair<String, Pair<Int, Int>>>()
        if (pc.confidence > 6.0 && pcDx > 0 && pcDx < frameW - 16 && kotlin.math.abs(pcDy) <= searchDyPx * 3) {
            candidates += "phase" to (pcDx to pcDy)
        }
        // Candidate B: coarse SAD search around the gyro prediction.
        var coarse = Triple(predictedDx, 0, Double.MAX_VALUE)
        val p = predictedDx / s; val r = tolerance / s
        for (dx in (p - r).coerceAtLeast(1)..(p + r).coerceAtMost(sw - 4)) {
            for (dy in -searchDyPx / s..searchDyPx / s) {
                val sc = sad(pa, pb, sw, sh, dx, dy, step = 1)
                if (sc < coarse.third) coarse = Triple(dx * s, dy * s, sc)
            }
        }
        candidates += "gyro" to (coarse.first to coarse.second)

        // Refine each at full scale; keep whichever actually matches best (phase wins ties).
        val fa = lumaSmall(prev, 1, frameW, frameH)
        val fb = lumaSmall(next, 1, frameW, frameH)
        var winner = Triple(predictedDx, 0, Double.MAX_VALUE)
        var winnerMethod = "gyro"
        for ((method, start) in candidates) {
            var refined = Triple(start.first, start.second, Double.MAX_VALUE)
            for (dx in start.first - 3..start.first + 3) for (dy in start.second - 3..start.second + 3) {
                if (dx < 1 || dx >= frameW - 4) continue
                val sc = sad(fa, fb, frameW, frameH, dx, dy, step = 2)
                if (sc < refined.third) refined = Triple(dx, dy, sc)
            }
            if (refined.third < winner.third - 0.25 || (method == "phase" && refined.third <= winner.third + 0.25)) {
                winner = refined; winnerMethod = method
            }
        }
        lastAlignMethod = winnerMethod
        return winner
    }

    /**
     * |roll| in degrees between [prev] and [next] given their translation: the best horizontal
     * shift is found separately in a top and a bottom band of the overlap; a rotation makes them
     * differ in proportion to the bands' vertical separation. Sign is left to the caller's
     * screening (it depends on the rotation convention and isn't worth getting wrong).
     */
    internal fun estimateRollDeg(prev: IntArray, next: IntArray, dx: Int, dy: Int): Double {
        val fa = lumaSmall(prev, 1, frameW, frameH)
        val fb = lumaSmall(next, 1, frameW, frameH)
        fun bandDx(y0: Int, y1: Int): Double {
            var bestDx = dx; var best = Double.MAX_VALUE
            for (cand in dx - 12..dx + 12) {
                if (cand < 1 || cand >= frameW - 8) continue
                var sum = 0L; var n = 0
                var y = maxOf(y0, -dy)
                while (y < minOf(y1, frameH - dy)) {
                    var x = 0
                    while (x < frameW - cand) {
                        val va = fa[(y + dy) * frameW + x + cand]; val vb = fb[y * frameW + x]
                        if (va >= 0 && vb >= 0) { sum += kotlin.math.abs(va - vb); n++ }
                        x += 2
                    }
                    y += 3
                }
                if (n > 200) { val sc = sum.toDouble() / n; if (sc < best) { best = sc; bestDx = cand } }
            }
            return bestDx.toDouble()
        }
        val top0 = (frameH * 0.12).toInt(); val top1 = (frameH * 0.35).toInt()
        val bot0 = (frameH * 0.65).toInt(); val bot1 = (frameH * 0.88).toInt()
        val diff = bandDx(top0, top1) - bandDx(bot0, bot1)
        val sep = ((bot0 + bot1) - (top0 + top1)) / 2.0
        return Math.toDegrees(kotlin.math.abs(kotlin.math.atan(diff / sep))).coerceAtMost(3.0)
    }

    /** ¼-scale (or 1/[s]) luma where each pixel is the mean of an s×s block; -1 if any is invalid. */
    private fun lumaAvg(img: IntArray, s: Int): IntArray {
        val sw = frameW / s; val sh = frameH / s
        val out = IntArray(sw * sh)
        for (y in 0 until sh) for (x in 0 until sw) {
            var sum = 0; var bad = false
            for (j in 0 until s) for (i in 0 until s) {
                val p = img[(y * s + j) * frameW + x * s + i]
                if (ImageOps.a(p) == 0) { bad = true } else sum += ImageOps.luma(p)
            }
            out[y * sw + x] = if (bad) -1 else sum / (s * s)
        }
        return out
    }

    private fun lumaSmall(img: IntArray, s: Int, sw: Int, sh: Int): IntArray {
        val out = IntArray(sw * sh)
        for (y in 0 until sh) for (x in 0 until sw) {
            val p = img[(y * s) * frameW + x * s]
            out[y * sw + x] = if (ImageOps.a(p) == 0) -1 else ImageOps.luma(p)
        }
        return out
    }

    /** Mean |a(x+dx, y+dy) − b(x, y)| over the overlap, ignoring warp-invalid (-1) pixels. */
    private fun sad(a: IntArray, b: IntArray, w: Int, h: Int, dx: Int, dy: Int, step: Int): Double {
        var sum = 0L; var n = 0
        val xStart = 0; val xEnd = w - dx
        val yStart = maxOf(0, -dy) + h / 10; val yEnd = minOf(h, h - dy) - h / 10
        var y = yStart
        while (y < yEnd) {
            var x = xStart
            while (x < xEnd) {
                val va = a[(y + dy) * w + x + dx]; val vb = b[y * w + x]
                if (va >= 0 && vb >= 0) { sum += abs(va - vb); n++ }
                x += step
            }
            y += step
        }
        return if (n < (w * h) / (step * step * 40)) Double.MAX_VALUE else sum.toDouble() / n
    }

    /** Per-channel gains that match [warped]'s overlap with the canvas (clamped to ±18%). */
    internal fun overlapGains(warped: IntArray, at: Placement): Triple<Float, Float, Float> {
        var cr = 0L; var cg = 0L; var cb = 0L; var fr = 0L; var fg = 0L; var fb = 0L; var n = 0
        val xEnd = minOf(frameW, rightEdge - at.x)
        var y = 0
        while (y < frameH) {
            val cyy = y + at.y
            if (cyy in 0 until canvasH) {
                var x = 0
                while (x < xEnd) {
                    val p = warped[y * frameW + x]
                    val ci = cyy * maxCanvasW + x + at.x
                    if (ImageOps.a(p) != 0 && x + at.x >= 0 && filled[ci]) {
                        val q = canvas[ci]
                        cr += ImageOps.r(q); cg += ImageOps.g(q); cb += ImageOps.b(q)
                        fr += ImageOps.r(p); fg += ImageOps.g(p); fb += ImageOps.b(p); n++
                    }
                    x += 4
                }
            }
            y += 4
        }
        if (n < 100) return Triple(1f, 1f, 1f)
        fun g(c: Long, f: Long) = if (f == 0L) 1f else (c.toFloat() / f).coerceIn(0.82f, 1.18f)
        return Triple(g(cr, fr), g(cg, fg), g(cb, fb))
    }

    private fun paste(rawWarped: IntArray, at: Placement) {
        // Match this frame's exposure/colour to what's already on the canvas.
        val (gr, gg, gb) = if (placements.isEmpty()) Triple(1f, 1f, 1f) else overlapGains(rawWarped, at)
        val warped = if (gr == 1f && gg == 1f && gb == 1f) rawWarped else IntArray(rawWarped.size) { i ->
            val p = rawWarped[i]
            if (ImageOps.a(p) == 0) 0 else ImageOps.argb(
                (ImageOps.r(p) * gr).toInt().coerceIn(0, 255), (ImageOps.g(p) * gg).toInt().coerceIn(0, 255), (ImageOps.b(p) * gb).toInt().coerceIn(0, 255),
            )
        }
        // Where to cut: hand-held sweeps pivot around the body, not the lens, so near and far
        // things shift by different amounts (parallax — ~27 px between a 0.8 m laptop and a 1.5 m
        // wall per 10° step on the F34). No single alignment fits both, so instead of a straight
        // seam the cut follows the path where the two frames agree best (dynamic programming),
        // going around posters and text rather than through them, with a short feather.
        val seamX = seamPath(warped, at)
        for (y in 0 until frameH) {
            val cyy = y + at.y
            if (cyy < 0 || cyy >= canvasH) continue
            val cut = seamX[y]
            val bStart = cut - SEAM_FEATHER / 2
            for (x in 0 until frameW) {
                val p = warped[y * frameW + x]
                if (ImageOps.a(p) == 0) continue
                val cxx = x + at.x
                if (cxx < 0 || cxx >= maxCanvasW) continue
                val ci = cyy * maxCanvasW + cxx
                if (!filled[ci] || cxx >= bStart + SEAM_FEATHER) {
                    canvas[ci] = p; filled[ci] = true
                } else if (cxx >= bStart) {
                    val t = (cxx - bStart).toFloat() / SEAM_FEATHER
                    val q = canvas[ci]
                    canvas[ci] = ImageOps.argb(
                        (ImageOps.r(q) + (ImageOps.r(p) - ImageOps.r(q)) * t).toInt(),
                        (ImageOps.g(q) + (ImageOps.g(p) - ImageOps.g(q)) * t).toInt(),
                        (ImageOps.b(q) + (ImageOps.b(p) - ImageOps.b(q)) * t).toInt(),
                    )
                }
            }
        }
        if (placements.isEmpty()) { minY = at.y; maxY = at.y } else { minY = minOf(minY, at.y); maxY = maxOf(maxY, at.y) }
        rightEdge = maxOf(rightEdge, at.x + frameW)
    }

    /**
     * Minimum-difference top-to-bottom cut through the overlap of [warped] (placed at [at]) with
     * the canvas, in canvas x coordinates per frame row. Cost = |Δluma| + a gradient term (cuts
     * through edges cost more); the path moves at most one column per row. Kept inside the middle
     * 80% of the overlap, away from its warp-invalid edges.
     */
    internal fun seamPath(warped: IntArray, at: Placement): IntArray {
        val x0 = at.x; val x1 = minOf(rightEdge, at.x + frameW)
        val fallback = IntArray(frameH) { (x0 + x1) / 2 }
        if (x1 - x0 < SEAM_FEATHER * 3 || placements.isEmpty()) return IntArray(frameH) { x0 }
        val margin = (x1 - x0) / 10
        val lo = x0 + margin; val hi = x1 - margin
        val w = hi - lo
        if (w < 4) return fallback
        val big = 1e6f
        val cost = FloatArray(frameH * w)
        for (y in 0 until frameH) {
            val cyy = y + at.y
            for (i in 0 until w) {
                val cxx = lo + i
                val fx = cxx - at.x
                val p = warped[y * frameW + fx]
                val inCanvas = cyy in 0 until canvasH && filled[cyy * maxCanvasW + cxx]
                cost[y * w + i] = if (ImageOps.a(p) == 0 || !inCanvas) big else {
                    val q = canvas[cyy * maxCanvasW + cxx]
                    val d = kotlin.math.abs(ImageOps.luma(p) - ImageOps.luma(q)).toFloat()
                    val gx = if (fx + 1 < frameW) kotlin.math.abs(ImageOps.luma(warped[y * frameW + fx + 1]) - ImageOps.luma(p)) else 0
                    d + 0.3f * gx
                }
            }
        }
        // Accumulate (rows with no valid pixels just carry the previous row's costs).
        val acc = cost.copyOf()
        val from = IntArray(frameH * w)
        for (y in 1 until frameH) {
            for (i in 0 until w) {
                var bi = i; var bv = acc[(y - 1) * w + i]
                if (i > 0 && acc[(y - 1) * w + i - 1] < bv) { bv = acc[(y - 1) * w + i - 1]; bi = i - 1 }
                if (i < w - 1 && acc[(y - 1) * w + i + 1] < bv) { bv = acc[(y - 1) * w + i + 1]; bi = i + 1 }
                acc[y * w + i] = minOf(cost[y * w + i], big) + bv
                from[y * w + i] = bi
            }
        }
        var i = 0
        for (k in 1 until w) if (acc[(frameH - 1) * w + k] < acc[(frameH - 1) * w + i]) i = k
        val out = IntArray(frameH)
        for (y in frameH - 1 downTo 0) {
            out[y] = lo + i
            i = from[y * w + i]
        }
        return out
    }

    /** Crops to the band every frame covers (and trims the cylinder's empty corners). */
    fun finish(): Panorama? {
        if (placements.size < 2) return null
        // Vertical: rows covered by every frame, minus the warp's curved top/bottom edge.
        val curve = (focalPx * (1 / cos((frameW / 2f) / focalPx) - 1) * (frameH / 2f) / focalPx).roundToInt() + 2
        val top = maxY + curve
        val bottom = minY + frameH - curve
        // Horizontal: trim the warp's invalid side columns on the first/last frame.
        val sideTrim = (cx - focalPx * atan(cx / focalPx)).roundToInt().coerceAtLeast(0) + 1
        val left = sideTrim
        val right = rightEdge - sideTrim
        val w = right - left
        val h = bottom - top
        if (w <= frameW / 2 || h <= frameH / 3) return null
        val out = IntArray(w * h)
        for (y in 0 until h) System.arraycopy(canvas, (top + y) * maxCanvasW + left, out, y * w, w)
        return Panorama(out, w, h, placements.size)
    }
}
