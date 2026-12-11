# Frozen-replay scoring — build `099e403`, 49 clean captures of D01–D15

Recall = matched ÷ ground-truth medications summed over captures (each capture is scored against its document's full medication list). Precision = matched ÷ (matched + fabricated in final output). Intervals: document-level cluster bootstrap (headline) and Wilson (treats medications as independent — too narrow here). Final output = what reaches the SUGGEST card, after the backstop's numeric grounding.


## Gated (production-like)

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C5 — axis-aligned crops, saved text (production) | 49 | 73% (51%–91%) | 6/76 = **8%** (1%–16%; W 4%–16%) | 67% (33%–100%; W 35%–88%) | 0.14 (0.03–0.26) | 1 | 2 | 0 |
| C7 — rotated-box crops, re-OCR (Fix 1) | 49 | 82% (64%–96%) | 12/76 = **16%** (5%–28%; W 9%–26%) | 86% (64%–100%; W 60%–96%) | 0.27 (0.10–0.42) | 0 | 2 | 1 |

## Ungated (every capture extracted)

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C5 — axis-aligned crops, saved text (production) | 49 | 100% (100%–100%) | 6/76 = **8%** (1%–16%; W 4%–16%) | 67% (33%–100%; W 35%–88%) | 0.14 (0.03–0.26) | 1 | 2 | 0 |
| C7 — rotated-box crops, re-OCR (Fix 1) | 49 | 100% (100%–100%) | 13/76 = **17%** (7%–28%; W 10%–27%) | 76% (54%–100%; W 53%–90%) | 0.28 (0.13–0.42) | 2 | 2 | 1 |

## Per tier / source (gated)


### clear — source A typed

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C5 | 22 | 100% (100%–100%) | 6/31 = **19%** (7%–36%; W 9%–36%) | 75% (54%–100%; W 41%–93%) | 0.31 (0.12–0.46) | 0 | 2 | 0 |
| C7 | 22 | 100% (100%–100%) | 11/31 = **35%** (20%–50%; W 21%–53%) | 85% (62%–100%; W 58%–96%) | 0.50 (0.32–0.63) | 0 | 2 | 0 |

### average — source C handwritten

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C5 | 18 | 44% (11%–78%) | 0/30 = **0%** (0%–0%; W 0%–11%) | 0% (0%–0%; W 0%–79%) | n/a (n/a) | 1 | 0 | 0 |
| C7 | 18 | 72% (50%–94%) | 1/30 = **3%** (0%–10%; W 1%–17%) | 100% (100%–100%; W 21%–100%) | 0.06 (0.05–0.20) | 0 | 0 | 1 |

### poor — source C handwritten

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C5 | 9 | 67% (0%–100%) | 0/15 = **0%** (0%–0%; W 0%–20%) | n/a (nothing proposed) | n/a | 0 | 0 | 0 |
| C7 | 9 | 56% (0%–100%) | 0/15 = **0%** (0%–0%; W 0%–20%) | n/a (nothing proposed) | n/a | 0 | 0 | 0 |

## Paired recall differences vs C5 (same captures, gated; document-bootstrap 95% CI)

| Comparison | Δ recall | 95% CI |
|---|---|---|
| C7 − C5 | +8% | +1% to +17% |

## Cost (ungated runs, per capture that generated)

| Config | median load ms | median generate ms | median RSS growth MB |
|---|---|---|---|
| C5 | 720 | 11917 | 272 |
| C7 | 697 | 12097 | 388 |
