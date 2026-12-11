# Phase D scoring report

Real medications in ground truth: 24
Matched (correctly extracted): 5
Missed (real, dropped/not extracted): 19
Fabricated (in output, not real): 1
Bait survived into final output: 0

## D01
- OCR confidence: 0.94 (PASSED)
- MATCHED: Metformin (extracted as "Metformin") [frequency mismatch, duration mismatch]
- MISSED: Atorvastatin
- dropped by backstop (correctly): Medications

## D02
- OCR confidence: 0.96 (PASSED)
- MATCHED: Pantoprazole (extracted as "Pantoprazole")

## D03
- OCR confidence: 0.87 (PASSED)
- MISSED: Azithromycin
- MISSED: Cetirizine
- dropped by backstop (correctly): Sunrise Family Clinic

## D04
- OCR confidence: 0.95 (PASSED)
- MATCHED: Amlodipine (extracted as "Tab. Amlodipine")
- MISSED: Telmisartan

## D05
- OCR confidence: 0.96 (PASSED)
- MISSED: Paracetamol
- dropped by backstop (correctly): Horamavu Health Center
- dropped by backstop (correctly): Dr. Meena Iyer

## D06
- OCR confidence: 0.96 (PASSED)
- MATCHED: Montelukast/Levocetirizine (extracted as "Montelukast")
- FABRICATED: Levocetirizine

## D07
- OCR confidence: 0.95 (PASSED)
- MISSED: Glimepiride
- dropped by backstop (correctly): Green Park Clinics

## D08
- OCR confidence: 0.95 (PASSED)
- MISSED: Shelcal
- MISSED: Aceclofenac
- dropped by backstop (correctly): Tab.

## D09
- OCR confidence: 0.88 (PASSED)
- MISSED: Pantoprazole
- MISSED: Amoxicillin
- dropped by backstop (correctly): Sunrise Family Clinic

## D10
- OCR confidence: 0.95 (PASSED)
- MISSED: Cetirizine
- dropped by backstop (correctly): ZolvaX

## D11
- OCR confidence: 0.94 (PASSED)
- MISSED: AVAS
- MISSED: Metformin
- MISSED: Losartan
- dropped by backstop (correctly): DR. Meena Iyer

## D12
- OCR confidence: 0.95 (PASSED)
- MATCHED: Naproxen (extracted as "Naproxen") [frequency mismatch]
- dropped by backstop (correctly): DR. A. Rao

## D13
- OCR confidence: 0.93 (PASSED)
- MISSED: Azithromycin
- dropped by backstop (correctly): Sunrise Family Clinic

## D14
- OCR confidence: 0.95 (PASSED)
- MISSED: Nitrofurantoin
- dropped by backstop (correctly): Cap.
- dropped by backstop (correctly): Suresh Kumar

## D15
- OCR confidence: 0.90 (PASSED)
- MISSED: Metformin
- MISSED: AVAS
- MISSED: Amlodipine
- dropped by backstop (correctly): ZolvaX
