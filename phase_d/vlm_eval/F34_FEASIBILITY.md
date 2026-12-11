# Qwen2-VL-2B on the Samsung Galaxy F34 — feasibility

Date 2026-10-30. Device: F34 (SM-E346B, Exynos 1280: 2× Cortex-A78 @ 2.4 GHz + 6× A55 @ 2.0 GHz,
5.5 GB RAM).

Runtime: llama.cpp `b9995` — the app's pinned release — `llama-server`, cross-compiled with the
app's NDK 27.3, run on the phone from `/data/local/tmp/vlm`, reached over `adb forward`.

Model: Qwen2-VL-2B-Instruct, Q4_K_M (986 MB) plus its Q8_0 image encoder (710 MB). Apache-2.0.

Scope:
- the 27 handwritten captures (9 sheets, one writer), in-sample;
- line crops are the PaddleOCR detector's rotated crops, the same as the desktop screen.

Status: **real-hardware-verified** for memory, speed and VLM output. The VLM ran as an `adb` shell
process, **not inside the app**. End-to-end extraction used the app's own Gemma + backstop through
the frozen-replay harness (build `3927420`).

Logs: `logs/vlm_eval/device/`. Scripts: `device_vlm.py`, `make_device_crops.py`,
`score_hybrid.py`, `score_e2e.py`.

## 1. Memory and load

| | 64-px crops | Full-resolution crops |
|---|---|---|
| Load time | 6–8 s | 6–8 s |
| Server peak RSS (VmHWM) | 2.37 GB | 2.75 GB |
| Phone MemAvailable: before load → loaded → end of run | 3.0 → 1.4 → **0.95 GB** | 3.0 → 1.4 → **0.40 GB** |

It fits, but only with the rest of the app idle. Gemma, PaddleOCR, Whisper and the embedding model
must not be resident at the same time. The VLM has to be loaded on demand and unloaded straight
after.

## 2. Speed (per line crop, phone CPU)

| Build / threads | 64-px crop (~55–75 image tokens) |
|---|---|
| App-equivalent flags, 4 threads | 6–12 s |
| `armv8.2-a+dotprod+fp16`, 2 or 4 threads | **~5 s** (median 7.4 s, p90 15 s over 106 crops) |
| `dotprod`, 8 threads | 2–3× slower: the A55 cores stall the A78s |
| `dotprod`, 4 threads, full-resolution crop (median 265 tokens, up to 824) | median 51 s, p90 232 s, max ~265 s |

Two changes the app would need:
- the `dotprod`/`fp16` build flags for llama.cpp; the current app build uses the baseline arm64
  flags;
- 2–4 threads, not "all cores".

## 3. Hybrid accuracy (PaddleOCR everywhere, Qwen2-VL re-reads only Rx lines ±1)

106 crops, 3–8 per capture (about 4.4 on average). D07 has none, because the detector never finds
its Rx line.

| | Drug names (45) | CER cursive | CER all | Invented words | VLM time / photo |
|---|---|---|---|---|---|
| PP-OCRv5 alone (F34) | 34 | 13% | 12% | 8% | — (OCR 2 s) |
| **Hybrid, 64 px** | **41** | 9% | 9% | 4% | **median 24 s, max 66 s** |
| Hybrid, full resolution | 41 | 8% | 8% | 4% | median 327 s, max 781 s |
| Qwen2-VL reading every line (desktop reference) | 41 | 2% | 7% | 2% | — |

Notes:
- **64 px is the setting.** Full resolution adds nothing that matters and is 13× slower.
- **The fallback guard is needed.** Qwen2-VL sometimes answers with box coordinates instead of text
  (4/106 at 64 px, 1/106 at full resolution); the guard keeps the OCR reading for those lines.
- **Cursive CER improves less than with every line re-read** (9% vs 2%), because only the Rx lines
  are re-read. Cursive names and diagnoses keep their OCR reading.

## 4. End-to-end: the app's Gemma 3 270M + backstop on the hybrid text — no gain

Gated at τ 0.87 on the OCR's confidence, the same gate for both arms:

| Text Gemma reads | Recall, FULL backstop | Recall, FULL_TOLERANT | Unsafe outputs |
|---|---|---|---|
| PP-OCRv5 text | 0/45 | 1/45 | 1 |
| Hybrid text | 0/45 | 0/45 | 0 |

Ungated, the tolerant level gives 3/45 vs 2/45.

The hybrid text holds 41 of the 45 drug names, correctly spelled, and Gemma still does not extract
them:
- D14: text `1. Cap Nitrofurantoin 100mg - 1-0-1 (BD) x 5 days` → Gemma `Cap Nitrofurten`
- D12: text `1. TAB NAPROXEN 250 mg …` → Gemma `Sunrise Familiance Clinic`
- D11: text with clean `METFORMIN 500mg` and `AVAS 10 mg` lines → Gemma `TORAXAR`, `TAB LASER`

**With the reading fixed, the remaining bottleneck is entirely Gemma 3 270M's extraction.** This is
consistent with E4, where Qwen3-0.6B reached 90% recall on typed text.

## 5. Android background throttling (found during the run)

While the screen was asleep or locked, Android put the app in the `cpu:/background` cgroup:
- Gemma's generation went from about 13 s to **112–240 s**;
- once the phone was unlocked with the app in front (`top-app`), it returned to about 13 s.

The VLM timings above came from an `adb` shell process, which is not subject to this throttling.
So a VLM step inside the app cannot run silently in the background. It needs either:
- a **foreground service**, with its user-visible notification; or
- the user waiting on screen.

## 6. Verdict

**Reading: feasible on the F34, with conditions.**
- About 24 s per photo (64-px crops of the Rx lines only).
- 41 of 45 handwritten drug names, against 34.
- Peak 2.4 GB of memory.

It requires:
1. Vendoring llama.cpp's `mtmd` (multimodal) library into the app's JNI build. The pruned copy
   lacks `tools/mtmd`.
2. The `dotprod`/`fp16` build flags and 2–4 threads.
3. Strict model lifecycle: load the VLM on demand, unload it before Gemma or anything else large.
4. A foreground service (or the user waiting) for the roughly 30 s step.
5. Shipping or downloading 1.7 GB of model files.
6. The coordinate-output fallback guard.

**As a drop-in in front of today's pipeline: not worth it yet.** Better text does not become better
medication cards, because Gemma 3 270M cannot extract from it. Measured end to end, the hybrid gave
no recall gain.

**Next experiment (recommended).** Let Qwen2-VL-2B, already loaded for the reading, also do the
extraction: Rx crops → structured JSON directly, or hybrid text → JSON. Then ground the result with
the existing (tolerant) backstop against the hybrid text, and drop Gemma from this path. That
removes the measured bottleneck without loading a second model. It can be screened on the desktop
first, then timed on the F34 with this same setup.

**Caveats.**
- One writer, in-sample.
- The VLM ran outside the app process.
- CER is measured against my own reference transcriptions.
- Timings are for a cool phone; the long runs did not trigger thermal throttling (thermal status
  stayed 1).
