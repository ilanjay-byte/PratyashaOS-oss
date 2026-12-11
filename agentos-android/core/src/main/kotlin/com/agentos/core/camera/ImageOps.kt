package com.agentos.core.camera

/**
 * AGENTOS_CAMERA_PLAN.md phase 2 — small pure-Kotlin image operations on packed ARGB IntArrays,
 * shared by Portrait and Panorama. No android.* so they're JVM-testable; fast enough for one
 * full-resolution photo per tap (box blurs run on a downscaled copy).
 */
object ImageOps {
    fun a(p: Int) = p ushr 24
    fun r(p: Int) = (p shr 16) and 0xFF
    fun g(p: Int) = (p shr 8) and 0xFF
    fun b(p: Int) = p and 0xFF
    fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    fun luma(p: Int) = (r(p) * 77 + g(p) * 150 + b(p) * 29) shr 8

    /** Bilinear resize of an ARGB image. */
    fun resize(src: IntArray, w: Int, h: Int, nw: Int, nh: Int): IntArray {
        val out = IntArray(nw * nh)
        val sx = w.toFloat() / nw
        val sy = h.toFloat() / nh
        for (y in 0 until nh) {
            val fy = ((y + 0.5f) * sy - 0.5f).coerceIn(0f, (h - 1).toFloat())
            val y0 = fy.toInt(); val y1 = minOf(y0 + 1, h - 1); val wy = fy - y0
            for (x in 0 until nw) {
                val fx = ((x + 0.5f) * sx - 0.5f).coerceIn(0f, (w - 1).toFloat())
                val x0 = fx.toInt(); val x1 = minOf(x0 + 1, w - 1); val wx = fx - x0
                out[y * nw + x] = bilerp(src[y0 * w + x0], src[y0 * w + x1], src[y1 * w + x0], src[y1 * w + x1], wx, wy)
            }
        }
        return out
    }

    fun bilerp(p00: Int, p10: Int, p01: Int, p11: Int, wx: Float, wy: Float): Int {
        fun ch(c00: Int, c10: Int, c01: Int, c11: Int): Int {
            val top = c00 + (c10 - c00) * wx
            val bot = c01 + (c11 - c01) * wx
            return (top + (bot - top) * wy + 0.5f).toInt().coerceIn(0, 255)
        }
        return argb(ch(r(p00), r(p10), r(p01), r(p11)), ch(g(p00), g(p10), g(p01), g(p11)), ch(b(p00), b(p10), b(p01), b(p11)))
    }

    /** Bilinear resize of a single-channel float map. */
    fun resizeMap(src: FloatArray, w: Int, h: Int, nw: Int, nh: Int): FloatArray {
        val out = FloatArray(nw * nh)
        val sx = w.toFloat() / nw
        val sy = h.toFloat() / nh
        for (y in 0 until nh) {
            val fy = ((y + 0.5f) * sy - 0.5f).coerceIn(0f, (h - 1).toFloat())
            val y0 = fy.toInt(); val y1 = minOf(y0 + 1, h - 1); val wy = fy - y0
            for (x in 0 until nw) {
                val fx = ((x + 0.5f) * sx - 0.5f).coerceIn(0f, (w - 1).toFloat())
                val x0 = fx.toInt(); val x1 = minOf(x0 + 1, w - 1); val wx = fx - x0
                val top = src[y0 * w + x0] + (src[y0 * w + x1] - src[y0 * w + x0]) * wx
                val bot = src[y1 * w + x0] + (src[y1 * w + x1] - src[y1 * w + x0]) * wx
                out[y * nw + x] = top + (bot - top) * wy
            }
        }
        return out
    }

    /** Rotate an ARGB image clockwise by 0/90/180/270 degrees. Returns (pixels, newW, newH). */
    fun rotate(src: IntArray, w: Int, h: Int, degrees: Int): Triple<IntArray, Int, Int> {
        return when (((degrees % 360) + 360) % 360) {
            90 -> { val o = IntArray(w * h); for (y in 0 until h) for (x in 0 until w) o[x * h + (h - 1 - y)] = src[y * w + x]; Triple(o, h, w) }
            180 -> { val o = IntArray(w * h); for (i in src.indices) o[w * h - 1 - i] = src[i]; Triple(o, w, h) }
            270 -> { val o = IntArray(w * h); for (y in 0 until h) for (x in 0 until w) o[(w - 1 - x) * h + y] = src[y * w + x]; Triple(o, h, w) }
            else -> Triple(src.copyOf(), w, h)
        }
    }

    /** Rotates an ARGB image by a small angle about its centre (bilinear); pixels that come from
     *  outside the source — or from its transparent (alpha 0) areas — stay transparent. */
    fun rotateSmall(src: IntArray, w: Int, h: Int, radians: Double): IntArray {
        val out = IntArray(w * h)
        val c = kotlin.math.cos(radians).toFloat(); val s = kotlin.math.sin(radians).toFloat()
        val cx = (w - 1) / 2f; val cy = (h - 1) / 2f
        for (y in 0 until h) for (x in 0 until w) {
            // Inverse map: output (x,y) ← source rotated by −θ.
            val dx = x - cx; val dy = y - cy
            val sx = c * dx + s * dy + cx
            val sy = -s * dx + c * dy + cy
            if (sx < 0 || sy < 0 || sx > w - 1 || sy > h - 1) continue
            val x0 = sx.toInt(); val y0 = sy.toInt()
            val x1 = minOf(x0 + 1, w - 1); val y1 = minOf(y0 + 1, h - 1)
            val p00 = src[y0 * w + x0]; val p10 = src[y0 * w + x1]; val p01 = src[y1 * w + x0]; val p11 = src[y1 * w + x1]
            if (a(p00) == 0 || a(p10) == 0 || a(p01) == 0 || a(p11) == 0) continue
            out[y * w + x] = bilerp(p00, p10, p01, p11, sx - x0, sy - y0)
        }
        return out
    }

    /** Separable box blur, [passes] times (3 passes ≈ Gaussian). Clamped edges. */
    fun boxBlur(src: IntArray, w: Int, h: Int, radius: Int, passes: Int = 3): IntArray {
        if (radius <= 0) return src.copyOf()
        var a = src.copyOf()
        var b = IntArray(src.size)
        repeat(passes) {
            blurLine(a, b, w, h, radius, horizontal = true)
            blurLine(b, a, w, h, radius, horizontal = false)
        }
        return a
    }

    private fun blurLine(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val lines = if (horizontal) h else w
        val len = if (horizontal) w else h
        val div = 2 * r + 1
        for (l in 0 until lines) {
            fun idx(i: Int) = if (horizontal) l * w + i.coerceIn(0, len - 1) else i.coerceIn(0, len - 1) * w + l
            var sr = 0; var sg = 0; var sb = 0
            for (i in -r..r) { val p = src[idx(i)]; sr += r(p); sg += g(p); sb += b(p) }
            for (i in 0 until len) {
                dst[if (horizontal) l * w + i else i * w + l] = argb(sr / div, sg / div, sb / div)
                val add = src[idx(i + r + 1)]
                val sub = src[idx(i - r)]
                sr += r(add) - r(sub); sg += g(add) - g(sub); sb += b(add) - b(sub)
            }
        }
    }

    /** Box blur of a float map (mask feathering). */
    fun blurMap(src: FloatArray, w: Int, h: Int, radius: Int, passes: Int = 2): FloatArray {
        if (radius <= 0) return src.copyOf()
        var a = src.copyOf()
        val b = FloatArray(src.size)
        val div = 2f * radius + 1
        repeat(passes) {
            for (y in 0 until h) {
                var s = 0f
                for (i in -radius..radius) s += a[y * w + i.coerceIn(0, w - 1)]
                for (x in 0 until w) {
                    b[y * w + x] = s / div
                    s += a[y * w + (x + radius + 1).coerceIn(0, w - 1)] - a[y * w + (x - radius).coerceIn(0, w - 1)]
                }
            }
            for (x in 0 until w) {
                var s = 0f
                for (i in -radius..radius) s += b[i.coerceIn(0, h - 1) * w + x]
                for (y in 0 until h) {
                    a[y * w + x] = s / div
                    s += b[(y + radius + 1).coerceIn(0, h - 1) * w + x] - b[(y - radius).coerceIn(0, h - 1) * w + x]
                }
            }
        }
        return a
    }
}
