package com.agentos.app.nutrition

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.agentos.app.ai.Qwen2VlEngine
import com.agentos.core.nutrition.FoodDb
import com.agentos.core.nutrition.FoodMatch
import kotlin.math.roundToInt

private const val TAG = "PlateReader"

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 4 — spike, debug builds only: Qwen2-VL lists the dishes on a
 * plate photo, and each line is matched in the food database. **Not used in the product**: on 7
 * real F34 meal photos (2026-11-20/12-03) it named about 4 of ~15 items, invented dishes ("curd"
 * for a cup of tea), gave different answers for two shots of the same table, and took 36–119 s a
 * photo. Kept so a better on-device model can be measured the same way (READ_PLATE).
 */
class PlateReader(private val appContext: Context) {
    data class Result(val raw: String, val dishes: List<String>, val matches: List<Pair<String, FoodMatch?>>, val ms: Long, val width: Int, val height: Int)

    suspend fun read(bitmap: Bitmap, db: FoodDb, longSide: Int = DEFAULT_SIDE, instruction: String = INSTRUCTION): Result {
        val scale = minOf(1.0, longSide.toDouble() / maxOf(bitmap.width, bitmap.height))
        val small = if (scale < 1.0) Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).roundToInt(), (bitmap.height * scale).roundToInt(), true) else bitmap
        val t0 = System.currentTimeMillis()
        val raw = try {
            Qwen2VlEngine.readImage(appContext, rgbBytes(small), small.width, small.height, instruction, maxTokens = 96).trim()
        } finally {
            runCatching { Qwen2VlEngine.releaseVision() }
        }
        val ms = System.currentTimeMillis() - t0
        val dishes = parseDishList(raw)
        val matches = dishes.map { it to db.match(it) }
        Log.i(TAG, "plate ${small.width}x${small.height} in $ms ms: raw=${raw.replace("\n", " | ")} -> ${matches.map { (d, m) -> "$d=${m?.food?.id ?: "none"}" }}")
        if (small !== bitmap) small.recycle()
        return Result(raw, dishes, matches, ms, small.width, small.height)
    }

    companion object {
        const val DEFAULT_SIDE = 448
        // Plain list. Naming drink variants here ("black coffee, milk coffee…") made Qwen2-VL copy
        // them: on the real F34 snack photo it listed a "milk coffee" that wasn't there and dropped
        // the honey (2026-11-20). A plain "coffee"/"tea" is resolved on the card instead.
        const val INSTRUCTION = "List each food or dish on this plate, one per line, using its common Indian name if it is Indian " +
            "(for example: roti, dal, rice, sambar, idli, curd, sabzi). Output only the list."
    }
}

/** "1. Roti\n- dal\n* Rice and sambar" → [roti, dal, rice, sambar]: bullets, numbering and "and" split. */
internal fun parseDishList(raw: String): List<String> =
    raw.lines()
        .flatMap { it.split(',', ';') }
        .flatMap { it.split(Regex("""(?i)\s+and\s+""")) }
        .map { it.replace(Regex("""^\s*(?:[-*•]|\d+[.)])\s*"""), "").replace(Regex("""\(.*?\)"""), "").trim().trimEnd('.').trim().lowercase() }
        .filter { it.isNotEmpty() && it.length <= 40 && it.any(Char::isLetter) }
        .distinct()
        .take(10)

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
