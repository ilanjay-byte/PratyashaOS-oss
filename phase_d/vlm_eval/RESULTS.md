# VLM screen — small vision-language models for handwriting (desktop), and overall conclusion

Date 2026-10-29. This follows the OCR model experiment (`../ocr_eval/RESULTS.md`).

**Question.** Can a small open vision-language model (VLM) read the handwriting, cursive
especially, better than PP-OCRv5? Could it run on the F34?

**Status of every number below.**
- Desktop only (x86, 8 threads). The F34 figures are estimates.
- In-sample: one writer, the 9 handwritten sheets (27 captures).
- The reference transcriptions were made for this experiment.
- Held-out data is out of scope (2026-10-29 decision).

**Setup.**
- Runtime: llama.cpp `b9995` (the app's pinned release) `llama-server`, built for the desktop from
  upstream source with the Android SDK's cmake. Greedy decoding.
- Models: the official ggml-org GGUF conversions, all upstream Apache-2.0.
- **lines** mode: the same rotated line crops from the PaddleOCR detector that the OCR screen used,
  prompt "transcribe exactly".
- **page** mode: the whole photo.
- Scoring: `score_vlms.py`, the same scorers as the OCR screen, plus an **invented-words** proxy:
  output words that match no word on the sheet.
- Full table: `../logs/vlm_eval/SCORES.md`.

Qwen2.5-VL-3B was not tested. Its upstream licence is the *Qwen Research Licence* (non-commercial),
and at about 2.8 GB with its image encoder it exceeds the roughly 2.1 GB the F34 had free.

## Results (27 handwritten captures; Δ paired vs PP-OCRv5 mobile on the desktop)

| Model | Size (model + image encoder) | Drug names (45) | CER cursive | CER all handwriting | Invented words | Desktop time / photo |
|---|---|---|---|---|---|---|
| PP-OCRv5 mobile, F34 (current) | 21 MB | 34 | 13% | 12% | 8% | 2.0 s (F34) |
| PP-OCRv5 mobile, desktop | 21 MB | 29 | 12% | 12% | 8% | 0.2 s |
| SmolVLM-256M · lines | 175 + 104 MB | 4 | 45% | 33% | **41%** | 28 s |
| SmolVLM-256M · page | | 3 | 69% | 58% | 44% | 2 s |
| SmolVLM-500M · lines | 437 + 109 MB | 10 | 36% | 25% | 17% | 34 s |
| SmolVLM-500M · page | | 2 | 60% | 52% | 13% | 5 s |
| **Qwen2-VL-2B · lines** | 986 + 710 MB | **41** (Δ +27%, 0 to +58) | **2%** (Δ −10%, −12 to −4) | **7%** | **2%** | 143 s (44–266) |
| InternVL3-1B · lines (**partial:** 7 captures, D07/D08/D09 only, run stopped) | 675 + 333 MB | similar to Qwen on D07/D08 | 4% | 12% | 8 of 125 words | 236–502 s |

"Invented words" floor: PP-OCRv5's 8% is OCR garble ("Nitrfr", "Kemar"), so the proxy reads about
8% even for an honest reader.

**What the results show:**
- **Qwen2-VL-2B reads this writer's cursive almost exactly.** For example:
  - D14: `1. Cap Nitrofurantoin 100mg - 1-0-1 (BD) x 5 days`
  - D13: `Tab Azithromycin 500mg …`
  - D15: `Tab Amlodipine 5mg -0-0-1 (OD) x 90 days`

  Its few "invented" words are misreadings of real ink, mostly the signature "Iyer" read as
  "Jeyer" or "Teyer". There is no fabricated content.
- **All 4 drug names Qwen2-VL missed were never cropped.** The PaddleOCR detector did not find
  D07's wrapped Glimepiride line, or the Shelcal line on D08 c2. In this design the detector, not
  the reader, is now the limit.
- **InternVL3-1B (partial) reads about as accurately** (block-capital CER 1%), but it is erratic:
  - LaTeX output: `\[x \times 60 \text { days }\]`;
  - Cyrillic letters: `m. IУец`;
  - mangled names: `d AKSHMI Pillai I`, `S. Kharaz`.

  It is also 2.7× slower per line than Qwen2-VL (29 s vs 10.6 s), because it tiles wide crops.
  It was stopped for time and never reached the cursive sheets D13–D15.
- **The SmolVLMs are unusable here.** They are worse than PP-OCRv5 and invent text, e.g.
  "Cap n'th rubber-man".

## Can Qwen2-VL-2B run on the F34? (estimate, not measured)

- **Memory:** about 1.7 GB for the model and image encoder, against about 2.1 GB free with the app
  running. It might load, but with little headroom.
- **Time:** almost all of it is image prefill, about 180–310 tokens per line crop; writing the
  output takes under 0.5 s. The F34's CPU is several times slower than this desktop, so a whole
  photo, about 13 crops, would take roughly 8–15 minutes. That is not usable as a direct
  replacement.
- **llama.cpp acceleration is not available:** no NNAPI backend, and Vulkan was blocked earlier
  (`../ocr_eval/RESULTS.md`).
- **Integration:** the app's pruned llama.cpp lacks `tools/mtmd`, which would have to be vendored
  back into the JNI build.

## Overall conclusion (options 2, 3 and the VLM screen)

1. **Hardware acceleration (option 3): stop on the F34.** NNAPI takes nothing, or computes wrongly
   and slower once shapes are fixed; XNNPACK crashes or is slower; llama.cpp cannot use the NPU.
   Plain CPU is the fastest correct option.
2. **Bigger or handwriting-specific OCR models (option 2): no gain on cursive.**
   - PP-OCRv5 server is 3× slower and worse.
   - TrOCR invents text.
   - The PaddleOCR family sits at about 12–18% CER on cursive.
   - The one useful OCR-level change is running PP-OCRv5 mobile and English mobile per line (36 vs
     34 drug names, block-capital CER 7% → 4%, +1.5 s per photo).
3. **Small VLMs: the only thing that actually reads cursive, but too slow on the F34 as a full
   reader.** Qwen2-VL-2B cut cursive CER from 12–13% to 2% and found 41 of 45 drug names with
   essentially no fabrication, at about 143 s per photo on the desktop.
4. **Recommended direction, to be validated on the F34 before any decision:** a hybrid.
   - PP-OCRv5 keeps the detector and the full-page OCR text, which preserves the fabrication
     backstop's grounding.
   - Qwen2-VL-2B re-reads only the lines that matter: Rx-evidence lines and low-confidence lines,
     a few crops instead of about 13, possibly downscaled to cut image tokens.
   - It runs as background work after capture.

   The next experiment would measure exactly that on the F34: load, memory headroom, and seconds
   per crop. It needs llama.cpp's multimodal library vendored into the app.

   If per-crop time on the F34 is far above about 30 s, the honest conclusion is that cursive
   reading needs newer hardware than the F34, not a different model.
5. **Not concluded:**
   - InternVL3-1B on the cursive sheets (run stopped for time);
   - whole-page mode for Qwen2-VL (skipped);
   - any F34 measurement of a VLM;
   - any held-out result.
