# Did the model change improve reading handwritten prescriptions?

Date 2026-11-03. **Real-hardware-verified:** every extraction below was generated on the F34 by the
app's own code. Scoring is offline: `eval_handwriting.py`.

**Set:** the 27 clean handwritten captures of the Phase D frozen set (D07–D15, 9 documents, 45
medication slots). **In-sample:** one writer (Ilan), the same captures the pipeline was tuned on.
None of this is a general handwriting-accuracy figure.

## Why an ablation

Three things changed together between the 2026-10-29 production pipeline and the Qwen2-VL-2B one:

1. **OCR crops:** axis-aligned → rotated boxes. This is a fix to our PaddleOCR port, not a model
   change.
2. **The re-read:** Qwen2-VL-2B reads each line with prescription evidence (±1 line) from the image.
   This is the new model's vision.
3. **Extraction:** Gemma 3 270M → Qwen2-VL-2B. This is the new model's language side.

Each step below adds one change, on the same captures, so its effect can be read separately.

| Cell | Extraction model | Text it extracts from | Source run |
|---|---|---|---|
| G-axis | Gemma 3 270M | axis-aligned OCR | `C5_099e403` (2026-10-29 production) |
| G-rot | Gemma 3 270M | rotated-crop OCR | `C7_099e403` |
| Q-rot | Qwen2-VL-2B | rotated-crop OCR | `Q_rot_handwritten` (new, 2026-11-03) |
| Q-hybrid | Qwen2-VL-2B | rotated OCR + Qwen2-VL re-read | `M2_v2` (production now) |

- **Same input text:** the rotated-crop text and its confidence are byte-identical in `C7_099e403`
  and `M2_v2` on all 27 captures, so G-rot, Q-rot and Q-hybrid see the same OCR and pass the same
  gate.
- **Same backstop:** every cell is scored after the production backstop. Its per-line numeric
  grounding (2026-11-03) changes only frequency and duration, so it doesn't affect which medicines
  are found.
- **Intervals:** paired differences use a document-level cluster bootstrap (B = 10 000).

## Stage 1 — is the drug name in the text at all?

Measured with `calibrate_threshold.name_in_ocr`, as in the Fix 1 study.

| Text | Drug names recoverable | Paired Δ (95% CI) |
|---|---|---|
| Axis-aligned OCR | 14/45 | |
| Rotated-crop OCR | 34/45 | +44% (0 to +77) vs axis |
| Rotated OCR + Qwen2-VL re-read | **42/45** | **+18% (0 to +46)** vs rotated |

### How accurately is the text read? (character error rate)

`eval_reading.py`. This is the same method as `vlm_eval` (`score_vlms.py`, `score_hybrid.py`):
- **CER** is measured per handwritten reference line (`ocr_eval/handwritten_reference.tsv`, the
  author's own transcriptions, 74 lines) against the capture's whole text, pooled by writing style.
- **"Rx lines"** are the 18 prescription lines ("1. Tab ...", "x 10 days"), the lines the re-read
  targets.
- **Invented words** are output words that match nothing on the sheet.

All three texts were produced on the F34.

| Text | CER cursive (16) | CER mixed (10) | CER block capitals (48) | **CER Rx lines (18)** | CER all | Invented words |
|---|---|---|---|---|---|---|
| Axis-aligned OCR | 47.5% | 47.1% | 13.0% | 52.6% (36–67%) | 31.3% (22–39%) | 8.4% |
| Rotated OCR | 12.9% | 20.0% | 6.8% | 15.9% (9–27%) | 12.0% (9–15%) | 7.8% |
| **Rotated OCR + Qwen2-VL re-read** | **8.9%** | **14.3%** | 7.7% | **10.1% (3–22%)** | **9.8% (7–13%)** | **4.8%** |

Paired change in CER, in percentage points (negative = fewer errors):

| Change | Rx lines | Cursive | Block capitals | All |
|---|---|---|---|---|
| Rotated crops (OCR fix) | **−36.7** (−54.4 to −15.5) | −34.7 (−42.3 to −19.9) | −6.1 (−10.7 to −0.4) | **−19.3** (−27.9 to −9.5) |
| Qwen2-VL re-read | **−5.8** (−7.4 to −3.9) | −4.0 (−4.6 to −2.7) | +0.8 (−1.9 to +3.6) | −2.2 (−3.9 to −0.4) |
| Both | −42.5 (−60.0 to −21.4) | −38.7 (−46.5 to −23.0) | −5.3 (−11.2 to −0.1) | −21.5 (−29.6 to −12.2) |

**Character accuracy and medicines found tell different stories:**
- **Most of the character-level gain is the OCR fix, not the model.** Rotated crops cut CER on the
  prescription lines from 53% to 16%. The old axis-aligned crops read sloping handwritten lines as
  blank or noise.
- **The model's re-read adds a smaller, statistically clear gain where it is applied.** On the
  prescription lines CER goes 16% → 10%, and cursive 13% → 9%. Block-capital lines are mostly not
  re-read and do not change.
- **The re-read also halves the invented words** (7.8% → 4.8%).
- **For medicines found, the new model is the main cause** (Stage 2). The extra characters matter
  most in the drug names, and Qwen2-VL extracts from imperfect text where Gemma did not: with
  rotated OCR at 16% CER on the Rx lines, Gemma found 2/45 and Qwen2-VL 24/45 (ungated).

## Stage 2 — is the medicine proposed correctly?

| Cell | Gated (production, τ 0.87) | Ungated | Unsafe, gated / ungated |
|---|---|---|---|
| G-axis: Gemma, axis OCR | 0/45 | 0/45 | 1 / 1 |
| G-rot: Gemma, rotated OCR | 1/45 | 2/45 (0–9%) | 0 / 2 |
| Q-rot: Qwen2-VL, rotated OCR | 12/45 = 27% (5–57%) | 24/45 = 53% (28–74%) | 2 / 5 |
| **Q-hybrid: Qwen2-VL, re-read text** | **20/45 = 44% (23–73%)** | **41/45 = 91% (72–100%)** | **0 / 0** |

Gate pass: 14/27 captures with axis-aligned OCR, 18/27 with rotated crops (the three right-hand
cells).

### Paired differences, one change at a time

| Change | Gated Δ (95% CI) | Ungated Δ (95% CI) |
|---|---|---|
| Rotated crops, with Gemma (G-axis → G-rot) | +2% (0 to +7) | +4% (0 to +9) |
| **Qwen2-VL extraction instead of Gemma** (G-rot → Q-rot) | **+24% (+5 to +51)** | **+49% (+26 to +69)** |
| **Qwen2-VL re-read of the lines** (Q-rot → Q-hybrid) | **+18% (+3 to +39)** | **+38% (+14 to +62)** |
| All together (G-axis → Q-hybrid) | +44% (+23 to +73) | +91% (+72 to +100) |

## What this shows

1. **Yes, the model change improved handwriting reading, and it is the main cause.** Handwritten
   recall went from 0/45 to 20/45 in production (41/45 ungated), and both of the new model's roles
   contribute with paired CIs above zero:
   - extraction: +24 points gated;
   - the re-read: +18 points gated.
2. **The OCR fix alone did almost nothing for Gemma.** With rotated crops, 34 of 45 names were in
   Gemma's text, but it extracted 2 (ungated). It named the clinic or doctor instead, as in the Fix 1
   study. The OCR fix paid off only once Qwen2-VL was extracting.
3. **The re-read makes the output cleaner, not just more complete.** Q-rot's 5 unsafe proposals
   (ungated) are:
   - four garbled spellings of the right drug copied from the OCR text ("CAP PANTO PRA2OLE 4OMG",
     "CetiR121NE", "Tal Metfomin" twice), which a user would see as a garbled card;
   - one non-drug word, "Aduice" (the "Advice" line).

   With the re-read the names come out spelled correctly and there are none.
4. **The OCR-confidence gate is now the main limit, by decision.** Of the 25 handwritten slots
   production misses:

   | Where the slot is lost | Slots |
   |---|---|
   | Readable, but the gate rejects the capture | 21 |
   | Not in the text | 3 |
   | Readable and gated in, but not extracted | 1 |

   The gate stays at τ 0.87 (decision 2026-11-03) as the guard against garbled OCR becoming wrong
   medicines.

## Limits

- In-sample: one writer, 9 handwritten documents, and the re-read's line selection was designed on
  these captures. Wide intervals reflect that.
- Model and prompt template change together between the Gemma and Qwen2-VL cells, so "Qwen2-VL
  extraction" means the model with its template.
- Gemma was not run on the re-read text (it was removed from the app before this test), so the
  re-read's effect is measured with Qwen2-VL only.

## Reproduce

```
python3 phase_d/qwen2vl_integration/eval_handwriting.py phase_d/logs/qwen2vl_integration/Q_rot_handwritten.jsonl
python3 phase_d/qwen2vl_integration/eval_reading.py
```

The Q-rot cell was generated with the replay harness, config C5 (production extraction), on the
`<capture>_rot` texts already on the phone:

```
adb shell am broadcast -p com.agentos.app -a com.agentos.app.debug.FROZEN_REPLAY --es run Q_rot --es config C5 --es ids <capture>_rot,...
```
