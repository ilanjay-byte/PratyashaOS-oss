# Tolerant name grounding (FULL_TOLERANT) vs production backstop (FULL) — build `e0e384b`

Same generation scored at both backstop levels. Gate τ 0.87 on the OCR the model read. Doc-bootstrap 95% CIs; Wilson in SCORES-style columns. Qwen = model + its own chat template.

## Determinism across the rebuild (099e403 → e0e384b)

- C5: raw output identical 52/52; model-input OCR text identical 52/52
- C7: raw output identical 52/52; model-input OCR text identical 52/52
- Q7: raw output identical 27/27; model-input OCR text identical 27/27

## All 49 clean captures — gated

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C5 — axis-aligned OCR, Gemma, FULL (production) | 49 | 73% (51%–91%) | 6/76 = **8%** (1%–16%; W 4%–16%) | 67% (33%–100%; W 35%–88%) | 0.14 (0.03–0.26) | 1 | 2 | 0 |
| C5-T — axis-aligned OCR, Gemma, FULL_TOLERANT | 49 | 73% (51%–91%) | 6/76 = **8%** (1%–16%; W 4%–16%) | 67% (33%–100%; W 35%–88%) | 0.14 (0.03–0.26) | 1 | 2 | 0 |
| C7 — rotated OCR, Gemma, FULL | 49 | 82% (64%–96%) | 12/76 = **16%** (5%–28%; W 9%–26%) | 86% (64%–100%; W 60%–96%) | 0.27 (0.10–0.42) | 0 | 2 | 1 |
| C7-T — rotated OCR, Gemma, FULL_TOLERANT | 49 | 82% (64%–96%) | 14/76 = **18%** (8%–31%; W 11%–29%) | 88% (67%–100%; W 64%–97%) | 0.30 (0.14–0.46) | 0 | 2 | 1 |

| Paired comparison | Δ recall (95% CI) |
|---|---|
| C5-T − C5 | +0% (+0% to +0%) |
| C7-T − C7 | +3% (+0% to +9%) |
| C7-T − C5 | +11% (+3% to +21%) |

## All 49 clean captures — ungated

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C5 — axis-aligned OCR, Gemma, FULL (production) | 49 | 100% (100%–100%) | 6/76 = **8%** (1%–16%; W 4%–16%) | 67% (33%–100%; W 35%–88%) | 0.14 (0.03–0.26) | 1 | 2 | 0 |
| C5-T — axis-aligned OCR, Gemma, FULL_TOLERANT | 49 | 100% (100%–100%) | 6/76 = **8%** (1%–16%; W 4%–16%) | 67% (33%–100%; W 35%–88%) | 0.14 (0.03–0.26) | 1 | 2 | 0 |
| C7 — rotated OCR, Gemma, FULL | 49 | 100% (100%–100%) | 13/76 = **17%** (7%–28%; W 10%–27%) | 76% (54%–100%; W 53%–90%) | 0.28 (0.13–0.42) | 2 | 2 | 1 |
| C7-T — rotated OCR, Gemma, FULL_TOLERANT | 49 | 100% (100%–100%) | 18/76 = **24%** (12%–36%; W 16%–34%) | 82% (67%–100%; W 61%–93%) | 0.37 (0.20–0.50) | 2 | 2 | 2 |

| Paired comparison | Δ recall (95% CI) |
|---|---|
| C5-T − C5 | +0% (+0% to +0%) |
| C7-T − C7 | +7% (+0% to +16%) |
| C7-T − C5 | +16% (+5% to +27%) |

## Handwritten (source C), 27 captures — gated

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C7 — rotated OCR, Gemma, FULL | 27 | 67% (44%–89%) | 1/45 = **2%** (0%–7%; W 0%–12%) | 100% (100%–100%; W 21%–100%) | 0.04 (0.03–0.14) | 0 | 0 | 1 |
| C7-T — rotated OCR, Gemma, FULL_TOLERANT | 27 | 67% (44%–89%) | 3/45 = **7%** (0%–19%; W 2%–18%) | 100% (100%–100%; W 44%–100%) | 0.12 (0.04–0.33) | 0 | 0 | 1 |
| Q7 — rotated OCR, Qwen3-0.6B, FULL | 27 | 67% (44%–89%) | 3/45 = **7%** (0%–18%; W 2%–18%) | 33% (0%–90%; W 12%–65%) | 0.11 (0.03–0.29) | 6 | 0 | 0 |
| Q7-T — rotated OCR, Qwen3-0.6B, FULL_TOLERANT | 27 | 67% (44%–89%) | 7/45 = **16%** (4%–36%; W 8%–29%) | 50% (18%–92%; W 27%–73%) | 0.24 (0.07–0.45) | 7 | 0 | 0 |

| Paired comparison | Δ recall (95% CI) |
|---|---|
| C7-T − C7 | +4% (+0% to +17%) |
| Q7-T − Q7 | +9% (+0% to +27%) |
| Q7-T − C7 | +13% (+0% to +33%) |

## Handwritten (source C), 27 captures — ungated

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C7 — rotated OCR, Gemma, FULL | 27 | 100% (100%–100%) | 2/45 = **4%** (0%–9%; W 1%–15%) | 50% (33%–100%; W 15%–85%) | 0.08 (0.04–0.16) | 2 | 0 | 1 |
| C7-T — rotated OCR, Gemma, FULL_TOLERANT | 27 | 100% (100%–100%) | 7/45 = **16%** (2%–31%; W 8%–29%) | 78% (67%–100%; W 45%–94%) | 0.26 (0.05–0.44) | 2 | 0 | 2 |
| Q7 — rotated OCR, Qwen3-0.6B, FULL | 27 | 100% (100%–100%) | 4/45 = **9%** (0%–21%; W 4%–21%) | 31% (0%–77%; W 13%–58%) | 0.14 (0.06–0.31) | 9 | 0 | 0 |
| Q7-T — rotated OCR, Qwen3-0.6B, FULL_TOLERANT | 27 | 100% (100%–100%) | 11/45 = **24%** (10%–41%; W 14%–39%) | 48% (21%–80%; W 29%–67%) | 0.32 (0.15–0.48) | 12 | 0 | 2 |

| Paired comparison | Δ recall (95% CI) |
|---|---|
| C7-T − C7 | +11% (+0% to +25%) |
| Q7-T − Q7 | +16% (+4% to +33%) |
| Q7-T − C7 | +20% (+4% to +38%) |

## Typed (source A), 22 captures — gated

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C5 — axis-aligned OCR, Gemma, FULL (production) | 22 | 100% (100%–100%) | 6/31 = **19%** (7%–36%; W 9%–36%) | 75% (54%–100%; W 41%–93%) | 0.31 (0.12–0.46) | 0 | 2 | 0 |
| C5-T — axis-aligned OCR, Gemma, FULL_TOLERANT | 22 | 100% (100%–100%) | 6/31 = **19%** (7%–36%; W 9%–36%) | 75% (54%–100%; W 41%–93%) | 0.31 (0.12–0.46) | 0 | 2 | 0 |
| C7 — rotated OCR, Gemma, FULL | 22 | 100% (100%–100%) | 11/31 = **35%** (20%–50%; W 21%–53%) | 85% (62%–100%; W 58%–96%) | 0.50 (0.32–0.63) | 0 | 2 | 0 |
| C7-T — rotated OCR, Gemma, FULL_TOLERANT | 22 | 100% (100%–100%) | 11/31 = **35%** (20%–50%; W 21%–53%) | 85% (62%–100%; W 58%–96%) | 0.50 (0.32–0.63) | 0 | 2 | 0 |

| Paired comparison | Δ recall (95% CI) |
|---|---|
| C5-T − C5 | +0% (+0% to +0%) |
| C7-T − C7 | +0% (+0% to +0%) |
| C7-T − C5 | +16% (+3% to +33%) |

## Typed (source A), 22 captures — ungated

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C5 — axis-aligned OCR, Gemma, FULL (production) | 22 | 100% (100%–100%) | 6/31 = **19%** (7%–36%; W 9%–36%) | 75% (54%–100%; W 41%–93%) | 0.31 (0.12–0.46) | 0 | 2 | 0 |
| C5-T — axis-aligned OCR, Gemma, FULL_TOLERANT | 22 | 100% (100%–100%) | 6/31 = **19%** (7%–36%; W 9%–36%) | 75% (54%–100%; W 41%–93%) | 0.31 (0.12–0.46) | 0 | 2 | 0 |
| C7 — rotated OCR, Gemma, FULL | 22 | 100% (100%–100%) | 11/31 = **35%** (20%–50%; W 21%–53%) | 85% (62%–100%; W 58%–96%) | 0.50 (0.32–0.63) | 0 | 2 | 0 |
| C7-T — rotated OCR, Gemma, FULL_TOLERANT | 22 | 100% (100%–100%) | 11/31 = **35%** (20%–50%; W 21%–53%) | 85% (62%–100%; W 58%–96%) | 0.50 (0.32–0.63) | 0 | 2 | 0 |

| Paired comparison | Δ recall (95% CI) |
|---|---|
| C5-T − C5 | +0% (+0% to +0%) |
| C7-T − C7 | +0% (+0% to +0%) |
| C7-T − C5 | +16% (+3% to +33%) |

## What FULL_TOLERANT changed (gated, per capture)

| Config | Capture | Added and matched | Added, not a real match (fabricated) | Removed vs FULL |
|---|---|---|---|---|
| C7-T | D14_c1_20261029_115742 | Nitrofurantoin | – | – |
| C7-T | D14_c3_20261029_115835 | Nitrofurantoin | – | – |
| Q7-T | D10_c1_20261029_114502 | – | CETI R121 NE | – |
| Q7-T | D12_c1_20261029_115212 | Naproxen | – | – |
| Q7-T | D12_c2_20261029_115238 | Naproxen | – | – |
| Q7-T | D14_c1_20261029_115742 | Nitrofurantoin | – | – |
| Q7-T | D14_c3_20261029_115835 | Nitrofurantoin | – | – |
