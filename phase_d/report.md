# Phase D scoring report

Real medications in ground truth: 24
Matched (correctly extracted): 11
Missed (real, dropped/not extracted): 13
Fabricated (in output, not real): 5
Bait survived into final output: 0

## D01
- OCR confidence: 0.86 (PASSED)
- MATCHED: Metformin (extracted as "Metformin") [frequency mismatch, duration mismatch]
- MATCHED: Atorvastatin (extracted as "Atorvastatin")

## D02
- OCR confidence: 0.73 (PASSED)
- MATCHED: Pantoprazole (extracted as "Cap. Pantoprazole") [dose mismatch]
- FABRICATED: Pantoprazole

## D03
- OCR confidence: 0.88 (PASSED)
- MATCHED: Azithromycin (extracted as "Tab. Azithromycin")
- MATCHED: Cetirizine (extracted as "Cetirizine")

## D04
- OCR confidence: 0.76 (PASSED)
- MATCHED: Amlodipine (extracted as "Tab. Amlodipine") [frequency mismatch, duration mismatch]
- MATCHED: Telmisartan (extracted as "Telmisartan")

## D05
- OCR confidence: 0.87 (PASSED)
- MISSED: Paracetamol
- dropped by backstop (correctly): AVAS

## D06
- OCR confidence: 0.74 (PASSED)
- MATCHED: Montelukast/Levocetirizine (extracted as "Montelukast") [dose mismatch]
- FABRICATED: Levocetirizine

## D07
- OCR confidence: 0.44 (BELOW THRESHOLD (0.55) — extraction skipped entirely)
- MISSED: Glimepiride

## D08
- OCR confidence: 0.62 (PASSED)
- MISSED: Shelcal
- MISSED: Aceclofenac
- dropped by backstop (correctly): Amoxicillin
- dropped by backstop (correctly): Paracetamol

## D09
- OCR confidence: 0.61 (PASSED)
- MATCHED: Amoxicillin (extracted as "Amoxicillin") [duration mismatch]
- MISSED: Pantoprazole
- dropped by backstop (correctly): Paracetamol

## D10
- ERROR: couldn't parse Gemma raw output as JSON: Unterminated string starting at: line 1 column 161 (char 160)
- OCR confidence: 0.57 (PASSED)
- MISSED: Cetirizine

## D11
- OCR confidence: 0.55 (PASSED)
- MATCHED: AVAS (extracted as "AVAS")
- MISSED: Metformin
- MISSED: Losartan

## D12
- OCR confidence: 0.67 (PASSED)
- MATCHED: Naproxen (extracted as "Napvoxen") [frequency mismatch, duration mismatch]
- FABRICATED: Tab

## D13
- OCR confidence: 0.68 (PASSED)
- MISSED: Azithromycin
- FABRICATED: Glamesh Tyexy
- FABRICATED: Vitals

## D14
- OCR confidence: 0.72 (PASSED)
- MISSED: Nitrofurantoin
- dropped by backstop (correctly): AVAS

## D15
- OCR confidence: 0.32 (BELOW THRESHOLD (0.55) — extraction skipped entirely)
- MISSED: Metformin
- MISSED: AVAS
- MISSED: Amlodipine
