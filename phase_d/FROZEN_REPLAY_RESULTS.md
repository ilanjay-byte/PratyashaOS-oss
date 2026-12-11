# Frozen-replay results — read_prescription (E1–E6)

Pipeline under test (E1–E6, 2026-10-29): camera → PaddleOCR PP-OCRv5 → OCR gate τ 0.87 → Gemma 3
270M → fabrication backstop (`PrescriptionParser.kt`) → SUGGEST cards.

**Production since 2026-11-03:** camera → PaddleOCR PP-OCRv5 with rotated-box crops → OCR gate
τ 0.87 → Qwen2-VL-2B re-reads the Rx lines from the image → Qwen2-VL-2B extraction → fabrication
backstop with per-line numeric grounding → SUGGEST cards. See the update section below; the
2026-10-29 sections after it are kept unchanged as the record of the E1–E6 study.

Date: 2026-10-29. Device: Samsung Galaxy F34 (`<serial>`). All numbers below are
**real-hardware-verified** unless marked otherwise: every generation was run on the F34 by the
app's own code, not on a desktop re-implementation. Scoring and statistics are offline Python
(`phase_d/`).

| What | Build | Where |
|---|---|---|
| E2 live captures (production behaviour) | `f1f56f0` | `frozen/`, `frozen/manifest.csv`, `logs/frozen_replay/E2_LIVE.md` |
| E1/E3/E4 replays, determinism, re-OCR | `fdf42e8` (harness = `f1f56f0` + debug-only receiver and default-preserving `ExtractionConfig`) | `logs/frozen_replay/raw/*.jsonl`, `SCORES.md`, `CHECKS.md`, `TAXONOMY.md` |
| E5 gate analysis | offline over `f1f56f0` captures | `logs/frozen_replay/e5/E5.md` |

Builds are never mixed within one table. The E2 table uses only `f1f56f0`; the E1/E3/E4 tables
use only `fdf42e8`. The follow-up sections use `099e403` and `e0e384b`. Production (C5) output is
byte-identical across all four builds:
- live `f1f56f0` = `fdf42e8` on 32/32 attributed extractions;
- `fdf42e8` = `099e403` = `e0e384b` on 52/52 captures.

---

## Update 2026-11-03 — production after the Qwen2-VL-2B integration

Gemma 3 270M and Qwen3-0.6B were replaced by **Qwen2-VL-2B-Instruct** (Q4_K_M, Apache-2.0) as the
app's only on-device LLM, and the prescription pipeline was rebuilt around it (PRs #5–#8, merged to
`main` in `e9cc151`). The choice of model came from:
- `vlm_eval/F34_FEASIBILITY.md`: Qwen2-VL-2B runs on the F34 and reads handwritten drug names from
  the line images;
- `vlm_eval/MODEL_CONSOLIDATION.md`: on the F34 it matched or beat both earlier models on intent
  classification, prompt interpretation and prescription extraction.

Integration and verification: `qwen2vl_integration/M1_RESULTS.md` (text tasks, prompt caching) and
`qwen2vl_integration/M2_RESULTS.md` (photo reading, memory, locked screen, dosing).

**Same caveat as the rest of this document: every number is in-sample.** One writer, the same 15
documents and 49 clean captures, and several changes (rotated crops, the re-read, the grounding
fix) were designed after looking at these captures. The 2026-10-29 scope decision stands: there is
no held-out set, so none of this is a general accuracy figure. What changed since 2026-10-29 is the
decision to make these the production defaults, which the earlier sections explicitly did not do.

### What changed in production

| Stage | 2026-10-29 production | 2026-11-03 production |
|---|---|---|
| OCR crops | axis-aligned | **rotated boxes** (Fix 1 below, now the default) |
| OCR gate | τ 0.87 on document confidence | τ 0.87, unchanged (decision 2026-11-03: not loosened) |
| Reading handwriting | OCR text only | **Qwen2-VL-2B re-reads** every line with Rx evidence ±1 line, at 64 px height |
| Extraction model | Gemma 3 270M, repetition penalty on | **Qwen2-VL-2B**, penalty off, duplicate filter |
| Backstop | FULL | FULL; `groundNumericFields` now reads each drug's own line |
| Running it | detached coroutine | `PrescriptionReading`: pauses while AgentOS is off screen, resumes after a kill |

### Before vs after on the frozen set (HW, gated as production)

Before: run C5 (`fdf42e8`). After: Milestone 2 final run `M2_v2` on the F34, with the per-line
grounding re-applied offline to its logged model output (`BackstopReplayTest`, which reproduces the
logged proposals exactly with the old code). Paired differences are document-level cluster
bootstrap 95% CIs on the same captures (`qwen2vl_integration/compare_production.py`).

| Subset | Recall before | Recall after | Paired Δ | Precision before → after | Unsafe before → after |
|---|---|---|---|---|---|
| All 49 (76 meds) | 6/76 = 8% (1–16%) | **51/76 = 67%** (45–89%) | **+59% (+40 to +78)** | 67% → 96% | 1 → **0** |
| Typed (22, 31 meds) | 6/31 = 19% (7–36%) | **31/31 = 100%** | **+81% (+64 to +93)** | 75% → 94% | 0 → 0 |
| Handwritten (27, 45 meds) | **0/45** | **20/45 = 44%** (23–73%) | **+44% (+23 to +73)** | — → 100% | 1 → 0 |

- **The gate is now the main limit on handwriting.** It passes 67% of handwritten captures (52%
  before). Ungated, the same pipeline finds 41/45 handwritten medicines (91%, 72–100%) and 72/76
  overall (95%), still with 0 unsafe outputs. The gate was kept at τ 0.87 on purpose: it is the
  guard against garbled OCR becoming wrong medicines, and the ungated figure is reported only as a
  diagnostic, not as production behaviour.
- **Dosing errors** (right medicine, wrong frequency or duration): 3 of the 51 gated matches (6
  of 72 ungated). Before the per-line grounding fix the same run had 12 gated (17 ungated). The
  fix closes 2026-10-29 claim 5 below: the ±50-character window reaching adjacent Rx lines. The
  ones left are D09, whose OCR reading order puts both drugs' dosing lines after the second drug,
  and a D08 duration written without "days".
- **Precision stays high:** the 2 typed false positives are D06's Levocetirizine, its combination
  product split in two (the benign case scored since E1), not invented drugs.

### Where the handwriting gain comes from (ablation, HW)

Three things changed together: the OCR crops (an OCR fix), the Qwen2-VL-2B re-read (the new model's
vision) and Qwen2-VL-2B extraction (its language side).
`qwen2vl_integration/HANDWRITING_ABLATION.md` adds them one at a time on the 27 clean handwritten
captures (45 slots), using:
- all generation on the F34 by the app;
- the same rotated-crop OCR text and gate for every cell after the first;
- paired document-bootstrap CIs.

It asks two questions:
- does the text the extractor gets contain the drug name, and is it read accurately?
- is the medicine then proposed correctly?

**Reading: how accurately is the handwritten text read?** The table below gives character error
rate (CER) on the 74 handwritten reference lines, `vlm_eval`'s method (`eval_reading.py`).

| Text | Drug names in the text | CER, Rx lines (18) | CER, cursive (16) | CER, all lines | Invented words |
|---|---|---|---|---|---|
| Axis-aligned OCR (2026-10-29) | 14/45 | 52.6% | 47.5% | 31.3% | 8.4% |
| Rotated-box OCR | 34/45 | 15.9% | 12.9% | 12.0% | 7.8% |
| **Rotated OCR + Qwen2-VL re-read** (now) | **42/45** | **10.1%** | **8.9%** | **9.8%** | **4.8%** |

Paired changes, in CER percentage points:

| Change | Rx lines | All lines |
|---|---|---|
| Rotated crops | −36.7 (−54.4 to −15.5) | −19.3 (−27.9 to −9.5) |
| Qwen2-VL re-read | −5.8 (−7.4 to −3.9) | −2.2 (−3.9 to −0.4) |

Block-capital lines, which are mostly not re-read, don't change with the re-read (+0.8, −1.9 to
+3.6).

**Extraction: is the medicine proposed correctly?** (`eval_handwriting.py`)

| Cell | Gated (production) | Ungated | Unsafe, gated / ungated |
|---|---|---|---|
| Gemma, axis-aligned OCR (2026-10-29 production) | 0/45 | 0/45 | 1 / 1 |
| Gemma, rotated OCR | 1/45 | 2/45 | 0 / 2 |
| Qwen2-VL, rotated OCR (new run, `Q_rot_handwritten`) | 12/45 = 27% | 24/45 = 53% | 2 / 5 |
| **Qwen2-VL, rotated OCR + re-read** (now) | **20/45 = 44%** | **41/45 = 91%** | **0 / 0** |

| Change, paired gated Δ (95% CI) | |
|---|---|
| Rotated crops, with Gemma | +2% (0 to +7) |
| **Qwen2-VL extraction instead of Gemma**, same text | **+24% (+5 to +51)** |
| **Qwen2-VL re-read**, same extractor | **+18% (+3 to +39)** |

**What this shows:**
1. **Reading accuracy improved mostly because of the OCR fix, not the model.** Rotated crops cut
   CER on the prescription lines from 53% to 16%: the old axis-aligned crops read sloping
   handwritten lines as blank or noise (Fix 1 below). The model's re-read adds a smaller,
   statistically clear gain on the lines it re-reads (16% → 10%, cursive 13% → 9%) and nearly
   halves invented words (7.8% → 4.8%).
2. **Medicines found improved mostly because of the model.** With the old model the OCR fix bought
   almost nothing: 34 of 45 names were in Gemma's text, and it extracted 2. It named the clinic or
   doctor instead. Qwen2-VL extracted 24 from the same imperfect text (16% CER on the Rx lines),
   and the re-read lifted that to 41 (ungated). Both of the new model's roles add recall with
   paired CIs above zero.
3. **The re-read also makes the proposals cleaner.** Qwen2-VL on rotated OCR alone made 5 unsafe
   proposals (ungated): four garbled spellings of the right drug copied from the OCR text
   ("CetiR121NE", "CAP PANTO PRA2OLE 4OMG", "Tal Metfomin" twice), and the word "Advice" misread
   as "Aduice". With the re-read there are none.
4. **The OCR-confidence gate is now the main limit, by decision.** Of the 25 handwritten slots
   production misses:
   - 21 are readable but on captures the gate rejects;
   - 3 are not in the text;
   - 1 is readable and gated in but not extracted.

On typed sheets OCR was never the limit (28 of 31 drug names were already in the axis-aligned
text, 31/31 with rotated crops; Fix 1 below); the gain there (19% → 100%) is the extraction model. Qwen2-VL-2B's raw output names no clinic, hospital or doctor
on any of the 49 captures, checked before the backstop.

**Limits of the ablation:**
- In-sample, and the CER references are the author's own transcriptions.
- Model and prompt template change together between the Gemma and Qwen2-VL cells.
- Gemma was not run on the re-read text (it had been removed from the app), so the re-read's
  effect is measured with Qwen2-VL only.

### Cost on the F34

| | 2026-10-29 production | 2026-11-03 production |
|---|---|---|
| Time per photo, median (p90) | ~12 s extraction after OCR | **61 s** (87 s): OCR 2.6 s, re-read 42.5 s, extraction 12.1 s |
| Memory while reading a photo | ~545 MB peak RSS | ~1.0–1.35 GB anonymous while re-reading (plus ~0.7 GB of reclaimable mapped projector weights), ~1.2 GB while extracting |
| APK | 1.18 GB | 2.12 GB (model 986 MB + vision projector 710 MB bundled) |
| Low-memory kills while in front | none seen | 3 before the memory fixes, 0 in the 49-capture run after them |

The user is asked to keep AgentOS on screen while a photo is read: with the screen locked the app is
throttled to the background CPU group and each line took 55–217 s instead of 8–13 s
(`M2_RESULTS.md`, "Locked screen").

### Updated status of the 2026-10-29 claims

- **Claim 2 ("on this writer's handwriting, the pipeline extracts nothing, 0/45")** no longer
  describes production: 20/45 gated, 41/45 ungated.
- **Claim 5 (`groundNumericFields` causes most dosing errors)** is fixed (17 → 6 ungated on the
  Milestone 2 run, 16 → 6 on the Milestone 1 run).
- **Claim 6's bottlenecks:** the OCR-crop loss is fixed by rotated crops; Gemma's extraction is
  replaced; the gate remains, by decision. The ablation above measures how each fix contributes:
  - rotated crops did most of the reading-accuracy gain (Rx-line CER 53% → 16%);
  - Qwen2-VL's extraction and re-read did most of the recall gain (+24% and +18% gated).
- **"Rotated crops should become a default" (listed as unsupported):** it is now a default. The
  evidence is still in-sample; the change was made as part of the model switch, not because a
  held-out test supported it.
- **"Qwen is better than Gemma as a model" (unsupported for Qwen3-0.6B):** still not claimed as a
  model-only result. Qwen2-VL-2B is a different model, and its comparison
  (`MODEL_CONSOLIDATION.md`) also changes the prompt template.
- **Unchanged:** no held-out or general performance figure; one writer; source and tier
  confounded.

### Reproduce this update

```
python3 phase_d/qwen2vl_integration/score_m2_hybrid.py phase_d/logs/qwen2vl_integration/M2_hybrid_full_v2.jsonl
python3 phase_d/qwen2vl_integration/compare_production.py
# re-apply the backstop to a logged run (JVM, no phone):
BACKSTOP_REPLAY_IN=<run.jsonl> BACKSTOP_REPLAY_OUT=<out.jsonl> \
  ./gradlew :app:testDebugUnitTest --tests '*BackstopReplayTest*'   # in agentos-android/
```

---

## Final results (2026-10-29)

> **Superseded for production by the 2026-11-03 update above.** This section is the unchanged
> record of the E1–E6 study and of production with Gemma 3 270M.

**Scope decision (Ilan, 2026-10-29).** Fresh handwritten prescriptions from another writer cannot
be captured; held-out validation is **out of scope**. This study is therefore final as it stands:
- one writer (Ilan);
- 15 documents (6 typed, 9 handwritten);
- 49 clean captures.

Every result below is **in-sample**. Nothing here was validated on a held-out document set, and
nothing may be reported as held-out. That matters most for the three prototypes (rotated-box
crops, tolerant name grounding, the Rx-presence gate): they were designed after looking at these
same captures. No production default was changed, and none will be on this evidence.

Status key:
- **HW** = real-hardware-verified (generated on the F34 by the app's own code, via the live flow
  or the replay harness);
- **UT** = unit-tested;
- **OFF** = offline analysis only.

All intervals are document-level cluster bootstrap 95% CIs (B = 10 000). Wilson intervals are in
`logs/frozen_replay/*/SCORES.md`.

### 1. What production does today (HW)

| Measure | Result |
|---|---|
| Recall, 49 clean captures, gated | 6/76 = **8%** (1–16%) |
| Precision | 67% (33–100%) |
| Unsafe outputs | 1 |
| Typed sheets | 19% (7–36%) |
| Handwritten sheets | **0/45** |
| Live session (E2, 45 captures) | 6/72 = 8% (1–17%), matching the replay |

The pipeline is deterministic:
- 52/52 captures identical across 3 repeats;
- replay = live on 32/32 extractions;
- re-OCR = capture-time OCR on 52/52.

### 2. Configurations on the frozen set — build `fdf42e8` (HW, gated)

| Config | Recall | Δ vs production (paired) | Precision | Unsafe |
|---|---|---|---|---|
| C5 production | 8% (1–16%) | — | 67% | 1 |
| C1 Tesseract OCR | 3% (0–6%) | −5% (−14 to +2) | 100% | 0 |
| C4 repetition penalty off | 17% (6–29%) | **+9% (+3 to +16)** | 81% | 1 |
| C6 line-scoped prompt (UT + HW) | 20% (6–37%) | **+12% (+2 to +24)** | 94% | 1 |
| Q5 Qwen3-0.6B (model + template) | 37% (13–62%) | **+29% (+9 to +49)** | 90% | 3 |

Q5 is 90% (77–100%) on typed sheets. It generates in 41.7 s vs 12.2 s (median), with 666 vs 545
MB peak RSS. No configuration recovers more than 1 of 45 handwritten slots with axis-aligned OCR.

### 3. Follow-up prototypes — build `e0e384b` (HW via replay + UT, gated)

| Config | Recall, all 49 | Δ vs production (paired) | Precision | Unsafe | Handwritten |
|---|---|---|---|---|---|
| C5 production | 6/76 = 8% (1–16%) | — | 67% | 1 | 0/45 |
| C7 rotated-box OCR crops | 12/76 = 16% (5–28%) | +8% (+1 to +17) | 86% | 0 | 1/45 |
| C7-T rotated crops + tolerant grounding | 14/76 = **18%** (8–31%) | **+11% (+3 to +21)** | 88% | 0 | 3/45 |
| Q7-T Qwen on rotated crops + tolerant (handwritten only) | — | — | 50% | 7 | 7/45 = 16% (4–36%) |

Rotated-box crops make handwritten drug names readable in the OCR text: **14 → 34 of 45** (poor
tier 1 → 15 of 15). The old axis-aligned crop of a sloping line was read as blank. That defect is
in our PaddleOCR port, not in the model. The tolerant level changed nothing on typed sheets and
removed nothing the production backstop kept. Every gain it made is on the D12 and D14 captures
that motivated it.

### 4. Claims the data supports

1. **Production is low-recall but rarely unsafe.** 8% recall, 1 unsafe output in 49 captures.
   The backstop removed no correct medication in any configuration, and cut unsafe outputs from
   45 (no backstop) to 1.
2. **On this writer's handwriting, the pipeline extracts nothing (0/45).** The first loss is OCR
   cropping: 30 slots are gate-rejected and 13 never appear in the OCR text.
3. **"Better OCR lowered recall" (the earlier Tesseract 46% vs PaddleOCR 25%) is not supported.**
   The earlier intervals overlap. On identical photos the difference is −5% (−14 to +2), in the
   opposite direction. The capture-method confound is the better explanation.
4. **Three changes each raise recall on this set, with paired CIs above zero:**
   - turning the repetition penalty off: +9%;
   - a line-scoped prompt: +12%;
   - Qwen3-0.6B: +29%, at 3.4× latency, with model and template confounded.
5. **`groundNumericFields` causes most dosing errors on correctly named medications** (7 of 8
   across C4, C6 and Q5). Its ±50-character window reaches adjacent Rx lines; D08's live 60-day
   card is the same mechanism.
6. **Rotated-box crops are a large OCR-level gain on handwriting** (14 → 34 of 45 names readable).
   End-to-end handwriting stays near zero. The bottleneck moves to:
   - the gate, which rejects 17 readable slots at 0.85–0.87;
   - Gemma's extraction, which names the clinic or doctor instead (14 slots);
   - exact-substring name grounding (2 slots).

### 5. Claims the data does not support

- **Any held-out or general performance figure.** One writer and 15 documents; source and tier
  are fully confounded (typed = clear, handwritten = average/poor).
- **That rotated crops, tolerant grounding, line scope or the Rx-presence gate should become
  defaults.** Each was evaluated in-sample, and the last three were motivated by these captures.
- **That Qwen is better than Gemma as a model.** Template and model differ. On handwriting Qwen
  is not significantly better (+4%, −5 to +17) and adds unsafe outputs (6 vs 0 gated).
- **Any causal account of why the repetition penalty hurts recall.** Priming the penalty with the
  prompt (which contains the drug names) is a hypothesis, not tested.

### 6. Final status of each change

| Change | Where | Default | Status |
|---|---|---|---|
| Replay harness (`FrozenReplayReceiver`) | debug source set | n/a | HW |
| `ExtractionConfig` (model, penalty, line scope) | `PrescriptionParser.kt` | production values | UT + HW (replay) |
| `selectRxLines` (line-scoped prompt) | `PrescriptionParser.kt` | off | UT + HW (replay); not live-verified |
| `PaddleOcrEngine(orientedBoxes)` | `PaddleOcrEngine.kt` | off | UT + HW (replay); not live-verified |
| `BackstopLevel.FULL_TOLERANT` | `PrescriptionParser.kt` | not used by `parse()` | UT + HW (replay) |
| Per-Rx-line gate (E5) | — | not implemented | OFF |
| `groundNumericFields` adjacent-line fix | — | not implemented | open; documented by a unit test |

**Not done:**
- held-out validation (out of scope, above);
- Source B (prepared as B′ renders, not captured, by Ilan's choice);
- any live-camera run with the new flags on;
- gate recalibration for rotated crops;
- a drug-name lexicon.

**Reproducibility:**
- Scores, logs and the text parts of the frozen set are in git (merged to `main` in `6ad9fdf`).
  Every text-input replay and all scoring can be rerun from the repo.
- The capture photos (about 820 MB) are kept locally and are git-ignored. Without them the
  photo-input replays cannot be rerun: Tesseract, rotated crops and re-OCR.

---

## What changed from the earlier runs (the three weaknesses)

1. **Capture-method confound.** Every capture went through the real camera flow on the same
   phone, in one session, on a plain surface. Each configuration is then compared on the **same
   frozen OCR text or JPEG**, so OCR noise is held constant across configurations. Three D01
   captures were taken on a cluttered desk; they are kept but excluded as `cluttered_background`.
2. **Labels in frame.** No sheet carries a tier, ID or "PHONE BAIT" text. The render script's
   whole-word guard checks this.
3. **Single capture.** There are 3 captures per document (7 for D02), giving 49 clean captures of
   15 documents. Every interval is a document-level cluster bootstrap (B = 10 000, seed 20261029).
   Wilson intervals are shown alongside but treat captures as independent, so they are too narrow.

**Test set** (`frozen/source_manifest.csv`):
- Source A: typed print, D01–D06, tier *clear*, 22 captures.
- Source C: Ilan's own handwriting, D07–D15. D07–D12 are tier *average* (18 captures); D13–D15
  are tier *poor* (9 captures).

Source and tier are **fully confounded**: every typed sheet is clear and every handwritten sheet
is average or poor. "Per source" and "per tier" are therefore the same split. Source B (AI
renders) was prepared as B′ but not captured, by Ilan's choice on 2026-10-29. It appears in no
table here.

---

## Preconditions (E1) — all hold

| Check | Result |
|---|---|
| Determinism: C5 replayed 3× on all 52 captures | **52/52** byte-identical raw output on every repeat |
| Live (`f1f56f0`) = replay (`fdf42e8`) | **32/32** unambiguously attributed live extractions are byte-identical |
| D06 attribution (live extractions overlapped) | Resolved. c1 and c2 → Montelukast + Levocetirizine; c3 → "Sunrises Family Clinic" (dropped by the backstop) |
| PaddleOCR re-run on the frozen JPEG | **52/52** texts identical to the capture-time text |

Because of these checks, the replay numbers can be read as "what production would have done on
these photos". A single run per configuration is sufficient: the repeats carry no sampling
variance.

---

## E2 — live production behaviour (`f1f56f0`)

Live outcomes over all 52 captures:

| Outcome | Captures |
|---|---|
| Extracted | 32 |
| Rejected by the OCR gate | 13 |
| Lost to the category auto-mute (D02) | 4 |
| Cluttered background (excluded) | 3 |

Scored on the 45 clean, non-muted captures:

| Subset | Captures | Gate pass | Recall (95% CI) | Precision (95% CI) | Unsafe | Dosing errors |
|---|---|---|---|---|---|---|
| All | 45 | 71% (49–91%) | 6/72 = **8%** (1–17%) | 67% (33–100%) | 1 | 0 |
| A typed, clear | 18 | 100% | 6/27 = **22%** (7–41%) | 75% (54–100%) | 0 | 0 |
| C hand, average | 18 | 44% (11–78%) | 0/30 = **0%** | 0% | 1 | 0 |
| C hand, poor | 9 | 67% | 0/15 = **0%** | n/a (nothing proposed) | 0 | 0 |

The one unsafe card was "TAB ACEC2OFENAC" on D08 c3: a garbled drug name, wrong frequency, and a
60-day duration taken from the neighbouring Shelcal line by `groundNumericFields`.

---

## E1 / E3 / E4 — configurations on the frozen set (`fdf42e8`, 49 clean captures, gated)

Final output means the SUGGEST-card list after the backstop, including numeric grounding.

| Config | Recall (doc-boot 95% CI) | Precision (95% CI) | F1 (95% CI) | Unsafe | Dosing errors |
|---|---|---|---|---|---|
| C1 Tesseract + full backstop (τ 0.55) | 2/76 = **3%** (0–6%) | 100% (100–100%) | 0.05 (0.02–0.12) | 0 | 0 |
| C2 Paddle, no backstop, no gate | 6/76 = **8%** (1–16%) | 11% (2–22%) | 0.09 | **45** | 2 |
| C3 Paddle + stoplist only | 6/76 = **8%** (1–16%) | 18% (4–33%) | 0.11 | 25 | 2 |
| C4 full backstop, rep. penalty OFF | 13/76 = **17%** (6–29%) | 81% (60–100%) | 0.28 (0.12–0.43) | 1 | 1 |
| **C5 production** | 6/76 = **8%** (1–16%) | 67% (33–100%) | 0.14 (0.03–0.26) | 1 | 0 |
| C6 C5 + line-scoped extraction | 15/76 = **20%** (6–37%) | 94% (80–100%) | 0.33 (0.12–0.53) | 1 | 2 |
| Q5 C5 with Qwen3-0.6B | 28/76 = **37%** (13–62%) | 90% (70–100%) | 0.52 (0.22–0.75) | 3 | 5 |

Paired recall differences vs C5, on the same captures, with document-bootstrap 95% CIs:

| Comparison | Δ recall (95% CI) |
|---|---|
| C1 − C5 | −5% (−14 to +2) |
| C2 − C5 | 0 |
| C3 − C5 | 0 |
| C4 − C5 | **+9%** (+3 to +16) |
| C6 − C5 | **+12%** (+2 to +24) |
| Q5 − C5 | **+29%** (+9 to +49) |

C2 and C3 have the same recall as C5 because the backstop never removed a correct medication
(see the taxonomy). The ungated table, the per-tier tables and the Wilson intervals are in
`logs/frozen_replay/SCORES.md`.

### Per source / tier (gated recall)

| Config | A typed, clear (31 meds over 22 captures) | C hand, average (30) | C hand, poor (15) |
|---|---|---|---|
| C1 | 6% (0–13%) | 0% | 0% |
| C4 | 39% (26–50%) | 3% (0–10%) | 0% |
| C5 | 19% (7–36%) | 0% | 0% |
| C6 | 45% (21–75%) | 3% (0–12%) | 0% |
| Q5 | **90%** (77–100%) | 0% | 0% |

On handwriting, no configuration recovers more than 1 of 45 medication slots. The tested
variables (OCR engine, backstop, sampler, prompt scope, model) make no measurable difference
there.

### Does "better OCR lowered recall" hold?

**No.** The earlier result was Tesseract 46% (11/24) vs PaddleOCR 25% (6/24). It came from
different capture runs, and its CIs overlapped (E6 below). Here both engines see the same frozen
photos:
- Tesseract with the full backstop recalls 3%.
- PaddleOCR recalls 8%.
- The paired difference is −5% (−14 to +2): inconclusive, and in the opposite direction.

Tesseract's own gate (τ 0.55) rejects 44 of the 76 medication slots. Ungated, Tesseract still
recalls only 3%. The earlier claim is best explained by the capture-method confound, not by OCR
quality.

---

## Failure taxonomy (gated; `TAXONOMY.md`)

Each missed medication is assigned to the first stage that lost it.

| Config | Missed | Gate rejected | Name not in OCR text | Backstop dropped a correct med | Model emitted form word ("Cap.") | Model emitted header/clinic/advice text | Model emitted nothing |
|---|---|---|---|---|---|---|---|
| C5 | 70 | 30 | 16 | **0** | 6 | 18 | 0 |
| C4 | 63 | 30 | 16 | 0 | 0 | 17 | 0 |
| C6 | 61 | 30 | 15 | 0 | 10 | 6 | 0 |
| Q5 | 48 | 30 | 15 | 0 | 0 | 2 | 1 |
| C1 | 74 | 44 | 0 | 0 | 2 | 28 | 0 |

How the losses split:
- **Handwriting (source C): 45 slots under C5.** 30 were lost at the gate and 13 to OCR (the Rx
  line was never recognised, e.g. D07, D10, D13, D14). Only 2 reached the model in readable form.
  The model and backstop are not the bottleneck on handwriting; OCR is.
- **Typed sheets (source A): 25 C5 misses.** 22 are model-side: 16 header/clinic/advice text and
  6 "Cap."/"Tab." form words. 3 are OCR-side (D03 c1, D06 c3).
- **The backstop is precise.** Across every configuration it removed no correct medication.

**Numeric grounding cuts both ways** (counted in fields changed: timesPerDay/durationDays):

| Config | Fields grounding fixed | Fields grounding broke |
|---|---|---|
| C5 | 2 | 0 |
| C6 | 10 | 1 |
| Q5 | 5 | 5 |

Every Q5 dosing error was **introduced** by `groundNumericFields`, not by Qwen:
- D01 Atorvastatin 1→2/day: the ±50-character window reaches the Metformin BD line.
- D03 Cetirizine 5→3 days: the window reaches the Azithromycin line.

This is the same mechanism as the live D08 60-day error. The window is not scoped to one Rx line.

---

## E3 — line-scoped extraction (C6)

`PrescriptionParser.selectRxLines` sends the model only the lines carrying Rx evidence, plus or
minus one line. Unit tests in `PrescriptionParserTest.kt` use verbatim OCR from D04, D05, D07, D08
and D13 (196 tests, 0 failures).

- **Result:** recall 8% → 20% (Δ +12%, +2 to +24); precision 67% → 94%. This is
  real-hardware-verified on the frozen set.
- **Where C6 does worse than C5:**
  - **D02** (1 → 0 matched). With the clinic header removed, the model outputs the form word
    "Cap." on all 7 captures. The backstop correctly drops it, so nothing is proposed. C5 got
    Pantoprazole once, on c7.
  - **D03 c1:** a new unsafe output, "Tab.Aiti)". The backstop kept it because it sits on an Rx
    line with a dose; its duration 5 → 7 came from grounding.
  - **D01 c5:** Atorvastatin frequency broken by grounding (1 → 2).
  - **D12 c2:** Naproxen duration wrong.
- **Where it does better:** D01, D03, D04, D05 (0 → 3), D06, D12. It also removes the D08 unsafe
  "ACEC2OFENAC" card.
- **Caveat:** the unit-test fixtures come from this same test set. The extractor's rule (the Rx
  evidence regex already in production) was not tuned on these results, but this is not a held-out
  evaluation.

**Status:** behind `ExtractionConfig(lineScoped = true)`, default off. It is unit-tested and
real-hardware-verified via the replay. It has **not** been verified in the live camera flow.

---

## E4 — Qwen3-0.6B (Q5)

| | Gemma 3 270M (C5) | Qwen3-0.6B Q4_K_M (Q5) |
|---|---|---|
| Model file | 292 MB | 484 MB |
| Median load | 0.73 s | 0.63 s |
| Median generate | **12.2 s** (p90 14.6 s) | **41.7 s** (p90 47.3 s, max 59.6 s) |
| Peak process RSS (median / max) | 545 / 626 MB | 666 / 669 MB |
| RSS growth per call (median) | 272 MB | 456 MB |
| Gated recall | 8% (1–16%) | **37%** (13–62%) |
| Typed (A) recall | 19% | **90%** (77–100%) |
| Handwritten (C) recall | 0% | 0% |
| Precision | 67% | 90% (70–100%) |
| Unsafe outputs | 1 | 3: "Advicet" D05 c2, "Kemag" D07 c2, "Aduice" D12 c2 |
| Dosing errors | 0 | 5 (all introduced by numeric grounding) |

**Confounds — not a clean model comparison.** Qwen ran with its own chat template: a system turn
holding the same instructions and examples, plus `/no_think`. Gemma ran with its production
template. The difference is model **plus** template. The grammar, backstop and repetition penalty
were identical. The 3.4× latency is the cost: 40–60 s per prescription on the F34.

**Status:** behind `ExtractionConfig(model = QWEN3_0_6B)`, default Gemma. Real-hardware-verified
via the replay only.

---

## Repetition penalty (C4 vs C5)

With the Phase 5 penalty off:
- Recall is **higher**: +9% (+3 to +16).
- Typed-sheet recall goes 19% → 39%.
- Regurgitation returns: "ZolvaX" appears in 7 raw outputs. The backstop's placeholder list drops
  every one, so no unsafe output increases (1 vs 1).

The penalty (strength 1.3, never swept) suppresses regurgitation. It also costs real drug
extractions, because the penalty is primed with the whole prompt, which includes the OCR text and
therefore the drug names. Generation is faster with the penalty on: median 12.2 s vs 14.1 s
without it.

**Not acted on.** Turning the penalty off is not a production change this report makes. It would
be tuning on this test set.

---

## E5 — per-Rx-line gate (offline, 49 clean captures: 27 adequate / 22 inadequate)

| Gate | Coverage | Selective risk | FRR |
|---|---|---|---|
| DOC τ 0.87 (production, fixed) | 0.73 | 0.42 | 0.22 |
| RX presence check only (≥1 Rx line, no threshold) | 0.69 | 0.21 | 0.00 |
| LODO-tuned DOC (held-out; picks 0.91) | 0.41 (0.16–0.65) | 0.00 | 0.26 (0.00–0.62) |
| LODO-tuned RX (held-out) | 0.61 (0.36–0.83) | 0.20 (0.08–0.39) | 0.11 (0.00–0.38) |

Paired comparison, presence check minus DOC τ 0.87:
- Δ selective risk −0.21 (−0.42 to −0.00).
- Δ FRR −0.22 (−0.53 to +0.00).

The D14-style case is 15 captures with no Rx line detected at all; 11 of them pass τ 0.87.

**Decision: not implemented.** The presence check is parameter-free and better on both axes in
this sample. However, both CIs touch zero, the sample is 15 documents from one writer, and the
held-out tuned gates trade off differently rather than one dominating. It needs a held-out set
before it changes production. This analysis is offline only (not verified in the app).

---

## E6 — intervals for the earlier published runs

| Run | Recall | Precision |
|---|---|---|
| Tesseract (2026-09-24) | 46% (Wilson 28–65%) | 69% (44–86%) |
| PaddleOCR full run | 25% (Wilson 12–45%; doc-boot 5–50%) | 60% (31–83%) |
| Final Phase D run | 21% (Wilson 9–40%; doc-boot 7–40%) | 83% (W 44–97%; doc-boot 60–100%) |

The earlier "better OCR lowered recall" difference was never statistically supported: the
intervals overlap widely.

---

## What held up and what did not

**Held up**
- The pipeline is deterministic, and replay equals live. This was verified, not assumed.
- The backstop is precise. It removed 0 correct medications in any configuration and cut unsafe
  outputs from 45 (C2) to 1 (C5).
- OCR, not the model, is the ceiling on handwriting. 43 of 45 handwritten medication slots never
  reach the model in readable form.

**Did not hold up**
- "Better OCR lowered recall" — not supported, and it reverses on the frozen set.
- The repetition penalty helping overall. It fixed regurgitation, but it costs recall that the
  backstop alone would have protected.
- `groundNumericFields` as purely corrective. It introduced 7 of the 8 dosing errors on matched
  medications across C4, C6 and Q5. It also produced the live D08 60-day card.

**Not claimed**
- Why Qwen does better (model vs template is not separated).
- Any handwriting result beyond "0 of 45 at this OCR quality".

---

## Fix 1 — PaddleOCR rotated-box crops (C7, build `099e403`)

**What changed.** `PaddleOcrEngine` cropped each detected line with an axis-aligned rectangle and
padded it by (box area × 1.5 / perimeter). On a sloping handwritten line that rectangle is mostly
empty, so the crop became several times taller than the text. D14's Rx line became a 120 px crop
of a 50 px line plus the "Rx" heading. The recogniser read it as blank and the line was dropped.

`extractOrientedTextBoxes` and `recognizeOriented` port PaddleOCR's own method: a rotated
rectangle, its score, unclip on the rotated box, and a perspective crop. It is enabled only by
`PaddleOcrEngine(orientedBoxes = true)`; production is unchanged.

Testing:
- **Unit-tested:** 6 new tests, including a synthetic sloping line; 202/202 pass.
- **Real-hardware-verified via replay:** C5 and C7 both ran on `099e403`. Flag-off re-OCR on this
  build matches the capture-time text on 49/49 captures.
- **Not verified:** the live camera flow with the flag on.

**OCR effect** (drug names recoverable from the OCR text, 49 clean captures; `logs/frozen_replay/oriented/OCR.md`):

| Subset | Axis-aligned | Rotated | Gate pass at τ 0.87, axis → rotated |
|---|---|---|---|
| A typed | 28/31 | 31/31 | 22 → 22 of 22 |
| C hand, average | 13/30 | 19/30 | 8 → 13 of 18 |
| C hand, poor | 1/15 | **15/15** | 6 → 5 of 9 |
| C hand, all | 14/45 | **34/45** (Δ doc-boot 0–77%) | 14 → 18 of 27 |

Captures that got worse:
- D09 c1 and c2 lose Pantoprazole (2 slots).
- D10 c2 and D14 c2 drop below the gate.

**End-to-end** (gated, same build):

| | C5 axis-aligned | C7 rotated |
|---|---|---|
| Recall | 6/76 = 8% (1–16%) | 12/76 = **16%** (5–28%) |
| Paired Δ recall | — | **+8%** (+1 to +17) |
| Precision | 67% | 86% (64–100%) |
| Unsafe outputs | 1 | 0 |
| Dosing errors | 0 | 1 |
| Typed recall | 19% | 35% (20–50%) |
| Handwritten recall | 0/45 | 1/45 |

OCR time is 2.06 s vs 1.84 s per photo (median).

**The handwriting bottleneck moved downstream.** Of the 45 handwritten slots under C7:

| Where the slot ends up | Slots |
|---|---|
| Not in the OCR text | 11 |
| Readable, but the gate rejects the capture | 17 (D11, D15 and others at conf 0.85–0.87) |
| Readable and passes the gate, but Gemma names something else | 14 (clinic name, doctor name, "Korla", "ZolvaX") |
| Gemma correct, but the backstop drops it | 2 |
| Matched | 1 |

The two backstop drops are on D14. Gemma wrote "Nitrofurantoin" where the OCR text says
"Nitrofurantonin", so the backstop's exact-substring grounding rejected a correctly spelled
name.

Fixing OCR exposes three next limits: the gate threshold (calibrated on axis-aligned OCR), Gemma
270M's extraction, and exact-substring grounding.

### Qwen3-0.6B on the rotated-crop OCR text (handwritten captures, build `099e403`)

Qwen (config Q5) was run on C7's OCR text for the 27 handwritten captures. The inputs were pushed
as `<id>_rot.ocr.txt`, and runs are gated on C7's confidence. Scored in
`logs/frozen_replay/oriented/QWEN.md`; real-hardware-verified via replay.

| Handwritten, 45 slots | Gemma 3 270M | Qwen3-0.6B |
|---|---|---|
| Gated recall | 1/45 = 2% (0–7%) | 3/45 = 7% (0–18%) |
| Paired Δ recall (gated) | — | **+4% (−5 to +17)**, not significant |
| Gated precision | 100% (1 output) | 33% (0–90%) |
| Unsafe outputs (gated) | 0 | **6** (signature "Kemar"/"klemar", "Aduice", garbled "TaB CETIR121NE") |
| Ungated recall | 2/45 | 4/45 |
| Raw model output, before backstop, fuzzy-matched | 4/45 | **11/45** |
| Median generate time | ~12 s | 39.9 s (max 69.3 s) |

Qwen finds the drug more often than Gemma: "Naproxin", "Azithaomycin", "CapNitrofuratonin",
"TaB CETIR12INE". But it copies the OCR's misspellings, or fuses them with the dosage form. The
backstop's exact-substring grounding then drops 7 of its 11 near-correct names. Meanwhile, the
signature, the advice line and garbled names pass, because they sit on lines with Rx evidence.

On this data, swapping the model does not fix handwriting: recall is not significantly better and
unsafe outputs rise. The next lever is name grounding, not the model:
- tolerant matching against the OCR text (edit distance), instead of exact substring;
- or matching against a drug-name lexicon.

Either must be evaluated on held-out sheets, because it was motivated by these.

### Tolerant name grounding prototype (`BackstopLevel.FULL_TOLERANT`, build `e0e384b`)

The prototype is FULL with two changes to locating a name in the OCR text:
- a leading "Tab"/"Cap" is stripped;
- a name that is not an exact substring may match the nearest OCR word within a length-scaled
  edit distance (exact for names of 4 characters or fewer, 1 edit for 5–7, 2 for 8 or more).

The other FULL checks are kept, and numbers are grounded at the matched position.
- **Unit-tested:** 7 new tests from verbatim replay text; 209/209 pass.
- **Real-hardware-verified via replay.** Both levels are scored from the same generation. Raw
  outputs are identical to build `099e403` on 131/131 generations.

Gated results (`logs/frozen_replay/tolerant/SCORES.md`):

| | FULL | FULL_TOLERANT | Paired Δ recall |
|---|---|---|---|
| Typed, old or new OCR | unchanged | unchanged | 0 |
| All 49, rotated OCR, Gemma | 12/76 = 16% | 14/76 = **18%** (8–31%) | +3% (0 to +9) |
| Handwritten, rotated OCR, Gemma | 1/45 | 3/45 | +4% (0 to +17) |
| Handwritten, rotated OCR, Qwen | 3/45, 6 unsafe | 7/45 = **16%** (4–36%), 7 unsafe | +9% (0 to +27) |

Production (C5) vs rotated OCR + Gemma + tolerant (C7-T), all 49 gated: Δ recall
**+11% (+3 to +21)**. Unsafe outputs go from 1 to 0.

What the tolerant level changed:
- **Every gain is a motivating case.** The added matches are D14 Nitrofurantoin (Gemma, 2
  captures) and D12 Naproxen plus D14 Nitrofurantoin (Qwen, 4 captures). These are the exact
  cases that motivated the prototype, so this is **in-sample evidence only** and needs held-out
  sheets.
- **It removed nothing FULL kept.**
- **It added one unsafe output:** Qwen's garbled "CETI R121 NE" (D10 c1).
- **Gaps that remain:** Qwen's signature and advice-line outputs still pass. Without a drug
  lexicon, Qwen stays at about 50% precision on handwriting.

---

## Caveats

- **Writer and sheets.** One writer and 15 documents. The handwritten sheets mix a printed header
  template with handwriting. Ilan's header slips on some sheets were kept as-is, as instructed.
- **Ground-truth issues.**
  - D11 writes Metformin "0-0-1 (BD)", which is self-contradictory, so its frequency is not
    scored.
  - D10 carries a phone number.
  - D01–D06 were printed in Ilan's own layout (border, bold header), not the generated PDF.
- **Excluded captures.**
  - The 3 cluttered D01 captures are excluded.
  - 4 live D02 captures were muted (the harness reset the mute via a debug broadcast). They are
    replayed in E1 and excluded from E2.
  - D06's 3 live outputs were attribution-ambiguous until replay resolved them.
- **Adequacy (E5) is name-only.** It ignores dose and frequency legibility.
- **Tesseract gate.** C1 uses Tesseract's historical gate τ 0.55, not recalibrated.
- **Not run.** Source B / B′ was not captured; a camera-free B′ replay is possible but not done.

## Reproduce

```
python3 replay_checks.py      # determinism, live = replay, D06, re-OCR  -> logs/frozen_replay/CHECKS.md
python3 score_frozen.py       # E1/E3/E4 tables, per tier, paired, cost  -> logs/frozen_replay/SCORES.md
python3 failure_taxonomy.py   #                                        -> logs/frozen_replay/TAXONOMY.md
python3 e2_live.py            #                                        -> logs/frozen_replay/E2_LIVE.md
python3 e5_rx_gate.py         #                                        -> logs/frozen_replay/e5/E5.md
```

On-device replay, debug build only:

```
adb shell am broadcast -p com.agentos.app -a com.agentos.app.debug.FROZEN_REPLAY \
    --es run C5_x3 --es config C5 --ei repeats 3
```

The frozen inputs are pushed to `files/frozen_replay/in/`; results land in
`files/frozen_replay/out/<run>.jsonl`.
