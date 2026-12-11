package com.agentos.app.nutrition

import android.graphics.Bitmap
import android.content.Context
import android.util.Log
import com.agentos.app.native.executors.PaddleOcrEngine
import com.agentos.core.nutrition.Barcode
import com.agentos.core.nutrition.BarcodeReader
import com.agentos.core.nutrition.LabelParseResult
import com.agentos.core.nutrition.NutritionLabelParser
import com.agentos.core.nutrition.OcrToken

private const val TAG = "Nutrition"

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 1/2 — reads a nutrition panel from an upright photo: PP-OCR
 * (rotated boxes, the default 960 px detector input) → [NutritionLabelParser], and looks for a
 * product barcode in the same photo ([BarcodeReader]). Every OCR box is logged with its position,
 * which is what a real-capture test fixture is built from.
 *
 * Tried on real F34 captures (2026-11-19) and left out:
 *  - A 1920 px detector input: 3–5× slower (10–26 s), recovered no missing lines, made two
 *    readings worse.
 *  - A Qwen2-VL transcription fallback for lines OCR can't find (a slanted chilli-sauce paragraph
 *    on a textured red background, where the detector found only the "Energy" line at every size
 *    and threshold tried): 52–63 s per photo, and the better attempt wrote "Sodium 6.21" for the
 *    printed "Added Sugar 6.21" — a wrong nutrient no consistency check can catch. Such labels
 *    come back "couldn't read all of it", never with an unprinted value.
 */
class LabelReader(appContext: Context) {
    data class Result(val parse: LabelParseResult, val tokens: List<OcrToken>, val ocrMs: Long, val barcode: Barcode?, val barcodeMs: Long)

    private val ocr = PaddleOcrEngine(appContext, orientedBoxes = true)

    fun read(bitmap: Bitmap): Result {
        val t0 = System.currentTimeMillis()
        val lines = ocr.recognizeLines(bitmap)
        val tokens = lines.mapNotNull { l -> l.box?.let { OcrToken(l.text, it.left, it.top, it.right, it.bottom, l.confidence) } }
        val ocrMs = System.currentTimeMillis() - t0
        Log.i(TAG, "label OCR: ${tokens.size} boxes, ${bitmap.width}x${bitmap.height}, $ocrMs ms")
        tokens.forEach { Log.i(TAG, "box ${it.left},${it.top},${it.right},${it.bottom} conf=${"%.3f".format(java.util.Locale.ROOT, it.confidence)} text=${it.text}") }
        // Phase 2: the same photo is searched for a product barcode (ZXing, on the phone).
        val t1 = System.currentTimeMillis()
        val barcode = runCatching { BarcodeReader.decode(luminance(bitmap), bitmap.width, bitmap.height) }
            .onFailure { Log.w(TAG, "barcode read failed", it) }.getOrNull()
        val barcodeMs = System.currentTimeMillis() - t1
        Log.i(TAG, "barcode: ${barcode?.digits ?: "none"} (${barcode?.format ?: "-"}), $barcodeMs ms")
        return Result(NutritionLabelParser.parse(tokens), tokens, ocrMs, barcode, barcodeMs)
    }

    /** 8-bit luma (BT.601), row-major — ZXing's input. */
    private fun luminance(bitmap: Bitmap): ByteArray {
        val w = bitmap.width
        val h = bitmap.height
        val out = ByteArray(w * h)
        val row = IntArray(w)
        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            val base = y * w
            for (x in 0 until w) {
                val p = row[x]
                out[base + x] = (((p shr 16 and 0xFF) * 299 + (p shr 8 and 0xFF) * 587 + (p and 0xFF) * 114) / 1000).toByte()
            }
        }
        return out
    }
}
