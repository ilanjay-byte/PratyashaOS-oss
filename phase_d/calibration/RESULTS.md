# Phase C — OCR confidence gate (τ) calibration (2026-10-23)

Turns `MedicineScheduleMemory.OCR_CONFIDENCE_THRESHOLD = 0.55` from "a reasoned first draft"
into a value read off a measured coverage-risk curve, per `AGENTOS_ARXIV_SUBSTANCE_PLAN.md`
Phase C. Regenerate everything here with `python3 phase_d/calibrate_threshold.py`.

## Framing

The gate is a **selective classifier**: below τ the system abstains (asks for a retake) rather
than trusting the OCR text. For each τ:

- **coverage** — fraction of captures passed to extraction
- **selective risk** — fraction of *passed* captures whose OCR text was inadequate
- **false-reject rate (FRR)** — fraction of *adequate* captures the gate wrongly turned away

A capture's OCR is **adequate** when every ground-truth medication name for its document is
recoverable from the OCR text (OCR-typo tolerant, same edit-distance rule as
`score_prescriptions.py`). The label is OCR-level and independent of Gemma, so captures from
every build can be pooled. Engines are swept separately — their confidence scales differ.

## Data

Every OCR line logged in `phase_d/logs/` (2026-09-24 and 2026-10-23 sessions), de-duplicated by
timestamp: **40 Tesseract captures (24 inadequate), 52 PaddleOCR captures (18 inadequate)**.
Excluded: 3 PaddleOCR captures of out-of-scope D16–D18 and 1 blank spike frame
(`excluded.csv`). Per-capture labels: `samples.csv`. Full 0.01-step sweeps:
`sweep_tesseract.csv`, `sweep_paddleocr.csv`. Figure: `risk_coverage.svg`.

## Results

| Engine | Confidence range (adequate / inadequate) | AUROC | At deployed τ 0.55 | Recommended τ |
|---|---|---|---|---|
| Tesseract | 0.46–0.88 / 0.00–0.72 | 0.91 | coverage 0.45, risk 0.22, FRR 0.12 | **0.55** (keep) |
| PaddleOCR | 0.77–0.96 / 0.45–0.93 | 0.84 | coverage 0.98, risk 0.33, FRR 0.00 — **a no-op** | **0.87**: coverage 0.79, risk 0.22, FRR 0.06 — **applied** |

**Tesseract:** confidence is a good ranking signal and 0.55 sits at the knee of the curve —
risk falls from 0.60 (no gate) to 0.22 while turning away 12% of good captures. Pushing to τ 0.75
reaches zero risk but rejects 62% of good captures. 0.55 is now a *measured* choice, not a guess.

**PaddleOCR:** confidence still ranks captures usefully (AUROC 0.84), but on a compressed scale —
every capture lands between 0.77 and 0.96 — so the inherited 0.55 gate accepts 98% and does
nothing. All the discriminating signal lives above 0.85. **τ 0.87 matches Tesseract-at-0.55's risk
(0.22) while rejecting only half as many good captures (6% vs 12%)**, the best trade on the curve.
Zero risk needs τ ≥ 0.94, which rejects 62% of good captures — not deployable.

**Applied 2026-10-23:** `MedicineScheduleMemory.OCR_CONFIDENCE_THRESHOLD` changed 0.55 → 0.87
(read_prescription uses PaddleOCR only; the Tesseract `camera_ocr` path has no gate). Unit tests
pass, including a new boundary test; not yet re-verified on the F34.

Sensitivity: loosening the name-match tolerance by one edit moves PaddleOCR's risk at 0.55 from
0.33 to 0.27 and leaves Tesseract's unchanged — the conclusions don't hinge on the matcher.

## Why PaddleOCR's document confidence can't do better — and the structural fix

`PaddleOcrEngine.kt:244-247` reports a **character-weighted mean** of per-line confidences. Header,
patient and advice lines dominate the character count, so one mangled drug line barely moves it:
"Tab.Gipii" (Glimepiride) passed at 0.89, "Tab.Cetig" (Cetirizine) at 0.87, and two captures with
no legible Rx line at all at 0.91–0.93. A document-level τ therefore has a residual-risk floor
(≈0.2 at any usable coverage) that no threshold can remove.

The fix is to gate on the confidence of the lines that matter — e.g. the **minimum line
confidence over Rx lines** (lines matching a dose unit or `Tab`/`Cap`/frequency code, the same
evidence `isGroundedInPrescriptionLineContext` already keys on). Per-line confidences are already
computed (`RecognizedLine.confidence`) but not logged, so this can't be evaluated from existing
data: it needs per-line logging added and one fresh D01–D15 capture pass.

### Per-line logging (added 2026-10-23) — first two real captures

`ReadPrescriptionExecutor` now logs one `ocrLine i/n conf=… text=…` entry per OCR line after the
summary line (`PaddleOcrEngine.recognizeLines` / `summarizeLines`). Verified on the F34; the
logged lines recombine to the document confidence exactly. The first captures already show both
halves of what an Rx-line gate has to handle:

- **Garbled Rx line — the case a per-line gate catches.** D10: `1. Tab.Cetiie—-0-1(D)×dy` at line
  confidence **0.66**, every other line 0.80–0.99, document **0.86999863** — rejected by τ 0.87 by
  0.0000014. The document gate got it right by a hair; the line confidence flags it unambiguously.
- **Missing Rx line — the case it doesn't.** D14 at document 0.944: OCR went straight from `RX:`
  (0.94) to `Dr. S. Kumar` (0.91) — the detector never produced the `Cap. Nitrofurantoin` line, so
  there is no low-confidence line to find. A per-line gate also needs a presence check: no line
  carrying a dose unit or `Tab`/`Cap`/frequency code → abstain.

## Caveats

- **Small n** (40 / 52), and both engines' samples come from a mix of capture conditions
  (generated images, typed markdown on screen, a few genuine paper/handwriting frames). The curve
  shape is reliable; the exact recommended τ should be treated as ±0.02.
- **Repeated documents.** The 52 PaddleOCR samples cover 15 documents several times each across
  sessions, so samples aren't fully independent.
- **On the 2026-10-23 final run, τ 0.87 would have rejected nothing** — every capture there was
  ≥ 0.87 — so adopting it would not have changed that run's scores. Its effect is on noisier
  real-world input, which is exactly where the gate matters.
- Adequacy checks medication **names** only; dose/frequency legibility is not labelled.
