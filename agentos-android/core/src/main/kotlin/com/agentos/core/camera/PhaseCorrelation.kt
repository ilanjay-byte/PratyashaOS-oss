package com.agentos.core.camera

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Translation between two images by phase correlation (Kuglin & Hines 1975): the normalized
 * cross-power spectrum of two shifted images is a pure phase ramp whose inverse FFT is a single
 * peak at the shift. It uses the whole overlap at once, so it finds large shifts that a local
 * search around a (wrong) gyro prediction misses, and it ignores uniform brightness changes.
 * Classical signal processing, not ML. Pure Kotlin radix-2 FFT.
 */
object PhaseCorrelation {
    data class Shift(val dx: Int, val dy: Int, val confidence: Double)

    /**
     * Finds (dx, dy) with a(x + dx, y + dy) ≈ b(x, y). Inputs are luma maps (w×h, values < 0 mean
     * "no data", e.g. outside the cylindrical warp). [confidence] is the peak height over the mean
     * correlation magnitude; a clean match is typically > 15.
     */
    fun shift(a: FloatArray, b: FloatArray, w: Int, h: Int): Shift {
        val nw = nextPow2(w); val nh = nextPow2(h)
        val (ar, ai) = prepare(a, w, h, nw, nh)
        val (br, bi) = prepare(b, w, h, nw, nh)
        fft2(ar, ai, nw, nh, inverse = false)
        fft2(br, bi, nw, nh, inverse = false)
        // R = A · conj(B) / |A · conj(B)|
        for (i in ar.indices) {
            val re = ar[i] * br[i] + ai[i] * bi[i]
            val im = ai[i] * br[i] - ar[i] * bi[i]
            val mag = sqrt(re * re + im * im) + 1e-12
            ar[i] = re / mag; ai[i] = im / mag
        }
        fft2(ar, ai, nw, nh, inverse = true)
        var best = 0; var bestV = -Double.MAX_VALUE; var sum = 0.0
        for (i in ar.indices) { val v = ar[i]; sum += kotlin.math.abs(v); if (v > bestV) { bestV = v; best = i } }
        val px = best % nw; val py = best / nw
        // Peak at (px, py) means b is a shifted by −p; wrap to signed.
        val sx = if (px > nw / 2) px - nw else px
        val sy = if (py > nh / 2) py - nh else py
        return Shift(sx, sy, bestV / (sum / ar.size))
    }

    private fun nextPow2(n: Int): Int { var p = 1; while (p < n) p = p shl 1; return p }

    /** Mean-subtracted, Hann-windowed copy zero-padded to nw×nh (invalid pixels → 0). */
    private fun prepare(src: FloatArray, w: Int, h: Int, nw: Int, nh: Int): Pair<DoubleArray, DoubleArray> {
        var sum = 0.0; var n = 0
        for (v in src) if (v >= 0) { sum += v; n++ }
        val mean = if (n == 0) 0.0 else sum / n
        val re = DoubleArray(nw * nh)
        for (y in 0 until h) {
            val wy = 0.5 - 0.5 * cos(2 * PI * y / (h - 1).coerceAtLeast(1))
            for (x in 0 until w) {
                val v = src[y * w + x]
                if (v < 0) continue
                val wx = 0.5 - 0.5 * cos(2 * PI * x / (w - 1).coerceAtLeast(1))
                re[y * nw + x] = (v - mean) * wx * wy
            }
        }
        return re to DoubleArray(nw * nh)
    }

    private fun fft2(re: DoubleArray, im: DoubleArray, nw: Int, nh: Int, inverse: Boolean) {
        val rr = DoubleArray(nw); val ri = DoubleArray(nw)
        for (y in 0 until nh) {
            System.arraycopy(re, y * nw, rr, 0, nw); System.arraycopy(im, y * nw, ri, 0, nw)
            fft1(rr, ri, inverse)
            System.arraycopy(rr, 0, re, y * nw, nw); System.arraycopy(ri, 0, im, y * nw, nw)
        }
        val cr = DoubleArray(nh); val ci = DoubleArray(nh)
        for (x in 0 until nw) {
            for (y in 0 until nh) { cr[y] = re[y * nw + x]; ci[y] = im[y * nw + x] }
            fft1(cr, ci, inverse)
            for (y in 0 until nh) { re[y * nw + x] = cr[y]; im[y * nw + x] = ci[y] }
        }
    }

    /** In-place iterative radix-2 Cooley–Tukey FFT (inverse is unnormalized — only peak position matters). */
    private fun fft1(re: DoubleArray, im: DoubleArray, inverse: Boolean) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val ang = 2 * PI / len * (if (inverse) 1 else -1)
            val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cr = 1.0; var ci = 0.0
                for (k in 0 until len / 2) {
                    val ur = re[i + k]; val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cr - im[i + k + len / 2] * ci
                    val vi = re[i + k + len / 2] * ci + im[i + k + len / 2] * cr
                    re[i + k] = ur + vr; im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr; im[i + k + len / 2] = ui - vi
                    val ncr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
