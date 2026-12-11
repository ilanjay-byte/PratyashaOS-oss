package com.agentos.app.proactive

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import com.agentos.app.ai.HandwritingReader
import com.agentos.app.ai.PrescriptionParser
import com.agentos.app.native.executors.OcrPage
import com.agentos.app.native.executors.PaddleOcrEngine
import com.agentos.app.native.executors.summarizeLines
import com.agentos.core.model.Domain
import com.agentos.core.model.TaskGraph
import com.agentos.core.model.ToolCall
import com.agentos.core.model.ToolNames
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 1 — turns [PrescriptionParser]'s structured
 * extraction into one SUGGEST card per medication, called by [com.agentos.app.native.executors.
 * ReadPrescriptionExecutor] right after a real capture+OCR pass. Unlike Phase 1's
 * ContactContextBriefing/SubscriptionWatch, this card's approval action is real and named
 * ([ToolNames.SET_MEDICATION_SCHEDULE]) — approving actually creates recurring alarms, not just
 * a placeholder payload.
 *
 * [OCR_CONFIDENCE_THRESHOLD] exists because of a real finding on real hardware, not a
 * theoretical concern: a first F34 test against an actual (handwriting-heavy) prescription photo
 * produced OCR text that was pure noise — e.g. `"2 a at potatoe a2e s 244 #2 ... nbs 3 — pe eee
 * Basie B= Soe rf ..."`, nothing resembling a drug name anywhere in it — and
 * [PrescriptionParser] did NOT decline or return an empty array on it: it fabricated two
 * plausible-looking, schema-valid medications ("Metformin 500 mg once daily", "Paracetamol 650
 * mg twice daily") that don't correspond to anything in the source text at all. A small
 * instruction-tuned model confidently confabulating a health-adjacent answer from garbage input,
 * rather than saying "I can't read this", is exactly the failure mode AGENTOS_PROACTIVE_LAYER_
 * PLAN.md Phase 2's own HUMAN CHECKPOINT exists to catch — this gate is the fix: below the
 * threshold, [PrescriptionParser] is never even invoked (saves the inference cost too, not just
 * correctness).
 *
 * 0.87 is calibrated, not guessed — AGENTOS_ARXIV_SUBSTANCE_PLAN.md Phase C, full record in
 * phase_d/calibration/RESULTS.md (2026-10-23). Every logged real-F34 capture was labelled by
 * whether its OCR text actually contained the document's medication names, and the threshold
 * swept for coverage vs. risk per engine. The original 0.55 was set for Tesseract and holds up
 * there (it sits at the curve's knee), but read_prescription now uses [com.agentos.app.native.
 * executors.PaddleOcrEngine], whose confidence is compressed into 0.77-0.96 — at 0.55 the gate
 * accepted 98% of captures and filtered nothing. At 0.87 it lets through inadequate OCR at the
 * same rate Tesseract-at-0.55 did (0.22) while turning away only 6% of good captures. Treat it
 * as ±0.02 (n=52). It can't go much lower than that risk on its own: the engine's confidence
 * is a character-weighted mean over all lines, so one garbled drug line barely moves it — a
 * per-Rx-line gate is the structural fix, not yet built.
 */
object MedicineScheduleMemory {
    private const val TAG = "MedicineScheduleMemory"
    const val CATEGORY = "medicine_schedule"
    const val OCR_CONFIDENCE_THRESHOLD = 0.87f

    // AGENTOS_HANDWRITTEN_PRESCRIPTION_OCR_PLAN.md Phase 3 Task 2, real-hardware finding
    // 2026-09-24 (D05's first capture attempt): ReadPrescriptionExecutor previously called
    // proposeFromOcrText inline as a direct suspend call, so the whole ~15-40s on-device
    // PrescriptionParser.parse() ran as a child of whatever coroutine scope launched the tool
    // call — AgentOSScreen's own rememberCoroutineScope() (see AgentFlow.kt's approve()), which
    // is cancelled the moment the user navigates away from the confirm screen. A legitimate,
    // already-OCR'd, already-saved (PhotoStore.save already ran) capture's extraction was
    // silently discarded — a real "kotlinx.coroutines.JobCancellationException" mid-parse.
    // A dedicated scope, same idiom IncomingCallListener/AgentOsInCallService/SensorFusionService
    // already use for work that must outlive a specific screen — not GlobalScope, so it's at
    // least traceable to this object, and SupervisorJob so one failed proposal can't cancel
    // in-flight/future ones. Process death mid-inference is still a residual risk, same as those
    // other SupervisorJob()-scoped services — acceptable for the same reason none of them
    // persist across process death either.
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    /** Pure — top-level-testable without a Context, same "extract the pure branch" pattern
     *  every other Phase 1/2 decision point in this app uses. */
    fun passesOcrConfidenceGate(ocrConfidence: Float): Boolean = ocrConfidence >= OCR_CONFIDENCE_THRESHOLD

    /**
     * Fire-and-forget entry point for real callers (`ReadPrescriptionExecutor`) — launches
     * [proposeFromOcrText] on [scope] instead of awaiting it inline, so the caller's own tool
     * execution returns immediately (right after the fast OCR + `PhotoStore.save` that already
     * happened) and isn't at risk from that caller's own coroutine scope being cancelled later.
     * See this object's own `scope` kdoc for the real finding that made this necessary.
     */
    fun proposeFromOcrTextDetached(appContext: Context, ocrText: String, ocrConfidence: Float) {
        scope.launch { proposeFromOcrText(appContext, ocrText, ocrConfidence) }
    }

    suspend fun proposeFromOcrText(appContext: Context, ocrText: String, ocrConfidence: Float) {
        if (!shouldExtract(appContext, ocrConfidence)) return
        runCatching { propose(appContext, ocrText) }.onFailure { Log.w(TAG, "propose failed", it) }
    }

    /**
     * Milestone 2 entry point for a real capture: the same mute and OCR-confidence gate as
     * [proposeFromOcrText], then Qwen2-VL re-reads the page's Rx lines from the pixels
     * ([HandwritingReader]) and the medications are extracted from — and grounded against — that
     * hybrid text. Runs through [PrescriptionReading], which pauses the ~1 minute of on-device work
     * while AgentOS is off screen (in the background it ran 5-20x slower). [photoPath] is the saved
     * capture, from which [resumePendingReadings] re-runs the reading if the app is killed first.
     */
    fun proposeFromPageDetached(appContext: Context, page: OcrPage, ocrText: String, ocrConfidence: Float, photoPath: String?) {
        PrescriptionReading.run(appContext, photoPath) { ctx -> proposeFromPage(ctx, page, ocrText, ocrConfidence) }
    }

    /** Re-runs readings the app was killed in the middle of: OCR on the saved photo again (the
     *  crops were only in memory), then the same gate, re-read and extraction. */
    fun resumePendingReadings(appContext: Context) {
        PrescriptionReading.resumePending(appContext) { ctx, photo ->
            val page = withContext(Dispatchers.Default) {
                val bitmap = BitmapFactory.decodeFile(photo.path) ?: error("could not decode ${photo.name}")
                PaddleOcrEngine(ctx, orientedBoxes = true).recognizePage(bitmap)
            }
            val (text, confidence) = summarizeLines(page.lines)
            proposeFromPage(ctx, page, text, confidence)
        }
    }

    private suspend fun proposeFromPage(appContext: Context, page: OcrPage, ocrText: String, ocrConfidence: Float) {
        if (!shouldExtract(appContext, ocrConfidence)) return
        val hybrid = HandwritingReader(appContext).read(page) { done, total ->
            PrescriptionReading.checkpoint(appContext, PrescriptionReading.Phase.READING, done, total)
        }
        Log.i(TAG, "hybrid text (${hybrid.reread} lines re-read, ${hybrid.fallbacks} kept OCR, " +
            "${hybrid.vlmMs}ms): ${hybrid.text.replace("\n", "\\n")}")
        PrescriptionReading.checkpoint(appContext, PrescriptionReading.Phase.EXTRACTING)
        runCatching { propose(appContext, hybrid.text) }.onFailure { Log.w(TAG, "propose failed", it) }
    }

    private fun shouldExtract(appContext: Context, ocrConfidence: Float): Boolean {
        // Logged, not silent: 2026-10-23 a dismiss-streak auto-mute (from clearing test proposals)
        // made every capture stop after OCR with no trace in logcat — indistinguishable from a hang.
        if (SuggestionPreferences.isMuted(appContext, CATEGORY)) {
            Log.i(TAG, "category=\"$CATEGORY\" is muted, not attempting extraction")
            return false
        }
        if (!passesOcrConfidenceGate(ocrConfidence)) {
            Log.i(TAG, "OCR confidence $ocrConfidence below threshold $OCR_CONFIDENCE_THRESHOLD, not attempting extraction")
            return false
        }
        return true
    }

    private suspend fun propose(appContext: Context, ocrText: String) {
        val medications = PrescriptionParser(appContext).parse(ocrText)
        Log.i(TAG, "propose: ${medications.size} medication(s) extracted")
        for (med in medications) {
            val graph = TaskGraph(
                listOf(
                    ToolCall(
                        id = "set_medication_schedule",
                        toolName = ToolNames.SET_MEDICATION_SCHEDULE,
                        params = mapOf(
                            "name" to med.name,
                            "dose" to med.dose,
                            "timesPerDay" to med.timesPerDay.toString(),
                            "durationDays" to med.durationDays.toString(),
                        ),
                    ),
                ),
            )
            val ask = medicineAsk(med)
            ScheduledIntentScheduler.proposeNow(
                appContext = appContext,
                domain = Domain.DEVICE,
                graph = graph,
                category = CATEGORY,
                description = ask?.card ?: medicineCard(med),
                // Approving an "ask" card fills the input with this sentence to finish, rather than
                // running the stored graph (whose unread numbers are placeholders).
                triggerParams = ask?.let { org.json.JSONObject().put(ScheduledIntentScheduler.ASK_PREFILL, it.prefill).toString() } ?: "{}",
            )
        }
    }
}

/**
 * The card for a medicine whose dosing was read. It ends with a check line, Ilan's decision at the
 * item-8 sign-off (2026-12-04): the reading can still be wrong, and the paper is the authority.
 */
internal fun medicineCard(med: com.agentos.app.ai.ParsedMedication): String =
    "Set daily reminders for ${med.name} ${med.dose}, ${med.timesPerDay}x/day for ${med.durationDays} days? " +
        "Check this matches your prescription."

/** The card text and the sentence to pre-fill when a medicine's dosing wasn't read. */
internal data class MedicineAsk(val card: String, val prefill: String)

/**
 * When the prescription's text doesn't say how often (or for how long) to take [med], its card
 * asks rather than proposing a guess: 2026-12-04, a silent once-a-day default had proposed
 * amoxicillin (3/day) and metformin (2/day) once a day. Approving fills the input with the start
 * of a sentence the spoken medicine-schedule rule understands ("Remind me to take Amoxicillin
 * 500 MG for 7 days, " + "3 times a day"); null when everything was read.
 */
internal fun medicineAsk(med: com.agentos.app.ai.ParsedMedication): MedicineAsk? {
    val what = listOf(med.name, med.dose).filter { it.isNotBlank() }.joinToString(" ")
    return when {
        !med.timesPerDayRead && !med.durationRead -> MedicineAsk(
            "$what: I couldn't read how often or for how long to take it. Check the prescription, then tell me.",
            "Remind me to take $what ",
        )
        !med.timesPerDayRead -> MedicineAsk(
            "$what for ${med.durationDays} days: I couldn't read how many times a day. Check the prescription, then tell me.",
            "Remind me to take $what for ${med.durationDays} days, ",
        )
        !med.durationRead -> {
            val often = when (med.timesPerDay) { 1 -> "once a day"; 2 -> "twice a day"; else -> "${med.timesPerDay} times a day" }
            MedicineAsk(
                "$what $often: I couldn't read for how many days. Check the prescription, then tell me.",
                "Remind me to take $what $often for ",
            )
        }
        else -> null
    }
}
