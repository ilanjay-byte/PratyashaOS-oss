package com.agentos.app.ai

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.agentos.app.native.executors.OcrPage
import com.agentos.app.native.executors.RecognizedLine

private const val TAG = "HandwritingReader"

// Crops are downscaled to this height before the VLM reads them: ~60-75 image tokens instead of
// ~265 (median) at full resolution — on the F34 the same 41/45 handwritten drug names at ~1/13 of
// the time (phase_d/vlm_eval/F34_FEASIBILITY.md).
private const val READ_HEIGHT_PX = 64
private const val READ_INSTRUCTION = "Transcribe the text in this image exactly as written. Output only the text, nothing else."

/**
 * The hybrid reading step for prescription photos: PaddleOCR detects and reads every line; Qwen2-VL
 * re-reads the lines that matter — those whose OCR reading carries prescription-line evidence, plus
 * the line before and after each (handwriting often splits one Rx line across crops, and a garbled
 * OCR reading may not qualify on its own) — from the pixels, and its reading replaces the OCR text
 * for those lines. Everything else keeps its OCR reading, so the full-page text the backstop grounds
 * against is still there.
 *
 * On the F34 this read 41 of 45 handwritten drug names (OCR alone: 34) at a median ~24 s of VLM time
 * per photo (phase_d/vlm_eval/F34_FEASIBILITY.md). Qwen2-VL occasionally answers with box
 * coordinates instead of text; such readings (and blank ones) fall back to the OCR line.
 */
class HandwritingReader(private val appContext: Context) {

    data class Result(val text: String, val reread: Int, val fallbacks: Int, val vlmMs: Long, val readings: Map<Int, String>)

    /** [beforeLine] runs before each re-read with (lines done, lines chosen) — the caller's
     *  progress report and pause point; [Result.vlmMs] counts only the re-reads themselves. */
    suspend fun read(page: OcrPage, beforeLine: suspend (Int, Int) -> Unit = { _, _ -> }): Result {
        val chosen = selectLinesToReread(page.lines)
        val readings = mutableMapOf<Int, String>()
        var fallbacks = 0
        var ms = 0L
        for ((done, index) in chosen.withIndex()) {
            val crop = page.crops[index] ?: continue
            beforeLine(done, chosen.size)
            val small = downscaleToHeight(crop, READ_HEIGHT_PX)
            val t0 = System.nanoTime()
            val reading = runCatching {
                Qwen2VlEngine.readImage(appContext, rgbBytes(small), small.width, small.height, READ_INSTRUCTION).trim()
            }.onFailure { Log.w(TAG, "re-read of line $index failed, keeping OCR", it) }.getOrDefault("")
            ms += (System.nanoTime() - t0) / 1_000_000
            if (isUsableReading(reading)) readings[index] = reading else fallbacks++
            if (small !== crop) small.recycle()
        }
        // The projector is ~0.7 GB and only this step uses it; reloading it for the next photo costs
        // a few seconds, holding it through extraction risked the low-memory killer on the F34.
        Qwen2VlEngine.releaseVision()
        Log.i(TAG, "re-read ${chosen.size} of ${page.lines.size} lines in ${ms}ms, $fallbacks fell back to OCR")
        return Result(assembleText(page.lines, readings), chosen.size, fallbacks, ms, readings)
    }
}

/** Crop indices to re-read: every OCR line with prescription-line evidence and its neighbours in
 *  reading order — limited to crops that have an OCR line, in reading order. */
internal fun selectLinesToReread(lines: List<RecognizedLine>): List<Int> {
    val withLine = lines.map { it.crop }.toSet()
    val hits = lines.filter { hasPrescriptionLineEvidence(it.text) }.map { it.crop }
    return hits.flatMap { listOf(it - 1, it, it + 1) }.filter { it in withLine }.distinct().sorted()
}

private val BOX_COORDINATES = Regex("""^\s*\(?\s*\d+\s*,\s*\d+\s*\)?\s*,?\s*\(?\s*\d+\s*,\s*\d+""")

/** A VLM reading worth using: not blank, contains a letter or digit, and not the box coordinates
 *  Qwen2-VL sometimes emits instead of text (`(10,10),(985,985)`). */
internal fun isUsableReading(text: String): Boolean =
    text.isNotBlank() && text.any { it.isLetterOrDigit() } && !BOX_COORDINATES.containsMatchIn(text)

/** The page text in OCR reading order, each line replaced by its re-reading when there is one. */
internal fun assembleText(lines: List<RecognizedLine>, readings: Map<Int, String>): String =
    lines.joinToString("\n") { readings[it.crop] ?: it.text }

private fun downscaleToHeight(bitmap: Bitmap, height: Int): Bitmap {
    if (bitmap.height <= height) return bitmap
    val width = maxOf(1, Math.round(bitmap.width.toFloat() * height / bitmap.height))
    return Bitmap.createScaledBitmap(bitmap, width, height, true)
}

/** Packed RGB, 3 bytes per pixel, row-major — mtmd's bitmap format. */
private fun rgbBytes(bitmap: Bitmap): ByteArray {
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    val out = ByteArray(pixels.size * 3)
    for (i in pixels.indices) {
        val p = pixels[i]
        out[3 * i] = (p shr 16 and 0xFF).toByte()
        out[3 * i + 1] = (p shr 8 and 0xFF).toByte()
        out[3 * i + 2] = (p and 0xFF).toByte()
    }
    return out
}
