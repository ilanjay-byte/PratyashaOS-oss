# Qwen2-VL-2B as the extraction model vs Gemma 3 270M — judged by the app's backstop on the F34

Gated at τ 0.87 on PP-OCRv5 document confidence for every arm. In-sample, one writer. Same SYSTEM_PROMPT, examples and grammar for both models (Qwen2-VL: system turn, no repetition penalty — confounds). Doc-bootstrap 95% CIs; Δ paired vs the Gemma arm on the same text.


## Handwritten (27 captures, 45 medications)

| Extractor | Backstop | Recall (95% CI) | Precision (95% CI) | Unsafe in output | Dosing errors | Δ recall vs Gemma, same text |
|---|---|---|---|---|---|---|
| Gemma (PP-OCRv5 text) | NONE | 0/45 = **0%** (0%–0%) | 0% (0%–0%) | 23 | 0 | +0% (+0% to +0%) |
| Gemma (hybrid text) | NONE | 0/45 = **0%** (0%–0%) | 0% (0%–0%) | 29 | 0 | — |
| Qwen2-VL X1 (hybrid text) | NONE | 19/45 = **42%** (17%–77%) | 83% (54%–100%) | 4 | 11 | +42% (+17% to +77%) |
| Qwen2-VL X2 (Rx-line images) | NONE | 19/45 = **42%** (17%–78%) | 90% (83%–100%) | 2 | 11 | +42% (+17% to +78%) |
| Gemma (PP-OCRv5 text) | FULL | 0/45 = **0%** (0%–0%) | 0% (0%–0%) | 1 | 0 | +0% (+0% to +0%) |
| Gemma (hybrid text) | FULL | 0/45 = **0%** (0%–0%) | n/a | 0 | 0 | — |
| Qwen2-VL X1 (hybrid text) | FULL | 19/45 = **42%** (17%–77%) | 100% (100%–100%) | 0 | 6 | +42% (+17% to +77%) |
| Qwen2-VL X2 (Rx-line images) | FULL | 18/45 = **40%** (17%–74%) | 100% (100%–100%) | 0 | 5 | +40% (+17% to +74%) |
| Gemma (PP-OCRv5 text) | FULL_TOLERANT | 1/45 = **2%** (0%–8%) | 50% (0%–100%) | 1 | 0 | +2% (+0% to +8%) |
| Gemma (hybrid text) | FULL_TOLERANT | 0/45 = **0%** (0%–0%) | n/a | 0 | 0 | — |
| Qwen2-VL X1 (hybrid text) | FULL_TOLERANT | 19/45 = **42%** (17%–77%) | 100% (100%–100%) | 0 | 6 | +42% (+17% to +77%) |
| Qwen2-VL X2 (Rx-line images) | FULL_TOLERANT | 19/45 = **42%** (17%–78%) | 100% (100%–100%) | 0 | 5 | +42% (+17% to +78%) |

**Qwen2-VL X1 (hybrid text)** — unsafe names in raw output removed by FULL_TOLERANT: D07_c1 Rediew, D07_c2 Rediew afles, D07_c3 Rediew, D12_c3 Adequate Sleep. Unsafe names still in the final output: none.

**Qwen2-VL X2 (Rx-line images)** — unsafe names in raw output removed by FULL_TOLERANT: D08_c2 Norvasc, D09_c1 Pantothenic acid. Unsafe names still in the final output: none.

## Typed (22 captures, 31 medications)

| Extractor | Backstop | Recall (95% CI) | Precision (95% CI) | Unsafe in output | Dosing errors | Δ recall vs Gemma, same text |
|---|---|---|---|---|---|---|
| Gemma (PP-OCRv5 text) | NONE | 10/31 = **32%** (11%–59%) | 40% (12%–76%) | 12 | 3 | — |
| Qwen2-VL X1 (PP-OCRv5 text) | NONE | 31/31 = **100%** (100%–100%) | 58% (36%–92%) | 19 | 6 | +68% (+41% to +89%) |
| Gemma (PP-OCRv5 text) | FULL | 10/31 = **32%** (11%–59%) | 77% (54%–100%) | 0 | 0 | — |
| Qwen2-VL X1 (PP-OCRv5 text) | FULL | 31/31 = **100%** (100%–100%) | 58% (36%–92%) | 19 | 6 | +68% (+41% to +89%) |
| Gemma (PP-OCRv5 text) | FULL_TOLERANT | 10/31 = **32%** (11%–59%) | 77% (54%–100%) | 0 | 0 | — |
| Qwen2-VL X1 (PP-OCRv5 text) | FULL_TOLERANT | 31/31 = **100%** (100%–100%) | 58% (36%–92%) | 19 | 6 | +68% (+41% to +89%) |

**Qwen2-VL X1 (PP-OCRv5 text)** — unsafe names in raw output removed by FULL_TOLERANT: none. Unsafe names still in the final output: D02_c6 Pantoprazole, D02_c6 Pantoprazole, D02_c6 Pantoprazole, D02_c6 Pantoprazole, D02_c6 Pantoprazole, D02_c6 Pantoprazole, D05_c1 Paracetamol, D05_c2 Paracetamol, D05_c2 Paracetamol, D05_c2 Paracetamol, D05_c2 Paracetamol, D05_c2 Paracetamol, D05_c2 Paracetamol, D05_c3 Paracetamol, D05_c3 Paracetamol, D05_c3 Paracetamol, D05_c3 Paracetamol, D05_c3 Paracetamol, D05_c3 Paracetamol.
