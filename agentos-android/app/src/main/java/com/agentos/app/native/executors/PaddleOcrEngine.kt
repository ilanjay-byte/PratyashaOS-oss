package com.agentos.app.native.executors

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val DET_ASSET = "models/ppocr-v5-mobile/det.onnx"
private const val REC_ASSET = "models/ppocr-v5-mobile/rec.onnx"
private const val DICT_ASSET = "models/ppocr-v5-mobile/dict.txt"

// PP-OCRv5 mobile det/rec preprocessing + DBPostProcess defaults — verified against the actual
// bundled ONNX graphs (input/output tensor shapes inspected directly with onnxruntime, not
// assumed) and against PaddleOCR's own upstream config,
// configs/det/PP-OCRv5/PP-OCRv5_mobile_det.yml: NormalizeImage(scale=1/255,
// mean=[0.485,0.456,0.406], std=[0.229,0.224,0.225]) for the detector, DBPostProcess(thresh=0.3,
// box_thresh=0.6, unclip_ratio=1.5). PaddleOCR's own pipeline loads images via OpenCV (BGR), and
// NormalizeImage never reorders channels — so these mean/std values apply in BGR order, not RGB;
// getting this backwards wouldn't error, it would just silently degrade accuracy, so channel
// order is applied explicitly below rather than left implicit.
private const val DET_LIMIT_SIDE = 960
private val DET_MEAN_BGR = floatArrayOf(0.406f, 0.456f, 0.485f) // B, G, R order to match a BGR tensor
private val DET_STD_BGR = floatArrayOf(0.225f, 0.224f, 0.229f)
private const val DET_THRESH = 0.3f
private const val DET_BOX_THRESH = 0.6f
private const val DET_UNCLIP_RATIO = 1.5f
private const val DET_MIN_SIDE = 3

// Recognizer: mean=[127.5,127.5,127.5], scale=1/127.5 per PP-OCRv5_mobile_rec.yml — maps
// 0..255 to -1..1. Fixed input height 48 (the bundled rec.onnx's own declared input shape,
// [N,3,48,W] with W dynamic — verified, not assumed).
private const val REC_HEIGHT = 48
private const val REC_MAX_WIDTH = 1600 // bounds compute on an unusually wide crop; not a real PP-OCR constant

data class TextBox(val left: Int, val top: Int, val right: Int, val bottom: Int, val score: Float)
/** [crop] is the index of the detected box the line came from (rotated-box path only, else -1),
 *  so two recognizers' outputs over the same crops can be aligned. [box] is where the line sits
 *  in the photo (axis-aligned bounds), which the nutrition-label parser needs to rebuild table
 *  rows and columns (AGENTOS_NUTRITION_PLAN.md Phase 1). */
data class RecognizedLine(val text: String, val confidence: Float, val crop: Int = -1, val box: TextBox? = null)

/** Where ONNX Runtime runs the OCR models. [CPU] is ORT's default session (production);
 *  the others are the OCR model experiment's (phase_d/ocr_eval) debug-replay knobs. */
enum class OcrAccelerator { CPU, XNNPACK, NNAPI, NNAPI_FP16 }

/** Wall-clock split of the last [PaddleOcrEngine.recognizeLines] call; [loadMs] is non-zero only
 *  on the call that created the sessions. */
data class OcrTimings(val loadMs: Long, val detMs: Long, val recMs: Long, val crops: Int)

/** [PaddleOcrEngine.recognizePage]'s result: the recognized lines in reading order plus every
 *  detected line's upright crop, keyed by [RecognizedLine.crop] (including crops recognized as
 *  blank), so a second reader can re-read chosen lines from the pixels. */
class OcrPage(val lines: List<RecognizedLine>, val crops: Map<Int, Bitmap>)

/**
 * DB postprocessing — pure, no Android/Bitmap/ONNX dependency, so it's directly unit-testable
 * the same "extract the pure branch" way [com.agentos.app.ai.parsePrescriptionMedications] and
 * [com.agentos.app.ai.dropFabricatedMedications] already are. `probMap` is the detector's raw
 * row-major [height x width] probability output (already sigmoid-activated — confirmed
 * empirically: values observed in 0..1, no separate sigmoid needed here).
 *
 * Deliberately axis-aligned, not PaddleOCR's own oriented minAreaRect + Vatti-clipping unclip —
 * AGENTOS_HANDWRITTEN_PRESCRIPTION_OCR_PLAN.md Phase 4's own scoping note: this is a first
 * integration spike, and every real capture in this app's existing camera pipeline is close to
 * upright already (no deskew step exists anywhere in this codebase), so an oriented-box
 * implementation wasn't judged worth the added risk of a subtly wrong rotation/clipping
 * implementation for this pass. The unclip distance formula itself (area * unclipRatio /
 * perimeter) is PP-OCR's own real Vatti-offset formula, just applied to all 4 sides of an
 * axis-aligned box instead of a rotated polygon.
 */
internal fun extractTextBoxes(
    probMap: FloatArray,
    width: Int,
    height: Int,
    thresh: Float = DET_THRESH,
    boxThresh: Float = DET_BOX_THRESH,
    unclipRatio: Float = DET_UNCLIP_RATIO,
    minSide: Int = DET_MIN_SIDE,
): List<TextBox> {
    val visited = BooleanArray(width * height)
    val boxes = mutableListOf<TextBox>()
    val stackX = IntArray(width * height)
    val stackY = IntArray(width * height)
    for (startY in 0 until height) {
        for (startX in 0 until width) {
            val startIdx = startY * width + startX
            if (visited[startIdx] || probMap[startIdx] <= thresh) continue
            var sp = 0
            stackX[sp] = startX
            stackY[sp] = startY
            sp++
            visited[startIdx] = true
            var minX = startX
            var maxX = startX
            var minY = startY
            var maxY = startY
            var sum = 0.0
            var count = 0
            while (sp > 0) {
                sp--
                val x = stackX[sp]
                val y = stackY[sp]
                val idx = y * width + x
                sum += probMap[idx]
                count++
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                if (x > 0) {
                    val n = idx - 1
                    if (!visited[n] && probMap[n] > thresh) { visited[n] = true; stackX[sp] = x - 1; stackY[sp] = y; sp++ }
                }
                if (x < width - 1) {
                    val n = idx + 1
                    if (!visited[n] && probMap[n] > thresh) { visited[n] = true; stackX[sp] = x + 1; stackY[sp] = y; sp++ }
                }
                if (y > 0) {
                    val n = idx - width
                    if (!visited[n] && probMap[n] > thresh) { visited[n] = true; stackX[sp] = x; stackY[sp] = y - 1; sp++ }
                }
                if (y < height - 1) {
                    val n = idx + width
                    if (!visited[n] && probMap[n] > thresh) { visited[n] = true; stackX[sp] = x; stackY[sp] = y + 1; sp++ }
                }
            }
            val meanScore = (sum / count).toFloat()
            if (meanScore < boxThresh) continue
            val w = maxX - minX + 1
            val h = maxY - minY + 1
            if (w < minSide || h < minSide) continue
            val area = (w * h).toDouble()
            val perimeter = (2 * (w + h)).toDouble()
            val distance = area * unclipRatio / perimeter
            val expLeft = (minX - distance).toInt().coerceAtLeast(0)
            val expTop = (minY - distance).toInt().coerceAtLeast(0)
            val expRight = (maxX + distance).toInt().coerceAtMost(width - 1)
            val expBottom = (maxY + distance).toInt().coerceAtMost(height - 1)
            boxes.add(TextBox(expLeft, expTop, expRight, expBottom, meanScore))
        }
    }
    return boxes
}

data class Pt(val x: Float, val y: Float)

/** A rotated text box: corners in PaddleOCR's get_mini_boxes order (top-left, top-right,
 *  bottom-right, bottom-left), so the text runs from [points]`[0]` to [points]`[1]`. */
data class OrientedBox(val points: List<Pt>, val score: Float) {
    fun bounds(): TextBox = TextBox(
        left = points.minOf { it.x }.toInt(), top = points.minOf { it.y }.toInt(),
        right = points.maxOf { it.x }.toInt(), bottom = points.maxOf { it.y }.toInt(), score = score,
    )
}

/**
 * PaddleOCR's own DBPostProcess (`db_postprocess.py`, box_type "quad", score_mode "fast"),
 * replacing [extractTextBoxes]'s axis-aligned simplification. phase_d/FROZEN_REPLAY_RESULTS.md
 * follow-up: on a handwritten line that slopes, the axis-aligned bounding box is several times
 * taller than the text, and unclipping by (box area * ratio / perimeter) pads it further — D14's
 * Rx line became a 120px-tall crop of a 50px line plus the "Rx" heading, which the recognizer
 * reads as blank, so the line vanished. Here, per connected region:
 *   1. minimum-area rotated rectangle around its pixels (get_mini_boxes / cv2.minAreaRect);
 *      dropped if its short side < minSide;
 *   2. score = mean probability inside that rectangle (box_score_fast); dropped if < boxThresh;
 *   3. unclip by d = area * unclipRatio / perimeter of the *rotated* rectangle — the Vatti offset
 *      of a rectangle's minAreaRect is the rectangle grown by d on every side, so this equals
 *      pyclipper + minAreaRect exactly; dropped if the short side < minSide + 2.
 * Regions are 4-connected (as [extractTextBoxes]); cv2.findContours is 8-connected.
 */
internal fun extractOrientedTextBoxes(
    probMap: FloatArray,
    width: Int,
    height: Int,
    thresh: Float = DET_THRESH,
    boxThresh: Float = DET_BOX_THRESH,
    unclipRatio: Float = DET_UNCLIP_RATIO,
    minSide: Int = DET_MIN_SIDE,
): List<OrientedBox> {
    val visited = BooleanArray(width * height)
    val stack = IntArray(width * height)
    val rowMin = IntArray(height)
    val rowMax = IntArray(height)
    val boxes = mutableListOf<OrientedBox>()
    for (start in 0 until width * height) {
        if (visited[start] || probMap[start] <= thresh) continue
        rowMin.fill(Int.MAX_VALUE)
        rowMax.fill(Int.MIN_VALUE)
        var sp = 0
        stack[sp++] = start
        visited[start] = true
        while (sp > 0) {
            val idx = stack[--sp]
            val x = idx % width
            val y = idx / width
            if (x < rowMin[y]) rowMin[y] = x
            if (x > rowMax[y]) rowMax[y] = x
            if (x > 0 && !visited[idx - 1] && probMap[idx - 1] > thresh) { visited[idx - 1] = true; stack[sp++] = idx - 1 }
            if (x < width - 1 && !visited[idx + 1] && probMap[idx + 1] > thresh) { visited[idx + 1] = true; stack[sp++] = idx + 1 }
            if (y > 0 && !visited[idx - width] && probMap[idx - width] > thresh) { visited[idx - width] = true; stack[sp++] = idx - width }
            if (y < height - 1 && !visited[idx + width] && probMap[idx + width] > thresh) { visited[idx + width] = true; stack[sp++] = idx + width }
        }
        // Each row's leftmost and rightmost pixel have the same convex hull as the whole region.
        val extremes = mutableListOf<Pt>()
        for (y in 0 until height) {
            if (rowMin[y] == Int.MAX_VALUE) continue
            extremes.add(Pt(rowMin[y].toFloat(), y.toFloat()))
            if (rowMax[y] != rowMin[y]) extremes.add(Pt(rowMax[y].toFloat(), y.toFloat()))
        }
        val rect = minAreaRect(convexHull(extremes))
        if (min(rect.w, rect.h) < minSide) continue
        val score = meanInsideQuad(probMap, width, height, rect.corners())
        if (score < boxThresh) continue
        val distance = rect.w * rect.h * unclipRatio / (2 * (rect.w + rect.h))
        val grown = rect.copy(w = rect.w + 2 * distance, h = rect.h + 2 * distance)
        if (min(grown.w, grown.h) < minSide + 2) continue
        val clamped = orderCorners(grown.corners()).map {
            Pt(it.x.coerceIn(0f, width.toFloat()), it.y.coerceIn(0f, height.toFloat()))
        }
        boxes.add(OrientedBox(clamped, score))
    }
    return boxes
}

/** Rotated rectangle: centre, side lengths along unit axis (ux, uy) and its normal (-uy, ux). */
internal data class RotatedRect(val cx: Float, val cy: Float, val w: Float, val h: Float, val ux: Float, val uy: Float) {
    fun corners(): List<Pt> {
        val ax = ux * w / 2; val ay = uy * w / 2
        val bx = -uy * h / 2; val by = ux * h / 2
        return listOf(
            Pt(cx - ax - bx, cy - ay - by), Pt(cx + ax - bx, cy + ay - by),
            Pt(cx + ax + bx, cy + ay + by), Pt(cx - ax + bx, cy - ay + by),
        )
    }
}

/** Andrew's monotone chain; returns the hull counter-clockwise without repeating the start. */
internal fun convexHull(points: List<Pt>): List<Pt> {
    val pts = points.distinct().sortedWith(compareBy({ it.x }, { it.y }))
    if (pts.size < 3) return pts
    fun cross(o: Pt, a: Pt, b: Pt) = (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
    val hull = ArrayList<Pt>(2 * pts.size)
    for (p in pts) {
        while (hull.size >= 2 && cross(hull[hull.size - 2], hull[hull.size - 1], p) <= 0) hull.removeAt(hull.size - 1)
        hull.add(p)
    }
    val lowerSize = hull.size + 1
    for (p in pts.asReversed().drop(1)) {
        while (hull.size >= lowerSize && cross(hull[hull.size - 2], hull[hull.size - 1], p) <= 0) hull.removeAt(hull.size - 1)
        hull.add(p)
    }
    hull.removeAt(hull.size - 1)
    return hull
}

/** Minimum-area enclosing rectangle by rotating calipers — the optimum has a side collinear with
 *  a hull edge. Degenerate hulls (a point or a segment) give a zero-width/height rectangle. */
internal fun minAreaRect(hull: List<Pt>): RotatedRect {
    if (hull.isEmpty()) return RotatedRect(0f, 0f, 0f, 0f, 1f, 0f)
    if (hull.size == 1) return RotatedRect(hull[0].x, hull[0].y, 0f, 0f, 1f, 0f)
    var best: RotatedRect? = null
    var bestArea = Float.MAX_VALUE
    for (i in hull.indices) {
        val a = hull[i]
        val b = hull[(i + 1) % hull.size]
        val len = kotlin.math.hypot(b.x - a.x, b.y - a.y)
        if (len == 0f) continue
        val ux = (b.x - a.x) / len
        val uy = (b.y - a.y) / len
        var minU = Float.MAX_VALUE; var maxU = -Float.MAX_VALUE
        var minV = Float.MAX_VALUE; var maxV = -Float.MAX_VALUE
        for (p in hull) {
            val u = p.x * ux + p.y * uy
            val v = -p.x * uy + p.y * ux
            if (u < minU) minU = u; if (u > maxU) maxU = u
            if (v < minV) minV = v; if (v > maxV) maxV = v
        }
        val area = (maxU - minU) * (maxV - minV)
        if (area < bestArea) {
            bestArea = area
            val cu = (minU + maxU) / 2
            val cv = (minV + maxV) / 2
            // Keep the long side as "w" with its axis pointing rightwards, so corners() starts at
            // the text's start for any near-horizontal line.
            var r = RotatedRect(cu * ux - cv * uy, cu * uy + cv * ux, maxU - minU, maxV - minV, ux, uy)
            if (r.h > r.w) r = RotatedRect(r.cx, r.cy, r.h, r.w, -uy, ux)
            if (r.ux < 0) r = r.copy(ux = -r.ux, uy = -r.uy)
            best = r
        }
    }
    return best ?: RotatedRect(hull[0].x, hull[0].y, 0f, 0f, 1f, 0f)
}

/** PaddleOCR get_mini_boxes' corner order: of the two leftmost points the upper is top-left, of
 *  the two rightmost the upper is top-right. */
internal fun orderCorners(corners: List<Pt>): List<Pt> {
    val byX = corners.sortedBy { it.x }
    val (tl, bl) = byX.take(2).sortedBy { it.y }.let { it[0] to it[1] }
    val (tr, br) = byX.drop(2).sortedBy { it.y }.let { it[0] to it[1] }
    return listOf(tl, tr, br, bl)
}

/** box_score_fast: mean of the probability map over the pixels inside a convex quad. */
internal fun meanInsideQuad(probMap: FloatArray, width: Int, height: Int, quad: List<Pt>): Float {
    val x0 = quad.minOf { it.x }.toInt().coerceIn(0, width - 1)
    val x1 = kotlin.math.ceil(quad.maxOf { it.x }).toInt().coerceIn(0, width - 1)
    val y0 = quad.minOf { it.y }.toInt().coerceIn(0, height - 1)
    val y1 = kotlin.math.ceil(quad.maxOf { it.y }).toInt().coerceIn(0, height - 1)
    var sum = 0.0
    var count = 0
    for (y in y0..y1) for (x in x0..x1) {
        if (insideConvex(quad, x.toFloat(), y.toFloat())) { sum += probMap[y * width + x]; count++ }
    }
    return if (count == 0) 0f else (sum / count).toFloat()
}

private fun insideConvex(quad: List<Pt>, x: Float, y: Float): Boolean {
    var sign = 0
    for (i in quad.indices) {
        val a = quad[i]
        val b = quad[(i + 1) % quad.size]
        val c = (b.x - a.x) * (y - a.y) - (b.y - a.y) * (x - a.x)
        if (kotlin.math.abs(c) < 1e-3f) continue // on the edge counts as inside
        val s = if (c > 0) 1 else -1
        if (sign == 0) sign = s else if (s != sign) return false
    }
    return true
}

/**
 * Groups detected boxes into rows (a box joins the most recent row if its vertical center falls
 * inside that row's existing Y-range) then sorts left-to-right within each row, top-to-bottom
 * across rows — approximates real prescription reading order without needing true document
 * layout analysis. Pure, unit-testable.
 */
internal fun sortReadingOrder(boxes: List<TextBox>): List<TextBox> {
    val sorted = boxes.sortedBy { it.top }
    val rows = mutableListOf<MutableList<TextBox>>()
    for (box in sorted) {
        val centerY = (box.top + box.bottom) / 2
        val row = rows.lastOrNull { r -> r.any { centerY in it.top..it.bottom } }
        if (row != null) row.add(box) else rows.add(mutableListOf(box))
    }
    return rows.sortedBy { r -> r.minOf { it.top } }.flatMap { r -> r.sortedBy { it.left } }
}

/**
 * Collapses per-line results into [PaddleOcrEngine.recognize]'s (text, confidence) — pure.
 * Confidence is the character-weighted mean of line confidences, so long header/advice lines
 * dominate it; that's the property phase_d/calibration/RESULTS.md measured, kept unchanged here.
 */
internal fun summarizeLines(lines: List<RecognizedLine>): Pair<String, Float> {
    val text = lines.joinToString("\n") { it.text }
    val totalChars = lines.sumOf { it.text.length }
    val confidence = if (totalChars == 0) {
        0f
    } else {
        (lines.sumOf { it.confidence.toDouble() * it.text.length } / totalChars).toFloat()
    }
    return text to confidence
}

/**
 * CTC greedy decode — pure, no Android/ONNX dependency. `logits` is the recognizer's raw
 * row-major [seqLen x numClasses] output, already softmax-normalized (confirmed empirically:
 * per-timestep values sum to ~1.0, so no separate softmax is applied here). Class index 0 is
 * the CTC blank; indices `1..dict.size` map onto `dict` (file order); the final index
 * (`dict.size + 1`) is a literal space — PP-OCR's own CTCLabelDecode convention
 * (`['blank'] + dict_lines + [' ']`), confirmed against the bundled rec.onnx's real 18385
 * output classes matching `dict.txt`'s 18383 lines + 2 exactly.
 */
internal fun ctcGreedyDecode(logits: FloatArray, seqLen: Int, numClasses: Int, dict: List<String>): RecognizedLine {
    val sb = StringBuilder()
    val confidences = mutableListOf<Float>()
    var prevIndex = -1
    for (t in 0 until seqLen) {
        val base = t * numClasses
        var bestIdx = 0
        var bestVal = logits[base]
        for (c in 1 until numClasses) {
            val v = logits[base + c]
            if (v > bestVal) {
                bestVal = v
                bestIdx = c
            }
        }
        if (bestIdx != 0 && bestIdx != prevIndex) {
            val ch = when {
                bestIdx in 1..dict.size -> dict[bestIdx - 1]
                bestIdx == dict.size + 1 -> " "
                else -> ""
            }
            sb.append(ch)
            confidences.add(bestVal)
        }
        prevIndex = bestIdx
    }
    val meanConf = if (confidences.isEmpty()) 0f else confidences.average().toFloat()
    return RecognizedLine(sb.toString(), meanConf)
}

/**
 * PP-OCRv5 mobile (Apache-2.0) detection + recognition via ONNX Runtime, replacing
 * [TesseractOcrEngine] specifically for [ReadPrescriptionExecutor] —
 * AGENTOS_HANDWRITTEN_PRESCRIPTION_OCR_PLAN.md Phase 4's research spike recommended this over
 * TrOCR (recognition-only, needs a separately paired detector) and a Tesseract fine-tune (needs
 * a training corpus this project doesn't have). Same `(text, confidence)` return shape as
 * [TesseractOcrEngine.recognize] on purpose, so [ReadPrescriptionExecutor] only needs to swap
 * which engine it constructs, not its own logic.
 *
 * [TesseractOcrEngine]/[CameraOcrExecutor] are deliberately untouched — this spike only replaces
 * OCR for the prescription-specific capability under test, not the general-purpose "scan this
 * text" feature, matching the plan's own scoping.
 */
class PaddleOcrEngine(
    private val appContext: Context,
    /** PaddleOCR's rotated boxes and perspective crops ([extractOrientedTextBoxes]) instead of
     *  axis-aligned ones. Off by default — production is unchanged until a held-out result says
     *  otherwise; the frozen-replay harness turns it on. */
    private val orientedBoxes: Boolean = false,
    /** OCR model experiment (phase_d/ocr_eval), debug replay only: a recognizer ONNX file and its
     *  character dictionary to use instead of the bundled PP-OCRv5 mobile rec.onnx/dict.txt. The
     *  detector is always the bundled one. Null = bundled (production). */
    private val recModelOverride: File? = null,
    private val recDictOverride: File? = null,
    /** Fixed-input-shape experiment (NNAPI only partitions static shapes): a detector ONNX file
     *  whose input is fixed to the size [buildDetInput] produces for this camera, and a fixed
     *  recognizer width — each line is resized to height 48 keeping its aspect (squeezed only past
     *  this width) and zero-padded on the right, as PaddleOCR's resize_norm_img pads. */
    private val detModelOverride: File? = null,
    private val recFixedWidth: Int? = null,
    private val accelerator: OcrAccelerator = OcrAccelerator.CPU,
    /** Longest side the detector sees. 960 (PaddleOCR's default) is what the prescription study
     *  measured and stays the default. Nutrition labels pass a larger size: their print is small
     *  enough that a 4080 px photo shrunk to 960 loses whole lines (AGENTOS_NUTRITION_PLAN.md). */
    private val detLimitSide: Int = DET_LIMIT_SIDE,
    /** Probability cut for text pixels. Higher separates tightly spaced, slanted lines that the
     *  default 0.3 merges into one discarded blob (a real chilli-sauce label paragraph). */
    private val detThresh: Float = DET_THRESH,
) {
    private val env = OrtEnvironment.getEnvironment()

    /** Timing of the most recent [recognizeLines] call. */
    var lastTimings: OcrTimings? = null
        private set
    private var detSession: OrtSession? = null
    private var recSession: OrtSession? = null
    private var dict: List<String>? = null

    /** Returns (recognizedText, meanConfidence 0f..1f) — same contract as
     *  [TesseractOcrEngine.recognize]. */
    fun recognize(bitmap: Bitmap): Pair<String, Float> = summarizeLines(recognizeLines(bitmap))

    /**
     * The per-line results [recognize] collapses, in reading order. Exposed so
     * [ReadPrescriptionExecutor] can log each line's own confidence — phase_d/calibration/
     * RESULTS.md's finding that the document-level mean barely moves when a single drug line is
     * garbled, so evaluating a per-Rx-line gate needs the per-line numbers on record.
     */
    fun recognizeLines(bitmap: Bitmap): List<RecognizedLine> {
        val t0 = System.nanoTime()
        val loaded = detSession != null && recSession != null && dict != null
        ensureLoaded()
        val t1 = System.nanoTime()
        val det = detSession ?: return emptyList()
        val rec = recSession ?: return emptyList()
        val dictionary = dict ?: return emptyList()

        val (detInput, detW, detH, scaleX, scaleY) = buildDetInput(bitmap)
        val probMap = runDetector(det, detInput, detW, detH)
        val t2 = System.nanoTime()
        if (orientedBoxes) {
            val (lines, crops) = recognizeOriented(bitmap, probMap, detW, detH, scaleX, scaleY, rec, dictionary)
            lastTimings = OcrTimings(if (loaded) 0 else (t1 - t0) / 1_000_000, (t2 - t1) / 1_000_000, (System.nanoTime() - t2) / 1_000_000, crops)
            return lines
        }
        val boxesInDetSpace = extractTextBoxes(probMap, detW, detH, thresh = detThresh)
        val boxesInBitmapSpace = boxesInDetSpace.map {
            TextBox(
                left = (it.left / scaleX).toInt().coerceIn(0, bitmap.width - 1),
                top = (it.top / scaleY).toInt().coerceIn(0, bitmap.height - 1),
                right = (it.right / scaleX).toInt().coerceIn(0, bitmap.width - 1),
                bottom = (it.bottom / scaleY).toInt().coerceIn(0, bitmap.height - 1),
                score = it.score,
            )
        }
        val orderedBoxes = sortReadingOrder(boxesInBitmapSpace)

        val lines = mutableListOf<RecognizedLine>()
        for (box in orderedBoxes) {
            val w = box.right - box.left + 1
            val h = box.bottom - box.top + 1
            if (w < 1 || h < 1) continue
            val crop = Bitmap.createBitmap(bitmap, box.left, box.top, w, h)
            val (recInput, recW) = buildRecInput(crop)
            val line = runRecognizer(rec, recInput, recW, dictionary).copy(box = box)
            if (line.text.isNotBlank()) lines.add(line)
        }
        lastTimings = OcrTimings(if (loaded) 0 else (t1 - t0) / 1_000_000, (t2 - t1) / 1_000_000, (System.nanoTime() - t2) / 1_000_000, orderedBoxes.size)
        return lines
    }

    /**
     * [recognizeLines] on the rotated-box path, also returning every line's crop — what
     * [com.agentos.app.ai.HandwritingReader] re-reads with Qwen2-VL. Requires `orientedBoxes`.
     */
    fun recognizePage(bitmap: Bitmap): OcrPage {
        check(orientedBoxes) { "recognizePage needs the rotated-box path (orientedBoxes = true)" }
        val t0 = System.nanoTime()
        val loaded = detSession != null && recSession != null && dict != null
        ensureLoaded()
        val t1 = System.nanoTime()
        val det = detSession ?: return OcrPage(emptyList(), emptyMap())
        val rec = recSession ?: return OcrPage(emptyList(), emptyMap())
        val dictionary = dict ?: return OcrPage(emptyList(), emptyMap())
        val (detInput, detW, detH, scaleX, scaleY) = buildDetInput(bitmap)
        val probMap = runDetector(det, detInput, detW, detH)
        val t2 = System.nanoTime()
        val crops = mutableMapOf<Int, Bitmap>()
        val (lines, n) = recognizeOriented(bitmap, probMap, detW, detH, scaleX, scaleY, rec, dictionary, crops)
        lastTimings = OcrTimings(if (loaded) 0 else (t1 - t0) / 1_000_000, (t2 - t1) / 1_000_000, (System.nanoTime() - t2) / 1_000_000, n)
        return OcrPage(lines, crops)
    }

    // PaddleOCR's get_rotate_crop_image: perspective-warp each rotated box to an upright
    // rectangle (width/height = the longer of each pair of opposite sides), and turn crops at
    // least 1.5x taller than wide a quarter-turn counter-clockwise (np.rot90). Pixels outside the
    // photo are white rather than BORDER_REPLICATE — the background here is paper.
    private fun recognizeOriented(
        bitmap: Bitmap, probMap: FloatArray, detW: Int, detH: Int, scaleX: Float, scaleY: Float,
        rec: OrtSession, dictionary: List<String>, keepCrops: MutableMap<Int, Bitmap>? = null,
    ): Pair<List<RecognizedLine>, Int> {
        val boxes = extractOrientedTextBoxes(probMap, detW, detH, thresh = detThresh).map { box ->
            OrientedBox(box.points.map { Pt(it.x / scaleX, it.y / scaleY) }, box.score)
        }
        val remaining = boxes.toMutableList()
        val ordered = sortReadingOrder(boxes.map { it.bounds() }).map { bounds ->
            remaining.first { it.bounds() == bounds }.also { remaining.remove(it) }
        }
        val lines = mutableListOf<RecognizedLine>()
        for ((index, box) in ordered.withIndex()) {
            val (tl, tr, br, bl) = box.points
            val cropW = max(kotlin.math.hypot(tr.x - tl.x, tr.y - tl.y), kotlin.math.hypot(br.x - bl.x, br.y - bl.y)).roundToInt()
            val cropH = max(kotlin.math.hypot(bl.x - tl.x, bl.y - tl.y), kotlin.math.hypot(br.x - tr.x, br.y - tr.y)).roundToInt()
            if (cropW < 1 || cropH < 1) continue
            val matrix = Matrix()
            matrix.setPolyToPoly(
                floatArrayOf(tl.x, tl.y, tr.x, tr.y, br.x, br.y, bl.x, bl.y), 0,
                floatArrayOf(0f, 0f, cropW.toFloat(), 0f, cropW.toFloat(), cropH.toFloat(), 0f, cropH.toFloat()), 0, 4,
            )
            var crop = Bitmap.createBitmap(cropW, cropH, Bitmap.Config.ARGB_8888)
            Canvas(crop).apply {
                drawColor(Color.WHITE)
                drawBitmap(bitmap, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
            }
            if (cropH >= 1.5f * cropW) {
                crop = Bitmap.createBitmap(crop, 0, 0, cropW, cropH, Matrix().apply { postRotate(-90f) }, true)
            }
            val (recInput, recW) = buildRecInput(crop)
            val line = runRecognizer(rec, recInput, recW, dictionary).copy(crop = index, box = box.bounds())
            if (line.text.isNotBlank()) lines.add(line)
            keepCrops?.put(index, crop)
        }
        return lines to ordered.size
    }

    private fun ensureLoaded() {
        if (detSession != null && recSession != null && dict != null) return
        val detFile = copyAssetToInternalStorage(DET_ASSET, "ppocr-det.onnx")
        val recFile = copyAssetToInternalStorage(REC_ASSET, "ppocr-rec.onnx")
        detSession = createSession((detModelOverride ?: detFile).absolutePath)
        recSession = createSession((recModelOverride ?: recFile).absolutePath)
        dict = recDictOverride?.readLines()?.map { it.trimEnd('\r') }
            ?: appContext.assets.open(DICT_ASSET).bufferedReader().useLines { it.toList() }
    }

    // CPU keeps ORT's default-options overload, byte-for-byte the production session.
    private fun createSession(path: String): OrtSession = when (accelerator) {
        OcrAccelerator.CPU -> env.createSession(path)
        // ORT's documented XNNPACK setup: XNNPACK owns the worker threads, ORT's own intra-op pool
        // is 1 with spinning off. With ORT's default pool alongside XNNPACK's, ORT 1.22.0
        // SIGSEGV'd inside libonnxruntime.so on the F34 (build 1a5ea9b, 2026-10-29).
        OcrAccelerator.XNNPACK -> env.createSession(path, OrtSession.SessionOptions().apply {
            addConfigEntry("session.intra_op.allow_spinning", "0")
            setIntraOpNumThreads(1)
            addXnnpack(mapOf("intra_op_num_threads" to "4"))
        })
        // Verbose session logging so logcat shows how many nodes NNAPI actually took
        // ("number of nodes supported by NNAPI"); with dynamic input shapes it may take none.
        OcrAccelerator.NNAPI -> env.createSession(path, OrtSession.SessionOptions().apply {
            setSessionLogLevel(ai.onnxruntime.OrtLoggingLevel.ORT_LOGGING_LEVEL_VERBOSE)
            addNnapi()
        })
        OcrAccelerator.NNAPI_FP16 -> env.createSession(path, OrtSession.SessionOptions().apply {
            setSessionLogLevel(ai.onnxruntime.OrtLoggingLevel.ORT_LOGGING_LEVEL_VERBOSE)
            addNnapi(java.util.EnumSet.of(ai.onnxruntime.providers.NNAPIFlags.USE_FP16))
        })
    }

    // Resize so the longer side is DET_LIMIT_SIDE (only downscaling, never up), then round each
    // resulting dimension independently to the nearest multiple of 32 (min 32) — PP-OCR's own
    // DetResizeForTest algorithm for limit_type="max", not a generic resize.
    private fun buildDetInput(bitmap: Bitmap): DetInput {
        val longSide = max(bitmap.width, bitmap.height)
        val ratio = if (longSide > detLimitSide) detLimitSide.toFloat() / longSide else 1f
        val rawW = bitmap.width * ratio
        val rawH = bitmap.height * ratio
        val resizeW = max((rawW / 32f).roundToInt() * 32, 32)
        val resizeH = max((rawH / 32f).roundToInt() * 32, 32)
        val resized = Bitmap.createScaledBitmap(bitmap, resizeW, resizeH, true)
        val tensor = bitmapToBgrNchw(resized, DET_MEAN_BGR, DET_STD_BGR)
        val scaleX = resizeW.toFloat() / bitmap.width
        val scaleY = resizeH.toFloat() / bitmap.height
        return DetInput(tensor, resizeW, resizeH, scaleX, scaleY)
    }

    private fun buildRecInput(crop: Bitmap): Pair<FloatArray, Int> {
        val maxW = recFixedWidth ?: REC_MAX_WIDTH
        val targetW = min(((crop.width.toFloat() / crop.height) * REC_HEIGHT).roundToInt(), maxW).coerceAtLeast(1)
        val resized = Bitmap.createScaledBitmap(crop, targetW, REC_HEIGHT, true)
        val mean = floatArrayOf(127.5f, 127.5f, 127.5f)
        val std = floatArrayOf(127.5f, 127.5f, 127.5f)
        // Rec normalization is (pixel - 127.5) / 127.5 — reuse the same BGR-order tensor
        // builder as the detector (same PaddleOCR BGR convention), different mean/std.
        val tensor = bitmapToBgrNchw(resized, mean, std, scaleTo01 = false)
        val fixedW = recFixedWidth ?: return tensor to targetW
        val padded = FloatArray(3 * REC_HEIGHT * fixedW) // zeros = PaddleOCR's padding value
        for (c in 0 until 3) for (y in 0 until REC_HEIGHT) {
            System.arraycopy(tensor, (c * REC_HEIGHT + y) * targetW, padded, (c * REC_HEIGHT + y) * fixedW, targetW)
        }
        return padded to fixedW
    }

    private fun runDetector(session: OrtSession, input: FloatArray, w: Int, h: Int): FloatArray {
        val shape = longArrayOf(1, 3, h.toLong(), w.toLong())
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { tensor ->
            session.run(mapOf(session.inputNames.first() to tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                val output = result[0].value as Array<Array<Array<FloatArray>>>
                // (1,1,H,W) -> flat row-major FloatArray
                val flat = FloatArray(w * h)
                for (y in 0 until h) for (x in 0 until w) flat[y * w + x] = output[0][0][y][x]
                return flat
            }
        }
    }

    private fun runRecognizer(session: OrtSession, input: FloatArray, w: Int, dictionary: List<String>): RecognizedLine {
        val shape = longArrayOf(1, 3, REC_HEIGHT.toLong(), w.toLong())
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { tensor ->
            session.run(mapOf(session.inputNames.first() to tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                val output = result[0].value as Array<Array<FloatArray>>
                val seqLen = output[0].size
                val numClasses = output[0][0].size
                val flat = FloatArray(seqLen * numClasses)
                for (t in 0 until seqLen) System.arraycopy(output[0][t], 0, flat, t * numClasses, numClasses)
                return ctcGreedyDecode(flat, seqLen, numClasses, dictionary)
            }
        }
    }

    // Builds a (1,3,H,W) NCHW float tensor in BGR channel order — PaddleOCR's own OpenCV-based
    // pipeline reads BGR and never reorders channels in NormalizeImage, so this must match, not
    // plain RGB, or accuracy silently degrades without any error.
    private fun bitmapToBgrNchw(bitmap: Bitmap, mean: FloatArray, std: FloatArray, scaleTo01: Boolean = true): FloatArray {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val channelSize = w * h
        val out = FloatArray(3 * channelSize)
        val scale = if (scaleTo01) 1f / 255f else 1f
        for (i in 0 until channelSize) {
            val p = pixels[i]
            val r = ((p shr 16) and 0xFF) * scale
            val g = ((p shr 8) and 0xFF) * scale
            val b = (p and 0xFF) * scale
            // BGR order: channel 0 = B, 1 = G, 2 = R
            out[i] = (b - mean[0]) / std[0]
            out[channelSize + i] = (g - mean[1]) / std[1]
            out[2 * channelSize + i] = (r - mean[2]) / std[2]
        }
        return out
    }

    private fun copyAssetToInternalStorage(assetPath: String, fileName: String): File {
        val outFile = File(appContext.filesDir, fileName)
        val bundledSize = appContext.assets.open(assetPath).use { it.available() }
        if (!outFile.exists() || outFile.length() != bundledSize.toLong()) {
            appContext.assets.open(assetPath).use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            }
        }
        return outFile
    }

    private data class DetInput(val tensor: FloatArray, val width: Int, val height: Int, val scaleX: Float, val scaleY: Float)
}
