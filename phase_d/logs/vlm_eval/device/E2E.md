# End-to-end on the F34: Gemma 3 270M extraction on OCR text vs hybrid text (27 handwritten captures)

Build 3927420, config C5. Same gate for both arms (R0 document confidence ≥ 0.87). In-sample, one writer.


## Gated (τ 0.87 on R0 confidence)

| Text | Backstop | Recall (95% CI) | Precision (95% CI) | Unsafe | Dosing errors | Δ recall vs r0 (95% CI) |
|---|---|---|---|---|---|---|
| r0 | FULL | 0/45 = 0% (0%–0%) | 0% (0%–0%) | 1 | 0 | — |
| hyb64 | FULL | 0/45 = 0% (0%–0%) | n/a | 0 | 0 | +0% (+0% to +0%) |
| r0 | FULL_TOLERANT | 1/45 = 2% (0%–8%) | 50% (0%–100%) | 1 | 0 | — |
| hyb64 | FULL_TOLERANT | 0/45 = 0% (0%–0%) | n/a | 0 | 0 | -2% (-8% to +0%) |

## Ungated

| Text | Backstop | Recall (95% CI) | Precision (95% CI) | Unsafe | Dosing errors | Δ recall vs r0 (95% CI) |
|---|---|---|---|---|---|---|
| r0 | FULL | 0/45 = 0% (0%–0%) | 0% (0%–0%) | 2 | 0 | — |
| hyb64 | FULL | 1/45 = 2% (0%–6%) | 100% (100%–100%) | 0 | 0 | +2% (+0% to +6%) |
| r0 | FULL_TOLERANT | 3/45 = 7% (0%–15%) | 60% (0%–100%) | 2 | 0 | — |
| hyb64 | FULL_TOLERANT | 2/45 = 4% (0%–12%) | 100% (100%–100%) | 0 | 0 | -2% (-14% to +9%) |

## Per capture (gated, FULL_TOLERANT): final cards

| Capture | r0 | hyb64 |
|---|---|---|
| D07_c1_20261029_113629  | – | – |
| D07_c2_20261029_113657  | – | – |
| D07_c3_20261029_113728  | – | – |
| D08_c1_20261029_113911  | – | – |
| D08_c2_20261029_113934  | – | – |
| D08_c3_20261029_114002  | – | – |
| D09_c1_20261029_114234  | – | – |
| D09_c2_20261029_114305  | – | – |
| D09_c3_20261029_114335 (gate-rejected) | – | – |
| D10_c1_20261029_114502  | – | – |
| D10_c2_20261029_114529  | TaB CETIRI2INE 10mg-O-0-1 (0D) 1x/5d | – |
| D10_c3_20261029_114557  | – | – |
| D11_c1_20261029_114936 (gate-rejected) | Loosartan 1x/90d | – |
| D11_c2_20261029_114959 (gate-rejected) | – | – |
| D11_c3_20261029_115023 (gate-rejected) | – | – |
| D12_c1_20261029_115212  | – | – |
| D12_c2_20261029_115238  | – | – |
| D12_c3_20261029_115303  | – | – |
| D13_c1_20261029_115436  | – | – |
| D13_c2_20261029_115504  | – | – |
| D13_c3_20261029_115531  | Azithaomycins 1x/3d | – |
| D14_c1_20261029_115742 (gate-rejected) | Nitrofurantoin 2x/5d | – |
| D14_c2_20261029_115807  | – | – |
| D14_c3_20261029_115835  | – | – |
| D15_c1_20261029_120039 (gate-rejected) | – | Avals 1x/90d |
| D15_c2_20261029_120159 (gate-rejected) | Talb Metfomin 2x/90d | Tab Metformin 2x/90d |
| D15_c3_20261029_120222 (gate-rejected) | – | – |
