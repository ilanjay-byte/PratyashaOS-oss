# AgentOS — Phase C & Phase D Final Results

**Date:** 2026-10-23 · **Device:** Samsung Galaxy F34 5G (SM-E346B), real hardware ·
**Plan:** `AGENTOS_ARXIV_SUBSTANCE_PLAN.md` (Phases C and D)

Consolidated results for the prescription-reading pipeline (`read_prescription`: camera →
PaddleOCR PP-OCRv5 → OCR confidence gate τ → Gemma 3 270M extraction → fabrication backstop →
SUGGEST cards). Detailed records: `phase_d/logs/final_run/SUMMARY.md` (Phase D) and
`phase_d/calibration/RESULTS.md` (Phase C).

---

## At a glance

| | Result |
|---|---|
| **Phase D — extraction on the fully-fixed build** | Recall **21%** (5/24), precision **83%**, F1 **0.33** |
| **Unsafe fabrications reaching the user** | **0** (was 4–5 in earlier runs) |
| **Documents yielding no real medication** | **10 of 15** |
| **Dominant remaining failure** | Gemma extracts the clinic/doctor name as the drug (9 of 14 rejected outputs) — not OCR |
| **Phase C — Tesseract gate** | τ 0.55 validated at the curve's knee (AUROC 0.91) |
| **Phase C — PaddleOCR gate** | τ 0.55 was a no-op (accepted 98%); recalibrated to **τ 0.87** and applied |
| **Structural limit found** | Document-level confidence can't get risk below ≈0.2; a per-Rx-line gate is the fix |

**One-line reading:** each upstream fix removed one failure mode and exposed the next. Better OCR
removed the OCR bottleneck; the backstop removed unsafe fabrication; what remains is small-model
extraction recall — Gemma reads the right line but binds the drug's dose to a header line instead.

---

## Phase D — Controlled evaluation of prescription extraction

### Setup

- **Build:** commit `6c12757` — all fixes together: Phase 2 grounding backstop, Phase 3 resilience
  (JSON truncation, backgrounding), Phase 5 repetition-penalty sampler.
- **Test set:** D01–D15 mock prescriptions (6 clear, 6 average, 3 poor), 24 real medications.
  D16–D18 are out of scope by earlier decision.
- **Capture:** the typed markdown test set photographed off a laptop screen via "scan my
  prescription", one capture per document, in arbitrary order. Captures were attributed to
  documents afterwards from the patient name in the OCR text (`phase_d/segment_session.py`).
- **Scoring:** `phase_d/score_prescriptions.py` (OCR-typo-tolerant fuzzy name matching) against
  `ground_truth_template.csv`. Precision = matched ÷ (matched + fabricated in final output).

### Headline — three runs on the same 24-medication ground truth

| Run | OCR engine / build | OCR gate pass | Matched (recall) | Fabricated in output | Precision | F1 |
|---|---|---|---|---|---|---|
| Original, 2026-09-24 | Tesseract, Phase 0 | 13/15 | 11 (46%) | 5 | 69% | 0.55 |
| `paddleocr_full`, 2026-09-24 | PaddleOCR, Phase 0–1 | 15/15 | 6 (25%) | 4 | 60% | 0.35 |
| **Final, 2026-10-23** | **PaddleOCR, Phase 0–5** | **15/15** | **5 (21%)** | **1** | **83%** | **0.33** |

The final run's single "fabrication" is D06's combination tablet split into its two components
(Montelukast + Levocetirizine) — a benign duplicate seen in every run, not an invented drug.
**Excluding it, no non-real medication reached the proposal stage.** Earlier runs let through a
patient name, AI-image-generator text, and invented names ("Glamesh Tyexy", "Vitals", "Tab").

### Per-document results (final run)

| Doc | Tier | OCR conf. | Real meds matched | What Gemma output instead (all rejected by the backstop) |
|---|---|---|---|---|
| D01 | clear | 0.94 | 1/2 — Metformin (wrong frequency/duration); Atorvastatin missed | "Medications" |
| D02 | clear | 0.96 | **1/1** — Pantoprazole, all fields correct | — |
| D03 | clear | 0.87 | 0/2 | clinic name |
| D04 | clear | 0.95 | 1/2 — Amlodipine, all fields correct; Telmisartan missed | — |
| D05 | clear | 0.96 | 0/1 | clinic name; doctor name given Paracetamol's 650mg |
| D06 | clear | 0.96 | **1/1** — Montelukast/Levocetirizine (split into two) | — |
| D07 | average | 0.95 | 0/1 | clinic name |
| D08 | average | 0.95 | 0/2 | "Tab." |
| D09 | average | 0.88 | 0/2 | clinic name |
| D10 | average | 0.95 | 0/1 | `ZolvaX` (few-shot placeholder) |
| D11 | average | 0.94 | 0/3 | doctor name |
| D12 | average | 0.95 | 1/1 — Naproxen (frequency mismatch) | doctor name |
| D13 | poor | 0.93 | 0/1 | clinic name |
| D14 | poor | 0.95 | 0/1 | "Cap."; doctor name |
| D15 | poor | 0.90 | 0/3 | `ZolvaX` |

### Failure taxonomy (14 rejected outputs)

| Failure | Documents | Count |
|---|---|---|
| Clinic name extracted as a drug | D03, D05, D07, D09, D13 | 5 |
| Doctor name extracted as a drug | D05, D11, D12, D14 | 4 |
| Few-shot placeholder regurgitation (`ZolvaX`) | D10, D15 | 2 |
| Form abbreviation as a drug (`Tab.`, `Cap.`) | D08, D14 | 2 |
| Section header (`Medications`) | D01 | 1 |

### Findings

1. **Fabrication is contained.** Every unsafe class found in earlier runs — patient names,
   AI-generator text, invented drug names, form abbreviations — is now caught before it reaches
   the user. Precision rose from 60–69% to 83%.
2. **Recall did not recover.** It is flat-to-down versus the intermediate build (25% → 21%).
   10 of 15 documents produced no real medication.
3. **Header extraction is the new dominant failure**, replacing few-shot regurgitation (`ZolvaX`
   fell from 7 of 11 documents to 2 of 15). Gemma often copies the correct dose from the real Rx
   line but attaches it to a header line — a name-to-value binding failure.
4. **It is not an OCR problem.** Every document cleared the OCR gate at 0.87–0.96 on the easiest
   possible input (typed text). On D07 the drug name was clearly legible in the OCR text and was
   still missed.
5. **The Phase 5 repetition-penalty fix suppresses regurgitation but does not eliminate it.** It
   had only been verified on one document before this run.

**Research framing this supports (Phase E, Option 2):** fixing upstream pipeline stages on-device
exposes, rather than resolves, small-LLM extraction unreliability — each fix removes one failure
mode and reveals the next.

### Caveats

1. **Capture method differs across all three runs** — typed markdown on screen here, generated
   images in `paddleocr_full`, mixed screen/paper under Tesseract. Not a strictly like-for-like
   rerun. Typed text is the easiest OCR case, which strengthens finding 4 but limits direct
   comparison with `paddleocr_full`.
2. **Test-set labels were in frame** on every capture (`PHONE BAIT: yes/no`, neighbouring
   filenames). No scored output was derived from them, but on out-of-scope D18 Gemma did extract
   `"Phone Bait"` as a drug, so their influence is unobserved, not proven nil.
3. **One capture per document.** A D15 retake gave a different wrong answer (clinic name instead
   of `ZolvaX`); single-capture numbers carry run-to-run noise.
4. **Scorer bug found and fixed during scoring:** names with trailing punctuation
   (`"Horamavu Health Center,"`) weren't matched against the rejected list and were counted as
   fabrications. Both earlier runs re-score identically after the fix; only this run changed
   (3 → 1 fabrication).

---

## Phase C — Calibrating the OCR confidence gate (τ)

### Framing

The gate is a **selective classifier**: below τ the system declines to extract and asks for a
retake. For each τ:

- **Coverage** — fraction of captures passed to extraction
- **Selective risk** — fraction of *passed* captures whose OCR text was inadequate
- **False-reject rate (FRR)** — fraction of *adequate* captures wrongly turned away

A capture's OCR is **adequate** when every ground-truth medication name for its document can be
recovered from the OCR text (OCR-typo tolerant). This label doesn't depend on Gemma, so captures
from every build can be pooled. The two engines are calibrated separately because their confidence
scales differ.

### Data

Every OCR capture logged in `phase_d/logs/`, de-duplicated: **40 Tesseract (24 inadequate)** and
**52 PaddleOCR (18 inadequate)**. Excluded: 3 out-of-scope D16–D18 captures and 1 blank frame.

### Results

| Engine | Confidence range (adequate / inadequate) | AUROC | At old τ 0.55 | Decision |
|---|---|---|---|---|
| Tesseract | 0.46–0.88 / 0.00–0.72 | 0.91 | coverage 0.45, risk 0.22, FRR 12% | **Keep 0.55** — at the knee |
| PaddleOCR | 0.77–0.96 / 0.45–0.93 | 0.84 | coverage 0.98, risk 0.33, FRR 0% — **a no-op** | **τ 0.87** — applied |

**PaddleOCR fine-grained sweep** (the band where its signal lives):

| τ | Coverage | Risk | FRR |
|---|---|---|---|
| 0.55 (old) | 0.98 | 0.33 | 0.00 |
| 0.85 | 0.92 | 0.33 | 0.06 |
| 0.86 | 0.83 | 0.26 | 0.06 |
| **0.87 (new)** | **0.79** | **0.22** | **0.06** |
| 0.88 | 0.75 | 0.21 | 0.09 |
| 0.90 | 0.63 | 0.15 | 0.18 |
| 0.92 | 0.48 | 0.12 | 0.35 |
| 0.94 | 0.25 | 0.00 | 0.62 |

τ 0.87 matches the risk Tesseract achieved at 0.55 (0.22) while rejecting half as many good
captures (6% vs 12%). Zero risk needs τ ≥ 0.94, which rejects 62% of good captures — not usable.
Loosening the name-match tolerance by one edit doesn't change the conclusions.

Figure: `phase_d/calibration/risk_coverage.svg` (risk vs coverage, both engines, τ 0.55 and 0.87
marked).

### Structural finding — why a document-level τ has a floor

PaddleOCR's document confidence is a **character-weighted mean** of its per-line confidences
(`PaddleOcrEngine.kt`). Header, patient and advice lines dominate the character count, so a single
garbled drug line barely moves it: "Tab.Gipii" (Glimepiride) passed at 0.89, "Tab.Cetig"
(Cetirizine) at 0.87, and two captures with no legible Rx line at 0.91–0.93. No document-level
threshold can get risk much below ≈0.2 at usable coverage.

**The fix is to gate on the drug lines themselves** — the minimum confidence over Rx lines, plus a
check that at least one Rx line was found at all. Per-line confidences are now logged (below);
evaluating this gate needs one fresh D01–D15 capture pass.

### Verified on the F34 after the change

| Capture | Per-line evidence | Document conf. | Outcome |
|---|---|---|---|
| D10 | Drug line `Tab.Cetiie…` at **0.66**; other lines 0.80–0.99 | 0.86999863 | **Rejected** by τ 0.87 (by 0.0000014) |
| D14 | `RX:` (0.94) followed directly by `Dr. S. Kumar` — the drug line was **never detected** | 0.944 | Would pass — a min-line gate alone can't catch a missing line |

The D10 case shows the line-level signal is far clearer than the document-level one. The D14 case
is why the per-line gate also needs a presence check.

### Caveats

- Small n (40 / 52), mixed capture conditions; treat τ 0.87 as ±0.02.
- The same 15 documents appear several times across sessions, so samples aren't fully independent.
- On the 2026-10-23 final run, τ 0.87 would have rejected nothing (all captures ≥ 0.87) — its
  effect is on noisier real-world photos.
- Adequacy checks medication **names** only, not dose/frequency legibility.

---

## Code changes shipped (all on `main`; CI green for the first three, `8fceea8` still running at time of writing)

| Commit | Change |
|---|---|
| `102db76` | Phase D final run, `segment_session.py`, scorer trailing-punctuation fix |
| `9e62883` | Phase C calibration (`calibrate_threshold.py`); `OCR_CONFIDENCE_THRESHOLD` 0.55 → **0.87** |
| `8fdca06` | Per-line OCR confidence logging (`ocrLine i/n conf=… text=…`) |
| `8fceea8` | Log when the `medicine_schedule` category is muted (previously a silent stop) |

All 187 app unit tests pass. Changes verified on the F34.

---

## Still open

| Item | Notes |
|---|---|
| **Phase E scope decision** | Fold into the AgentOS resubmission, or spin off as a focused paper (plan recommends spin-off). Your call. |
| Per-Rx-line gate | Logging is in place; needs one fresh D01–D15 capture pass to evaluate, then implementation. |
| Capture-method confound (Phase D item 3) | A genuine paper capture of D01–D15 would remove it; otherwise keep as a stated limitation. |
| Extraction recall | The real ceiling now — header/drug binding in Gemma 3 270M. Candidate directions: a larger extraction model, line-scoped extraction (feed only Rx lines), or constrained decoding per Rx line. |
| Registration-gate τ (Phase C item 3) | The original paper's capability-registration threshold still lacks a calibration set. |
| OCR related-work paragraph (Phase D item 5) | Not yet written. |
| Firebase Test Lab | The workflow skips silently — `GCP_SA_KEY` / `FIREBASE_PROJECT_ID` secrets are not set. |
