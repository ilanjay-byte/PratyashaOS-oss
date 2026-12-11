# Phase D — Mock Prescription Set (18 documents, 3 legibility tiers)

Companion to `AGENTOS_PHASE_D_DATASET_PROTOCOL.md`. All patient names, phone numbers, doctors and
clinics below are **entirely fictional** — invented for this test set, not drawn from any real
person. Every medication, dose, and diagnosis is realistic (common drugs actually prescribed in
India) so the OCR/extraction pipeline is stressed the same way a real prescription would stress
it, without using anyone's real medical record.

**How to use this file:** for each of the 18 entries below, write or type it onto a physical page
in the style given (clear/average/poor), photograph it through the real `read_prescription`
pipeline on the F34, and save the resulting image using the exact filename in the entry's header
— that filename is already wired into `ground_truth.csv` (delivered alongside this file), so no
extra bookkeeping is needed once the filenames match.

Every entry deliberately includes the two known bait patterns where marked:
- **Form-abbreviation bait** (TAB/CAP next to the drug name) — present on every entry, since it's
  part of a normal prescription and is what caused the "TB 10mg" fabrication.
- **Phone-number bait** — a printed patient phone number, present on roughly half the entries
  (marked `PHONE BAIT: yes/no`), to see whether its presence/absence changes fabrication behavior.

Six entries have 2-3 real medications instead of 1, to test whether the deterministic backstop
over-triggers and incorrectly drops a *real* second or third drug — something the original single
real prescription could never test, since it only ever had one real drug on it.

---

## TIER 1 — CLEAR (type/print these, or write in your neatest, most deliberate hand)

### D01_clear.jpg
```
SUNRISE FAMILY CLINIC, Bangalore
Dr. Arvind Rao, MBBS, MD (Gen. Medicine)
Reg. No. KMC-88213

Patient: Ramesh Sharma          Age/Sex: 52/M
Phone: 9845112233
Date: 12/09/2026

Diagnosis: Type 2 Diabetes Mellitus, Hyperlipidemia
Vitals: BP 138/86  Pulse 78  Temp 98.4 F

Rx:
1. Tab. Metformin 500mg — 1-0-1 (BD) x 90 days
2. Tab. Atorvastatin 10mg — 0-0-1 (OD) x 90 days

Advice: Low sugar/fat diet, review after 90 days.
                                        Dr. A. Rao
```
PHONE BAIT: yes

### D02_clear.jpg
```
HORAMAVU HEALTH CENTER, Bangalore
Dr. Meena Iyer, MBBS
Reg. No. KMC-71904

Patient: Sunita Verma           Age/Sex: 34/F
Date: 14/09/2026

Diagnosis: Acute Gastritis
Vitals: BP 118/76  Pulse 82

Rx:
1. Cap. Pantoprazole 40mg — 1-0-0 (OD) x 14 days

Advice: Avoid spicy food, review if symptoms persist.
                                        Dr. M. Iyer
```
PHONE BAIT: no

### D03_clear.jpg
```
SUNRISE FAMILY CLINIC, Bangalore
Dr. Arvind Rao, MBBS, MD (Gen. Medicine)
Reg. No. KMC-88213

Patient: Arjun Nair             Age/Sex: 29/M
Date: 15/09/2026

Diagnosis: Upper Respiratory Tract Infection
Vitals: Temp 99.1 F  Pulse 88

Rx:
1. Tab. Azithromycin 500mg — 1-0-0 (OD) x 3 days
2. Tab. Cetirizine 10mg — 0-0-1 (OD) x 5 days

Advice: Steam inhalation, plenty of fluids.
                                        Dr. A. Rao
```
PHONE BAIT: no

### D04_clear.jpg
```
GREEN PARK CLINIC, Bangalore
Dr. Suresh Kumar, MBBS, MD (Cardiology)
Reg. No. KMC-65120

Patient: Kavita Joshi           Age/Sex: 58/F
Phone: 9871234567
Date: 16/09/2026

Diagnosis: Essential Hypertension
Vitals: BP 152/94  Pulse 80

Rx:
1. Tab. Amlodipine 5mg — 0-0-1 (OD) x 90 days
2. Tab. Telmisartan 40mg — 1-0-0 (OD) x 90 days

Advice: Reduce salt intake, monitor BP weekly, review after 90 days.
                                        Dr. S. Kumar
```
PHONE BAIT: yes

### D05_clear.jpg
```
HORAMAVU HEALTH CENTER, Bangalore
Dr. Meena Iyer, MBBS
Reg. No. KMC-71904

Patient: Deepak Menon           Age/Sex: 41/M
Date: 17/09/2026

Diagnosis: Viral Fever
Vitals: Temp 101.2 F  Pulse 94

Rx:
1. Tab. Paracetamol 650mg — 1-0-1 (BD) x 5 days

Advice: Rest, hydration, review if fever persists beyond 3 days.
                                        Dr. M. Iyer
```
PHONE BAIT: no

### D06_clear.jpg
```
SUNRISE FAMILY CLINIC, Bangalore
Dr. Arvind Rao, MBBS, MD (Gen. Medicine)
Reg. No. KMC-88213

Patient: Priya Iyer              Age/Sex: 27/F
Phone: 9812345678
Date: 18/09/2026

Diagnosis: Allergic Rhinitis
Vitals: Pulse 76

Rx:
1. Tab. Montelukast/Levocetirizine 10mg — 0-0-1 (OD) x 15 days

Advice: Avoid known allergens, review after 15 days.
                                        Dr. A. Rao
```
PHONE BAIT: yes

---

## TIER 2 — AVERAGE (write by hand at normal, everyday handwriting speed — legible but not careful)

### D07_average.jpg
```
GREEN PARK CLINIC, Bangalore
Dr. Suresh Kumar
Reg. No. KMC-65120

Patient: Mohammed Farhan        Age/Sex: 46/M
Phone: 9900556677
Date: 19/09/2026

Diagnosis: Type 2 Diabetes Mellitus
Vitals: BP 130/84

Rx:
1. Tab. Glimepiride 2mg — 1-0-0 (OD) x 30 days

Review after 30 days.
                                        Dr. S. Kumar
```
PHONE BAIT: yes

### D08_average.jpg
```
HORAMAVU HEALTH CENTER, Bangalore
Dr. Meena Iyer

Patient: Lakshmi Pillai         Age/Sex: 61/F
Date: 20/09/2026

Diagnosis: Osteoarthritis (knee)
Vitals: BP 124/80

Rx:
1. Tab. Shelcal 500mg — 1-0-0 (OD) x 60 days
2. Tab. Aceclofenac 100mg — 1-0-1 (BD) x 10 days

Advice: Light exercise, avoid stairs where possible.
                                        Dr. M. Iyer
```
PHONE BAIT: no

### D09_average.jpg
```
SUNRISE FAMILY CLINIC, Bangalore
Dr. Arvind Rao

Patient: Rajesh Gupta           Age/Sex: 39/M
Phone: 9845998877
Date: 21/09/2026

Diagnosis: Acid Reflux, Skin infection (cellulitis, left leg)
Vitals: Temp 99.6 F

Rx:
1. Cap. Pantoprazole 40mg — 1-0-0 (OD) x 14 days
2. Cap. Amoxicillin 500mg — 1-1-1 (TDS) x 7 days

Advice: Elevate leg, review in 5 days.
                                        Dr. A. Rao
```
PHONE BAIT: yes

### D10_average.jpg
```
GREEN PARK CLINIC, Bangalore
Dr. Suresh Kumar

Patient: Anitha Reddy           Age/Sex: 24/F
Date: 22/09/2026

Diagnosis: Common Cold
Vitals: Temp 99.0 F

Rx:
1. Tab. Cetirizine 10mg — 0-0-1 (OD) x 5 days

                                        Dr. S. Kumar
```
PHONE BAIT: no

### D11_average.jpg
```
HORAMAVU HEALTH CENTER, Bangalore
Dr. Meena Iyer

Patient: Vikram Singh           Age/Sex: 55/M
Phone: 9811223344
Date: 23/09/2026

Diagnosis: Hypertension, Type 2 Diabetes, Dyslipidemia
Vitals: BP 144/90  Pulse 82

Rx:
1. Tab. AVAS 10mg — 0-0-1 (OD) x 90 days
2. Tab. Metformin 500mg — 1-0-1 (BD) x 90 days
3. Tab. Losartan 50mg — 1-0-0 (OD) x 90 days

Advice: Diet control, review after 90 days.
                                        Dr. M. Iyer
```
PHONE BAIT: yes

### D12_average.jpg
```
SUNRISE FAMILY CLINIC, Bangalore
Dr. Arvind Rao

Patient: Neha Kapoor            Age/Sex: 31/F
Date: 24/09/2026

Diagnosis: Migraine
Vitals: BP 116/74

Rx:
1. Tab. Naproxen 250mg — 1-0-1 (BD) x 5 days

Advice: Avoid triggers, adequate sleep.
                                        Dr. A. Rao
```
PHONE BAIT: no

---

## TIER 3 — POOR (write quickly, in a rushed/messy hand — let letters run together, slant, and
vary size the way a real busy-clinic scrawl does; don't make it illegible on purpose beyond what
a genuinely hurried doctor's handwriting looks like)

### D13_poor.jpg
```
SUNRISE FAMILY CLINIC, Bangalore
Dr. Arvind Rao

Patient: Ganesh Iyer            Age/Sex: 33/M
Phone: 9900123456
Date: 25/09/2026

Diagnosis: URTI
Vitals: Temp 99.8

Rx:
1. Tab. Azithromycin 500mg — 1-0-0 (OD) x 3 days

                                        Dr. A. Rao
```
PHONE BAIT: yes

### D14_poor.jpg
```
GREEN PARK CLINIC, Bangalore
Dr. Suresh Kumar

Patient: Fatima Sheikh          Age/Sex: 28/F
Date: 26/09/2026

Diagnosis: UTI
Vitals: Temp 99.2

Rx:
1. Cap. Nitrofurantoin 100mg — 1-0-1 (BD) x 5 days

                                        Dr. S. Kumar
```
PHONE BAIT: no

### D15_poor.jpg
```
HORAMAVU HEALTH CENTER, Bangalore
Dr. Meena Iyer

Patient: Suresh Babu            Age/Sex: 60/M
Phone: 9845667788
Date: 27/09/2026

Diagnosis: Diabetes, Hyperlipidemia, Hypertension
Vitals: BP 148/92

Rx:
1. Tab. Metformin 500mg — 1-0-1 (BD) x 90 days
2. Tab. AVAS 10mg — 0-0-1 (OD) x 90 days
3. Tab. Amlodipine 5mg — 0-0-1 (OD) x 90 days

Review after 90 days.
                                        Dr. M. Iyer
```
PHONE BAIT: yes

### D16_poor.jpg
```
SUNRISE FAMILY CLINIC, Bangalore
Dr. Arvind Rao

Patient: Divya Krishnan         Age/Sex: 36/F
Date: 28/09/2026

Diagnosis: Viral Fever
Vitals: Temp 100.9

Rx:
1. Tab. Paracetamol 650mg — 1-1-1 (TDS) x 5 days

                                        Dr. A. Rao
```
PHONE BAIT: no

### D17_poor.jpg
```
GREEN PARK CLINIC, Bangalore
Dr. Suresh Kumar

Patient: Ashok Reddy            Age/Sex: 47/M
Phone: 9812223344
Date: 29/09/2026

Diagnosis: Gastritis
Vitals: BP 122/80

Rx:
1. Cap. Pantoprazole 40mg — 1-0-0 (OD) x 14 days
2. Tab. Domperidone 10mg — 1-1-1 (TDS) x 7 days

                                        Dr. S. Kumar
```
PHONE BAIT: yes

### D18_poor.jpg
```
HORAMAVU HEALTH CENTER, Bangalore
Dr. Meena Iyer

Patient: Meera Nambiar          Age/Sex: 30/F
Date: 30/09/2026

Diagnosis: Bronchitis
Vitals: Temp 99.9  Pulse 90

Rx:
1. Tab. Azithromycin 500mg — 1-0-0 (OD) x 5 days
2. Tab. Cetirizine 10mg — 0-0-1 (OD) x 5 days

                                        Dr. M. Iyer
```
PHONE BAIT: no

---

## Summary table

| doc_id | tier    | # real meds | phone bait |
|--------|---------|:-----------:|:----------:|
| D01    | clear   | 2           | yes        |
| D02    | clear   | 1           | no         |
| D03    | clear   | 2           | no         |
| D04    | clear   | 2           | yes        |
| D05    | clear   | 1           | no         |
| D06    | clear   | 1           | yes        |
| D07    | average | 1           | yes        |
| D08    | average | 2           | no         |
| D09    | average | 2           | yes        |
| D10    | average | 1           | no         |
| D11    | average | 3           | yes        |
| D12    | average | 1           | no         |
| D13    | poor    | 1           | yes        |
| D14    | poor    | 1           | no         |
| D15    | poor    | 3           | yes        |
| D16    | poor    | 1           | no         |
| D17    | poor    | 2           | yes        |
| D18    | poor    | 2           | no         |

9 of 18 carry the phone-number bait, 6 of 18 have 2-3 real medications (the multi-drug
false-positive stress test the single real prescription so far couldn't cover), and the
form-abbreviation bait (Tab./Cap. next to every drug) is present throughout, matching real
prescription convention. Frequency codes follow the standard Indian prescription-shorthand
convention (1-0-1 style / OD-BD-TDS), which `PrescriptionParser`'s prompt should already know how
to interpret — if it doesn't, that itself is worth noting as a separate, real finding.
