# Qwen3-0.6B vs Gemma 3 270M on rotated-crop OCR — handwritten captures (build `099e403`)

Both read the same C7 OCR text; gate = C7's re-OCR confidence at τ 0.87. Qwen runs with its own chat template (system turn + /no_think), so this is model + template, as in E4.


## C hand, all — gated

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C7r — Gemma 3 270M | 27 | 67% (44%–89%) | 1/45 = **2%** (0%–7%; W 0%–12%) | 100% (100%–100%; W 21%–100%) | 0.04 (0.03–0.14) | 0 | 0 | 1 |
| Q7 — Qwen3-0.6B | 27 | 67% (44%–89%) | 3/45 = **7%** (0%–18%; W 2%–18%) | 33% (0%–90%; W 12%–65%) | 0.11 (0.03–0.29) | 6 | 0 | 0 |

Paired Δ recall (Qwen − Gemma): +4% (-5% to +17%)

## C hand, all — ungated

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C7r — Gemma 3 270M | 27 | 100% (100%–100%) | 2/45 = **4%** (0%–9%; W 1%–15%) | 50% (33%–100%; W 15%–85%) | 0.08 (0.04–0.16) | 2 | 0 | 1 |
| Q7 — Qwen3-0.6B | 27 | 100% (100%–100%) | 4/45 = **9%** (0%–21%; W 4%–21%) | 31% (0%–77%; W 13%–58%) | 0.14 (0.06–0.31) | 9 | 0 | 0 |

Paired Δ recall (Qwen − Gemma): +4% (-8% to +19%)

## C hand, average — gated

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C7r — Gemma 3 270M | 18 | 72% (50%–94%) | 1/30 = **3%** (0%–10%; W 1%–17%) | 100% (100%–100%; W 21%–100%) | 0.06 (0.05–0.20) | 0 | 0 | 1 |
| Q7 — Qwen3-0.6B | 18 | 72% (50%–94%) | 1/30 = **3%** (0%–8%; W 1%–17%) | 17% (0%–100%; W 3%–56%) | 0.06 (0.05–0.14) | 5 | 0 | 0 |

Paired Δ recall (Qwen − Gemma): +0% (-10% to +8%)

## C hand, average — ungated

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C7r — Gemma 3 270M | 18 | 100% (100%–100%) | 1/30 = **3%** (0%–10%; W 1%–17%) | 100% (100%–100%; W 21%–100%) | 0.06 (0.05–0.20) | 0 | 0 | 1 |
| Q7 — Qwen3-0.6B | 18 | 100% (100%–100%) | 2/30 = **7%** (0%–15%; W 2%–21%) | 25% (0%–100%; W 7%–59%) | 0.11 (0.09–0.26) | 6 | 0 | 0 |

Paired Δ recall (Qwen − Gemma): +3% (-10% to +15%)

## C hand, poor — gated

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C7r — Gemma 3 270M | 9 | 56% (0%–100%) | 0/15 = **0%** (0%–0%; W 0%–20%) | n/a (nothing proposed) | n/a | 0 | 0 | 0 |
| Q7 — Qwen3-0.6B | 9 | 56% (0%–100%) | 2/15 = **13%** (0%–67%; W 4%–38%) | 67% (0%–100%; W 21%–94%) | 0.22 (0.17–0.80) | 1 | 0 | 0 |

Paired Δ recall (Qwen − Gemma): +13% (+0% to +67%)

## C hand, poor — ungated

| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | Dosing errors on matched |
|---|---|---|---|---|---|---|---|---|
| C7r — Gemma 3 270M | 9 | 100% (100%–100%) | 1/15 = **7%** (0%–11%; W 1%–30%) | 33% (33%–33%; W 6%–79%) | 0.11 (0.11–0.17) | 2 | 0 | 0 |
| Q7 — Qwen3-0.6B | 9 | 100% (100%–100%) | 2/15 = **13%** (0%–67%; W 4%–38%) | 40% (0%–100%; W 12%–77%) | 0.20 (0.16–0.80) | 3 | 0 | 0 |

Paired Δ recall (Qwen − Gemma): +7% (-11% to +67%)

## Per capture (ungated final output)

| Capture | Gate | Gemma final | Qwen final | Qwen raw |
|---|---|---|---|---|
| D07_c1_20261029_113629 | pass | – | – | `[{ "name":"REDIEW AFTE","dose":"30days","timesPerDay":1,"durationDays":30 }] ` |
| D07_c2_20261029_113657 | pass | – | – | `[{"name":"MOHAMAMED FARHAJ","dose":"none","timesPerDay":1,"durationDays":7},{"name":"DR.SURESH KHARMU","dose":"KMC-65120` |
| D07_c3_20261029_113728 | pass | – | – | `[{"name":"REDIEW","dose":"AFTE","timesPerDay":3,"durationDays":30},{"name":"KEMA","dose":"MELLI","timesPerDay":1,"durati` |
| D08_c1_20261029_113911 | pass | – | – | `[]` |
| D08_c2_20261029_113934 | pass | – | – | `[{"name":"HERMALA","dose":"500mg","timesPerDay":1,"durationDays":6},{"name":"ACELOCOFENAC","dose":"1000mg","timesPerDay"` |
| D08_c3_20261029_114002 | pass | Aceclofenac ✓ | – | `[{"name":"HORAMAVU","dose":"500mg","timesPerDay":1,"durationDays":60},{"name":"TABACELICOL","dose":"1oo mg","timesPerDay` |
| D09_c1_20261029_114234 | reject | – | – | `[{"name":"Rajesh Gupta","dose":"39m","timesPerDay":1,"durationDays":7},{"name":"DR.SURESH KUMAR","dose":"patient","times` |
| D09_c2_20261029_114305 | pass | – | – | `[]` |
| D09_c3_20261029_114335 | reject | – | – | `[{"name":"Rajesh Gupta","dose":"39m","timesPerDay":1,"durationDays":7},{"name":"DR.SURESH KUMAR","dose":"patient","times` |
| D10_c1_20261029_114502 | pass | – | Kemar | `[{"name":"TaB CETI R121 NE","dose":"10mg−O−O−1","timesPerDay":1,"durationDays":5},{"name":"Kemar","dose":"none","timesPe` |
| D10_c2_20261029_114529 | reject | – | TaB CETIR12INE | `[{"name":"TaB CETIR12INE","dose":"10mg−O−1","timesPerDay":1,"durationDays":5},{"name":"ke Kumar","dose":"","timesPerDay"` |
| D10_c3_20261029_114557 | pass | – | TaB CETIR121NE, kemar | `[{"name":"TaB CETIR121NE","dose":"10mg−O−1","timesPerDay":1,"durationDays":5},{"name":"kemar","dose":"","timesPerDay":1,` |
| D11_c1_20261029_114936 | reject | – | – | `[{ "name":"TABSALIN","dose":"500mg","timesPerDay":1,"durationDays":90},{"name":"LORDARATAN","dose":"50mg","timesPerDay":` |
| D11_c2_20261029_114959 | pass | – | Metformin ✓ | `[{"name":"TALARATAN","dose":"50mg","timesPerDay":1,"durationDays":90},{"name":"METFORMIN","dose":"500mg","timesPerDay":1` |
| D11_c3_20261029_115023 | reject | – | Losartan ✓ | `[{"name":"HAVP","dose":"10mg","timesPerDay":1,"durationDays":90},{"name":"LOSA","dose":"50mg","timesPerDay":1,"durationD` |
| D12_c1_20261029_115212 | pass | – | Aduice | `[{"name":"Naproxin","dose":"250mg","timesPerDay":1,"durationDays":5},{"name":"Aduice","dose":"avoid trigggers","timesPer` |
| D12_c2_20261029_115238 | pass | – | Aduice | `[{"name":"Naproxin","dose":"250mg","timesPerDay":1,"durationDays":5},{"name":"Aduice","dose":"none","timesPerDay":1,"dur` |
| D12_c3_20261029_115303 | pass | – | – | `[]` |
| D13_c1_20261029_115436 | pass | – | Azithromycin ✓ | `[{"name":"Azithaomycin","dose":"500mg","timesPerDay":1,"durationDays":3},{"name":"Tabazitamycin","dose":"500mg","timesPe` |
| D13_c2_20261029_115504 | pass | – | Azithromycin ✓ | `[{"name":"Azithaomycin","dose":"500mg","timesPerDay":1,"durationDays":3},{"name":"Tabazithamycin","dose":"500mg","timesP` |
| D13_c3_20261029_115531 | pass | – | – | `[{"name":"TalAzithaomycin","dose":"500mg","timesPerDay":1,"durationDays":3},{"name":"A.Rao","dose":"none","timesPerDay":` |
| D14_c1_20261029_115742 | pass | – | klemar | `[{"name":"CapNitrofuratonin","dose":"10mG","timesPerDay":1,"durationDays":5},{"name":"klemar","dose":"","timesPerDay":1,` |
| D14_c2_20261029_115807 | reject | – | Kemar | `[{"name":"Kemar","dose":"10ng-1-0-1","timesPerDay":1,"durationDays":5},{"name":"RX","dose":"S.kemar","timesPerDay":1,"du` |
| D14_c3_20261029_115835 | pass | – | – | `[{"name":"CapNitrofuratonin","dose":"10mgs","timesPerDay":1,"durationDays":5},{"name":"RX","dose":"s.kemar","timesPerDay` |
| D15_c1_20261029_120039 | reject | Amlodipine ✓ | Tal | `[{ "name":"Tal","dose":"500mg","timesPerDay":1,"durationDays":90},{"name":"Meena","dose":"Iyer","timesPerDay":1,"duratio` |
| D15_c2_20261029_120159 | reject | Tal Metfomin | – | `[] ` |
| D15_c3_20261029_120222 | reject | Talb Metfomin | – | `[{"name":"TalbMetfomin","dose":"500mg","timesPerDay":1,"durationDays":90},{"name":"TabAvas","dose":"10mg","timesPerDay":` |

Qwen generate time: median 39.9 s, max 69.3 s.
