package com.agentos.core.nutrition

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer

/** A product barcode read from a photo: the digits and their symbology. */
data class Barcode(val digits: String, val format: String)

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 2 — finds a retail product barcode (EAN-13/EAN-8/UPC-A/UPC-E)
 * in a photo, on the phone (ZXing core, Apache-2.0). Pure: takes 8-bit luminance, row-major.
 *
 * Product barcodes are often printed sideways on a pack (the real Hershey's capture), and ZXing's
 * 1D readers only scan rows, so the image is also tried rotated a quarter turn.
 *
 * **Two scales must agree** (full size, 60%, 40%), which stops one-off noise misreads; a sharp,
 * flat barcode reads at every scale. It is not a guarantee: a real F34 chilli-sauce jar, cropped
 * and tilted 4°, read as 0764823946142 for the printed 0784823948142 — two digits wrong, check
 * digit valid — at two scales, because the error comes from the jar's curve, not noise. (The
 * untilted photo reads nothing.) The guard against a wrong product is downstream: whenever values
 * come from a barcode lookup the card names the product and barcode, so the user can reject it.
 */
object BarcodeReader {
    private val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.UPC_A, BarcodeFormat.UPC_E),
        DecodeHintType.TRY_HARDER to true,
    )

    fun decode(luminance: ByteArray, width: Int, height: Int): Barcode? {
        require(luminance.size >= width * height) { "luminance is ${luminance.size} bytes for ${width}x$height" }
        val readings = SCALES.mapNotNull { scale ->
            val (lum, w, h) = if (scale == 1.0) Triple(luminance, width, height) else downscale(luminance, width, height, scale)
            if (w < 200 || h < 200) return@mapNotNull null
            decodeOnce(lum, w, h) ?: decodeOnce(rotate90(lum, w, h), h, w)
        }
        val (digits, votes) = readings.groupingBy { it.digits }.eachCount().maxByOrNull { it.value } ?: return null
        return if (votes >= MIN_AGREEING) readings.first { it.digits == digits } else null
    }

    private val SCALES = listOf(1.0, 0.6, 0.4)
    private const val MIN_AGREEING = 2

    /** Area-average downscale (each output pixel is the mean of the input pixels it covers). */
    internal fun downscale(lum: ByteArray, w: Int, h: Int, scale: Double): Triple<ByteArray, Int, Int> {
        val nw = (w * scale).toInt().coerceAtLeast(1)
        val nh = (h * scale).toInt().coerceAtLeast(1)
        val out = ByteArray(nw * nh)
        for (y in 0 until nh) {
            val y0 = y * h / nh
            val y1 = maxOf(y0 + 1, (y + 1) * h / nh)
            for (x in 0 until nw) {
                val x0 = x * w / nw
                val x1 = maxOf(x0 + 1, (x + 1) * w / nw)
                var sum = 0
                for (yy in y0 until y1) for (xx in x0 until x1) sum += lum[yy * w + xx].toInt() and 0xFF
                out[y * nw + x] = (sum / ((y1 - y0) * (x1 - x0))).toByte()
            }
        }
        return Triple(out, nw, nh)
    }

    private fun decodeOnce(lum: ByteArray, w: Int, h: Int): Barcode? {
        val source = PlanarYUVLuminanceSource(lum, w, h, 0, 0, w, h, false)
        val reader = MultiFormatReader().apply { setHints(hints) }
        return try {
            val r = reader.decodeWithState(BinaryBitmap(HybridBinarizer(source)))
            // UPC-A is EAN-13 with a leading 0; Open Food Facts keys products by the 13-digit form.
            val digits = if (r.barcodeFormat == BarcodeFormat.UPC_A && r.text.length == 12) "0${r.text}" else r.text
            Barcode(digits, r.barcodeFormat.name)
        } catch (_: NotFoundException) {
            null
        } catch (_: Exception) {
            null
        } finally {
            reader.reset()
        }
    }

    /** Quarter turn clockwise: (x, y) → (h − 1 − y, x). */
    internal fun rotate90(lum: ByteArray, w: Int, h: Int): ByteArray {
        val out = ByteArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) out[x * h + (h - 1 - y)] = lum[row + x]
        }
        return out
    }
}
