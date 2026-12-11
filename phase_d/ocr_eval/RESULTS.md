# OCR model experiment — larger recognizers (option 2) and hardware acceleration (option 3)

**Question.** Can a stronger recognizer, or the F34's acceleration hardware, read handwriting
better (cursive especially) than the current pipeline? The current pipeline is the PP-OCRv5
mobile detector and recognizer, with Fix 1's rotated-box crops.

**Scope.** The question is general handwriting (future notes-taking and interpretation), not only
drug names. So besides drug-name recovery this measures character error rate (CER) on every
handwritten line.

**Status of every number below.** In-sample: one writer, 9 handwritten and 6 typed documents, 49
clean captures. The reference transcriptions (`handwritten_reference.tsv`, 79 lines tagged print /
mixed / cursive) were made for this experiment from one photo per document. Held-out data is out
of scope (2026-10-29 decision).

Builds:
- `1a5ea9b` to `3927420` on branch `ocr-model-experiment`.
- Every knob is debug-replay only; production defaults are unchanged.
- Phone runs used build `3927420`. Desktop runs used the same models through ONNX Runtime 1.23.2
  on x86.

## Option 2 — recognizers on identical crops

The detector and crops are fixed; only the recognizer changes.

| ID | Recognizer | Size | License |
|---|---|---|---|
| R0 | PP-OCRv5 mobile (current) | 16.5 MB | Apache-2.0 |
| R1 | en_PP-OCRv5 mobile (English-only) | 7.8 MB | Apache-2.0 |
| R2 | PP-OCRv5 server | 84.5 MB | Apache-2.0 |
| R3 / R3q | TrOCR-small-handwritten, fp32 / int8 | 246 / 63 MB | MIT |
| R4q | TrOCR-base-handwritten, int8 | 337 MB | MIT |

R0|R1 runs both mobile recognizers on every line and keeps the more confident reading.

### Real-hardware results (F34, CPU)

Times are from a freshly restarted app process. The output text was identical to the accuracy runs
on 52/52 captures. Doc-bootstrap 95% CIs; Δ is paired against R0.

| Config | Drug names, handwritten | Cursive sheets D13–D15 | CER print | CER cursive | CER all handwritten | Median OCR time / photo |
|---|---|---|---|---|---|---|
| R0 current | 34/45 | 15/15 | 7% | 13% | 12% | **2.25 s** (p90 2.8) |
| R1 English | 30/45 (Δ −9%, −29 to +12) | 11/15 | **2%** | 13% | 9% | 2.0 s |
| **R0\|R1** | **36/45** (Δ +4%, 0 to +14) | 15/15 | 4% | 12% | 10% | ~3.7 s (est.: det 0.5 + both recognizers) |
| R2 server | 30/45 (Δ −9%, −27 to 0) | 11/15 | 5% | 18% | 12% | 6.9 s (p90 9.1) |

All variants recover 31/31 drug names on typed sheets.

### Desktop-only results

| Config | Drug names, handwritten | CER all handwritten | Notes |
|---|---|---|---|
| R3 TrOCR-small fp32 | 2/45 | 59% | Invents fluent text ("patient families . Scientists", "Juggys 1982") |
| R3q TrOCR-small int8 | 1/45 | 64% | Same |
| R4q TrOCR-base int8 | 5/45 | 47% | 15 s per photo even on the desktop |

The desktop R0, R1, R0|R1 and R2 results agree with the phone's within a few names
(`logs/ocr_eval/SCORES.md`).

### What this shows

- **Cursive is at the PaddleOCR family's ceiling.** All three PaddleOCR recognizers sit at 12–18%
  CER on cursive lines, and none beats the current mobile model there. The server model is 3× slower
  and *worse* on cursive. A bigger CTC recognizer is not the lever.
- **TrOCR is unusable here, and unsafe.** It writes plausible English that is not on the page.
  That failure is worse than misreading, both for prescriptions and for notes.
- **The English mobile model is much better on block-capital handwriting** (CER 7% → 2%), which
  matters for notes-taking. It is worse on cursive drug names.
- **R0|R1 combines the strengths.** It is best on drug names (36/45) and keeps R0's cursive reading.
  It costs about +1.5 s per photo, and it changes document confidence (gate pass 40 → 46 of 49), so
  the τ 0.87 gate would need recalibrating.

## Option 3 — hardware acceleration on the F34

Setup: Exynos 1280, ONNX Runtime 1.22.0, capture D14 c1. Details in
`logs/ocr_eval/accel/NOTES.md`.

| Accelerator | Models | Result |
|---|---|---|
| CPU (current) | as shipped | 2.0–2.25 s, correct |
| NNAPI (AI chip / GPU) | as shipped | 0 of 280 detector and 0 of 346 recognizer operations accepted, because input sizes vary; runs on CPU, no change |
| NNAPI fp32 / fp16 | fixed input sizes | 244/280 and 299/346 operations accepted, split into 31–34 pieces. Detection **2.5× slower**, output **wrong** (no text found). Both models on NNAPI: one **process crash**; fp16 took 16.5 s with no text |
| XNNPACK (optimized CPU) | as shipped, two thread setups | **SIGSEGV crash** inside libonnxruntime.so |
| XNNPACK | fixed input sizes | Works, same text, but **3.2 s vs 2.0 s**: padding every line to 960 px costs more than XNNPACK saves |

The language models (Gemma, Qwen) run through llama.cpp, which has no NNAPI backend. Its GPU
backend (Vulkan) was blocked earlier on a build dependency that needs sudo, and Mali GPUs are
reported to run it poorly.

**On this phone, plain CPU is the fastest correct option for every model in the pipeline.**

## Recommendation

1. **Option 3: stop.** On the F34 the AI chip either does not take these models or computes them
   wrongly, and XNNPACK crashes or loses. Revisit only on a different device or chip vendor; that
   would be a hardware decision, not code.
2. **Option 2: do not adopt the server recognizer or TrOCR.** Both are slower and worse on cursive,
   and TrOCR invents text.
3. **If one OCR change goes forward, make it the R0|R1 per-line combination.** It needs no new model
   class (both are PP-OCRv5 mobile, 24 MB together). It is the only variant better than the current
   model on both drug names and block-capital handwriting, at about +1.5 s per photo. It must:
   - sit behind a flag;
   - be paired with the rotated crops (Fix 1);
   - come with a recalibrated gate.

   The gain on drug names is not statistically clear (+4%, 0 to +14), and like everything here it
   is in-sample.
4. **For cursive itself, no available on-device model in this class does better.** Real
   cursive-handwriting reading on the F34 would need one of:
   - fine-tuning a recognizer on handwriting data, which this project does not have;
   - a vision-language model several times larger than the F34 can run at usable speed.

   Until then, cursive notes or prescriptions will be read at roughly 12–13% character error. Any
   feature built on them needs checks downstream: the backstop for prescriptions, user confirmation
   for notes.

---

**Follow-up:** small vision-language models were screened next; see `../vlm_eval/RESULTS.md` for the results and the overall conclusion across options 2, 3 and the VLM screen.
