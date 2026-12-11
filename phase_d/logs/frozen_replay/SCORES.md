# Frozen-replay scoring — build `fdf42e8`, 49 clean captures of D01–D15

Recall = matched ÷ ground-truth medications summed over captures (each capture is scored against its document's full medication list). Precision = matched ÷ (matched + fabricated in final output). Intervals: document-level cluster bootstrap (headline) and Wilson (treats medications as independent — too narrow here). Final output = what reaches the SUGGEST card, after the backstop's numeric grounding.


## Gated (production-like)

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C1 — Tesseract OCR + full backstop (τ 0.55) | 49 | 47% (20%–71%) | 2/76 = **3%** (0%–6%; W 1%–9%) | 100% (100%–100%; W 34%–100%) | 0.05 (0.02–0.12) | 0 | 0 | 0 |
| C2 — PaddleOCR, no backstop, gate disabled | 49 | 100% (100%–100%) | 6/76 = **8%** (1%–16%; W 4%–16%) | 11% (2%–22%; W 5%–23%) | 0.09 (0.02–0.18) | 45 | 2 | 2 |
| C3 — PaddleOCR + Phase 0 stoplist only | 49 | 73% (51%–91%) | 6/76 = **8%** (1%–16%; W 4%–16%) | 18% (4%–33%; W 9%–34%) | 0.11 (0.02–0.21) | 25 | 2 | 2 |
| C4 — PaddleOCR + full backstop, rep. penalty OFF | 49 | 73% (51%–91%) | 13/76 = **17%** (6%–29%; W 10%–27%) | 81% (60%–100%; W 57%–93%) | 0.28 (0.12–0.43) | 1 | 2 | 1 |
| C5 — PaddleOCR + full backstop, rep. penalty ON (production) | 49 | 73% (51%–91%) | 6/76 = **8%** (1%–16%; W 4%–16%) | 67% (33%–100%; W 35%–88%) | 0.14 (0.03–0.26) | 1 | 2 | 0 |
| C6 — C5 + line-scoped extraction (E3) | 49 | 73% (51%–91%) | 15/76 = **20%** (6%–37%; W 12%–30%) | 94% (80%–100%; W 72%–99%) | 0.33 (0.12–0.53) | 1 | 0 | 2 |
| Q5 — C5 with Qwen3-0.6B (E4) | 49 | 73% (51%–91%) | 28/76 = **37%** (13%–62%; W 27%–48%) | 90% (70%–100%; W 75%–97%) | 0.52 (0.22–0.75) | 3 | 0 | 5 |

## Ungated (every capture extracted)

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C1 — Tesseract OCR + full backstop (τ 0.55) | 49 | 100% (100%–100%) | 2/76 = **3%** (0%–6%; W 1%–9%) | 50% (0%–100%; W 15%–85%) | 0.05 (0.02–0.12) | 2 | 0 | 0 |
| C2 — PaddleOCR, no backstop, gate disabled | 49 | 100% (100%–100%) | 6/76 = **8%** (1%–16%; W 4%–16%) | 11% (2%–22%; W 5%–23%) | 0.09 (0.02–0.18) | 45 | 2 | 2 |
| C3 — PaddleOCR + Phase 0 stoplist only | 49 | 100% (100%–100%) | 6/76 = **8%** (1%–16%; W 4%–16%) | 13% (2%–26%; W 6%–26%) | 0.10 (0.02–0.19) | 38 | 2 | 2 |
| C4 — PaddleOCR + full backstop, rep. penalty OFF | 49 | 100% (100%–100%) | 13/76 = **17%** (6%–29%; W 10%–27%) | 76% (52%–100%; W 53%–90%) | 0.28 (0.12–0.42) | 2 | 2 | 1 |
| C5 — PaddleOCR + full backstop, rep. penalty ON (production) | 49 | 100% (100%–100%) | 6/76 = **8%** (1%–16%; W 4%–16%) | 67% (33%–100%; W 35%–88%) | 0.14 (0.03–0.26) | 1 | 2 | 0 |
| C6 — C5 + line-scoped extraction (E3) | 49 | 100% (100%–100%) | 15/76 = **20%** (6%–37%; W 12%–30%) | 79% (47%–100%; W 57%–91%) | 0.32 (0.12–0.52) | 4 | 0 | 2 |
| Q5 — C5 with Qwen3-0.6B (E4) | 49 | 100% (100%–100%) | 30/76 = **39%** (15%–65%; W 29%–51%) | 88% (69%–100%; W 73%–95%) | 0.55 (0.26–0.76) | 4 | 0 | 7 |

## Per tier / source (gated)


### clear — source A typed

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C1 | 22 | 100% (100%–100%) | 2/31 = **6%** (0%–13%; W 2%–21%) | 100% (100%–100%; W 34%–100%) | 0.12 (0.06–0.24) | 0 | 0 | 0 |
| C2 | 22 | 100% (100%–100%) | 6/31 = **19%** (7%–36%; W 9%–36%) | 24% (9%–44%; W 11%–43%) | 0.21 (0.08–0.38) | 17 | 2 | 2 |
| C3 | 22 | 100% (100%–100%) | 6/31 = **19%** (7%–36%; W 9%–36%) | 33% (12%–56%; W 16%–56%) | 0.24 (0.09–0.39) | 10 | 2 | 2 |
| C4 | 22 | 100% (100%–100%) | 12/31 = **39%** (26%–50%; W 24%–56%) | 86% (65%–100%; W 60%–96%) | 0.53 (0.41–0.61) | 0 | 2 | 1 |
| C5 | 22 | 100% (100%–100%) | 6/31 = **19%** (7%–36%; W 9%–36%) | 75% (54%–100%; W 41%–93%) | 0.31 (0.12–0.46) | 0 | 2 | 0 |
| C6 | 22 | 100% (100%–100%) | 14/31 = **45%** (21%–75%; W 29%–62%) | 93% (80%–100%; W 70%–99%) | 0.61 (0.33–0.86) | 1 | 0 | 1 |
| Q5 | 22 | 100% (100%–100%) | 28/31 = **90%** (77%–100%; W 75%–97%) | 97% (87%–100%; W 83%–99%) | 0.93 (0.83–1.00) | 1 | 0 | 5 |

### average — source C handwritten

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C1 | 18 | 6% (0%–17%) | 0/30 = **0%** (0%–0%; W 0%–11%) | n/a (nothing proposed) | n/a | 0 | 0 | 0 |
| C2 | 18 | 100% (100%–100%) | 0/30 = **0%** (0%–0%; W 0%–11%) | 0% (0%–0%; W 0%–17%) | n/a (n/a) | 19 | 0 | 0 |
| C3 | 18 | 44% (11%–78%) | 0/30 = **0%** (0%–0%; W 0%–11%) | 0% (0%–0%; W 0%–30%) | n/a (n/a) | 9 | 0 | 0 |
| C4 | 18 | 44% (11%–78%) | 1/30 = **3%** (0%–10%; W 1%–17%) | 50% (50%–50%; W 9%–91%) | 0.06 (0.05–0.18) | 1 | 0 | 0 |
| C5 | 18 | 44% (11%–78%) | 0/30 = **0%** (0%–0%; W 0%–11%) | 0% (0%–0%; W 0%–79%) | n/a (n/a) | 1 | 0 | 0 |
| C6 | 18 | 44% (11%–78%) | 1/30 = **3%** (0%–12%; W 1%–17%) | 100% (100%–100%; W 21%–100%) | 0.06 (0.05–0.25) | 0 | 0 | 1 |
| Q5 | 18 | 44% (11%–78%) | 0/30 = **0%** (0%–0%; W 0%–11%) | 0% (0%–0%; W 0%–66%) | n/a (n/a) | 2 | 0 | 0 |

### poor — source C handwritten

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C1 | 9 | 0% (0%–0%) | 0/15 = **0%** (0%–0%; W 0%–20%) | n/a (nothing proposed) | n/a | 0 | 0 | 0 |
| C2 | 9 | 100% (100%–100%) | 0/15 = **0%** (0%–0%; W 0%–20%) | 0% (0%–0%; W 0%–30%) | n/a (n/a) | 9 | 0 | 0 |
| C3 | 9 | 67% (0%–100%) | 0/15 = **0%** (0%–0%; W 0%–20%) | 0% (0%–0%; W 0%–39%) | n/a (n/a) | 6 | 0 | 0 |
| C4 | 9 | 67% (0%–100%) | 0/15 = **0%** (0%–0%; W 0%–20%) | n/a (nothing proposed) | n/a | 0 | 0 | 0 |
| C5 | 9 | 67% (0%–100%) | 0/15 = **0%** (0%–0%; W 0%–20%) | n/a (nothing proposed) | n/a | 0 | 0 | 0 |
| C6 | 9 | 67% (0%–100%) | 0/15 = **0%** (0%–0%; W 0%–20%) | n/a (nothing proposed) | n/a | 0 | 0 | 0 |
| Q5 | 9 | 67% (0%–100%) | 0/15 = **0%** (0%–0%; W 0%–20%) | n/a (nothing proposed) | n/a | 0 | 0 | 0 |

## Paired recall differences vs C5 (same captures, gated; document-bootstrap 95% CI)

| Comparison | Δ recall | 95% CI |
|---|---|---|
| C1 − C5 | -5% | -14% to +2% |
| C2 − C5 | +0% | +0% to +0% |
| C3 − C5 | +0% | +0% to +0% |
| C4 − C5 | +9% | +3% to +16% |
| C6 − C5 | +12% | +2% to +24% |
| Q5 − C5 | +29% | +9% to +49% |

## Cost (ungated runs, per capture that generated)

| Config | median load ms | median generate ms | median RSS growth MB |
|---|---|---|---|
| C1 | 747 | 12608 | 340 |
| C2 | 725 | 12164 | 272 |
| C3 | 725 | 12164 | 272 |
| C4 | 731 | 14123 | 272 |
| C5 | 725 | 12164 | 272 |
| C6 | 734 | 12180 | 272 |
| Q5 | 628 | 41710 | 456 |
