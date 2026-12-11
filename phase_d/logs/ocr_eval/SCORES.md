# OCR model experiment — recognizers on identical rotated crops (desktop screen)

Detector and crops fixed (PP-OCRv5 mobile det + PaddleOCR rotated-box crops); only the recognizer changes. 49 clean captures; CER on 79 reference lines transcribed from the handwritten photos. F34-* rows ran on the phone (CPU, ORT default session; ms = whole OCR call incl. detection); every other row ran on the desktop (x86, 4 threads; ms = recognition only). Doc-bootstrap 95% CIs; Δ columns are paired against the desktop R0, or against F34-R0 for F34 rows.

## Drug names recoverable from the OCR text

| Config | typed (A) | handwritten (C) | cursive sheets D13–D15 | Gate pass τ 0.87 (all 49) | ms / capture, median (F34: whole OCR call; desktop: recognition only) |
|---|---|---|---|---|---|
| F34-R0 — F34, PP-OCRv5 mobile rec (build 3927420) | 31/31 | 34/45 | 15/15 | 40/49 | 4685 |
| F34-R1 — F34, en_PP-OCRv5 mobile rec (build 3927420) | 31/31 | 30/45 | 11/15 | 34/49 | 1789 |
| F34-R0|R1 — F34, R0 or R1 per line, higher confidence | 31/31 | 36/45 | 15/15 | 46/49 | 6223 |
| F34-R2 — F34, PP-OCRv5 server rec (build 3927420) | 31/31 | 30/45 | 11/15 | 31/49 | 6906 |
| R0 — PP-OCRv5 mobile rec (current) | 31/31 | 29/45 | 15/15 | 41/49 | 239 |
| R1 — en_PP-OCRv5 mobile rec | 31/31 | 28/45 | 11/15 | 35/49 | 293 |
| R0|R1 — R0 or R1 per line, higher confidence | 31/31 | 32/45 | 15/15 | 46/49 | 539 |
| R2 — PP-OCRv5 server rec | 30/31 | 26/45 | 9/15 | 36/49 | 12968 |
| R3 — TrOCR-small-handwritten fp32 | 25/31 | 2/45 | 1/15 | 14/49 | 4181 |
| R3q — TrOCR-small-handwritten int8 | 26/31 | 1/45 | 0/15 | 0/49 | 2415 |
| R4q — TrOCR-base-handwritten int8 | 23/31 | 5/45 | 0/15 | 0/49 | 15232 |

## Character error rate on the handwritten lines (27 captures)

| Config | print | mixed | cursive | all handwritten | Δ cursive CER vs R0 (95% CI) | Δ names (handwritten) vs R0 (95% CI) |
|---|---|---|---|---|---|---|
| F34-R0 | 7% (5%–9%) | 20% (9%–39%) | 13% (9%–14%) | 12% (9%–15%) | — (baseline) | — |
| F34-R1 | 2% (1%–4%) | 18% (8%–36%) | 13% (8%–18%) | 9% (7%–13%) | -0% (-3% to +6%) | -9% (-29% to +12%) |
| F34-R0|R1 | 4% (2%–5%) | 19% (8%–37%) | 12% (7%–14%) | 10% (7%–13%) | -1% (-3% to +0%) | +4% (+0% to +14%) |
| F34-R2 | 5% (3%–7%) | 20% (9%–38%) | 18% (9%–24%) | 12% (9%–16%) | +5% (-2% to +12%) | -9% (-27% to +0%) |
| R0 | 6% (5%–8%) | 22% (9%–42%) | 12% (9%–13%) | 12% (8%–16%) | — (baseline) | — |
| R1 | 1% (1%–2%) | 21% (10%–41%) | 13% (8%–18%) | 10% (7%–14%) | +1% (-3% to +7%) | -2% (-25% to +26%) |
| R0|R1 | 3% (2%–4%) | 21% (9%–42%) | 12% (9%–13%) | 10% (7%–14%) | -0% (-1% to +0%) | +7% (+0% to +21%) |
| R2 | 5% (4%–7%) | 21% (10%–42%) | 19% (9%–25%) | 13% (10%–18%) | +7% (-2% to +15%) | -7% (-29% to +14%) |
| R3 | 57% (52%–60%) | 64% (58%–71%) | 60% (55%–68%) | 59% (57%–62%) | +48% (+44% to +55%) | -60% (-85% to -27%) |
| R3q | 60% (56%–63%) | 71% (68%–74%) | 64% (56%–71%) | 64% (62%–67%) | +52% (+46% to +59%) | -62% (-91% to -26%) |
| R4q | 34% (30%–37%) | 57% (53%–65%) | 59% (35%–65%) | 47% (42%–52%) | +47% (+22% to +53%) | -53% (-81% to -26%) |

## Sample: D14 c1 (cursive) and D11 c1 (block capitals), Rx lines


**D11_c1_20261029_114936**

- F34-R0: `vitals: BP 144190 Pu2SE 82` ⏎ `2。TAB METFORmiN 500mg-D-0-1(BD)×9OdayS` ⏎ `1. TAB AVAS 10mg-O-0-1 COD)×90day3` ⏎ `3.TAB LOSARTAN 50mg-1-O-O(OD)×9Odays`
- F34-R1: `Vitals: BP 144/90 PUL3E 82` ⏎ `2. TAB MET FORMIN 500M - D-0-1(BD) x 90 days` ⏎ `1. TAB AVAS 10mg - 0-0-1 (0D x 90 days` ⏎ `3. TAB L0SARTAN 50m -1-0-0(0D x 90day`
- F34-R0|R1: `Vitals: BP 144/90 PUL3E 82` ⏎ `2。TAB METFORmiN 500mg-D-0-1(BD)×9OdayS` ⏎ `1. TAB AVAS 10mg-O-0-1 COD)×90day3` ⏎ `3.TAB LOSARTAN 50mg-1-O-O(OD)×9Odays`
- F34-R2: `Vitals: BP 144/90 PULSE 82` ⏎ `20TAB METFORMIN 5OOmg-D-0-1(BD)×90dys` ⏎ `1. TAB AVAS 10mg-O-0-1(OD)×90days` ⏎ `3. TAB LOSARTAN 50mg-1-O-O(OD)×90days`
- R0: `vitals: BP 144190 Pu2sE 82` ⏎ `2。TAB METFORMIN 5OOmg-D-0-1(BD)×90days` ⏎ `1. TAB AVAS 10mg -O-0-1 COD)×90 day3` ⏎ `3. TAB LoSARTAN 50mg-1-O-O(OD)×9Odays`
- R1: `Vitals: BP 144/90 PULSE 82` ⏎ `2. TAB MET FORMIN 500M - D-0-1 (BD x 90 day` ⏎ `1. TAB AVAS 10mg - 0-0-1 C0D) x 90 days` ⏎ `3. TAB LoSARTAN 50M -1-0-0(00 x 90day`
- R0|R1: `Vitals: BP 144/90 PULSE 82` ⏎ `2。TAB METFORMIN 5OOmg-D-0-1(BD)×90days` ⏎ `1. TAB AVAS 10mg -O-0-1 COD)×90 day3` ⏎ `3. TAB LoSARTAN 50mg-1-O-O(OD)×9Odays`
- R2: `Vitals: BP 144/90 PULSE 82` ⏎ `20 TAB METFORMIN 5OOmg-O-0-1(BD)×90dags` ⏎ `1. TAB AVAS 10mg-O-O-1(OD)×90days` ⏎ `3.TAB LOSARTAN 50mg-1-O-O(OD)×90days`
- R3: `vitals : BP 44,499 million3332` ⏎ `20 Tab METERMINISTSING ( (0-0-I ( 6DJ ) sold a` ⏎ `30 TAB 105FHAFF0549 , " 1.0-00000090 pages`
- R3q: `diagnosis . Help PRERENESON , , in TOTA DANGERY ( PRESIDENTALMANMANMANY` ⏎ `20 TAB. PRESIDENTING May , p.O-O- ( LEBIISHOLDA` ⏎ `30 TAB LOSFHANE-USER , " I-D-O ( 0 0DDX,990`
- R4q: `vitals , BP 144,40. Russell 82` ⏎ `Advice's Diet Control , Review After 90 Days`

**D14_c1_20261029_115742**

- F34-R0: `vitals: Temp 9902` ⏎ `1. Cap Nitrofurantonin 10omg-1-0-1 (B)×5day`
- F34-R1: `vitals: Temp 99.2` ⏎ `1. Cap Mitro urantonin 1oomg - 1--  x5 day`
- F34-R0|R1: `vitals: Temp 9902` ⏎ `1. Cap Nitrofurantonin 10omg-1-0-1 (B)×5day`
- F34-R2: `Vitals: Temp 9902` ⏎ `1.CapMitrofuantoninog---(Bda`
- R0: `vitals: Temp 9902` ⏎ `1. Cap Nitrofurantonin 10omg-1-0-1(BD)×5day`
- R1: `vitals: Temp 99.2` ⏎ `1. Cap itrofurantonin 0omg - -0-  x5day`
- R0|R1: `vitals: Temp 9902` ⏎ `1. Cap Nitrofurantonin 10omg-1-0-1(BD)×5day`
- R2: `Vitals:  Temp 9902` ⏎ `1.Capitrofuantoinoo--`
- R3: `Vitalsi Juggys 1982` ⏎ `to Cap-Nitro-furdationonomy - 10-0 lb/83 ft.`
- R3q: `Vitalsi Juggy's 1952` ⏎ `to Cap-Milit-quarters ( TORONTO -`
- R4q: `In Cap. Allen ( presentation , - 1.000, ( PRODUCTION`
