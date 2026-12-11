# AgentOS — Handwritten Prescription OCR Plan

**Goal:** Close the gap between `read_prescription`'s current real-world accuracy and what a
health-advisory feature (`ToolCatalog`'s `healthAdvisory = true`) needs, using
`AGENTOS_PHASE_D_MOCK_PRESCRIPTIONS.md`'s 15-document, 3-legibility-tier test set as the
evidence base. Two real, code-confirmed bugs found during that test run are already fixed as
part of this plan (Phase 0, below); the larger, still-open finding is that **the underlying OCR
engine itself, not the extraction prompt or the deterministic backstop, is the real ceiling** on
handwritten-prescription accuracy — no prompt or backstop change can recover text the OCR step
never produced in the first place.

> **Status, 2026-11-03 — see Phase 7.** The OCR ceiling described here was addressed by
> rotated-box crops plus Qwen2-VL-2B re-reading the prescription lines from the image, with
> Qwen2-VL-2B replacing Gemma for extraction. On the frozen Phase D set (in-sample), production
> recall went from 8% to 67% gated (typed 19% → 100%, handwritten 0/45 → 20/45), with 0 unsafe
> outputs. Details: `phase_d/FROZEN_REPLAY_RESULTS.md`, "Update 2026-11-03".

## What the Phase D test run actually found

Real F34 hardware, real `read_prescription` pipeline, 2026-09-24. 14 of the 15 mock documents
were captured (a mix of screen/AI-generated images for D01–D10 and genuine handwritten paper for
D11–D14, flagged mid-session and corrected — see the capture-method caveat below), plus 2 real
personal-prescription side-samples. 32 total capture attempts, OCR confidence ranging 0.18–0.88.

**Aggregate: 11/29 real medications in the 14 captured documents were correctly extracted (38%).**
The failure modes break into five distinct, reproducible classes:

1. **Few-shot regurgitation (most frequent, most severe).** On D05, D08, D09, and D14, Gemma
   didn't extract from the real OCR text at all — it output `PrescriptionParser`'s own
   hard-coded system-prompt examples nearly verbatim (`AVAS 10mg`, or `Amoxicillin 500mg
   3x/10days + Paracetamol 650mg 2x/5days`), regardless of what was actually photographed. Most
   instances were caught by the existing name-substring backstop (the regurgitated name has no
   basis in the real OCR text) — but D09 shows the dangerous case: the regurgitated `Amoxicillin`
   happened to coincidentally also be a real drug in that specific document, so it passed the
   backstop with the *wrong* duration silently attached, indistinguishable from a genuine
   extraction without checking against ground truth.
2. **Non-medication text extracted as a fake drug, uncaught by the pre-existing backstop.** D12
   extracted the bare dosage-form abbreviation `"Tab"` as a drug. D13 extracted the **patient's
   own printed name** and the literal section header **"Vitals"** as two separate fake
   medications. All three are textually present in the OCR output, so the original
   substring-only `dropFabricatedMedications` check couldn't tell them from real content — this
   was already a documented, known-open gap in `PrescriptionParserTest.kt`, now reproduced live.
   **Fixed in this plan's Phase 0** for the two enumerable cases (form abbreviations, boilerplate
   section headers); the patient-name case remains genuinely open (see Phase 2).
3. **Numeric-field fabrication on a correctly-identified drug.** D01 and D04 both show a real,
   correctly-named drug getting a completely invented frequency/duration not present anywhere in
   the source text (D04's Amlodipine: real text says "OD x 90 days," model output says 3x/day for
   10 days). The backstop only ever validated the *name* field — nothing validates dose,
   frequency, or duration, so this class of error is currently invisible to any safety net. Still
   open — see Phase 2.
4. **Infrastructure bugs, not model behavior.**
   - **Confirmed native memory leak**, fixed in this plan's Phase 0: `PrescriptionParser`
     constructed a fresh `LlamaInference` and reloaded the whole GGUF model on every single real
     scan, and never called the `unload()` method that already existed for exactly this. D15_poor
     hung 3 consecutive times late in the session — including surviving one full app restart —
     consistent with native (off-heap JNI) resource exhaustion after ~15 real model loads in one
     process lifetime.
   - **Malformed JSON crash** (D10): generation degenerated into a repeating token loop and hit
     the 256-token cap mid-string, producing invalid JSON that crashed the parse. Handled safely
     (`PrescriptionParser.parse`'s own catch — 0 proposed, no app crash) but the real medication
     was lost. Still open — see Phase 3.
   - **Coroutine cancellation on backgrounding** (D05's first attempt): a legitimate capture's
     extraction was silently killed because the screen's coroutine scope was torn down before
     inference finished. Still open — see Phase 3.
5. **Calibration/UX gaps.**
   - `OCR_CONFIDENCE_THRESHOLD = 0.55` rejected D07 four consecutive times (0.40–0.46) on text a
     human could read without difficulty — see the root-cause section below for why this isn't a
     simple "lower the number" fix.
   - TAB/CAP getting folded into the extracted drug name (`"Cap. Pantoprazole"`) causes duplicate
     proposals when the model also separately emits the bare name (D02). Combination drugs
     (`"Montelukast/Levocetirizine"`) get split into two proposals, one of which becomes a
     spurious duplicate. Both still open — see Phase 4.

**Capture-method caveat, honestly noted rather than silently dropped:** D01–D10 were
photographed off a screen (an AI-image-generation tool's own UI chrome — menu bars, "Here's your
final image!," a localhost URL — repeatedly bled into the OCR text and, in one case, was itself
hallucinated into a fake medication with the clinic name as its "dose"), not off physical paper
as the protocol specifies. This was caught mid-session (D10's OCR text literally contained macOS
Preview's menu bar) and corrected for D11 onward. Screen photography is a different, generally
easier stress test than paper (no genuine ink/pressure variation, but a new glare/moiré/chrome-text
confound) — the D01–D10 results in this data set should be read with that in mind, not treated as
equivalent to D11–D14's genuine-paper results.

**D16–D18 are explicitly out of scope, by user decision (2026-09-24), not an oversight** — see
Phase 1's own status note. D15 was captured (initially hit the native-memory hang three times in a
row before the Phase 0 fix existed; retested clean afterward — see Phase 1).

## Root cause: this is an OCR-engine ceiling, not a threshold or prompt problem

Every attempt on genuinely typed/AI-generated "prescription-shaped" text landed at 0.61–0.88
confidence. Every attempt on real handwriting — the two real-prescription side-samples (0.30,
0.37), the actual handwritten D07/D11 attempts before the mid-session capture-method switch
(0.40–0.51), and most Tier-3 "poor" attempts (0.18, 0.29, 0.32, 0.39) — clustered well below the
0.55 gate, several close to pure noise. The one poor-tier document that *did* clear the threshold
(D13 at 0.68, D14 at 0.72) still lost most of its actual content to garbling despite passing.

`TesseractOcrEngine` runs Tesseract 5's LSTM engine against `tessdata_best`'s `eng.traineddata` —
a model trained overwhelmingly on **machine-printed text**. The Sauvola thresholding and
resolution-capping already in place (2026-09-18) improve image *preprocessing* (lighting,
contrast, binarization), but neither touches the recognition model's fundamental unfamiliarity
with handwritten glyph shapes. This is upstream of everything `PrescriptionParser` does — by the
time Gemma sees the text, the information needed to read it correctly is already gone, so no
prompt or backstop change downstream can recover it.

**Why lowering `OCR_CONFIDENCE_THRESHOLD` isn't the fix, even though it's tempting:** Tesseract's
confidence score reflects the engine's certainty against its own printed-text model, not true
human legibility — D07's 0.40–0.46 readings were on text a human could read fine, meaning the
score and true legibility aren't well correlated for handwriting specifically. Lowering the gate
lets more attempts through, but on genuine handwriting those attempts are dominated by *wrong*
characters, not just *fewer* characters. For a health-advisory feature, confidently proposing a
wrong dose from misread digits is worse than correctly declining. The gate is doing its job; input
quality is the actual ceiling.

---

## Phase 0 — Two confirmed bugs, fixed this session

**Why:** both are unambiguous, low-risk, high-value fixes surfaced directly by the Phase D test
run, independent of the larger OCR-engine question below.

1. **Native memory leak.** `PrescriptionParser.parse()` now calls `llama.unload()` in a `finally`
   block, releasing the native GGUF model handle after every call regardless of success or
   exception — matching this instance's own one-call lifetime (a fresh `PrescriptionParser` is
   constructed on every real scan by `MedicineScheduleMemory.propose`). `LlamaInference.unload()`
   already existed; it was simply never called.
2. **Backstop stoplist for enumerable non-medication text.** New `NON_MEDICATION_NAMES` set in
   `PrescriptionParser.kt`, checked via exact (not substring) match in `dropFabricatedMedications`
   — closes the D12 (`"Tab"`) and D13 (`"Vitals"`) cases: dosage-form abbreviations
   (tb/tab/cap/syp/inj/oint/drops) and common prescription boilerplate (vitals, diagnosis, advice,
   date, phone, reg, patient, age, sex, rx, review, address, dr, clinic, hospital, instructions,
   prescription, temp, pulse, bp, weight, height, notes, followup) can no longer be extracted as
   a medication name on their own, even though they're genuinely present in the OCR text. Exact
   match, not substring, so a real drug that merely *contains* a stoplisted fragment (e.g. a
   hypothetical "Capecitabine") is untouched.

**Deliberately not attempted in this phase:** stoplisting the patient's own name (D13's
`"Glamesh Tyexy"` fabrication) — names vary per patient and can't be enumerated the way fixed
prescription boilerplate can. See Phase 2.

**Status: DONE, unit-tested, real-hardware-installed 2026-09-24.**
`PrescriptionParserTest.kt` updated: the old "a short dosage-form abbreviation ... is NOT caught by
this filter alone" test (which asserted the pre-fix, broken behavior) now asserts the fixed
behavior; two new tests cover the section-header case and confirm the stoplist's exact-match
(not substring) semantics doesn't false-positive on a real drug name containing a stoplisted
fragment. `:app:testDebugUnitTest` passes. `:app:assembleDebug` installed on the real F34
(`<serial>`). **Memory-leak fix confirmed real-hardware-verified 2026-09-24**: D15_poor (the
document that hung 3x pre-fix, including surviving one full app restart) was retested against the
fixed build — 5 consecutive real capture attempts, zero hangs, every attempt completed and logged
promptly. The document still failed to clear the OCR confidence gate on all 5 attempts
(0.0–0.33) — but that's the Phase 4 handwriting-ceiling finding reproducing again, not a
regression of this fix; the leak specifically is confirmed closed.

---

## Phase 1 — Finish Phase D validation against the Phase 0-fixed build

**Scope note (2026-09-24): D16–D18 are permanently out of scope, by explicit user decision, not
an oversight or a deferral.** The Phase D mock set originally defined 18 documents; both
`AGENTOS_PHASE_D_MOCK_PRESCRIPTIONS.md` and `ground_truth_template.csv` have since been trimmed to
the 15 actually captured or attempted (D01–D15) to match — so "full run" below means D01–D15, and
the Gate criterion is scoped accordingly.

**Why:** Phase 0's fixes are unit-tested but not yet confirmed against the real failure they were
built from.

1. Re-run D15_poor (the 3x-hang document) against the fixed build — confirms the memory-leak fix
   actually resolves the real symptom, not just the theorized mechanism.
2. Score the run with `phase_d/score_prescriptions.py` (built and self-tested this session
   against a synthetic logcat sample; includes an OCR-typo-tolerant fuzzy name matcher —
   Levenshtein distance ≤1–2 depending on name length — so real OCR letter-substitutions like
   "Napvoxen"/"Naproxen" don't get double-penalized as both a miss and a fabrication).
3. Confirm the two NON_MEDICATION_NAMES cases (D12 "Tab", D13 "Vitals") no longer survive on
   retest, and confirm D02/D09's coincidental-few-shot-overlap cases are visible in the scored
   output, not silently counted as clean matches.

**Gate:** D01–D15 captured on genuine paper (screen-photo caveat on D01–D10 still applies — see
above), scored against `ground_truth_template.csv`, with the Phase 0 fixes confirmed resolving
their originating symptoms on retest.

**Status: DONE — 2026-09-24, with an honest capture-method caveat below.** Task 1 done: D15_poor
retested 5x on genuine handwritten paper against the fixed build — zero hangs (memory-leak fix
confirmed), but 5/5 attempts still failed the OCR confidence gate (0.0–0.33), reproducing the
Phase 4 handwriting-ceiling finding rather than a new result. Given that direct, repeated,
technique-varied confirmation (the user tried multiple captures, including a well-lit one, before
concluding "whatever way I capture, text capture from handwritten on paper prescription is not
working"), and given the OCR-engine question this predicted was independently confirmed by Phase
4's own later real-hardware spike, D16–D18 were dropped from this plan's scope entirely rather
than deferred.

**Capture-method caveat on the full D01–D15 PaddleOCR run, below — not silently glossed over:**
the majority of this run's captures (visible AI-image-generator chrome — "Mock prescriptions·MD,"
"Here is the generated mock prescription image," a timestamp — in nearly every OCR text dump)
were screen/AI-generated images, not genuine paper, across *all three* legibility tiers, including
the "average" and "poor" tiers that are specifically meant to stress real handwriting. The Gate
above calls for genuine paper; this pass didn't fully meet that. This means the striking "15/15
passed the OCR gate, 0.83–0.96 confidence" result likely partly reflects "rendered/typed text is
easier than real handwriting for any OCR engine," not solely "PaddleOCR beats Tesseract on
equally-hard input" — this run doesn't isolate those two effects. It remains a real, valid
engine-vs-engine comparison against the original Tesseract D01–D15 baseline (which was itself a
mix of screen-photo D01–D10 and genuine-paper D11–D15, so the two runs' capture methods aren't
perfectly matched either), and Phase 4's separate genuine-handwriting evidence (0.786/0.770 on two
real paper captures, Phase 4's own section) is unaffected by this caveat. A clean, genuine-paper
D01–D15 re-run remains open follow-up work if a fully methodology-controlled comparison is wanted.

**Reopened against the Phase 4 (PaddleOCR) build, 2026-09-24 — partial re-run, deliberately
stopped early by the user's own call once the signal was clear.** 4 documents recaptured
(D01_clear, D02_clear, D03_clear, D08_average — all also captured under the original Tesseract
build, giving a direct same-document comparison) before the user judged the result already
conclusive enough to stop a full D01–D15 recapture. Scored with `phase_d/score_prescriptions.py`
against `phase_d/logs/paddleocr_run/`.

OCR confidence improved on **all 4** re-tested documents, including already-clean typed ones (not
just handwriting):

| Doc | Tesseract | PaddleOCR | Δ |
|---|---|---|---|
| D01_clear | 0.86 | 0.93 | +0.07 |
| D02_clear | 0.73 | 0.96 | +0.23 |
| D03_clear | 0.88 | 0.94 | +0.06 |
| D08_average | 0.62 | 0.90 | +0.28 |

But extraction *outcomes* on these same 4 documents stayed flat or slightly regressed despite the
cleaner OCR: D01 and D03 matched identically both times (same Metformin frequency/duration bug on
D01 both runs — a Gemma quirk, not an OCR artifact); D08 fabricated 0 real medications both times
via *different* few-shot regurgitations (`Amoxicillin/Paracetamol` under Tesseract, `AVAS` under
PaddleOCR) — the same document breaks the same way regardless of OCR engine, confirming the
failure is content-triggered, not OCR-quality-triggered; D02 actually **regressed** — Tesseract's
run at least partially matched Pantoprazole (wrong dose, duplicated), PaddleOCR's run fabricated
`AVAS` instead and missed the real drug entirely, despite handing Gemma cleaner input (0.96 vs.
0.73 confidence). This is real evidence of run-to-run nondeterminism in Gemma's own extraction
behavior, independent of input quality — not something either OCR engine can fix.

This 4-document partial pass was enough to sharpen Phase 2's priority at the time (few-shot
regurgitation promoted to its own Task 3, since fixed — see Phase 2 below) even before the full
run below was captured.

**Completed, 2026-09-24 — the remaining 11 documents (D04–D07, D09–D15) captured, full D01–D15
Gate criterion now met.** Scored with `phase_d/score_prescriptions.py` against
`phase_d/logs/paddleocr_full/`.

**OCR confidence: 15/15 documents (100%) passed the 0.55 gate, range 0.83–0.96.** This is an
unambiguous, air-tight confirmation of Phase 4's core finding — under Tesseract, this same
15-document set had frequent gate failures (D07 rejected 4/4 times at 0.40–0.46; D15 rejected
repeatedly at 0.18–0.39; a malformed-JSON crash on D10). Under PaddleOCR, every single document
cleared the gate by a wide margin. OCR is no longer a meaningful bottleneck for this test set.

**But overall correctly-extracted-medication rate went DOWN, not up, against the identical
24-medication ground truth: Tesseract 11/24 (46%) vs. PaddleOCR 6/24 (25%).** This is a real,
uncomfortable result, reported honestly rather than the more flattering headline the confidence
numbers alone would suggest. The reconciliation is not "PaddleOCR made extraction worse" — it's
that **removing the OCR bottleneck fully exposed Gemma's extraction unreliability as the sole
remaining failure mode**, with nothing left to partially mask it. Under Tesseract, several
documents never reached extraction at all (gate failures, a crash) — those never had a chance to
be counted as fabrication failures. Under PaddleOCR, all 15 reached extraction, and the
few-shot-regurgitation pattern dominated the outcome at a *much* higher rate than any prior
session: **7 of the 11 newly-captured documents (64%) regurgitated the placeholder name `ZolvaX`**
on their own — a markedly higher rate than the ~35–50% regurgitation frequency seen across all
prior Tesseract and first-pass-PaddleOCR testing this plan has done. Whether the placeholder
rename itself contributed to this (a more distinctive, memorable token the model latches onto
more readily than the varied real-drug names it replaced) or this is sampling variance in one
session's worth of captures is genuinely unknown — flagged as an open question, not a settled
conclusion, and worth watching on any future re-run.

**A new, more serious fabrication class was also found live in this run, uncaught by every
existing backstop — not yet in this plan's scope at all:** D12_average's real Rx content was
entirely absent from a high-confidence (0.91) capture — only AI-image-generator chrome text was
present ("Here is the generated mock prescription image...", a timestamp). Gemma fabricated
**two** fake medications entirely from that chrome text (`"Advantage 11"` dose "20mg";
the full intro sentence as a name, dose "11mg") — both survive every current check
(`dropFabricatedMedications`'s substring-presence check, `NON_MEDICATION_NAMES`,
`FEWSHOT_PLACEHOLDER_NAMES`, `looksLikePhoneNumberOrId`) because they're literally verbatim
substrings of the real OCR text, just not real prescription content. D10_average's patient-name
fabrication (`"Anitha Reddy"`, dose "10mg") also reproduced live — a real instance of Phase 2's
already-scoped-but-unfixed Task 2. Both are genuinely dangerous: real, wrong medications that
would have reached the user's Suggestions screen for approval, not just recall misses. See Phase
2's new Task 4, added below.

**Per-document detail** (full text in `phase_d/logs/paddleocr_full/report.md`):

| Doc | OCR conf. | Real meds matched | Fabrication |
|---|---|---|---|
| D01_clear | 0.93 | 2/2 | none |
| D02_clear | 0.96 | 0/1 | AVAS (dropped) |
| D03_clear | 0.94 | 2/2 | none |
| D04_clear | 0.92 | 1/2 | none |
| D05_clear | 0.94 | 0/1 | ZolvaX (dropped) |
| D06_clear | 0.94 | 1/1* | benign combo-split duplicate |
| D07_average | 0.89 | 0/1 | ZolvaX (dropped) |
| D08_average | 0.90 | 0/2 | AVAS (dropped) |
| D09_average | 0.83 | 0/2 | ZolvaX (dropped) |
| D10_average | 0.86 | 0/1 | **patient name "Anitha Reddy" — reached proposal stage** |
| D11_average | 0.93 | 0/3 | ZolvaX (dropped) |
| D12_average | 0.91 | 0/1 | **2 chrome-noise fabrications — reached proposal stage** |
| D13_poor | 0.92 | 0/1 | ZolvaX (dropped) |
| D14_poor | 0.93 | 0/1 | ZolvaX (dropped) |
| D15_poor | 0.90 | 0/3 | ZolvaX (dropped) |

*D06's combo drug (Montelukast/Levocetirizine) split into 2 proposals; both had correct
dose/frequency/duration this run.

---

## Phase 2 — Extend the backstop to numeric fields, patient names, regurgitation, and chrome noise

**Why:** Phase 0 closed the two *enumerable* non-medication-text leaks; four real, still-open
fabrication classes remain that the current backstop structurally cannot catch — the third
(few-shot regurgitation, since fixed) and fourth (chrome-noise fabrication) both added 2026-09-24
after real-hardware Phase D runs confirmed them as reproducible, dangerous failure modes.

1. **Numeric-field grounding.** D01/D04 show a correctly-named real drug getting a fabricated
   frequency/duration. Candidate approach: require the extracted `timesPerDay`/`durationDays` to
   correspond to a recognizable pattern in the OCR text near the matched drug name (a dosing
   shorthand like `1-0-1`, an explicit "x N days," a frequency code BD/TDS/OD/QID) — falling back
   to the existing defaults (and logging a warning) rather than trusting an unverified number, the
   same "decline over confidently guess" posture `dropFabricatedMedications` already establishes
   for names.
2. **Patient-name fabrication.** D13's `"Glamesh Tyexy"` (OCR-garbled "Ganesh Iyer") can't be
   stoplisted like Phase 0's boilerplate — it varies per patient. Two real candidate approaches,
   needing a spike before committing: (a) extend the extraction prompt/grammar to have Gemma
   separately identify and report the patient-name span, so it can be diffed out of the medication
   list deterministically, the same "make the model report structure explicitly, verify it
   deterministically downstream" shape `dropFabricatedMedications` already uses for the name field
   itself; or (b) a lightweight heuristic (e.g. a name immediately following "Patient:" in the OCR
   text is excluded from candidate medication names) — cheaper but more brittle to OCR line-order
   noise.

3. **Few-shot regurgitation** (added 2026-09-24, after both the Tesseract and PaddleOCR runs
   showed this is the single most-reproduced failure across this whole plan's real-hardware
   testing — D05, D08 (twice, under both OCR engines), D09, D13, D14 under Tesseract; D02, D08
   again under PaddleOCR). Two distinct sub-problems, needing different fixes:
   - **Precision risk**: when the regurgitated name *coincidentally* also matches a real drug in
     that specific document (D02/D09's `Amoxicillin` overlap), the existing name-substring
     backstop can't tell a genuine extraction from a lucky-coincidence echo — it passes through
     with whatever wrong dose/frequency/duration the few-shot example itself carries, looking
     identical to a real match. Candidate fix, cheap and low-risk: rename the system prompt's own
     few-shot drug names (`AVAS`, `Amoxicillin`, `Paracetamol`, `Metformin`) to clearly synthetic,
     never-real-sounding placeholder tokens (e.g. `Examplezol`, `Placebocillin`) — this both
     reduces the odds of a coincidental real-drug match and makes any future regurgitation
     trivially, deterministically detectable (`dropFabricatedMedications` can reject an exact
     match against the known placeholder set outright, independent of OCR-text presence).
   - **Recall gap**: when the regurgitated name has no real match, the existing backstop already
     correctly drops it — but the real medication that generation "spent its output on the
     hallucination instead of" is simply never extracted, and a backstop can only filter, never
     recover a missing extraction. This needs a different fix category: detecting a
     suspiciously-verbatim few-shot echo and retrying generation, or a broader prompt/sampling
     change — a real spike, not a given, and the placeholder-renaming fix above is a prerequisite
     for detecting the echo deterministically in the first place. **Updated, post-fix real-hardware
     data, 2026-09-24**: after the placeholder rename shipped, a fresh 11-document PaddleOCR run
     saw the renamed `ZolvaX` token regurgitated on **7 of 11 documents (64%)** — noticeably
     *higher* than the ~35–50% regurgitation rate observed across all prior Tesseract/PaddleOCR
     testing combined. Whether the rename itself made the token more memorable/likely to be echoed,
     or this is one session's sampling variance, is genuinely open — this recall gap is now more
     urgent than when Task 3 was first scoped, not less, even though the precision side is fully
     fixed.

4. **Chrome-noise fabrication** (added 2026-09-24, D12_average's real-hardware finding — Phase 1's
   own reopened-run status note has the full detail). When a capture's real prescription content
   is entirely absent from the OCR text (cropped out of frame, or an AI-image-generator's own UI
   text dominates instead), Gemma has fabricated entire fake medications directly from that
   surrounding chrome/UI text — e.g. a timestamp-derived `"Advantage 11"` and the generator's own
   intro sentence, both with invented doses. Structurally identical to the already-known
   patient-name-fabrication gap (Task 2) in that the fabricated text is 100% genuinely present in
   the OCR output, so the substring-presence check can't distinguish it from a real drug line — but
   distinct in cause (UI/generator noise, not a printed prescription field) and in scope (unbounded
   text, not a single name span). Two real, dangerous instances reached the proposal stage in this
   run, uncaught by every existing check. Candidate fix, needs a spike: since this pattern
   correlates strongly with `MedicineScheduleMemory.OCR_CONFIDENCE_THRESHOLD` alone being
   insufficient (D12 scored 0.91 — the confidence gate has no way to know the *content* it's
   confident about isn't a real prescription), a plausible direction is requiring the extracted
   name to appear near recognizable prescription-line syntax (a dose unit, a frequency code, a
   numbered list marker) rather than anywhere in the text at all — narrower than today's bare
   substring check. Not yet scoped in detail; this entry exists to make sure it isn't lost.

**Gate:** unit tests covering D01/D04's real numeric-fabrication shape, D13's real
patient-name-fabrication shape, and D12's real chrome-noise-fabrication shape, all passing against
their respective fixed logic; a synthetic test confirming a renamed-placeholder few-shot echo is
deterministically caught even when it coincidentally matches real OCR text; no regression on the
existing "keeps every real medication in a genuine multi-drug course" test.

**Status: All four tasks DONE, unit-tested, real-hardware-installed — 2026-09-24.** Task 3
(precision side only — see its own recall-gap note above for post-fix real-hardware data showing
a *higher* regurgitation rate, 64%, on the follow-up full-run test) done first, real-hardware-
verified as its own pass. Tasks 1, 2, and 4 done together in a second pass, unified around one
insight: Tasks 2 (patient-name fabrication) and 4 (chrome-noise fabrication) are the same root
cause — a name can be 100% textually present in the OCR output without being part of a real
prescription line — so both close via one new check,
`isGroundedInPrescriptionLineContext(normalizedOcrText, normalizedName)`: within a fixed
50-character window around the name's own match, require real prescription-line evidence (a dose
unit, a dosing pattern like `1-0-1`, a frequency code, or a dosage-form word) — a patient's name
or an AI-generator's UI sentence has none nearby; a real drug's own line always does. Wired into
`dropFabricatedMedications` as a fourth filter condition. Task 1 (numeric-field grounding) is a
related but distinct new function, `groundNumericFields`, applied to whatever survives
`dropFabricatedMedications`: it searches the same kind of window for a real dosing
pattern/frequency code to *derive* the true `timesPerDay`, and a `"x N days"` pattern for the true
`durationDays` — the derived, text-grounded value **replaces** Gemma's own number outright when
found (not just a plausibility flag), falling back to the existing safe defaults (1/7) only when
no pattern exists nearby at all.

`PrescriptionParserTest.kt`: 13 new tests — direct unit tests for both new functions against
hand-constructed fixtures, plus 3 tests built from the *exact, verbatim* real OCR text pulled from
`phase_d/logs/paddleocr_full/D10_average.accepted.log`, `D12_average.accepted.log`, and
`D04_clear.accepted.log` (unicode noise, AI-generator chrome, and all — not paraphrased), directly
locking in the real findings these checks were built from. One real bug caught during
implementation, not just at the design stage: the first draft of the dosing-pattern regex used
`\b` at both ends, which silently failed on exactly the noisy-but-realistic case it needed to
catch (`"...1-0-1x90 days"` with no separator before the duration marker) — `\b` doesn't hold
between two "word" characters like a digit and a letter. Caught by a failing unit test before ever
reaching hardware; fixed with digit-specific lookarounds (`(?<!\d)`/`(?!\d)`) instead.
`:app:testDebugUnitTest` passes (46 total tests in this file); built and installed on real F34
hardware (`<serial>`). Real-hardware retest of D10_average landed on the separately-scoped,
still-open regurgitation issue (`ZolvaX` again) rather than reproducing the specific patient-name
bug live — expected model stochasticity, not a fix failure; the new checks are verified against
the literal real strings that caused the original findings via the exact-fixture unit tests above,
which don't depend on reproducing hardware nondeterminism to be trustworthy.
`SYSTEM_PROMPT`'s few-shot drug names renamed to fictional placeholders (`Kelcillin`, `Fendorol`,
`Norvaformin`, `ZolvaX`, `Zolvastatin`); `FEWSHOT_PLACEHOLDER_NAMES` added to
`dropFabricatedMedications` as an unconditional check, independent of OCR-text presence.
`PrescriptionParserTest.kt`: the two tests exercising the literal few-shot text updated to match
the new names; 3 new tests added (drops a placeholder both when absent and when *coincidentally
present* in OCR text, proving the unconditional check; confirms all 5 tokens are covered
case-insensitively). `:app:testDebugUnitTest` passes; installed and real-F34-verified
(`<serial>`) against D11_average (Vikram Singh — AVAS/Metformin/Losartan, a document where
`AVAS` is genuinely real, not a fabrication risk): the model did **not** regurgitate any of the
old real-drug few-shot names on retest — a different, novel noise-based fabrication occurred
instead (`"Ob(OSEAST)Image"`, from AI-generator chrome text), and the pre-existing
name-substring backstop caught and dropped it correctly on its own. Confirms the fix addresses
the *safety* side (no wrong information reaches the user) without yet addressing the *recall*
side (the three real medications still weren't extracted) — exactly the two-sub-problems split
this task's own scoping note above draws; the recall gap remains genuinely open, not silently
declared fixed. One real operational gotcha hit twice during this verification, not a bug: the
`medicine_schedule` suggestion category kept getting auto-re-muted mid-session (Phase 4's own
status note already flagged this pattern) — worth remembering for any future real-hardware
session: check mute state early if downstream logs go silent after a passing OCR gate.

---

## Phase 3 — Pipeline resilience (JSON truncation, backgrounding cancellation)

**Why:** two real, reproducible infrastructure failures from the same test session, separate from
the model/OCR-accuracy questions above.

1. **Malformed JSON on generation runaway** (D10): grammar-constrained decoding still hit the
   256-token cap mid-string on a degenerate repeated-token generation, producing unterminated JSON
   that crashes `parsePrescriptionMedications`. Candidate fixes to evaluate: detect a repeating
   token/character pattern and abort generation early rather than spending the full token budget
   on it; or attempt a best-effort JSON repair (truncate to the last complete `}`  in the array)
   before falling back to "propose nothing." Needs a decision on which is worth the complexity —
   a spike, not a given.
2. **Coroutine cancellation on backgrounding** (D05's first attempt): a legitimate capture's
   extraction was silently killed when the confirm screen's scope was torn down mid-inference.
   Needs tracing which scope `MedicineScheduleMemory.propose` actually runs under and whether it
   should be moved to a scope that outlives the confirm screen (e.g. an application-level scope,
   the same shape already used elsewhere for proactive background work), so navigating away
   mid-inference doesn't silently discard an otherwise-valid capture.

**Gate:** a synthetic repeated-token generation no longer crashes the parse (or is aborted
before hitting the cap); a real capture survives the user navigating away from the confirm screen
mid-inference.

**Status: Both tasks DONE, unit-tested and real-hardware-verified — 2026-09-24.** Root-caused via
two focused research spikes before implementing anything, not guessed at:

**Task 1** — the real root cause, confirmed by reading `llama_jni.cpp`'s own sampler chain: it's
pure greedy decoding with **no repetition penalty at all**, so a degenerate run can pick the same
token/short pattern forever with nothing discouraging it. `prescription.gbnf`'s own `string` rule
compounded this — its body was truly unbounded (bare `(...)* `), so the closing quote was always a
*legal* next token but never a *forced* one; a degenerate run stays validly mid-derivation right up
until the hard 256-token cutoff truncates it mid-string. Fixed two ways, deliberately **not**
touching the native sampler chain itself: (a) `prescription.gbnf`'s `string` body capped at
`{0,80}` repetitions — generous for any real drug/dose value, forces termination well before the
token budget on a degenerate run; (b) new pure function `repairTruncatedJsonArray` in
`PrescriptionParser.kt` — scans for the last position where object-brace depth returns to zero
outside any string literal (the end of the last genuinely complete array element) and returns
everything up to there, closed with `]`; wired into `PrescriptionParser.parse()`'s
`JSONException` catch, so a partially-degenerate generation now salvages whatever medications DID
complete instead of losing all of them. **Adding the native repetition-penalty sampler
(`llama_sampler_init_penalties`) is the real fix for *why* generation degenerates in the first
place** — deliberately out of scope for this pass since it's a cross-cutting native change
(affects every `LlamaInference` caller, including `GemmaIntentClassifier`, not just
`PrescriptionParser`) needing its own dedicated spike, flagged here explicitly rather than
silently dropped.

7 new tests, including 4 built from the **exact verbatim raw output that caused the original
crash** (pulled from `phase_d/logs/D10_average.accepted.log`'s own "Gemma raw output" line, not
paraphrased) — confirms the real crash string still throws on direct parse, then confirms the
repaired version recovers the one real, fully-complete medication that had already been generated
before the runaway began. `:app:testDebugUnitTest` passes.

**Task 2** — traced the exact coroutine chain before touching anything: `AgentOSScreen`'s
`rememberCoroutineScope()` → `AgentFlow.approve()`'s `scope.launch` → `TaskGraphExecution.run()` →
`ToolExecutorAdapter.execute()` → `ReadPrescriptionExecutor.execute()`, which previously awaited
`MedicineScheduleMemory.proposeFromOcrText` (the slow ~15-40s on-device parse) inline — so
navigating away from the confirm screen cancelled the whole chain mid-inference, discarding an
already-OCR'd, already-saved capture. Fixed by giving `MedicineScheduleMemory` its own
`CoroutineScope(Dispatchers.Default + SupervisorJob())`, the same idiom already used by
`IncomingCallListener`/`AgentOsInCallService`/`SensorFusionService` for work that must outlive a
specific screen — not a new pattern invented for this fix. New
`proposeFromOcrTextDetached(...)` fire-and-forget entry point launches the real
`proposeFromOcrText` on that scope instead of being awaited inline;
`ReadPrescriptionExecutor.execute()` now returns immediately after the fast OCR + `PhotoStore.save`
step, unaffected by the screen's own scope being cancelled later. Process death mid-inference
remains a residual, accepted risk — same as every other `SupervisorJob()`-scoped service in this
codebase, none of which persist across process death either.

Real F34 hardware test: triggered a capture, backgrounded the app within seconds (well before the
~15s extraction would finish) — the full pipeline (Gemma generation, backstop drop, final
`"propose: N medication(s) extracted"` log line) completed normally, with **no
`JobCancellationException`**, the exact failure mode the original D05 finding hit. The extraction
result itself (0 real medications — the separately-scoped, still-open few-shot-regurgitation issue)
is unrelated to what this fix targets; the pipeline surviving backgrounding is what was under test,
and it held.

---

## Phase 4 — Handwriting recognition itself (the real ceiling)

**Why:** everything above improves correctness *given* the OCR text Tesseract actually produces.
This phase is the only one that touches the actual accuracy ceiling on genuine handwriting — see
the root-cause section above for why Phases 0–3 can't substitute for it.

### Research spike findings, 2026-09-24

Independent published benchmarks confirm this project's own empirical finding, not just
corroborate it directionally: "peer-reviewed comparisons routinely put [Tesseract] below 40
percent on cursive samples, against well above 90 percent on clean printed English" (Loft Tools,
on-device OCR comparison) — matching almost exactly the Phase D split observed on real hardware
(0.18–0.51 confidence on genuine handwriting vs. 0.61–0.88 on typed/printed text). This is a
known, structural property of Tesseract's printed-text-trained LSTM model, not something
particular to AgentOS's configuration of it.

Three candidate directions were evaluated:

1. **PaddleOCR PP-OCRv5 mobile models — recommended.** Apache-2.0 licensed (`PP-OCRv5_mobile_det`
   and `PP-OCRv5_mobile_rec` both declare `license: apache-2.0`), with mobile/edge-sized variants
   specifically published for on-device use. PP-OCRv5 reports **80.1% accuracy across a
   13-category internal benchmark including handwriting** — a large jump over Tesseract's <40% on
   cursive — and multiple real, working Android + ONNX Runtime integrations already exist as
   precedent (e.g. `PPOCRv5-Android`, `MakeACopy`, and several community ONNX ports on Hugging
   Face), so this isn't a novel integration path. Unlike Tesseract's single `getUTF8Text()` call,
   PaddleOCR is a multi-stage pipeline (text detector + angle classifier + recognizer) — closer to
   a full drop-in replacement for `TesseractOcrEngine.recognize()` than TrOCR below, since it does
   its own line/region detection rather than needing one paired separately. Runs through the
   ONNX Runtime already integrated for Whisper/Piper/MiniLM — no new runtime dependency category,
   only new model assets (det + cls + rec, quantizable to reduce footprint, same "not just the
   float baseline" reasoning that led `TesseractOcrEngine`'s own tessdata to `tessdata_best`).
2. **TrOCR-small-handwritten — considered, not recommended as the first attempt.** MIT-licensed
   (Microsoft), with an ONNX export already published (the `Xenova/trocr-small-handwritten` port).
   Directly purpose-built for handwritten English, and the sourced comparison notes transformer
   OCR "excels on degraded or unusual text" — plausibly the single best per-line accuracy of the
   three. But it's recognition-only (61.3M params across encoder+decoder, ~234MB unquantized) —
   it expects a pre-cropped line/word image, so it would need pairing with a separate detector
   (Tesseract's own layout analysis, or PaddleOCR's detector reused standalone) rather than
   replacing `TesseractOcrEngine.recognize()` in one step, and the sourced comparison flags it as
   "the heaviest contender" with "speed penalties on routine documents" — a real cost for a
   feature that already needs a fresh model load per real scan (`PrescriptionParser`'s own
   per-call `ensureLoaded()`). Worth a second-pass evaluation if PaddleOCR's accuracy proves
   insufficient in practice, not the first thing to integrate.
3. **Fine-tuned Tesseract LSTM — considered, not recommended.** A real, documented, officially
   supported path (`tesseract-ocr/tesstrain`, tessdoc's own training guide), with a published case
   study showing large gains from fine-tuning alone (61% CER / 70% WER improvement on an Arabic
   fine-tune) — so the *technique* is proven. Not recommended here because it needs a real,
   sizeable handwriting-labeled training corpus (typically hundreds to thousands of transcribed
   line images) that doesn't exist for this project; the 15-document Phase D mock set is far too
   small to fine-tune from, and even a successful fine-tune would likely remain bounded by
   Tesseract's older LSTM architecture rather than approaching PP-OCRv5's modern
   detector+recognizer accuracy. Revisit only if option 1 is evaluated and found insufficient, and
   a real prescription-handwriting corpus becomes available.
4. **Honest UX fallback, not a technical fix** — still worth doing regardless of which of the
   above ships: if handwriting recognition stays out of reach in the short term,
   `read_prescription`'s own guidance should say so explicitly ("works best with typed/printed
   prescriptions") rather than silently declining below a threshold the user never sees. A stopgap
   for user trust, not a substitute for 1–3.

**Recommendation: evaluate PaddleOCR PP-OCRv5 mobile (det + rec, ONNX Runtime) first.** Best
accuracy-per-integration-effort tradeoff of the three technical options, license-compatible,
closest to a like-for-like replacement of `TesseractOcrEngine`'s current single-call shape, and
backed by real existing on-device precedent rather than a from-scratch integration.

**Gate:** a spike replacing `TesseractOcrEngine.recognize()` with a PP-OCRv5-mobile-backed
implementation (same `(text, confidence) : Pair<String, Float>` signature, so
`ReadPrescriptionExecutor`/`PrescriptionParser`/`MedicineScheduleMemory` don't need to change),
re-run against the full in-scope D01–D15 set (once Phase 1 completes it — D16–D18 are permanently
out of scope, see Phase 1's own note) and compared against this plan's Tesseract baseline on Tier
2/3 (average/poor handwriting) correctly-extracted-medication
rate.

**Status: INTEGRATION SPIKE DONE, real-hardware-verified, 2026-09-24 — result strongly
confirms the recommendation.** Built `PaddleOcrEngine.kt`: ONNX Runtime Android
(`com.microsoft.onnxruntime:onnxruntime-android`) running the bundled PP-OCRv5 mobile det/rec
models (downloaded from `ilaylow/PP_OCRv5_mobile_onnx` on Hugging Face, Apache-2.0), with a
from-scratch Kotlin port of DB-postprocessing (connected-component box extraction + PP-OCR's own
unclip formula, deliberately axis-aligned rather than oriented — see the phase's own scoping note
above) and CTC greedy decoding against the real `ppocrv5_dict.txt` (18,383 entries; the bundled
rec.onnx's real 18,385 output classes were verified directly against this file, not assumed) —
both pure, unit-tested (`PaddleOcrEngineTest.kt`, 8 tests). Wired into `ReadPrescriptionExecutor`
only, replacing `TesseractOcrEngine` for that one capability; `CameraOcrExecutor`'s general "scan
this text" feature is untouched, per the plan's own scoping.

Two infrastructure issues found and fixed along the way, both real, neither a model/algorithm
problem:
- `onnxruntime-android:1.17.0` (the version already transitively present via
  `sentence-embeddings`) refused to load the bundled models: `Unsupported model IR version: 10,
  max supported IR version: 9`. Bumped to `1.22.0` (explicitly declared, not left to transitive
  resolution) — Gradle correctly resolves the whole project to the higher version.
- The `medicine_schedule` suggestion category was muted (accumulated from this session's many
  earlier proposals), which made `MedicineScheduleMemory.proposeFromOcrText` return silently
  before either of its own log lines — looked identical to a hang or a bug from logcat alone.
  Not a Phase 4 bug, but worth remembering as a debugging trap: **zero downstream log output
  after a passing OCR confidence gate can mean "muted," not "broken."**

**Real-hardware result, two captures on genuine handwritten prescriptions**: OCR confidence
**0.786 and 0.770** — compare against Tesseract's ceiling all session on comparable real
handwriting (D07/D11/D15 etc.): 0.18–0.55, never once clearing 0.6. The recognized text in both
captures was substantively legible to a human despite real character-level noise ("Talb" for
"Tab," "Boomg" for "500mg," "2osantan" for "Losartan") — a qualitatively different outcome than
Tesseract's near-noise output on the same difficulty tier. This cleanly isolates the two layers
this plan always argued were separate: **OCR quality on handwriting is now good**; what failed on
the second capture (Gemma extracting the patient's name and phone number as two fake medications,
correctly caught and dropped by the existing `looksLikePhoneNumberOrId` backstop, while the three
real drugs were never extracted at all) is squarely Phase 2's already-scoped numeric/patient-name
fabrication gap, not an OCR problem — exactly the separation of concerns this plan's root-cause
section predicted.

**Not yet done**: a full, scored Phase D re-run against this build (Phase 1, reopened) to get a
real correctly-extracted-medication-rate number rather than two anecdotal captures; the spike's
axis-aligned box simplification hasn't been stress-tested against a rotated/skewed real photo;
`OCR_CONFIDENCE_THRESHOLD` (0.55) was tuned against Tesseract's confidence distribution and hasn't
been re-validated against PP-OCR's (its two real readings so far, 0.77–0.79, sit comfortably above
it, but two data points isn't a calibration).

Sources: [Xenova/trocr-small-handwritten](https://huggingface.co/Xenova/trocr-small-handwritten) ·
[microsoft/trocr-small-handwritten](https://huggingface.co/microsoft/trocr-small-handwritten) ·
[On-device OCR reviewed — PaddleOCR vs Tesseract vs transformer OCR](https://lofttools.com/blog/on-device-ocr-reviewed/) ·
[PaddleOCR 3.0 Technical Report](https://arxiv.org/html/2507.05595v1) ·
[PPOCRv5-Android](https://github.com/iFleey/PPOCRv5-Android) ·
[MakeACopy](https://github.com/egdels/makeacopy) ·
[tesseract-ocr/tesstrain](https://github.com/tesseract-ocr/tesstrain) ·
[Licence audit of the three PP-OCR models](https://github.com/ente/mobile_ocr/issues/26) ·
[ilaylow/PP_OCRv5_mobile_onnx](https://huggingface.co/ilaylow/PP_OCRv5_mobile_onnx) (bundled det/rec
models) · [PaddleOCR's ppocrv5_dict.txt](https://github.com/PaddlePaddle/PaddleOCR/blob/main/ppocr/utils/dict/ppocrv5_dict.txt)
(bundled dictionary) · [PP-OCRv5_mobile_det.yml](https://github.com/PaddlePaddle/PaddleOCR/blob/main/configs/det/PP-OCRv5/PP-OCRv5_mobile_det.yml)
(preprocessing/DBPostProcess config, verified against, not guessed)

---

## Phase 5 — Recall-gap investigation (why Gemma doesn't extract real medications reliably)

**Why:** every phase above (0–4) either fixed a safety/correctness bug or fixed OCR itself — none
of them touch the actual dominant remaining problem the full D01–D15 run exposed: Gemma not
reliably extracting real medications even from clean, high-confidence OCR text. This phase exists
to characterize that gap with real data before guessing at a fix, then to try the most
data-justified lever.

**Quantified finding, 2026-09-24, before any fix was attempted:** of the 18 real medications
missed in the completed D01–D15 PaddleOCR run, **15 (83%) trace to one single cause** — few-shot
regurgitation consuming the output slot instead of the real drug. Only 3 misses were anything
else (1 silent multi-drug drop with no fabrication at all — D04's Telmisartan; 1 patient-name
fabrication — D10; 1 chrome-noise fabrication — D12). This reframes "the recall gap" from a
diffuse cluster of model weaknesses into one dominant, specific behavior — which is what justified
attempting a targeted fix rather than a broad prompt/model change.

**Attempted fix: a repetition-penalty sampler, scoped to `PrescriptionParser` only** (per explicit
user decision, given this touches native code shared by every `LlamaInference` caller in the
app). Root-caused via direct source reading before implementing anything: `llama_jni.cpp`'s
sampler chain was pure greedy decoding with no repetition penalty at all, so nothing discouraged
the model from picking the same high-probability continuation — a verbatim memorized string —
every time it was uncertain.

**Three real, non-obvious findings surfaced while implementing this, each caught and fixed before
declaring success — not stopped at the first attempt:**

1. **First attempt did nothing** — adding `llama_sampler_init_penalties` to the chain and
   retesting on D08_average (this plan's most reliable regurgitation trigger — hit on every prior
   attempt across all three earlier test runs) still regurgitated `ZolvaX`. Root cause, confirmed
   by reading `llama_sampler_sample`'s own implementation (`llama-sampler.cpp`): `llama_sampler_accept()`
   is called automatically for each *generated* token, but prompt tokens are fed to the model
   purely via `llama_decode`, never through any sampler's `accept()` — so the penalty's history
   starts every call completely empty, blind to the few-shot text sitting right there in the
   prompt. llama.cpp's own reference wrapper (`common/sampling.cpp`) confirmed the correct
   pattern: feed every prompt token through the penalty/DRY-style samplers unconditionally, while
   explicitly gating the *grammar* sampler to skip them (grammar validity only applies to the
   model's own output). Fixed by building the penalty sampler as its own object, priming it
   directly with the real prompt tokens via `llama_sampler_accept()` (bypassing the shared chain
   entirely, so grammar's own parse state is never touched by prompt content), and only adding it
   to the chain once already primed.
2. **The `-1` ("use full context") sentinel would have silently disabled the fix entirely** —
   `llama_sampler_init_penalties` itself clamps a negative `penalty_last_n` to 0 (`std::max(penalty_last_n, 0)`,
   confirmed by reading `llama-sampler.cpp` directly), so the "-1 = context size" convention
   documented in `llama.h`'s own comment is resolved by a higher-level wrapper this project
   doesn't call, not by the raw function itself. Caught before it could matter (a fixed 64-token
   window was tried first and *also* failed on real-hardware retest, since the few-shot examples
   sit well before the OCR text in the prompt and get evicted from a small window by the time
   generation starts) — resolved `-1` to the real context size (`n_prompt + maxTokens`) explicitly
   in `llama_jni.cpp` rather than relying on the raw C API to do it.
3. **A live punctuation-normalization gap in the Phase 2 backstop**, found via real retest after
   the repetition-penalty fix actually started working: with the fixed-string echo suppressed,
   Gemma's very next fallback on the same document was extracting the bare dosage-form
   abbreviation *with its own trailing period* (`"Tab."`, genuinely printed as `"1. Tab. Shelcal
   500mg..."`) — which reached the proposal stage because `"tab."` didn't exact-match
   `NON_MEDICATION_NAMES`'s `"tab"` entry. Fixed by extracting a shared `normalizeName()` helper
   (now used everywhere this file compares names) that strips trailing `.`/`,`/`;`/`:` — narrow
   enough that no real drug name is ever affected, since none legitimately end in one of those
   characters as part of the name itself.

**Real-hardware result, honestly reported:** on retest, D08_average no longer regurgitates
`ZolvaX` — the specific, dominant failure mode the quantified finding identified is confirmed
suppressed. But the underlying recall problem is **not solved** — the model's very next fallback
was a different, still-incorrect extraction each time (the clinic name, then the bare form
abbreviation), and the real medications (Shelcal, Aceclofenac) were still never correctly named
across three consecutive retests. **What this phase actually accomplished**: closed the specific,
quantified, dominant failure mode (verbatim few-shot regurgitation, and the punctuation gap that
let one if its replacement fallbacks slip through) with real, verified fixes — it did not, and was
never claimed to, solve the deeper problem that a 270M-parameter model asked to extract structured
data from noisy OCR text will keep finding *some* wrong-but-plausible-looking fallback when it's
genuinely uncertain, whatever the specific string turns out to be. That deeper problem needs a
different class of fix (a larger/different model, a fundamentally different prompting strategy, or
accepting a lower ceiling for this model size) — explicitly out of scope for what a sampler-level
change can address, not silently declared solved.

**Gate:** a synthetic test confirming `normalizeName` strips trailing punctuation before stoplist
comparison (done — see `PrescriptionParserTest.kt`); real-hardware confirmation that the specific
`ZolvaX`/`AVAS` regurgitation pattern no longer occurs (done — 2 consecutive D08_average retests,
zero recurrence). Explicitly **not** gated on the deeper recall problem being solved, since that
was never this phase's realistic scope.

**Status: DONE (as scoped), unit-tested, real-hardware-verified — 2026-09-24.** `llama_jni.cpp`
and `LlamaInference.kt` gained an opt-in `repeatPenaltyLastN`/`repeatPenalty` parameter pair
(default values matching llama.cpp's own "disabled" semantics, so every other caller —
`GemmaIntentClassifier` included — is byte-identical to before this change); only
`PrescriptionParser`'s own call passes real values (`-1` full-context window, `1.3` penalty
strength — a reasoned first draft, not yet empirically swept). `PrescriptionParser.kt` gained the
shared `normalizeName()` helper and its trailing-punctuation fix. `:app:testDebugUnitTest` passes.
Built, native library recompiled, installed on real F34 hardware (`<serial>`). The recall gap
itself remains genuinely, explicitly open — this phase narrowed and partially closed it, it did
not resolve it.

---

## Phase 6 — Frozen-replay experiments (E1–E6): controlled captures, replay, intervals

**Why:** every earlier result in this plan had three weaknesses that made its numbers hard to
trust as paper evidence:
- (a) Tesseract and PaddleOCR runs used different capture methods, so OCR engine and capture
  method were confounded.
- (b) Sheets carried tier and ID labels inside the frame.
- (c) Each document was captured once, so there was no estimate of capture-to-capture variance and
  no honest interval.

This phase removes all three. It then answers specific questions on a frozen, replayable set,
without changing a production default.

**Method:**
- **Captures.** 52 captures of D01–D15 through the real camera flow on the F34, on 2026-10-29, on
  build `f1f56f0`. That is 3 per document, 7 for D02, and 3 extra cluttered D01 captures that are
  excluded.
- **Sources.** Source A: typed D01–D06, label-free, tier *clear*. Source C: Ilan's handwriting,
  D07–D15, tiers *average* and *poor*. Source and tier are therefore fully confounded.
- **Frozen set.** Each capture's photo, OCR text, per-line confidences, live card outcome and
  attribution are saved under `phase_d/frozen/`, with `manifest.csv` and `source_manifest.csv`.
- **Replay.** A debug-only receiver (`FrozenReplayReceiver`, build `fdf42e8`) re-runs any
  configuration on the device from the frozen inputs. The new knobs live in a default-preserving
  `ExtractionConfig`: model, repetition penalty, line scope. `PrescriptionParser`'s production
  path is unchanged.
- **Statistics.** Scoring is offline. Every proportion carries a document-level cluster bootstrap
  CI (headline) and a Wilson interval (too narrow, shown for convention).

**Preconditions, all verified on real hardware:**
- C5 replayed 3× gave byte-identical output on 52/52 captures.
- Replay on `fdf42e8` matches live on `f1f56f0` for 32/32 attributed extractions.
- PaddleOCR re-run on the frozen JPEGs gives identical text for 52/52.

So a replay number is "what production would have done on that photo".

**Headline results** (49 clean captures, gated, doc-bootstrap 95% CI; full tables in
`phase_d/FROZEN_REPLAY_RESULTS.md`):

| Config | Recall | Precision |
|---|---|---|
| Production C5 | **8%** (1–16%) | 67% (33–100%) |
| Typed only | 19% | — |
| Handwritten only | 0/45 | — |

- **Live E2 agrees with the replay:** 6/72 = 8%.
- **Line-scoped extraction (C6):** 20% recall (Δ +12%, +2 to +24), precision 94%.
- **Qwen3-0.6B (Q5):** 37% recall (Δ +29%, +9 to +49), typed-sheet recall 90%. The cost is
  3.4× generation time (median 41.7 s vs 12.2 s) and 666 MB vs 545 MB peak RSS. It also ran with
  a different chat template, so the model and template are confounded.
- **Repetition penalty off (C4):** recall +9% (+3 to +16). "ZolvaX" regurgitation returns in 7 raw
  outputs, but the backstop drops every one.
- **Tesseract on the same frozen photos (C1):** 3% recall, Δ −5% (−14 to +2).

**Findings that change earlier claims in this plan:**

1. **"Better OCR lowered recall" (Phase 1 verification note) does not hold.** It was never
   statistically supported: Wilson 28–65% vs 12–45%. On identical photos the direction reverses,
   and the difference is inconclusive. The earlier gap is best explained by the capture-method
   confound.
2. **Phase 5's repetition penalty costs recall.** It suppresses regurgitation as claimed. But the
   penalty history is primed with the whole prompt, which includes the real drug names in the OCR
   text, and the Phase 2 backstop already catches the regurgitated placeholders. Not changed:
   switching it off on the strength of this set would be tuning on the test set.
3. **Phase 2's `groundNumericFields` breaks numbers as well as fixing them.** It introduced 7 of
   the 8 dosing errors on matched medications across C4, C6 and Q5. Its ±50-character window
   reaches neighbouring Rx lines: D01 Atorvastatin 1→2/day, D03 Cetirizine 5→3 days, and the live
   D08 Aceclofenac 10→60 days. The window should be scoped to one Rx line. This is an open fix,
   documented by a unit test, not yet made.
4. **On handwriting the bottleneck is OCR, and the gate admits OCR that lacks the Rx line.** Of 45
   handwritten medication slots under production, 30 are gate-rejected and 13 never appear in the
   OCR text; only 2 reach the model readable. 11 of the 15 captures with no detected Rx line still
   pass τ 0.87.
5. **The backstop is precise.** It removed zero correct medications in any configuration and cut
   unsafe outputs from 45 (no backstop) to 1.

**E5 (per-Rx-line gate):** offline only. A parameter-free "at least one Rx line" presence check
beats τ 0.87 in-sample:
- Selective risk 0.21 vs 0.42 (paired Δ −0.21, −0.42 to −0.00).
- FRR 0.00 vs 0.22.

Both CIs touch zero, the data is 15 documents from one writer, and the held-out (LODO) tuned gates
trade off rather than dominate. **Not implemented**; it needs a held-out set first.

**Gate:**
- New unit tests built from verbatim frozen OCR (D04, D05, D07, D08, D13) for `selectRxLines`,
  `applyBackstop` levels and the D08 grounding gap. Done: 196 tests, 0 failures.
- Determinism and live = replay on real hardware. Done.
- No production default changed: `ExtractionConfig.PRODUCTION` = Gemma, penalty on, not
  line-scoped. Done.

**Status: DONE (as scoped), 2026-10-29.**
- **Unit-tested:** `selectRxLines`, `applyBackstop`, the grounding gap.
- **Real-hardware-verified via replay on the frozen set:** C1–C6 and Q5. The live camera flow is
  verified only for production C5 (E2).
- **Not verified:** line scope or Qwen in the live camera flow; E5 in app code; any held-out
  document set; Source B (prepared as B′ renders, not captured, by Ilan's choice).

**Open, in order of evidence:**
1. Scope `groundNumericFields` to the matched Rx line.
2. Evaluate line-scoped extraction and Qwen on a held-out set, with Qwen's template matched to
   Gemma's.
3. Evaluate the Rx-presence gate on held-out data.
4. Handwriting OCR itself (Phase 4's ceiling) remains the limit for source C.

**Follow-ups, same day (details in `phase_d/FROZEN_REPLAY_RESULTS.md`):**

1. **Rotated-box OCR crops** (`PaddleOcrEngine(orientedBoxes = true)`, commit `099e403`, default
   off). The "Phase 4 ceiling" on cursive was largely our own port. Its axis-aligned boxes turned
   a sloping handwritten line into a crop several times taller than the text, which the
   recogniser read as blank (D14). PaddleOCR's own rotated-box method fixes this:
   - Handwritten drug names readable in the OCR text: 14 → **34 of 45**. Poor tier: 1 → 15 of 15.
   - End-to-end recall: 8% → 16% (paired Δ +8%, +1 to +17).
   - Handwriting end-to-end only reaches 1/45. The losses moved to the gate (17 slots), Gemma (14)
     and exact-substring name grounding (2).
2. **Qwen3-0.6B on the rotated-crop text.** Handwritten recall 3/45 vs Gemma 1/45 (+4%, −5 to
   +17, not significant), with 6 unsafe outputs (signature, advice line). Qwen finds 11/45
   correctly before the backstop, but writes OCR-style spellings that exact grounding drops.
3. **Tolerant name grounding** (`BackstopLevel.FULL_TOLERANT`, commit `e0e384b`, replay only):
   form-word stripping plus length-scaled edit distance to the nearest OCR token.
   - Typed sheets: unchanged.
   - Handwritten Gemma: 1 → 3/45. Handwritten Qwen: 3 → 7/45, with 7 unsafe outputs.
   - Rotated OCR + Gemma + tolerant vs production, all 49 captures: **8% → 18%** (Δ +11%, +3 to
     +21), unsafe 1 → 0.
   - Every gain is on the D12/D14 cases that motivated it, so this is in-sample only.

**Status of the follow-ups:**
- **Unit-tested:** 209/209.
- **Real-hardware-verified via replay:** raw outputs are identical across rebuilds on 131/131
  generations.
- **Not verified:** the live camera flow and any held-out sheets.

**Final, 2026-10-29 — held-out validation is out of scope.** Ilan cannot capture fresh
handwritten prescriptions from another writer, so the study closes on this set: one writer,
15 documents, 49 clean captures.

**Consequences:**
- Every Phase 6 number is in-sample and is reported only as such.
- None of the flagged changes becomes a production default on this evidence. That covers rotated
  crops, tolerant grounding, line scope, Qwen and the Rx-presence gate.
- The "Open" items above that depend on a held-out set (2 and 3) are closed as **not done — out of
  scope**, not as failed.

**Still open,** because these don't need a held-out set to be worth doing:
- item 1, scoping `groundNumericFields` to the matched Rx line — a correctness bug, documented by
  a unit test;
- a drug-name lexicon for precision.

The consolidated final summary, including which claims the data supports and which it does not,
is in `phase_d/FROZEN_REPLAY_RESULTS.md`, "Final results".

## Phase 7 — Qwen2-VL-2B replaces Gemma: re-read handwriting, extract, ground per line (2026-10-30 → 2026-11-03)

**Why:** Phase 6 left two bottlenecks on handwriting, OCR (14 of 45 drug names readable with
axis-aligned crops) and Gemma's extraction (which named the clinic or doctor, or echoed its
examples), and a correctness bug in `groundNumericFields`. A desktop screen of small
vision-language models (`phase_d/vlm_eval/RESULTS.md`) and an F34 feasibility test
(`phase_d/vlm_eval/F34_FEASIBILITY.md`) showed Qwen2-VL-2B could read the handwritten lines on
the phone; a comparison on the app's other LLM tasks (`phase_d/vlm_eval/MODEL_CONSOLIDATION.md`)
showed it could also replace Gemma 3 270M and Qwen3-0.6B. Ilan chose to adopt it as the only model.

**What was built** (PRs #5–#8):
- **Milestone 1** (`phase_d/qwen2vl_integration/M1_RESULTS.md`): Qwen2-VL-2B as the only LLM, one
  resident llama.cpp context with per-task prompt caching, lazy grammar sampling, a persistent
  thread pool. Intent classification 37/50, median 5.2 s.
- **Milestone 2** (`phase_d/qwen2vl_integration/M2_RESULTS.md`): photo reading.
  - `PaddleOcrEngine(orientedBoxes = true)` is now the production default.
  - `HandwritingReader`: Qwen2-VL-2B re-reads each line with Rx evidence (±1 line) from the
    image at 64 px height; its reading replaces the OCR text for those lines.
  - Extraction by Qwen2-VL-2B on that text, then the same FULL backstop.
  - The vision projector is unloaded after each photo's re-read (memory).
  - `PrescriptionReading` runs the reading while AgentOS is on screen, pauses otherwise, and
    resumes it after the app is killed.
- **`groundNumericFields` fixed** (Phase 6 open item 1): each drug's frequency and duration are
  read forward from its name to the next numbered item, instead of a ±50-character window.

**Decision, 2026-11-03:** the OCR-confidence gate stays at τ 0.87. It blocks a third of
handwritten captures before the re-read, but it is the guard against garbled OCR turning into
wrong medicines.

**Result on the Phase D frozen set (in-sample, real-hardware-verified, gated as production):**
recall 8% → **67%** (paired Δ +59%, +40 to +78); typed 19% → **100%**; handwritten 0/45 →
**20/45** (41/45 ungated); unsafe outputs 1 → **0**; dosing errors 3 of 51 gated matches. Cost:
~61 s per photo (median) instead of ~12 s, ~1.0–1.35 GB of anonymous memory while re-reading (after
mapping the vision projector from its file; ~1.9 GB before), a 2.12 GB APK.

**Still in-sample.** One writer, 15 documents; the rotated crops, the re-read selection and the
grounding fix were all shaped by these captures. The Phase 6 scope decision (no held-out set)
still applies, so these are not general accuracy figures.

---

## Docs

New `AGENTOS_HANDWRITTEN_PRESCRIPTION_OCR_PLAN.md` (this file). `AGENTOS_PHASE_D_MOCK_PRESCRIPTIONS.md`
and `ground_truth_template.csv` (repo root) are the real test-set inputs this plan's findings are
drawn from. New reusable tooling: `phase_d/score_prescriptions.py` (parses a logcat capture into
per-document results and scores against `ground_truth_template.csv`; includes the OCR-typo-tolerant
fuzzy name matcher) — reusable as-is for Phase 1 and any future recalibration pass. Item 8 in
`AGENTOS_PROACTIVE_BACKLOG.md`/`AGENTOS_BACKLOG_OVERVIEW.md` should be updated to point here
instead of carrying its own status note, since this plan now owns that item's detail.

## Verification

- Phase 0: unit-tested (`PrescriptionParserTest.kt`, `:app:testDebugUnitTest` passing) and
  installed on real F34 hardware (`<serial>`), 2026-09-24. Memory-leak fix confirmed real-
  hardware-verified the same day: D15_poor (its originating hang symptom) retested 5x with zero
  hangs.
- Phase 1: DONE, 2026-09-24 (with an honest capture-method caveat — see its own status note).
  D15_poor's memory-leak-fix retest confirmed (Phase 0 note above). Full D01–D15 re-run against
  the Phase 4 build completed and scored: **OCR confidence 15/15 (100%) passed the gate,
  0.83–0.96** — an air-tight confirmation of Phase 4's OCR-engine finding. **But
  correctly-extracted-medication rate went down against the identical 24-medication ground truth:
  Tesseract 11/24 (46%) vs. PaddleOCR 6/24 (25%)** — not because OCR got worse, but because
  removing the OCR bottleneck fully exposed Gemma's extraction unreliability, with nothing left to
  mask it. The few-shot-regurgitation rate was markedly higher in this run (7/11 documents, 64%)
  than in any prior testing. Surfaced two new real, dangerous fabrication instances live
  (D10 patient-name, D12 chrome-noise — the latter a wholly new failure class, now Phase 2 Task
  4). D16–D18 remain permanently out of scope (separate explicit user decision, 2026-09-24); both
  `AGENTOS_PHASE_D_MOCK_PRESCRIPTIONS.md` and `ground_truth_template.csv` trimmed to match.
- Phase 2: ALL FOUR TASKS DONE, unit-tested, real-hardware-installed, 2026-09-24. Task 3
  (few-shot regurgitation, precision side) — see its own status note for the post-fix recall-rate
  finding. Tasks 1/2/4 unified around one new check (`isGroundedInPrescriptionLineContext`, plus
  the related `groundNumericFields`) requiring real prescription-line evidence — a dose unit,
  dosing pattern, frequency code, or form word — near a name/number before trusting it, closing
  the patient-name and chrome-noise fabrication classes and correcting invented dose numbers on
  otherwise-real drugs. 13 new tests, 3 built from the exact verbatim real OCR text that produced
  the original findings, not paraphrased fixtures. One real regex bug (a `\b` boundary that
  silently failed on a realistic noisy case) caught by a failing unit test before reaching
  hardware. The recall gap (Task 3's own still-open finding — Gemma not reliably extracting real
  medications at all) remains genuinely open; these fixes are precision/correctness fixes, not a
  recall fix, and were never scoped as one.
- Phase 3: BOTH TASKS DONE, unit-tested, real-hardware-verified, 2026-09-24. Task 1
  (`prescription.gbnf`'s `string` body length-capped; new `repairTruncatedJsonArray` salvages
  complete medications from a truncated generation) verified against the exact verbatim raw
  output that caused the original D10 crash. Task 2 (`MedicineScheduleMemory` given its own
  `SupervisorJob()`-scoped `CoroutineScope`, matching this codebase's existing
  `IncomingCallListener`/`SensorFusionService` idiom, detached from the confirm screen's own
  cancellable scope) verified live: a real capture's extraction ran to completion with no
  `JobCancellationException` after backgrounding the app mid-inference. The native
  repetition-penalty sampler flagged here as deliberately out of scope for this pass was taken up
  next, as its own dedicated Phase 5 — see below.
- Phase 4: research spike AND integration spike both done, real-hardware-verified, 2026-09-24.
  `PaddleOcrEngine.kt` (ONNX Runtime + PP-OCRv5 mobile det/rec, pure DB-postprocessing/CTC-decode
  logic unit-tested in `PaddleOcrEngineTest.kt`, 8 tests) replaces `TesseractOcrEngine` for
  `ReadPrescriptionExecutor` only. Real F34 captures on genuine handwriting: **0.786 and 0.770 OCR
  confidence**, vs. Tesseract's 0.18–0.55 ceiling on comparable handwriting all session. Confirmed
  again at full scale by Phase 1's completed D01–D15 re-run (100% gate pass rate) — the OCR
  improvement is real, confirmed, and no longer in question. What's left is squarely Gemma's
  extraction reliability (Phase 2's scope, now 4 tasks), not a Phase 4 gap — and the full-run data
  shows that gap is now the system's entire remaining bottleneck, large enough that this session's
  net correctly-extracted-medication rate did not actually improve.
- Phase 5: DONE (as realistically scoped), unit-tested, real-hardware-verified, 2026-09-24.
  Quantified finding before any fix: 83% of all missed medications trace to one cause (few-shot
  regurgitation). Scoped, opt-in repetition-penalty sampler added to `llama_jni.cpp`/`LlamaInference.kt`,
  affecting only `PrescriptionParser`'s own calls. Three real, non-obvious native-code findings
  caught and fixed along the way (a missing prompt-priming step that made the first attempt do
  nothing; a `-1` "full context" sentinel that the raw C API silently clamps to "disabled" instead
  of resolving; a live punctuation-normalization gap in the Phase 2 backstop that let a new
  fallback fabrication slip through once the old one was suppressed). Real-hardware result,
  reported honestly: the specific regurgitation pattern is confirmed gone on retest, but the
  deeper recall problem — the model finding *some* wrong fallback when uncertain, not always the
  same one — persists. This phase closed what it could verify and explicitly did not claim to
  solve what it couldn't.
- Phase 6: DONE (as scoped), 2026-10-29.
  - **Real-hardware-verified:** 52 controlled captures on the F34 (build `f1f56f0`) and
    deterministic on-device replays of 7 configurations (build `fdf42e8`). The replay is
    byte-identical to live on 32/32 extractions, and re-OCR is identical on 52/52.
  - **Unit-tested:** `selectRxLines`, `applyBackstop`, and the D08 grounding gap (196 tests
    passing).
  - **Production recall on the frozen set:** 8% (1–16%) overall; 19% on typed sheets; 0/45 on
    handwriting.
  - **Corrections to earlier claims:** "better OCR lowered recall" does not hold on identical
    photos. The repetition penalty costs recall (+9% without it, +3 to +16).
    `groundNumericFields` introduces dosing errors across adjacent Rx lines.
  - **Promising, but not held-out and not live-verified:** line-scoped extraction (+12%) and
    Qwen3-0.6B (+29%, at 3.4× latency).
  - **Analysed offline, not implemented:** the per-Rx-line gate (E5).
  - **Full results:** `phase_d/FROZEN_REPLAY_RESULTS.md`.
  - **Same-day follow-ups:**
    - Rotated-box OCR crops (`099e403`): handwritten names readable 14 → 34 of 45.
    - Tolerant name grounding (`e0e384b`): rotated OCR + Gemma + tolerant gives 8% → 18% overall
      recall.
    - Both are unit-tested and replay-verified on the F34, flag-off by default, in-sample only.
  - **Closed 2026-10-29.** Held-out validation with another writer is out of scope (Ilan's
    decision), so all Phase 6 results are final and in-sample, and no default changes.
- Phase 7: DONE, 2026-11-03. Real-hardware-verified on the F34: 49-capture replays of the
  production photo path (no low-memory kill after the memory fixes; identical output before and
  after them), the live capture path on saved photos (`TEST_READ_PRESCRIPTION_PHOTO`), the
  locked-screen pause/resume and kill recovery. Unit-tested: 226 app / 273 core tests. Not
  verified: a fresh camera capture end to end on this build, and any held-out sheets.

## Phase 8 — dosing: ask, never guess (2026-12-04)

**Why.** The Milestone 2 replay of the production pipeline had no wrong drug names: 72 of 76 found,
and the two "extra" names were Montelukast/Levocetirizine scoring artefacts. But 9 of the 72 had a
wrong frequency or duration, proposed as if read, e.g. amoxicillin once a day instead of three
times and metformin once instead of twice. The **drug-name lexicon was dropped** after the
re-score. Its motivating precision gap predates Qwen2-VL, and the only name miss (D07, 3 captures)
is a medicine line OCR never read, which a lexicon can't rescue.

**What changed** (`PrescriptionParser.kt`, `MedicineScheduleMemory.kt`):
- `ParsedMedication` carries `timesPerDayRead` / `durationRead`. `groundNumericFields` sets them
  false instead of silently defaulting to 1/day or 7 days in three cases:
  - no dosing pattern or frequency code on the drug's own line;
  - a pattern and a code that disagree (D11 "0-0-1 (BD)", a misread 1-0-1);
  - the drug's name not found in the text.
- **Names first, doses after** (D09): when two or more drugs have no dosing on their own line,
  every one of them asks. Pairing the dose lines in order was tried and rejected: across the six
  D09 replay captures, OCR had swapped the name lines, the dose lines, both or neither, and the
  text can't tell which. A single such drug keeps the forward reading (D08).
- An "ask" card says what it couldn't read. Approving it pre-fills the input with a sentence the
  spoken medicine-schedule rule parses, e.g. "Remind me to take Amoxicillin 500 MG for 7 days, "
  then "3 times a day". The card is resolved without counting toward the dismiss auto-mute.

**Results** (re-applied offline with `BackstopReplayTest`, scored with
`phase_d/qwen2vl_integration/score_dosing.py`; logs `*_dosing.jsonl`), in-sample:

| Replay | Found | Right and confirmed | Card asks | Silently wrong |
|---|---|---|---|---|
| M2 (production), before | 72/76 | 63 | 0 | **9** |
| M2, after | 72/76 | 61 | 11 | **0** |
| M1, before | 68/76 | 59 | 0 | **9** |
| M1, after | 68/76 | 58 | 10 | **0** |

The two "right" cards lost in M2 were D09 captures where the old forward reading happened to
give the right numbers.

**Verified on the F34:** the real D09 text (M2 c2) through on-device Qwen extraction
(`TEST_READ_PRESCRIPTION --es text`). The model itself said amoxicillin 1/day; both cards asked,
with their pre-fill. Unit-tested: 766 tests. **Not verified on the phone:** tapping ✓ on an ask
card (the phone was locked); the completed sentences' parsing is unit-tested.
