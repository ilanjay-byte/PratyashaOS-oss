package com.agentos.app.native.executors

import android.Manifest
import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.app.photos.PhotoStore
import com.agentos.app.proactive.MedicineScheduleMemory
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "ReadPrescriptionExecutor"

/**
 * AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 1 — same capture+OCR pipeline as
 * [CameraOcrExecutor] (CameraX capture via [PendingCameraCapture]'s real staged shutter tap, or
 * a headless [CameraXStillCapture] fallback for the debug harness), routed to
 * [MedicineScheduleMemory] instead of a plain OCR-text dump. One tool, not a multi-node
 * capture->parse chain: [MedicineScheduleMemory]'s own SUGGEST proposals are a side effect
 * (persisted rows), not something a dependent [com.agentos.core.model.ToolCall] node would ever
 * need to read back — the exact same "no NodeOutputRef dependency" reasoning CameraOcrExecutor's
 * own kdoc documents for the merged take_photo+ocr_image shape.
 *
 * The real OCR confidence score (already computed here regardless, since it's also returned as
 * this tool's own "confidence" output field) is passed straight through to
 * [MedicineScheduleMemory] — see [MedicineScheduleMemory.OCR_CONFIDENCE_THRESHOLD]'s own kdoc
 * for the real hardware finding (fabricated medications from garbage OCR text) that made this a
 * required gate, not optional.
 *
 * Uses [PaddleOcrEngine], not [TesseractOcrEngine] — AGENTOS_HANDWRITTEN_PRESCRIPTION_OCR_PLAN.md
 * Phase 4's own real-hardware finding: Tesseract's printed-text-trained LSTM model is the actual
 * accuracy ceiling on genuine handwriting (Phase D test run: 0.18–0.51 confidence on real
 * handwriting vs. 0.61–0.88 on typed/printed text, both well below what a health-advisory feature
 * needs), and PP-OCRv5 mobile was the plan's own research-spike recommendation. This is
 * deliberately scoped to this one capability — [CameraOcrExecutor]'s general-purpose "scan this
 * text" feature keeps [TesseractOcrEngine] untouched, matching the plan's own scoping note.
 *
 * Calls [MedicineScheduleMemory.proposeFromPageDetached] (the Qwen2-VL re-read + extraction, run
 * by [com.agentos.app.proactive.PrescriptionReading]), not the re-read + extraction directly — Phase 3 Task 2's own real-hardware finding: awaiting the slow
 * (~15-40s) on-device parse inline here meant it ran as a child of whatever coroutine launched
 * this tool call, which real usage cancels the moment the user navigates away from the confirm
 * screen, silently discarding an already-OCR'd, already-saved capture. See that function's own
 * kdoc for the full finding.
 */
class ReadPrescriptionExecutor(private val appContext: Context) : ToolExecutor {
    private val camera = CameraXStillCapture(appContext)
    // Rotated-box crops (PaddleOCR's own method): on handwriting the axis-aligned crops lost whole
    // sloping lines (D14), 14 -> 34 of 45 handwritten drug names readable with this path
    // (phase_d/FROZEN_REPLAY_RESULTS.md, Fix 1). recognizePage also keeps each line's crop for the
    // Qwen2-VL re-read.
    private val ocrEngine = PaddleOcrEngine(appContext, orientedBoxes = true)

    override suspend fun execute(
        parameters: Map<String, ParamValue>,
        context: AgentContext,
    ): ToolResult = executeGuarded(
        toolName = ToolNames.READ_PRESCRIPTION,
        appContext = appContext,
        requiredPermissions = listOf(Manifest.permission.CAMERA),
    ) {
        val jpegBytes = PendingCameraCapture.take() ?: camera.captureJpeg()
        val bitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
            ?: error("failed to decode captured image")
        val page = withContext(Dispatchers.Default) { ocrEngine.recognizePage(bitmap) }
        val lines = page.lines
        val (text, confidence) = summarizeLines(lines)
        // AGENTOS_PHASE_D_MOCK_PRESCRIPTIONS.md's 18-document legibility-tier test needs the raw
        // OCR text + confidence for each real capture to tell "Tesseract garbled the input" apart
        // from "Gemma fabricated on clean input" — PrescriptionParser already logs its own raw
        // Gemma output and drop decisions, but nothing upstream logged what OCR actually handed
        // it, so a poor-tier confidence-gate rejection was indistinguishable from a clear-tier one
        // from logcat alone.
        Log.i(TAG, "ocrConfidence=$confidence ocrText=${text.replace("\n", "\\n")}")
        // phase_d/calibration/RESULTS.md: the document-level confidence above is a
        // character-weighted mean that one garbled drug line barely moves, so a gate on Rx-line
        // confidence can only be evaluated with each line's own number on record. One logcat line
        // per OCR line (not one JSON blob) so a long prescription can't hit logcat's ~4KB
        // per-entry limit; logged after the summary line so phase_d's segmenter keeps them in the
        // same capture block.
        lines.forEachIndexed { i, line ->
            Log.i(TAG, "ocrLine ${i + 1}/${lines.size} conf=${"%.4f".format(Locale.ROOT, line.confidence)} text=${line.text}")
        }
        // Same "every completed capture is saved" reasoning CameraOcrExecutor documents — the
        // "view my photos" gallery shouldn't distinguish a prescription scan from a plain OCR
        // capture, both are real completed captures either way.
        val photo = PhotoStore.save(appContext, jpegBytes, text)
        MedicineScheduleMemory.proposeFromPageDetached(appContext, page, text, confidence, photo.filePath)
        mapOf(
            "text" to text.asParam(),
            "confidence" to confidence.toDouble().asParam(),
        )
    }
}
