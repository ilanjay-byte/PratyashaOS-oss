# VLM screen — small vision-language models on the 27 handwritten captures (desktop)

Same 27 captures, same reference lines and scoring as `logs/ocr_eval/SCORES.md`. VLM rows: llama.cpp b9995 llama-server on the desktop CPU, greedy. *lines* = the PaddleOCR detector's rotated line crops; *page* = the whole photo. In-sample, one writer. Doc-bootstrap 95% CIs; Δ paired vs OCR R0.

| Config | Drug names (45) | CER print | CER mixed | CER cursive | CER all | Invented words | Δ names vs R0 | Δ cursive CER vs R0 | Time / capture (median) |
|---|---|---|---|---|---|---|---|---|---|
| OCR R0 | 29/45 | 6% (5%–8%) | 22% (9%–42%) | 12% (9%–13%) | 12% (8%–16%) | 8% (45/563) | — | — | 0.2 s |
| OCR R0|R1 | 32/45 | 3% (2%–4%) | 21% (9%–42%) | 12% (9%–13%) | 10% (7%–14%) | 7% (42/577) | +7% (+0% to +21%) | -0% (-1% to +0%) | 0.5 s |
| OCR F34-R0 | 34/45 | 7% (5%–9%) | 20% (9%–39%) | 13% (9%–14%) | 12% (9%–15%) | 8% (44/565) | +11% (+0% to +29%) | +1% (-0% to +1%) | 2.0 s |
| SmolVLM-256M · lines | 4/45 | 16% (10%–21%) | 50% (40%–66%) | 45% (18%–52%) | 33% (26%–38%) | 41% (306/741) | -56% (-87% to -17%) | +33% (+6% to +39%) | 27.9 s |
| SmolVLM-256M · page | 3/45 | 47% (35%–58%) | 65% (50%–76%) | 69% (46%–78%) | 58% (46%–67%) | 44% (284/640) | -58% (-90% to -14%) | +57% (+33% to +67%) | 2.3 s |
| SmolVLM-500M · lines | 10/45 | 11% (7%–15%) | 37% (28%–50%) | 36% (19%–45%) | 25% (20%–29%) | 17% (98/587) | -42% (-72% to -6%) | +25% (+8% to +34%) | 34.3 s |
| SmolVLM-500M · page | 2/45 | 40% (32%–47%) | 65% (53%–75%) | 60% (42%–66%) | 52% (43%–59%) | 13% (39/293) | -60% (-88% to -25%) | +48% (+31% to +54%) | 5.0 s |
| Qwen2-VL-2B · lines | 41/45 | 5% (2%–8%) | 15% (2%–38%) | 2% (0%–8%) | 7% (2%–13%) | 2% (9/568) | +27% (+0% to +58%) | -10% (-12% to -4%) | 143.4 s |

## Rx lines, D13–D15 c1 (cursive)


**D13_c1_20261029_115436**

- OCR R0: `Vitals:` ⏎ `1。 Tab Azithaomycin 500mg-1-0-0(0))×3day`
- OCR R0|R1: `Vitals:` ⏎ `1。 Tab Azithaomycin 500mg-1-0-0(0))×3day`
- OCR F34-R0: `Vitals:` ⏎ `1。 Tab Azithaomycin 500mg-1-0-0(0)×3day`
- SmolVLM-256M · lines: `Vitals:` ⏎ `The question asks for the value of x in the equation 10x = 500mg. To solve for x, we can use the following method:` ⏎ `Step 1: Subtract 500mg from both sides of the equation to isolate x:`
- SmolVLM-256M · page: 
- SmolVLM-500M · lines: `Vitals:`
- SmolVLM-500M · page: 
- Qwen2-VL-2B · lines: `Vitals:` ⏎ `1. Tab Azithromycin 500mg - 1-0-0(01) x 3 days`

**D14_c1_20261029_115742**

- OCR R0: `vitals: Temp 9902` ⏎ `1. Cap Nitrofurantonin 10omg-1-0-1(BD)×5day`
- OCR R0|R1: `vitals: Temp 9902` ⏎ `1. Cap Nitrofurantonin 10omg-1-0-1(BD)×5day`
- OCR F34-R0: `vitals: Temp 9902` ⏎ `1. Cap Nitrofurantonin 10omg-1-0-1 (B)×5day`
- SmolVLM-256M · lines: `# vitals: Temp 99.0` ⏎ `1 Cap. Netfrenation" wong-0-10-0-10-0-day`
- SmolVLM-256M · page: `Vitals: Temp, 92°F` ⏎ `Rx: Cap Ntratopurantivin 100mg-1-01/01(03)50(01)x50(01)`
- SmolVLM-500M · lines: `Vitals: Temp 99.2.` ⏎ `1. Cap n'th rubber-man 10-4(0-4)ych.`
- SmolVLM-500M · page: 
- Qwen2-VL-2B · lines: `Vitals: Temp 99.2` ⏎ `1. Cap Nitrofurantoin 100mg - 1-0-1 (BD) x 5 days`

**D15_c1_20261029_120039**

- OCR R0: `vitals: BP 148192` ⏎ `3。 Tab Amledipine 5mg-0-0-1(a①)×90 day)` ⏎ `20 Tab Avas 10mg-0-0-1 (0D)×90 days`
- OCR R0|R1: `Vitals: BP 148/92` ⏎ `3。 Tab Amledipine 5mg-0-0-1(a①)×90 day)` ⏎ `20 Tab Avas 10mg-0-0-1 (0D)×90 days`
- OCR F34-R0: `vitals: BP148192` ⏎ `3. Tab Amlodipine 5mg-0-o-1(a)×90 day)` ⏎ `2。 Tab Auas 10mg-0-0-1 (0D)×90 days`
- SmolVLM-256M · lines: `3.04.81.x.x. days` ⏎ `[10,0-0.1(10-0.1)(10-0.1)x40 days]` ⏎ `75mg/100mg x400ml/100ml`
- SmolVLM-256M · page: 
- SmolVLM-500M · lines: `Vitals: BP 148/192.` ⏎ `3 Tab Aniline Singe-co-1(x) days.` ⏎ `"So Tobaccos 10 mg - 0-1(0x) days".`
- SmolVLM-500M · page: `HORAVY HEALTH CENTER, BANGALORE  Dr. Meena yer  Patient: Suresh Patel  AGE: 60  DATE: 21/05/78  BP: 145/122  RX: 500mg  TAB: 1  AVAS: 10 mg  - 0-10 mg  x 70 days  Review after 90 days  M.I.`
- Qwen2-VL-2B · lines: `Vitals: BP 148/92` ⏎ `3. Tab Amlodipine 5mg -0-0-1 (OD) x 90 days` ⏎ `2. Tab Avas 10 mg - 0-0-1 (OD) x 90 days`
