# Qwen2-VL-2B integration — Milestone 1 (text tasks, prompt caching): F34 verification

Date 2026-10-30. Branch `qwen2vl-integration`.

**Commits:**
- `c4db355` — Qwen2-VL-2B as the only LLM; resident context with per-task prefix caching.
- `e9c9125` — lazy grammar sampling.
- `576e19d` — persistent ggml thread pool.

**Device:** Samsung Galaxy F34 (SM-E346B), app in the foreground (`top-app`).

**Status:**
- **Real-hardware-verified:** everything below ran in the app itself through its debug
  receivers, not in `llama-server`.
- **Unit-tested:** `Qwen2VlTaskTest` (7 tests); app 216 / core 273 passing. (An earlier version of this note said "app 310": the count script also included a stale release-variant results folder.)

Logs are in `logs/qwen2vl_integration/`.

## What changed

- **Native layer (JNI):** `nativeOpenContext` / `nativeGenerateCached` / `nativeCloseContext`
  provide one resident context with a KV-cache sequence per task. A prompt reuses the longest token
  prefix it shares with that task's previous prompt.
  - The grammar is applied lazily (only the greedy token is checked).
  - A persistent ggml thread pool is attached.
  - The llama build gains `armv8.2-a+dotprod+fp16`.
- **`Qwen2VlEngine`:** one shared model and context, with three sequences: `CLASSIFY`, `EXTRACT`,
  `PHRASE`.
  - Calls are serialized.
  - It loads on first use and unloads after 3 minutes idle.
  - The ~1 GB model is copied from the APK via a temp file.
- **Tasks:**
  - intent classification: rule-based, then `Qwen2VlIntentClassifier`;
  - prescription extraction (no repetition penalty, plus a duplicate filter);
  - workout phrasing.
- **Removed:** Gemma 3 270M and Qwen3-0.6B.
- **APK:** 1.18 → 1.37 GB.

## Intent classification (50-utterance set, `EVAL_LLM_CLASSIFY`)

| Build | Correct | First request (copy+load+full prompt) | Later requests: median / p90 | Cached tokens per request |
|---|---|---|---|---|
| `c4db355` (eager grammar, no thread pool) | 37/50 | 52.6 s | 8.9 s / 11.3 s | 1,135 of ~1,146 |
| `e9c9125` (lazy grammar) | 37/50 (answers identical) | 50.8 s | 7.6 s / 10.0 s | same |
| `-O3` instead of `-O2` (not kept) | 37/50 (identical) | 46.0 s | 7.6 s / 9.8 s | same |
| **`576e19d` (+ persistent thread pool)** | **37/50 (identical)** | 49.8 s | **5.2 s / 6.6 s** | same |
| Reference: `llama-server` on the same phone, same day | — | 38.6 s | 5.1 s | — |

- **Accuracy matches the evaluation:** 36/40 in-scope, 1/10 out-of-scope.
- **Lazy grammar:** checking only the greedy token, instead of all ~151k vocabulary entries per
  token, saved ~1.3 s.
- **Thread pool:** the remaining gap was ggml creating and joining its worker threads on every
  token. With a pool attached, in-app latency matches `llama-server`.

## Prescription extraction (frozen replay, config C5, run `M1_extract_576e19d`)

These are the same 49 texts as `phase_d/vlm_eval/EXTRACTION.md`: 27 handwritten hybrid texts and
22 typed PP-OCRv5 texts. The production backstop (FULL) was used. Scored with
`score_m1_extract.py`.

| | Evaluation (desktop generation, app backstop) | **App on the F34** |
|---|---|---|
| Typed | 31/31 | **31/31** |
| Handwritten, gated | 19/45 | 18/45 |
| Handwritten, ungated | 38/45 | 37/45 |
| Unsafe cards | 0 | **0** |
| Precision | 100% handwritten / 91% typed | same |

- **Raw output** is identical to the desktop run on 40/49 texts.
- **The one lost medication** is D08 c3: the phone wrote `Tab Shecal` for Shelcal, and the exact
  backstop dropped it. This is a small numerical difference between the builds.
- **Time per text:** median 16.1 s, p90 21.9 s, max 47.4 s (a repetition run). The cached
  instructions are ~578 of ~700 prompt tokens.
- **Dosing errors:** 5–10 on handwritten texts and 6 on typed texts. This is the known
  `groundNumericFields` adjacent-line bug, still open.

## Workout phrasing (`TEST_WORKOUT_RECOMMENDATION`, real proposal path)

| Sleep | Card text | Time |
|---|---|---|
| 4.5 h (rest) | "Today, try to get a good night's sleep and focus on light activities to avoid fatigue." | 3.4 s |
| 8.0 h (workout) | "Start your day with a moderate workout to boost your energy and improve your sleep quality." | 2.9 s |

Both are on topic and a single sentence, and the quote marks are stripped. These created two real
suggestion cards on the phone.

## Memory and lifecycle

| Measure | Value |
|---|---|
| App VmRSS with the model loaded | 1.6–2.2 GB |
| App VmHWM | 2.38 GB |
| Phone MemAvailable with the model loaded | ~1.4 GB |

**Idle unload:** 3 minutes after the last call the engine logged `unloaded`. App RSS dropped from
1.74 GB to 148 MB, and phone MemAvailable rose from 1.43 GB to 2.56 GB.

## Open

1. **`groundNumericFields` adjacent-line fix** — the main remaining cause of wrong schedules.
2. **Out-of-scope requests (1/10)** — prompt examples, plus confirmation before side-effecting
   actions.
3. **Times and numbers** via `DateTimePhraseParser`, not the model.
4. **The first request after load is still ~50 s**, because the full instructions are decoded once.
   Saving and restoring the cached state, or warming the model when the assistant opens, would hide
   it.
5. **Stale model copies** (Gemma, Qwen3, Qwen2.5, SmolLM2, Llama 3.2: ~2.3 GB) remain in the F34's
   app storage from earlier experiments. The app does not remove them.
6. **Milestone 2:** photo reading (`mtmd`, image encoder, foreground service).
