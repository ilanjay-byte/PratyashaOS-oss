package com.agentos.app.ai

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import java.io.File

private const val TAG = "PrescriptionParser"

private const val GRAMMAR_ASSET = "grammars/prescription.gbnf"

/**
 * phase_d/FROZEN_REPLAY_RESULTS.md — the knobs the frozen-replay experiments compare. [PRODUCTION]
 * is Qwen2-VL-2B (via [Qwen2VlEngine]), no repetition penalty, whole-document prompt — the
 * configuration measured in phase_d/vlm_eval/EXTRACTION.md (31/31 typed, 38/45 handwritten
 * medications through this backstop, vs Gemma 3 270M's 10/31 and 2/45). The penalty was a fix for
 * Gemma's few-shot regurgitation and cost Gemma recall (FROZEN_REPLAY_RESULTS.md C4); Qwen2-VL was
 * measured without it, and its one repetition failure mode (the same real drug repeated until the
 * token limit) is handled by [dropDuplicateMedications]. Only the debug-only FrozenReplayReceiver
 * constructs anything else.
 */
data class ExtractionConfig(
    val model: ExtractionModel = ExtractionModel.QWEN2_VL_2B,
    val repetitionPenalty: Boolean = false,
    /** E3: prompt with [selectRxLines]'s Rx lines (plus context) instead of the whole OCR text. */
    val lineScoped: Boolean = false,
) {
    companion object {
        val PRODUCTION = ExtractionConfig()
    }
}

enum class ExtractionModel { QWEN2_VL_2B }

/** How much of the deterministic backstop runs after generation — see [applyBackstop].
 *  [FULL_TOLERANT] is a frozen-replay prototype ([dropFabricatedMedicationsTolerant]); production
 *  ([PrescriptionParser.parse]) always uses [FULL]. */
enum class BackstopLevel { NONE, STOPLIST_ONLY, FULL, FULL_TOLERANT }

/**
 * Everything one extraction did, for the frozen-replay harness: the raw generation, what each
 * [BackstopLevel] would have proposed from it (the backstop is pure post-processing, so all three
 * come from one generation), and cost. [modelInput] is null when [ExtractionConfig.lineScoped]
 * found no Rx line, in which case nothing was generated.
 */
data class ExtractionTrace(
    val modelInput: String?,
    val raw: String?,
    val parsed: List<ParsedMedication>,
    val proposed: Map<BackstopLevel, List<ParsedMedication>>,
    val loadMs: Long,
    val generateMs: Long,
    val rssBeforeLoadKb: Long,
    val rssAfterGenerateKb: Long,
    val error: String?,
)

/** One medication line extracted from a prescription's OCR text. [timesPerDay]/[durationDays]
 *  are always positive (defaulted below when the source text didn't state one) — callers never
 *  have to null-check a dose count the way they would a genuinely optional field. */
data class ParsedMedication(
    val name: String,
    val dose: String,
    val timesPerDay: Int,
    val durationDays: Int,
    /** False when [timesPerDay] isn't grounded in the prescription's text: no dosing pattern or
     *  frequency code on the drug's own line, or the two disagree. The card then asks instead of
     *  proposing a guess (see [groundNumericFields]). */
    val timesPerDayRead: Boolean = true,
    /** False when [durationDays] isn't stated on the drug's line or agreed by the others. */
    val durationRead: Boolean = true,
)

/**
 * The pure half of [PrescriptionParser.parse] — deliberately a top-level function, not a method
 * on [PrescriptionParser] itself, so [PrescriptionParserTest] can exercise it directly against
 * simulated Gemma-shaped JSON without ever constructing [PrescriptionParser] (whose `llama`
 * field would try to `System.loadLibrary` a native lib this JVM-only test process doesn't have
 * — see [com.agentos.llama.LlamaInference]'s companion object). Same "extract the pure branch"
 * pattern [com.agentos.app.native.executors.stepsToday] already uses for its own otherwise
 * Android-entangled executor. Throws on genuinely malformed JSON — [PrescriptionParser.parse]'s
 * own try/catch is what turns that into "propose nothing", not this function itself.
 */
internal fun parsePrescriptionMedications(raw: String): List<ParsedMedication> {
    val array = JSONArray(raw.trim())
    return (0 until array.length()).mapNotNull { i ->
        val obj = array.optJSONObject(i) ?: return@mapNotNull null
        val name = obj.optString("name").trim().takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val dose = obj.optString("dose").trim().ifBlank { "as prescribed" }
        // Clamped, not trusted blindly — the grammar already bounds these (1-4 / 1-90), but a
        // defensive clamp here means a future grammar change or a fallback ungrammared
        // generation attempt can't silently produce a 0/negative dose count downstream.
        val timesPerDay = obj.optInt("timesPerDay", 1).coerceIn(1, 4)
        val durationDays = obj.optInt("durationDays", 7).coerceIn(1, 90)
        ParsedMedication(name, dose, timesPerDay, durationDays)
    }
}

/**
 * AGENTOS_HANDWRITTEN_PRESCRIPTION_OCR_PLAN.md Phase 3 Task 1, real-hardware finding 2026-09-24
 * (D10_average): a degenerate generation run (no repetition penalty in the sampler chain — see
 * `llama_jni.cpp`'s own sampler setup, a deeper native change deliberately out of scope for this
 * pass) hit the 256-token cap mid-string, producing JSON like `[{"name": "...", "dose": "500mg",
 * "timesPerDay": 3, "durationDays": 10}, {"name": "...", "dose": "9. = @ =- 0 0 a @}]}
 * 100000000} 100000000}...` — a fully valid first object followed by a second object whose
 * `dose` string never closes, an `org.json.JSONException: Unterminated string` in
 * [parsePrescriptionMedications]. The prescription.gbnf length bound (`string`'s body capped at
 * `{0,80}`) now makes this specific unbounded-runaway shape unlikely, but doesn't make truncation
 * impossible in general (a `maxTokens` cutoff can still land mid-object for other reasons) — this
 * is the belt to that grammar bound's suspenders. Scans for the last position where object-brace
 * depth returns to zero *outside* any string literal — the end of the last genuinely complete
 * top-level array element — and returns everything up to and including it, closed with `]`.
 * Returns null (nothing to salvage) if not even one object completed. Deliberately narrow: this
 * recovers real, already-complete medications from a truncated tail, it doesn't attempt to guess
 * or complete a partial one — an incomplete object is exactly the "too uncertain, leave it out"
 * case [SYSTEM_PROMPT] already asks Gemma to self-apply, applied here as a parser-side backstop
 * instead of trusted model behavior, same posture as every other check in this file.
 */
internal fun repairTruncatedJsonArray(raw: String): String? {
    var objectDepth = 0
    var inString = false
    var escaped = false
    var lastCompleteObjectEnd = -1
    for (i in raw.indices) {
        val c = raw[i]
        if (inString) {
            when {
                escaped -> escaped = false
                c == '\\' -> escaped = true
                c == '"' -> inString = false
            }
            continue
        }
        when (c) {
            '"' -> inString = true
            '{' -> objectDepth++
            '}' -> {
                objectDepth--
                if (objectDepth == 0) lastCompleteObjectEnd = i
            }
        }
    }
    if (lastCompleteObjectEnd < 0) return null
    return raw.substring(0, lastCompleteObjectEnd + 1) + "]"
}

/**
 * Shared name-normalization step for every exact/substring match in this file — lowercased,
 * internal whitespace collapsed, and trailing punctuation stripped. The punctuation stripping is
 * a real 2026-09-24 finding: on a D08_average retest (right after the repetition-penalty fix
 * below suppressed the old few-shot-echo failure mode), Gemma extracted the bare dosage-form
 * abbreviation *with its own trailing period* (`"Tab."` — the period is genuinely printed right
 * after it in the source, `"1. Tab. Shelcal 500mg..."`), which then failed to exact-match
 * [NON_MEDICATION_NAMES]'s `"tab"` entry (no period) and reached the proposal stage — a
 * punctuation-sensitivity gap in a check that exists specifically to catch this case. Trailing
 * `.`/`,`/`;`/`:` only, not general punctuation stripping — real drug names never legitimately
 * end in one of these as part of the name itself, so this can't cause a false negative on real
 * content, only close a false-negative gap in the stoplist/placeholder checks.
 */
private fun normalizeName(name: String): String =
    name.lowercase().replace(Regex("\\s+"), " ").trim().replace(Regex("[.,;:]+$"), "")

/**
 * Real-hardware finding, 2026-09-22: a real, clearly-legible photographed prescription (OCR
 * confidence well past [com.agentos.app.proactive.MedicineScheduleMemory.OCR_CONFIDENCE_THRESHOLD])
 * still got Gemma to fabricate two medications that don't exist anywhere in the source text — one
 * word invented from pure noise, one drug's own dosage-form abbreviation ("TB" = Tablet)
 * misread as a second medication. The confidence gate only catches unreadable *input*; it has
 * nothing to say about a model inventing structure on top of *readable* input. Prompt wording
 * alone isn't trusted to fully close this (same "a prompt patch can't fully close this size of
 * on-device model's unreliability" conclusion this codebase already reached for a different
 * hallucination — see `AGENTOS_FEATURE_BACKLOG.md`'s camera_ocr/play_media entry) — this is the
 * real, deterministic backstop: a fabricated drug name has no reason to literally appear
 * anywhere in the OCR text it was supposedly extracted *from*, so require it to. Whitespace is
 * collapsed on both sides before comparing so a name that reads across an OCR line-wrap still
 * matches. Genuinely narrower than a fuzzy/edit-distance match on purpose — the name came from
 * this exact text, so an exact (post-whitespace-normalization) substring is the honest bar, not
 * an approximation that would let a plausible-looking near-miss back in.
 */
internal fun dropFabricatedMedications(medications: List<ParsedMedication>, ocrText: String): List<ParsedMedication> {
    val normalizedOcrText = ocrText.lowercase().replace(Regex("\\s+"), " ")
    return medications.filter { medication ->
        val normalizedName = normalizeName(medication.name)
        // Unconditional — see FEWSHOT_PLACEHOLDER_NAMES's own kdoc for why this check
        // deliberately ignores OCR-text presence, unlike every other check in this filter.
        if (normalizedName in FEWSHOT_PLACEHOLDER_NAMES) return@filter false
        val nameIsPresent = normalizedName.isNotEmpty() && normalizedOcrText.contains(normalizedName)
        nameIsPresent &&
            normalizedName !in NON_MEDICATION_NAMES &&
            !looksLikePhoneNumberOrId(medication.dose) &&
            isGroundedInPrescriptionLineContext(normalizedOcrText, normalizedName)
    }
}

/**
 * AGENTOS_HANDWRITTEN_PRESCRIPTION_OCR_PLAN.md Phase 2 Tasks 2+4, real-hardware findings
 * 2026-09-24 — a unifying fix for two failure patterns that share one root cause:
 * [dropFabricatedMedications]'s substring-presence check only asks "does this name appear
 * anywhere in the OCR text," which a patient's own printed name (Task 2 — `"Anitha Reddy"`,
 * genuinely printed right after "Patient:") and, worse, an entire AI-image-generator UI sentence
 * (Task 4 — `"Here is the generated mock prescription image..."`, fabricated wholesale when a
 * capture's real Rx content was cropped out of frame) both trivially satisfy — both are 100%
 * real, verbatim-present text, just not a real prescription line. What a genuine drug name is
 * never far from, though: the dose/frequency/form markers that always accompany a real Rx line
 * (a unit like "mg", a dosing pattern like "1-0-1", a frequency code like "BD", or a dosage-form
 * word like "Tab"/"Cap"). Checked within a fixed character window around the name's first match,
 * not the whole document — a genuine multi-drug course's other lines shouldn't count as "nearby"
 * evidence for a name whose own line has none. [PRESCRIPTION_LINE_WINDOW_CHARS] was picked by
 * checking the real fixtures this finding came from: every real matched drug in this plan's test
 * data has its dose within single digits of characters, while the patient-name and chrome-noise
 * fabrications had no such evidence within 80-100+ characters in any direction.
 */
internal fun isGroundedInPrescriptionLineContext(normalizedOcrText: String, normalizedName: String): Boolean {
    if (normalizedName.isEmpty()) return false
    val matchStart = normalizedOcrText.indexOf(normalizedName)
    if (matchStart < 0) return false
    val windowStart = (matchStart - PRESCRIPTION_LINE_WINDOW_CHARS).coerceAtLeast(0)
    val windowEnd = (matchStart + normalizedName.length + PRESCRIPTION_LINE_WINDOW_CHARS)
        .coerceAtMost(normalizedOcrText.length)
    val window = normalizedOcrText.substring(windowStart, windowEnd)
    return PRESCRIPTION_LINE_EVIDENCE.containsMatchIn(window)
}

private const val PRESCRIPTION_LINE_WINDOW_CHARS = 50

/** Whether [text] carries prescription-line evidence (dose unit, 1-0-1 pattern, frequency code or
 *  dosage-form word) — the rule the backstop grounds names on, reused by [HandwritingReader] to pick
 *  the lines worth re-reading. */
internal fun hasPrescriptionLineEvidence(text: String): Boolean = PRESCRIPTION_LINE_EVIDENCE.containsMatchIn(text)

private val PRESCRIPTION_LINE_EVIDENCE = Regex(
    """\d+\s*(mg|mcg|ml|iu)\b""" + // a real dose unit
        // Digit-boundary lookarounds, not \b — see DOSING_PATTERN_REGEX's own comment for why.
        """|(?<!\d)[0-3]\s*-\s*[0-3]\s*-\s*[0-3](?!\d)""" + // a dosing pattern like 1-0-1
        """|\b(od|bd|bid|tds|tid|qid)\b""" + // a frequency code
        """|\b(tab|tabs|cap|caps|syp|inj)\b""", // a dosage-form word
    RegexOption.IGNORE_CASE,
)

/**
 * AGENTOS_HANDWRITTEN_PRESCRIPTION_OCR_PLAN.md Phase 2 Task 1, real-hardware finding 2026-09-24
 * (D01's Metformin, D04's Amlodipine): a drug can be correctly named — genuinely grounded, not
 * fabricated — while its `timesPerDay`/`durationDays` are simply invented numbers with no basis
 * in the text at all (D04: OCR text plainly reads "OD x 90 days," Gemma output 3x/day for 10
 * days). [dropFabricatedMedications] only ever validated the *name*; nothing validated these
 * numbers, so this class of error was invisible to any existing check. Applied only to
 * medications that already survived [dropFabricatedMedications] — this doesn't decide whether a
 * medication is real, only whether its own extracted numbers can be trusted.
 *
 * Searches the medication's own segment ([medicationSegment]: from the name forward to where the
 * next numbered item starts) for a real dosing pattern (`1-0-1`, summed) or frequency code
 * (`OD`/`BD`/`TDS`/`QID`) to derive the true `timesPerDay`, and a `"x N day(s)"`-shaped pattern
 * for the true `durationDays` — when found,
 * that derived, text-grounded value *replaces* Gemma's own number outright (not just a
 * plausibility check) — the whole point is that a genuinely-grounded number should win over an
 * unverified one, not just get flagged. When no such pattern exists nearby at all, the number
 * can't be verified either way, so it's left as [parsePrescriptionMedications]'s own safe default
 * (1/7) rather than trusting whatever Gemma guessed — same "decline over confidently guess"
 * posture as the rest of this file's own deterministic backstops. One exception for duration: when
 * every duration the prescription states agrees ("x 90 days" on each line), a line that states
 * none takes that value ([consensusDurationDays]).
 *
 * The segment used to be a ±50-character window around the name, which on a tightly written
 * prescription reached back into the previous line and took that medication's numbers — most of
 * the frequency/duration errors in the Milestone 2 replay (phase_d/qwen2vl_integration/M2_RESULTS.md).
 */
internal fun groundNumericFields(medications: List<ParsedMedication>, ocrText: String): List<ParsedMedication> {
    val normalizedOcrText = ocrText.lowercase().replace(Regex("\\s+"), " ")
    val unpaired = unpairedDoseLines(medications, ocrText)
    return medications.mapIndexed { i, medication ->
        val normalizedName = normalizeName(medication.name)
        val matchStart = normalizedOcrText.indexOf(normalizedName)
        // Nothing in the text to check the model's numbers against: ask, don't trust them.
        if (matchStart < 0) return@mapIndexed medication.copy(timesPerDayRead = false, durationRead = false)
        // One of several drugs whose dosing isn't on their own line: no line is this drug's for sure.
        if (i in unpaired) return@mapIndexed medication.copy(timesPerDayRead = false, durationRead = false)
        groundNumericFieldsAt(medication, normalizedOcrText, matchStart, normalizedName.length)
    }
}

/**
 * Drugs whose dosing can't be told apart: two or more with no dosing pattern or frequency code on
 * their own line. Typically a "names first, doses after" page (D09: "1. CAP PANTOPRAZOLE 40mg",
 * "2. CAP AMOXICILLIN 500 MG", then "-1-0-0 × 14 days", "1 - 1 - 1 x 7 days"). Reading forward from
 * each name gave both drugs the first dose line, so amoxicillin was proposed once a day instead of
 * three times. Pairing the lines in order isn't safe either: on a sloping handwritten page the OCR
 * reorders lines — in the six D09 replay captures it swapped the name lines, the dose lines, both or
 * neither, and the text can't show which. So each such drug's card asks (2026-12-04). A single drug
 * without its own dosing keeps the forward reading; the dose line after it is its own (D08).
 */
internal fun unpairedDoseLines(medications: List<ParsedMedication>, ocrText: String): Set<Int> {
    val lines = ocrText.lines().map { it.lowercase().replace(Regex("\\s+"), " ").trim() }
    val bare = medications.indices.filter { i ->
        val name = normalizeName(medications[i].name)
        val line = if (name.isEmpty()) null else lines.firstOrNull { it.contains(name) }
        line != null && line.substringAfter(name).let { rest ->
            !DOSING_PATTERN_REGEX.containsMatchIn(rest) && !FREQUENCY_CODE_REGEX.containsMatchIn(rest)
        }
    }
    return if (bare.size >= 2) bare.toSet() else emptySet()
}

/** [groundNumericFields] for one medication whose name was located at [matchStart] (length
 *  [matchLength]) in the already-normalized OCR text. */
private fun groundNumericFieldsAt(
    medication: ParsedMedication,
    normalizedOcrText: String,
    matchStart: Int,
    matchLength: Int,
): ParsedMedication {
    val segment = medicationSegment(normalizedOcrText, matchStart, matchLength)
    val fromPattern = DOSING_PATTERN_REGEX.find(segment)?.let { m ->
        m.groupValues.drop(1).sumOf { digit -> if (digit == "o") 0 else digit.toInt() }
    }?.takeIf { it in 1..4 }
    val fromCode = FREQUENCY_CODE_REGEX.find(segment)?.let { m -> FREQUENCY_CODE_TO_COUNT[m.value.lowercase()] }
    // Never a silent default (2026-12-04): when the line gives no frequency, or its pattern and
    // code disagree (D11 "0-0-1 (BD)" — a misread 1-0-1; the code was right), the card asks.
    // A guessed once-a-day under-doses: amoxicillin 3/day and metformin 2/day were both proposed
    // as 1/day this way in the Milestone 2 replay.
    val timesPerDayRead = (fromPattern ?: fromCode) != null && (fromPattern == null || fromCode == null || fromPattern == fromCode)

    val derivedDurationDays = DURATION_DAYS_REGEX.find(segment)?.groupValues?.get(1)?.toIntOrNull()
        ?: consensusDurationDays(normalizedOcrText)

    return medication.copy(
        timesPerDay = (fromPattern ?: fromCode)?.coerceIn(1, 4) ?: 1,
        durationDays = derivedDurationDays?.coerceIn(1, 90) ?: 7,
        timesPerDayRead = timesPerDayRead,
        durationRead = derivedDurationDays != null,
    )
}

/** The text that belongs to the medication named at [matchStart]: from the end of its name to the
 *  start of the next numbered item ("2. tab ...", "3) cap ..."), at most [MEDICATION_SEGMENT_MAX_CHARS].
 *  Forward only — a prescription line states the dosing after the drug, and anything before the
 *  name belongs to the previous line. */
internal fun medicationSegment(normalizedOcrText: String, matchStart: Int, matchLength: Int): String {
    val start = (matchStart + matchLength).coerceAtMost(normalizedOcrText.length)
    val limit = (start + MEDICATION_SEGMENT_MAX_CHARS).coerceAtMost(normalizedOcrText.length)
    val next = NEXT_ITEM_REGEX.find(normalizedOcrText.substring(start, limit))?.range?.first
    return normalizedOcrText.substring(start, if (next != null) start + next else limit)
}

/** The duration every "x N days" in the prescription agrees on, when at least two lines state it;
 *  null if they differ or fewer than two do — one other line's duration is that line's, not the
 *  prescription's (D08: Shelcal would have taken Aceclofenac's 10 days). */
internal fun consensusDurationDays(normalizedOcrText: String): Int? {
    val stated = DURATION_DAYS_REGEX.findAll(normalizedOcrText).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
    return stated.toSet().singleOrNull()?.takeIf { stated.size >= 2 }
}

private const val MEDICATION_SEGMENT_MAX_CHARS = 120

// A list number starting the next item: "2. tab", "3) losartan". Not after a digit, "-", "." or
// "(", so the bracketed frequency code a handwritten line closes with — "(1-0-1) x", "(0.1) x 5",
// "(01) x 3" (D10, D13) — does not end the segment before its duration.
private val NEXT_ITEM_REGEX = Regex("""(?<![\d\-.(])\b\d{1,2}\s*[.)]\s+(?=[a-z])""")

private fun prescriptionLineWindow(normalizedOcrText: String, matchStart: Int, matchLength: Int): String {
    val windowStart = (matchStart - PRESCRIPTION_LINE_WINDOW_CHARS).coerceAtLeast(0)
    val windowEnd = (matchStart + matchLength + PRESCRIPTION_LINE_WINDOW_CHARS).coerceAtMost(normalizedOcrText.length)
    return normalizedOcrText.substring(windowStart, windowEnd)
}

// Digit-boundary lookarounds, not \b — a real OCR-garbled dosing pattern is often directly
// adjacent to a letter (e.g. "...1-0-1x90 days" with no separator before the duration marker),
// and \b doesn't hold between two word characters like a digit and a letter, so it would wrongly
// reject exactly the noisy-but-real case this regex exists to catch. (?<!\d)/(?!\d) still reject
// matching inside a longer number (e.g. won't start mid-"10"), which is the only thing \b was
// really protecting against here.
// "o" for a zero OCR read as the letter ("O-0-1"; the text is lowercased first), which is why a
// letter may not directly precede the pattern either.
private val DOSING_PATTERN_REGEX = Regex("""(?<![\da-z])([0-3o])\s*-\s*([0-3o])\s*-\s*([0-3o])(?!\d)""")
private val FREQUENCY_CODE_REGEX = Regex("""\b(od|bd|bid|tds|tid|qid)\b""", RegexOption.IGNORE_CASE)
private val FREQUENCY_CODE_TO_COUNT = mapOf("od" to 1, "bd" to 2, "bid" to 2, "tds" to 3, "tid" to 3, "qid" to 4)
private val DURATION_DAYS_REGEX = Regex("""[x×]\s*(\d{1,3})\s*d""", RegexOption.IGNORE_CASE)

/**
 * Real-hardware findings, AGENTOS_PHASE_D_MOCK_PRESCRIPTIONS.md test session 2026-09-24 — two
 * *new* fabrication patterns the substring check alone can't catch, because (same root cause as
 * [looksLikePhoneNumberOrId]'s own case) the "fabricated" name is textually 100% real, printed
 * boilerplate that's on every prescription, not a hallucinated string: Gemma extracted the bare
 * dosage-form abbreviation "Tab" as a drug name on its own (distinct from the already-known "TB
 * misread as a second drug" case — this is the abbreviation word itself becoming the entire
 * name), and separately extracted the literal section header "Vitals" as a drug. An exact
 * (post-normalization) match against this list, not a substring check — the substring form would
 * risk rejecting a real drug whose name happens to contain one of these as a fragment (there is
 * no real medication whose FULL name equals "vitals" or "tab", but plenty could plausibly contain
 * a fragment like "cap" or "reg"). Deliberately does not attempt to also stoplist a patient's own
 * printed name (the third pattern seen in the same test session, "Glamesh Tyexy" fabricated from
 * "Ganesh Iyer") — names vary per-patient and can't be enumerated the way this fixed prescription
 * boilerplate can; that gap needs a structural fix (e.g. asking Gemma to separately identify and
 * report the patient-name span so it can be diffed out), not a stoplist, and remains open.
 */
private val NON_MEDICATION_NAMES = setOf(
    // Dosage-form abbreviations alone (the drug they modify is a separate, real extraction) —
    // see SYSTEM_PROMPT's own TB/TAB/CAP/SYP list.
    "tb", "tab", "tabs", "cap", "caps", "syp", "inj", "oint", "drops",
    // Prescription boilerplate / section headers, never a medication name on their own.
    "vitals", "diagnosis", "advice", "date", "phone", "reg", "patient", "age", "sex",
    "rx", "review", "address", "dr", "clinic", "hospital", "instructions", "prescription",
    "temp", "pulse", "bp", "weight", "height", "notes", "followup", "follow-up",
)

/**
 * Frozen-replay ablation (phase_d/FROZEN_REPLAY_RESULTS.md, E1 C2/C3/C5): the backstop at three
 * strengths over the same parsed generation. [BackstopLevel.FULL] is exactly what
 * [PrescriptionParser.parse] proposes. [BackstopLevel.STOPLIST_ONLY] is the Phase 0
 * [NON_MEDICATION_NAMES] exact-match stoplist alone — no OCR-presence, placeholder, phone/ID or
 * line-context check, and no numeric grounding. [BackstopLevel.NONE] is the parsed output as-is.
 */
internal fun applyBackstop(level: BackstopLevel, parsed: List<ParsedMedication>, ocrText: String): List<ParsedMedication> =
    when (level) {
        BackstopLevel.NONE -> parsed
        BackstopLevel.STOPLIST_ONLY -> parsed.filter { normalizeName(it.name) !in NON_MEDICATION_NAMES }
        BackstopLevel.FULL -> groundNumericFields(dropFabricatedMedications(parsed, ocrText), ocrText)
        BackstopLevel.FULL_TOLERANT -> dropFabricatedMedicationsTolerant(parsed, ocrText)
    }

/**
 * Frozen-replay prototype (phase_d/FROZEN_REPLAY_RESULTS.md, "Fix 1" follow-up), not used by
 * [PrescriptionParser.parse]. With rotated-box OCR the handwritten drug names are in the text,
 * but the models write them back with small differences — Gemma "Nitrofurantoin" for OCR
 * "Nitrofurantonin", Qwen "Naproxin" for "NAPROxEN", "CapNitrofuratonin" with the dosage form
 * fused on — and [dropFabricatedMedications]' exact-substring bar drops them. This is
 * [BackstopLevel.FULL] with two changes to how the name is located in the OCR text:
 *   1. a leading dosage-form word ("Tab", "Cap.", fused "CapX") is removed from the name first —
 *      the card shows the drug, and the stoplist still rejects a bare form word;
 *   2. if the name is not an exact substring, the closest OCR token (letters and digits) within a
 *      length-scaled edit distance counts — [nameEditTolerance]: names of 4 characters or fewer
 *      must match exactly, 5–7 allow 1 edit, 8+ allow 2.
 * Every other FULL check is unchanged (few-shot placeholders, stoplist, phone/ID dose,
 * prescription-line evidence near the *matched OCR position*), and numbers are grounded around
 * that position. It still accepts any real word that sits on an Rx-evidence line — a signature or
 * an "Advice" line next to a dose (D12's "Aduice") — that needs a drug-name lexicon, not this.
 */
internal fun dropFabricatedMedicationsTolerant(medications: List<ParsedMedication>, ocrText: String): List<ParsedMedication> {
    val normalizedOcrText = ocrText.lowercase().replace(Regex("\\s+"), " ")
    val tokens = Regex("[a-z0-9]+").findAll(normalizedOcrText).toList()
    return medications.mapNotNull { medication ->
        if (normalizeName(medication.name) in FEWSHOT_PLACEHOLDER_NAMES) return@mapNotNull null
        if (looksLikePhoneNumberOrId(medication.dose)) return@mapNotNull null
        // The name as written first, so a real drug that merely starts with a form word is never
        // cut; the form-stripped name only when that fails.
        listOf(medication.name.trim(), stripLeadingDosageForm(medication.name)).distinct().firstNotNullOfOrNull { name ->
            val normalizedName = normalizeName(name)
            if (normalizedName.isEmpty() || normalizedName in FEWSHOT_PLACEHOLDER_NAMES ||
                normalizedName in NON_MEDICATION_NAMES
            ) return@firstNotNullOfOrNull null
            val (matchStart, matchLength) = locateNameInOcr(normalizedOcrText, tokens, normalizedName)
                ?: return@firstNotNullOfOrNull null
            if (!PRESCRIPTION_LINE_EVIDENCE.containsMatchIn(prescriptionLineWindow(normalizedOcrText, matchStart, matchLength))) {
                return@firstNotNullOfOrNull null
            }
            groundNumericFieldsAt(medication.copy(name = name), normalizedOcrText, matchStart, matchLength)
        }
    }
}

/** "Tab Metformin", "CAP. Amoxicillin", "CapNitrofuratonin" -> the drug alone; left unchanged
 *  when fewer than 4 letters would remain. A fused prefix is only split at a case change
 *  ("CapNitro…"), so "Captopril" and "CAPTOPRIL" are never cut. */
internal fun stripLeadingDosageForm(name: String): String {
    val trimmed = name.trim()
    val m = SEPARATED_DOSAGE_FORM.find(trimmed) ?: FUSED_DOSAGE_FORM.find(trimmed) ?: return trimmed
    val rest = trimmed.substring(m.range.last + 1).trim()
    return if (rest.count { it.isLetter() } >= 4) rest else trimmed
}

private val SEPARATED_DOSAGE_FORM = Regex("""^(tabs?|caps?|syp|inj)(\.\s*|\s+)""", RegexOption.IGNORE_CASE)
private val FUSED_DOSAGE_FORM = Regex("""^(Tab|Cap)(?=[A-Z][a-z])""")

/** (start, length) of [normalizedName] in the OCR text: an exact substring, else the OCR token
 *  (letters and digits) nearest by edit distance within [nameEditTolerance]. */
internal fun locateNameInOcr(normalizedOcrText: String, tokens: List<MatchResult>, normalizedName: String): Pair<Int, Int>? {
    val exact = normalizedOcrText.indexOf(normalizedName)
    if (exact >= 0) return exact to normalizedName.length
    val key = normalizedName.filter { it.isLetterOrDigit() }
    val tolerance = nameEditTolerance(key.length)
    if (tolerance == 0) return null
    return tokens
        .filter { kotlin.math.abs(it.value.length - key.length) <= tolerance }
        .map { it to levenshtein(it.value, key) }
        .filter { it.second <= tolerance }
        .minByOrNull { it.second }
        ?.let { it.first.range.first to it.first.value.length }
}

internal fun nameEditTolerance(length: Int): Int = when {
    length <= 4 -> 0
    length <= 7 -> 1
    else -> 2
}

internal fun levenshtein(a: String, b: String): Int {
    var prev = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val cur = IntArray(b.length + 1)
        cur[0] = i
        for (j in 1..b.length) {
            cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        }
        prev = cur
    }
    return prev[b.length]
}

/**
 * E3 line-scoped extraction (phase_d/FROZEN_REPLAY_RESULTS.md): the OCR lines that carry
 * prescription-line evidence — the same [PRESCRIPTION_LINE_EVIDENCE] (dose unit, 1-0-1 dosing
 * pattern, frequency code, dosage-form word) [isGroundedInPrescriptionLineContext] already trusts
 * — each with [contextLines] neighbours on either side, in original order, de-duplicated. OCR
 * often splits one handwritten Rx line into fragments ("1. TAB SHELCAL 5OOmg" / "g -1-0-00" /
 * "x60 days"), which is what the neighbours are for. Null when no line qualifies: nothing to
 * extract from, so the caller generates nothing rather than falling back to the whole document.
 */
internal fun selectRxLines(ocrText: String, contextLines: Int = 1): String? {
    val lines = ocrText.lines()
    val rx = lines.indices.filter { PRESCRIPTION_LINE_EVIDENCE.containsMatchIn(lines[it]) }
    if (rx.isEmpty()) return null
    val keep = rx.flatMap { (it - contextLines)..(it + contextLines) }
        .filter { it in lines.indices }
        .toSortedSet()
    return keep.joinToString("\n") { lines[it] }
}

/**
 * Real-hardware finding, 2026-09-22 — a *second* fabrication pattern found on the same real
 * prescription, on the retest after the fix above and the prompt update: even with the prompt
 * already telling the model "patient details" aren't medications, Gemma still extracted the
 * patient's own printed name and phone number as a fake medication
 * ({"name": "JAYARAMAN", "dose": "9876501234", ...}). Unlike the noise-invented case
 * [dropFabricatedMedications] alone catches, both the name AND the dose genuinely appear in the
 * OCR text here — they're real, printed patient-identification fields — so the substring check
 * can't tell them apart from real content, and prompt wording already tried to rule this out and
 * failed to. What's structurally impossible, though: a real pharmaceutical dose always carries a
 * unit or a descriptor (mg, mcg, ml, IU, drops, a dosing pattern like "1-0-1") — a bare run of 7+
 * digits with no unit at all is a phone number or a patient/record ID on every real prescription,
 * never a dose. Deliberately narrow (digits only, length >= 7, after stripping spaces/dashes so a
 * dose like "98-7650-1234" still counts) rather than a broader "does this look like a person's
 * name" heuristic on the *name* field, which would risk false-positiving on a real, unusual-
 * looking drug name — this checks the one field a real dose can never structurally resemble.
 */
internal fun looksLikePhoneNumberOrId(dose: String): Boolean {
    val digitsOnly = dose.trim().replace(Regex("[\\s-]"), "")
    return digitsOnly.length >= 7 && digitsOnly.all(Char::isDigit)
}

/**
 * AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 1 — few-shot Gemma extraction downstream of
 * camera_ocr's noisy raw text, same self-contained load-a-model-and-generate shape
 * [com.agentos.app.ai.GemmaIntentClassifier] already uses (its own separate [LlamaInference]
 * instance/model copy, not shared — simplest correct thing given [LlamaInference] owns exactly
 * one loaded model per instance, and this is a rare, user-initiated action, not a hot path).
 *
 * HUMAN CHECKPOINT (AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2's own gate): this few-shot prompt
 * hasn't yet been reviewed against a real photographed prescription — only synthetic OCR-shaped
 * text (see ProactiveLayerDebugReceiver's TEST_READ_PRESCRIPTION). Ilan sign-off on real output
 * quality is required before this ships past the debug harness, per the plan's own gate text.
 *
 * Fails closed: any parse failure (a load error, malformed JSON, an unexpected shape) returns an
 * empty list rather than guessing or crashing — [com.agentos.app.proactive.MedicineScheduleMemory]
 * then simply proposes nothing, the same honest degradation every other Phase 1/2 feature in this
 * package uses when its own upstream signal comes back empty.
 */
class PrescriptionParser(
    private val appContext: Context,
    private val config: ExtractionConfig = ExtractionConfig.PRODUCTION,
) {
    private var grammar: String? = null

    suspend fun parse(ocrText: String): List<ParsedMedication> {
        if (ocrText.isBlank()) return emptyList()
        return try {
            val raw = generate(ocrText)
            Log.i(TAG, "raw model output: $raw")
            val parsed = dropDuplicateMedications(parseWithRepair(raw))
            val kept = dropFabricatedMedications(parsed, ocrText)
            if (kept.size != parsed.size) {
                // The name has no basis in the OCR text at all, is a known non-medication word,
                // is a verbatim few-shot echo, the dose is a bare 7+-digit run (a phone
                // number/ID), or the name isn't near any real prescription-line evidence — see
                // dropFabricatedMedications/looksLikePhoneNumberOrId/
                // isGroundedInPrescriptionLineContext's own kdocs.
                Log.w(TAG, "dropped ${parsed.size - kept.size} fabricated medication(s): " +
                    "${parsed.map { it.name } - kept.map { it.name }.toSet()}")
            }
            // Doesn't decide what's real — only whether a survivor's own numbers can be trusted.
            // See groundNumericFields' own kdoc.
            groundNumericFields(kept, ocrText)
        } catch (e: Exception) {
            Log.e(TAG, "Prescription parsing failed, proposing nothing", e)
            emptyList()
        }
        // No per-call unload: the model lives in Qwen2VlEngine, shared across tasks and unloaded
        // on idle. (The per-call unload this replaces fixed a real leak — every scan built its own
        // LlamaInference and never freed it, AGENTOS_PHASE_D_MOCK_PRESCRIPTIONS.md 2026-09-24; a
        // single shared engine cannot accumulate loads that way.)
    }

    /**
     * Frozen-replay harness entry point (debug-only caller): the same generate/parse/backstop
     * steps as [parse], under [config], but returning every intermediate instead of logging and
     * proposing. [ExtractionTrace.loadMs] is non-zero only when this call loaded the model.
     */
    suspend fun trace(ocrText: String): ExtractionTrace {
        val modelInput = if (config.lineScoped) selectRxLines(ocrText) else ocrText
        val rssBefore = rssKb()
        var raw: String? = null
        return try {
            if (modelInput.isNullOrBlank()) {
                return ExtractionTrace(modelInput, null, emptyList(),
                    BackstopLevel.values().associateWith { emptyList() }, 0, 0, rssBefore, rssBefore, null)
            }
            raw = generate(ocrText)
            val stats = Qwen2VlEngine.lastStats
            val parsed = dropDuplicateMedications(parseWithRepair(raw))
            ExtractionTrace(modelInput, raw, parsed,
                BackstopLevel.values().associateWith { applyBackstop(it, parsed, ocrText) },
                stats?.loadMs ?: 0, stats?.generateMs ?: 0, rssBefore, rssKb(), null)
        } catch (e: Exception) {
            ExtractionTrace(modelInput, raw, emptyList(),
                BackstopLevel.values().associateWith { emptyList() },
                0, 0, rssBefore, rssKb(), e.toString())
        }
    }

    /** One generation under [config], on the engine's EXTRACT sequence (its prompt prefix — the
     *  instructions and examples — stays cached between scans). */
    private suspend fun generate(ocrText: String): String {
        // E3: the model sees only the Rx lines; the backstop (in parse/trace) still checks against
        // the full OCR text, so line-scoping can't make an ungrounded name look grounded.
        val modelInput = if (config.lineScoped) selectRxLines(ocrText).orEmpty() else ocrText
        val g = grammar ?: withContext(Dispatchers.IO) {
            appContext.assets.open(GRAMMAR_ASSET).bufferedReader().use { it.readText() }
        }.also { grammar = it }
        return Qwen2VlEngine.generate(
            appContext,
            Qwen2VlEngine.Task.EXTRACT,
            buildPrompt(modelInput),
            g,
            maxTokens = 256,
            // See ExtractionConfig: off in production. When on (frozen-replay ablation), the
            // full-context prompt-primed penalty Gemma used — see LlamaInference.generate's kdoc.
            repeatPenaltyLastN = if (config.repetitionPenalty) -1 else 0,
            repeatPenalty = if (config.repetitionPenalty) 1.3f else 1.0f,
        )
    }

    private fun parseWithRepair(raw: String): List<ParsedMedication> = try {
        parsePrescriptionMedications(raw)
    } catch (e: JSONException) {
        // See repairTruncatedJsonArray's own kdoc — a degenerate/truncated generation run. Try
        // to salvage whatever medications DID complete before giving up entirely; re-throw (same
        // fail-closed behavior as before this fix) if nothing did.
        val repaired = repairTruncatedJsonArray(raw) ?: throw e
        Log.w(TAG, "raw model output was malformed JSON (${e.message}); recovered a truncated prefix")
        parsePrescriptionMedications(repaired)
    }

    // Qwen's ChatML: the instructions and examples in a system turn, the OCR text in the user turn.
    private fun buildPrompt(ocrText: String): String =
        Qwen2VlEngine.chatPrompt(SYSTEM_PROMPT, "OCR text: \"$ocrText\"")

    private fun rssKb(): Long = runCatching {
        File("/proc/self/status").readLines().first { it.startsWith("VmRSS:") }
            .split(Regex("\\s+"))[1].toLong()
    }.getOrDefault(-1L)
}

/**
 * Keeps the first of any medications with the same (normalized) name. Without a repetition
 * penalty Qwen2-VL-2B occasionally repeats the same real drug until the token limit — 5 of 49
 * frozen captures (D02 Pantoprazole x7, D05 Paracetamol x7, phase_d/vlm_eval/EXTRACTION.md) —
 * which would otherwise become several identical reminder cards.
 */
internal fun dropDuplicateMedications(medications: List<ParsedMedication>): List<ParsedMedication> =
    medications.distinctBy { normalizeName(it.name) }

/**
 * Few-shot examples span a multi-drug course, a single-drug duration-omitted line, and (added
 * 2026-09-22, after a real photographed prescription got past this prompt into fabricating two
 * non-existent medications — see [dropFabricatedMedications]'s own kdoc for the real finding) a
 * dosage-form-abbreviation line and a line containing text that isn't a medication at all, so the
 * model sees "extract everything present", "default what's missing", "a form abbreviation isn't
 * a second drug", and "not every line names a medication" in the same prompt — same "several
 * worked examples, no single dominant JSON blob to copy" fix
 * [com.agentos.app.ai.GemmaIntentClassifier]'s own kdoc documents finding necessary for this
 * model size. The anti-fabrication instruction and the extra examples are a best-effort
 * improvement to the model's own behavior, not the real fix — [dropFabricatedMedications] is the
 * actual deterministic backstop, since prompt wording alone isn't trusted to fully close this for
 * a model this size (same conclusion this codebase already reached for a different hallucination).
 *
 * Drug names deliberately fictional (`Kelcillin`, `Fendorol`, `Norvaformin`, `ZolvaX`,
 * `Zolvastatin`) — AGENTOS_HANDWRITTEN_PRESCRIPTION_OCR_PLAN.md Phase 2's own real-hardware
 * finding, 2026-09-24: the ORIGINAL few-shot examples used real drug names (Amoxicillin,
 * Paracetamol, Metformin, AVAS/Atorvastatin), and this small model's single most-reproduced
 * failure mode across two separate real-hardware Phase D test runs (Tesseract and PaddleOCR
 * alike) was regurgitating one of these literal few-shot answers verbatim instead of reading the
 * real OCR text — worst case, the regurgitated name coincidentally ALSO matched a real drug in
 * that specific document (D02/D09's `Amoxicillin` overlap), which [dropFabricatedMedications]'s
 * substring-presence check had no way to distinguish from a genuine extraction. Fictional names
 * close that specific hole two ways: they can't coincidentally collide with a real prescription's
 * real drug, and [FEWSHOT_PLACEHOLDER_NAMES] below can now deterministically reject an exact
 * regurgitation outright, independent of whether it happens to appear in the OCR text.
 */
private const val SYSTEM_PROMPT = """You are AgentOS's prescription reader. The text below is real OCR output from a photographed prescription — it may contain line breaks, misread characters, non-medication text (hospital name, doctor's name, patient details, follow-up notes), and abbreviations. Frequency abbreviations: BD/BID = twice daily, TDS/TID = three times daily, QID = four times daily, OD = once daily. Dosage-FORM abbreviations, NEVER a separate medication: TB/TAB = Tablet, CAP = Capsule, SYP = Syrup — these describe the form of the drug named right next to them, not a second drug.

Only extract a medication if its name is actually, clearly present in the OCR text. Never invent, guess, or complete a plausible-looking drug name — if a line is too garbled to confidently name a real medication, leave it out entirely rather than proposing something uncertain.

Extract every real medication into a JSON array. Each item: {"name": "<drug name>", "dose": "<dose, e.g. 500mg>", "timesPerDay": <1-4>, "durationDays": <1-90>}. If a duration isn't stated, use 7. If times per day isn't stated, use 1. Output ONLY the JSON array, nothing else.

Example:
OCR text: "Kelcillin 500mg 3 times daily x 10 days
Fendorol 650mg BD for 5 days"
[{"name": "Kelcillin", "dose": "500mg", "timesPerDay": 3, "durationDays": 10}, {"name": "Fendorol", "dose": "650mg", "timesPerDay": 2, "durationDays": 5}]

Example:
OCR text: "Rx: Norvaformin 500 mg OD"
[{"name": "Norvaformin", "dose": "500 mg", "timesPerDay": 1, "durationDays": 7}]

Example (a dosage-form abbreviation is not a second drug, and hospital/follow-up text is not a medication):
OCR text: "Bangalore City Hospital — Out Patient Record
ZolvaX 10MG TB 10's(Zolvastatin)
Once in a day night (0-0-1) - Orally - After food - for 90 days
Follow-up notes: To recheck lipid levels x 3 months"
[{"name": "ZolvaX", "dose": "10mg", "timesPerDay": 1, "durationDays": 90}]"""

/**
 * Exact-match, case-insensitive fingerprint of [SYSTEM_PROMPT]'s own few-shot drug names — see
 * that constant's own kdoc for why they're fictional. Checked unconditionally in
 * [dropFabricatedMedications], independent of whether the name happens to also appear in the OCR
 * text (unlike [NON_MEDICATION_NAMES]'s presence-gated check) — a verbatim regurgitation of one
 * of these five specific tokens has no honest reading other than "the model echoed its own
 * prompt," so there's no coincidental-real-match case left to protect against the way there was
 * for the original real-drug-named few-shot examples.
 */
private val FEWSHOT_PLACEHOLDER_NAMES = setOf(
    "kelcillin", "fendorol", "norvaformin", "zolvax", "zolvastatin",
)
