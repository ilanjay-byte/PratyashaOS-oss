package com.agentos.app.native.executors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the pure, Android/ONNX-free halves of [PaddleOcrEngine] — DB-postprocessing box
 * extraction, reading-order sort, and CTC greedy decode — the same "extract the pure branch"
 * pattern [com.agentos.app.ai.PrescriptionParserTest] already uses for the native-llama-backed
 * [com.agentos.app.ai.PrescriptionParser]. The ONNX inference calls themselves aren't
 * unit-testable here for the same reason llama.cpp's own JNI calls aren't (see
 * [com.agentos.llama.LlamaInference]'s companion object) — this only proves the deterministic
 * math around them is correct.
 */
class PaddleOcrEngineTest {

    @Test
    fun `extracts a single box with the exact expected unclip expansion`() {
        // 10x10 map, a 4x2 "hot" region at rows 3-4, cols 2-5, all 0.9 (above thresh), rest 0.
        // area=8, perimeter=12, distance = 8*1.5/12 = 1.0 -> expands 1px on every side.
        val width = 10
        val height = 10
        val map = FloatArray(width * height)
        for (y in 3..4) for (x in 2..5) map[y * width + x] = 0.9f
        val boxes = extractTextBoxes(map, width, height, thresh = 0.3f, boxThresh = 0.6f, unclipRatio = 1.5f, minSide = 1)
        assertEquals(listOf(TextBox(left = 1, top = 2, right = 6, bottom = 5, score = 0.9f)), boxes)
    }

    @Test
    fun `drops a region whose mean probability is below boxThresh`() {
        val width = 10
        val height = 10
        val map = FloatArray(width * height)
        for (y in 3..4) for (x in 2..5) map[y * width + x] = 0.5f // above thresh, below boxThresh
        val boxes = extractTextBoxes(map, width, height, thresh = 0.3f, boxThresh = 0.6f)
        assertTrue(boxes.isEmpty())
    }

    @Test
    fun `drops a region smaller than minSide`() {
        val width = 10
        val height = 10
        val map = FloatArray(width * height)
        map[5 * width + 5] = 0.9f // a single hot pixel
        val boxes = extractTextBoxes(map, width, height, thresh = 0.3f, boxThresh = 0.6f, minSide = 3)
        assertTrue(boxes.isEmpty())
    }

    @Test
    fun `an empty map produces no boxes`() {
        assertTrue(extractTextBoxes(FloatArray(100), 10, 10).isEmpty())
    }

    @Test
    fun `sorts jumbled boxes into row-then-left-to-right reading order`() {
        val rowARight = TextBox(left = 50, top = 0, right = 60, bottom = 10, score = 0.9f)
        val rowALeft = TextBox(left = 10, top = 0, right = 20, bottom = 10, score = 0.9f)
        val rowB = TextBox(left = 5, top = 20, right = 15, bottom = 30, score = 0.9f)
        val ordered = sortReadingOrder(listOf(rowARight, rowB, rowALeft))
        assertEquals(listOf(rowALeft, rowARight, rowB), ordered)
    }

    @Test
    fun `ctc decode collapses repeats within a run but keeps a repeat separated by a blank`() {
        // dict has 2 entries: index1="A", index2="B" (numClasses=3, so no room for the space
        // class in this minimal fixture — index0 is always the CTC blank).
        val dict = listOf("A", "B")
        val numClasses = 3
        val logits = floatArrayOf(
            0.90f, 0.05f, 0.05f, // t0: blank
            0.05f, 0.90f, 0.05f, // t1: A
            0.10f, 0.80f, 0.10f, // t2: A again — collapses into t1's A
            0.90f, 0.05f, 0.05f, // t3: blank — breaks the run
            0.05f, 0.85f, 0.10f, // t4: A again — a genuinely separate character this time
            0.05f, 0.05f, 0.90f, // t5: B
        )
        val result = ctcGreedyDecode(logits, seqLen = 6, numClasses = numClasses, dict = dict)
        assertEquals("AAB", result.text)
        assertEquals((0.90f + 0.85f + 0.90f) / 3f, result.confidence, 1e-5f)
    }

    @Test
    fun `ctc decode maps the final class index to a literal space`() {
        val dict = listOf("A")
        val numClasses = 3 // blank(0), A(1), space(2 = dict.size + 1)
        val logits = floatArrayOf(
            0.05f, 0.90f, 0.05f, // A
            0.05f, 0.05f, 0.90f, // space
        )
        val result = ctcGreedyDecode(logits, seqLen = 2, numClasses = numClasses, dict = dict)
        assertEquals("A ", result.text)
    }

    @Test
    fun `ctc decode of an all-blank sequence yields empty text and zero confidence`() {
        val logits = floatArrayOf(0.9f, 0.05f, 0.05f, 0.9f, 0.05f, 0.05f)
        val result = ctcGreedyDecode(logits, seqLen = 2, numClasses = 3, dict = listOf("A"))
        assertEquals("", result.text)
        assertEquals(0f, result.confidence, 0f)
    }

    @Test
    fun `summary confidence is the character-weighted mean, so a short garbled line barely moves it`() {
        // The phase_d/calibration finding in miniature: a 30-char clean header at 0.95 and a
        // 10-char garbled drug line at 0.55 average to 0.85, not the per-line mean of 0.75.
        val lines = listOf(
            RecognizedLine("SUNRISE FAMILY CLINIC, Bangalo", 0.95f),
            RecognizedLine("Tab.Gipii-", 0.55f),
        )
        val (text, confidence) = summarizeLines(lines)
        assertEquals("SUNRISE FAMILY CLINIC, Bangalo\nTab.Gipii-", text)
        assertEquals(0.85f, confidence, 1e-5f)
    }

    @Test
    fun `summary of no lines is empty text and zero confidence`() {
        assertEquals("" to 0f, summarizeLines(emptyList()))
    }

    // --- extractOrientedTextBoxes (PaddleOCR's rotated-box DBPostProcess) ---

    private fun sideLengths(box: OrientedBox): Pair<Float, Float> {
        val (tl, tr, _, bl) = box.points
        return kotlin.math.hypot(tr.x - tl.x, tr.y - tl.y) to kotlin.math.hypot(bl.x - tl.x, bl.y - tl.y)
    }

    @Test
    fun `an upright block gets an axis-aligned box grown by PaddleOCR's unclip distance`() {
        // Pixel centres x 5..24, y 4..9: minAreaRect 19 x 5; d = 19*5*1.5 / (2*(19+5)) = 2.96875
        // (placed clear of the map edge, where the grown box would be clamped).
        val width = 30
        val height = 15
        val map = FloatArray(width * height)
        for (y in 4..9) for (x in 5..24) map[y * width + x] = 0.9f
        val boxes = extractOrientedTextBoxes(map, width, height)
        assertEquals(1, boxes.size)
        val (w, h) = sideLengths(boxes[0])
        assertEquals(19f + 2 * 2.96875f, w, 1e-3f)
        assertEquals(5f + 2 * 2.96875f, h, 1e-3f)
        assertEquals(0.9f, boxes[0].score, 1e-5f)
    }

    @Test
    fun `a sloping handwritten line gets a tight rotated box, not a tall axis-aligned one`() {
        // D14's failure: a 5px-thick stroke rising 20px over 160px. The axis-aligned box is 25px
        // tall before unclip and ~2x that after (the line plus whatever sits above and below it);
        // the rotated box stays close to the stroke's own thickness.
        val width = 200
        val height = 60
        val map = FloatArray(width * height)
        for (x in 20 until 180) {
            val yMid = 45 - (x - 20) / 8
            for (y in yMid - 2..yMid + 2) map[y * width + x] = 0.95f
        }
        val axis = extractTextBoxes(map, width, height).single()
        val oriented = extractOrientedTextBoxes(map, width, height).single()
        val (w, h) = sideLengths(oriented)
        assertTrue("axis-aligned box height ${axis.bottom - axis.top}", axis.bottom - axis.top > 40)
        assertTrue("rotated box short side $h", h < 15f)
        assertTrue("rotated box long side $w", w > 160f)
        // Text direction runs left to right along the slope (top-left -> top-right rises).
        val (tl, tr) = oriented.points
        assertTrue(tr.x > tl.x && tr.y < tl.y)
    }

    @Test
    fun `a rotated box whose mean probability is below boxThresh is dropped`() {
        val width = 30
        val height = 15
        val map = FloatArray(width * height)
        for (y in 3..8) for (x in 2..21) map[y * width + x] = 0.5f
        assertTrue(extractOrientedTextBoxes(map, width, height).isEmpty())
    }

    @Test
    fun `minAreaRect recovers a rotated rectangle's sides from its corners`() {
        // A 30 x 10 rectangle rotated by 30 degrees.
        val c = kotlin.math.cos(Math.toRadians(30.0)).toFloat()
        val s = kotlin.math.sin(Math.toRadians(30.0)).toFloat()
        val corners = listOf(0f to 0f, 30f to 0f, 30f to 10f, 0f to 10f).map { (x, y) -> Pt(x * c - y * s, x * s + y * c) }
        val rect = minAreaRect(convexHull(corners + Pt(10 * c - 5 * s, 10 * s + 5 * c)))
        assertEquals(30f, rect.w, 1e-3f)
        assertEquals(10f, rect.h, 1e-3f)
    }

    @Test
    fun `convexHull drops interior and collinear points`() {
        val hull = convexHull(listOf(Pt(0f, 0f), Pt(2f, 0f), Pt(4f, 0f), Pt(4f, 4f), Pt(0f, 4f), Pt(2f, 2f)))
        assertEquals(setOf(Pt(0f, 0f), Pt(4f, 0f), Pt(4f, 4f), Pt(0f, 4f)), hull.toSet())
    }

    @Test
    fun `orderCorners returns top-left, top-right, bottom-right, bottom-left`() {
        val ordered = orderCorners(listOf(Pt(10f, 9f), Pt(0f, 2f), Pt(10f, 1f), Pt(0f, 10f)))
        assertEquals(listOf(Pt(0f, 2f), Pt(10f, 1f), Pt(10f, 9f), Pt(0f, 10f)), ordered)
    }
}
