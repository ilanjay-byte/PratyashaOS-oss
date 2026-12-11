# Qwen2-VL-2B as the extraction model (replacing Gemma 3 270M)

Date 2026-10-30. This follows `F34_FEASIBILITY.md`: with Qwen2-VL's reading, the hybrid text holds 41
of 45 handwritten drug names, yet Gemma 3 270M still extracted 0. So: does Qwen2-VL-2B, already
loaded for the reading, do the extraction better?

**Setup.**
- **Same instructions as Gemma:** the app's `SYSTEM_PROMPT` (read verbatim from
  `PrescriptionParser.kt`) with its few-shot examples, the app's `prescription.gbnf` grammar, greedy
  decoding, 256 tokens.
- **Confounds:** Qwen2-VL gets the prompt as a system turn and runs with no repetition penalty.
- **Judged by the app itself:** the outputs were run on the F34 through `FrozenReplayReceiver`'s new
  `BACKSTOP_ONLY` config (build `9683e22`). That is the app's own parse, truncation repair and
  backstop.
- **Gemma arms:** run on the same texts through the app (config C5).
- **Gate:** PP-OCRv5 document confidence ≥ 0.87 for every arm, or no gate.
- **Status:** the extraction was generated on the desktop; F34 extraction timing is not yet measured.
  In-sample, one writer.
- **Data and scoring:** `logs/vlm_eval/extract/` (`EXTRACT.md` has the full tables); scripts
  `extract_qwen2vl.py` and `score_extract.py`.

**Designs.**
- **X1:** Qwen2-VL reads the text. Handwritten sheets use the hybrid text (PP-OCRv5 plus Qwen2-VL
  re-reading the Rx lines on the F34, 64 px); typed sheets use the PP-OCRv5 text.
- **X2:** Qwen2-VL reads the Rx-line crops as images. Handwritten only.

## Results (final cards after the app's FULL_TOLERANT backstop)

| | Gemma 3 270M (today's extractor) | **Qwen2-VL X1** | Qwen2-VL X2 |
|---|---|---|---|
| Handwritten, gated | 0/45 | **19/45 (42%)**, Δ +42% (+17 to +77) | 19/45 |
| Handwritten, ungated | 2/45 (4%) | **38/45 (84%, 67–96%)** | 33/45 (73%) |
| Typed, gated | 10/31 (32%) | **31/31 (100%)**, Δ +68% (+41 to +89) | — |
| Precision (with duplicate filter) | 77–100% | 100% handwritten, 91% typed (benign combo split) | 100% |
| Unsafe cards in the final output | 0 | **0** | 0 |
| Wrong frequency or duration on a correct card | 0 of 10 | **6 of 31 typed; 11 of 38 handwritten (ungated)** | 10 of 33 |
| Desktop generation time | — | 11 s handwritten, 16 s typed | 15 s |

**Dangerous substitutions in the raw output, all removed by the backstop** (none of these names is in
the text):
- X1: `Avastin` (a cancer drug) for "AVAS".
- X2: `Norvasc`, `Pantothenic acid` for Pantoprazole, and the few-shot placeholder `ZolvaX`.

Reading from text (X1) is safer than reading the images (X2), and the backstop is essential either
way.

**Repetition loop.** In 5 of 49 captures, X1 repeated the same real medication until the token limit
(D02 Pantoprazole ×7, D05 Paracetamol ×7). These are duplicates, not fabrications. A duplicate-name
filter removes them (used in the precision row above); a repetition penalty would too.

**Dosing errors are the remaining safety problem.** Of the 11 handwritten ones:
- **7 are introduced by `groundNumericFields`**: the model's numbers were right and the backstop's
  ±50-character window took them from the neighbouring Rx line. For example, D09 Pantoprazole took
  Amoxicillin's 1-1-1 × 7 days; D15 Amlodipine took Metformin's BD. This is the known open bug
  (Phase 6).
- **4 are the model's own**, a missed BD → 2/day.

**The gate costs half the handwritten gain** (42% gated vs 84% ungated). It is calibrated on today's
OCR confidence and rejects photos Qwen2-VL reads correctly.

## Verdict

Qwen2-VL-2B as reader and extractor is the first configuration in this study that works on both
typed and handwritten prescriptions:
- 100% typed;
- 84% handwritten with the gate off;
- no unsafe card after the backstop.

It is still in-sample (one writer). It is not ready to replace the production path. Needed, in order:
1. **Fix `groundNumericFields`** so it reads numbers only from the matched Rx line. It causes most
   dosing errors with either model. This needs no held-out data.
2. **Add a duplicate-name filter** (or a repetition penalty) for Qwen2-VL's output.
3. **Measure the extraction step on the F34.** The reading step is ~24 s per photo; extraction is
   estimated at another 30–60 s, which is unmeasured.
4. **Decide a gate for this pipeline.** The current one blocks half the gain, and tuning one on these
   sheets would be in-sample.
5. **Then the in-app integration, behind a flag:** llama.cpp `mtmd` vendored in, dotprod/fp16 flags,
   load/unload around the 2.4 GB peak, a foreground service, and the 1.7 GB model download.
