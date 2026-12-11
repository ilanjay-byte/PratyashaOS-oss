# Phase D final run — fully-fixed build, scored (2026-10-23)

Closes items 1 and 2 of Phase D's open list in `AGENTOS_ARXIV_SUBSTANCE_PLAN.md`: a full D01–D15
rerun against the fully-fixed build (Phase 2 grounding + Phase 3 resilience + Phase 5
repetition-penalty sampler), scored with `phase_d/score_prescriptions.py`.

## Setup

- **Build:** HEAD `6c12757`, installed 2026-09-24 15:35 (Gradle confirmed no app-code change since).
- **Device:** Samsung Galaxy F34 (SM-E346B), over USB.
- **Input:** `mock_prescriptions.md` (the older 18-entry draft) displayed on a laptop screen and
  photographed through `read_prescription` ("scan my prescription"). **Not paper, and not the
  generated images the `paddleocr_full` run used** — see Caveats.
- **Captured in arbitrary order**, segmented after the fact by `phase_d/segment_session.py`
  (identifies each capture by patient name from the OCR text; validated 15/15 against the
  `paddleocr_full` run's known order). First valid attempt per document scored (`--keep first`).
- **Files:** `session.log` (raw), `d01_from_mixed_session.log` (D01's capture, taken from the
  first, mixed-source session — label-only contamination, meets the same rule as the rest),
  `combined.log`, `marked.log` (scored input), `report.md` (per-document scorer output),
  `mixed_source_2026-10-23_session.log` (abandoned first session, kept for reference).

## Headline (24 real medications across D01–D15)

| Run | OCR engine / build | Gate pass | Matched (recall) | Fabricated in output | Precision | F1 |
|---|---|---|---|---|---|---|
| Original (9/24) | Tesseract, Phase 0 | 13/15 | 11 (46%) | 5 | 69% | 0.55 |
| `paddleocr_full` (9/24) | PaddleOCR, Phase 0–1 | 15/15 | 6 (25%) | 4 | 60% | 0.35 |
| **Final (10/23)** | **PaddleOCR, Phase 0–5** | **15/15** | **5 (21%)** | **1** | **83%** | **0.33** |

Precision = matched / (matched + fabricated in final output). The one "fabrication" in the final
run is D06's combination tablet split into its two components (Montelukast + Levocetirizine) —
the benign combo-split duplicate seen in every run, not an invented drug. Excluding it, **zero
non-real medications reached the proposal stage**, versus 4 in `paddleocr_full` (including a
patient name and two AI-chrome strings) and 5 under Tesseract (including "Glamesh Tyexy",
"Vitals", "Tab").

**Reading:** the fully-fixed build trades a little recall for a large precision gain. Every unsafe
fabrication class seen before is now caught by the backstop. But recall did not recover — it is
flat-to-down versus `paddleocr_full` — so the Phase 5 regurgitation fix narrowed one failure mode
without unlocking extraction. **10 of 15 documents produced zero real medications.**

## What Gemma output instead (pre-backstop, all dropped)

| Failure | Docs | Count |
|---|---|---|
| Clinic name as a drug | D03, D05, D07, D09, D13 | 5 |
| Doctor name as a drug | D05, D11, D12, D14 | 4 |
| Few-shot placeholder regurgitation (`ZolvaX`) | D10, D15 | 2 |
| Form abbreviation as a drug (`Tab.`, `Cap.`) | D08, D14 | 2 |
| Section header (`Medications`) | D01 | 1 |

- **Header extraction is now the dominant failure** (9 of 14 dropped outputs), replacing
  `ZolvaX` regurgitation (7/11 documents in `paddleocr_full`, 2/15 here). The fabricated dose is
  often copied correctly from the real Rx line (D05: doctor name given Paracetamol's 650mg; D14:
  `Cap.` given the drug name as its dose), i.e. Gemma reads the right line but mis-binds name to
  value.
- **It is not an OCR problem.** D07's OCR was clean this run (0.95, "Glimepiride" legible) and
  the clinic name was still extracted; every document cleared the gate at 0.87–0.96.
- **Regurgitation is suppressed, not eliminated.** The Phase 5 fix had only been verified on
  D08; on the full set `ZolvaX` still appeared twice.

## Field accuracy on the 5 matches

D02 Pantoprazole and D04 Amlodipine fully correct. D01 Metformin wrong frequency/duration
(1×/1 day vs 2×/90 days — same Metformin bug as both prior runs). D12 Naproxen frequency
mismatch. D06 Montelukast correct.

## Caveats (must travel with these numbers)

1. **Capture method differs from both prior runs.** Input was typed markdown on a screen, not
   the generated images (`paddleocr_full`) or the mixed screen/paper set (Tesseract). Typed text
   is the *easiest* OCR case, which strengthens the "not an OCR problem" reading but means this
   is not a strictly like-for-like rerun of `paddleocr_full`.
2. **Test-set labels were in frame** on every capture (`PHONE BAIT: yes/no`, neighbouring
   `Dxx_….jpg` filenames, occasionally a neighbour's advice/signature line). No scored output
   was derived from them, but on out-of-scope D18 Gemma did extract `"Phone Bait"` as a drug —
   so their influence on the scored set is unobserved, not proven nil.
3. **Run-to-run nondeterminism.** D15 was captured twice; the first (scored) gave `ZolvaX`, the
   retake gave the clinic name. Neither found a real drug, but single-capture-per-document
   numbers carry sampling noise; a repeated-trials run would give a distribution.
4. **Scorer bug found and fixed during this run.** Dropped names with trailing punctuation
   (`"Horamavu Health Center,"`) failed to match, inflating fabrications. Fixed in
   `score_prescriptions.py` (`name_key`), plus a new cross-check against the app's own
   `propose: N` count. Both prior runs re-scored identically after the fix (Tesseract 11/5,
   `paddleocr_full` 6/4); only this run changed (3 → 1 fabrication).
