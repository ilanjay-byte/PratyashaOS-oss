# One model or three? Gemma 3 270M, Qwen3-0.6B and Qwen2-VL-2B on the app's LLM tasks (F34)

Date 2026-10-30. **Real-hardware-verified:** all three models ran on the F34 through the same llama.cpp
`b9995` `llama-server` build (dotprod/fp16, 4 threads), each with its exact app prompt template,
grammar and token limit (`device_llm_tasks.py`). Scoring is in `score_llm_tasks.py`; full tables in
`logs/vlm_eval/llm_tasks/REPLACE.md`.

**Classification test set** (`llm_tasks/classify_eval.tsv`): 50 utterances written for this test
before any model ran:
- 40 in-scope, 2 for each of the 20 actions;
- 10 out-of-scope, which must come back `UNKNOWN`.

It is directional: small, and one author. Only the LLM tiers are tested; the rule-based tier the app
runs first (about 65% of requests) is out of scope.

## Intent classification

| Classifier | In-scope (40) | Key slot (23) | Out-of-scope → UNKNOWN (10) | Median latency, no cache | **with cached instructions** |
|---|---|---|---|---|---|
| Gemma 3 270M | 7 | 1 | 0 | 5.7 s | 1.5 s |
| **Production today** (Gemma, then Qwen3 if confidence < 0.6) | 7 | 1 | 0 | 5.7 s | — |
| Qwen3-0.6B | 34 | 20 | 2 | 24.6 s | 8.8 s |
| **Qwen2-VL-2B** (text) | 35–36 | 18–19 | 1 | 37.0 s | **5.4 s** (p90 6.7 s) |

Findings:
1. **The production LLM path is broken.** Gemma answers `TELEPHONY/make_call {"target": "mom"}` (its
   first few-shot example) for 36 of 50 requests, and reports confidence 0.9 every time. The
   Qwen3 fallback (`< 0.6`) therefore never fires: 0 of 50 escalations.
2. **Qwen3 and Qwen2-VL are equally accurate on real commands** (34–36 of 40). **Both fail at
   out-of-scope requests** (1–2 of 10). Qwen2-VL turned "order a pizza" into `set_alarm` and "book a
   cab to the airport" into `make_call`. That is the most important remaining classification risk:
   a wrong *action*, not just a wrong answer.
3. **Caching the fixed instructions** (about 1,150 of about 1,160 prompt tokens) cuts latency 4–7×
   without changing accuracy. With caching, Qwen2-VL-2B is faster than Qwen3-0.6B, because Qwen3
   spends longer generating its answer (7.9 s vs 4.9 s median). The first request still pays the full
   prompt (22–37 s) unless the cached state is saved and restored.

## Other tasks

- **Workout phrasing:**
  - Gemma: 4/4 on-topic single sentences, under 1 s.
  - Qwen2-VL: 3/4 at 3–4 s; it wraps answers in quotes, and once drifted to "sleep tonight".

  A fixed fallback sentence already exists, so this is low stakes.
- **Prescription extraction** (Qwen2-VL, 10 texts): 29.7 s median uncached (~734 prompt tokens).
  9/10 outputs are identical to the desktop run. Accuracy is in `EXTRACTION.md`: 100% typed, 84%
  handwritten ungated, against Gemma's 0–32%. Its prompt is also mostly fixed instructions, so
  caching would cut it the same way (not yet measured).
- **Reading photos:** only Qwen2-VL can do it (`F34_FEASIBILITY.md`).

## Memory (server process, 4,096-token context)

| Model | Load | Peak RSS | Settled RSS |
|---|---|---|---|
| Gemma 3 270M | 3.2 s | 0.70 GB | 0.68 GB |
| Qwen3-0.6B | 4.1 s | 1.35 GB | 1.32 GB |
| Qwen2-VL-2B, text only | 7.3 s | 2.10 GB | 1.12 GB |
| Qwen2-VL-2B + image encoder (reading photos) | 6–8 s | 2.37 GB | — |

## Recommendation: one model, Qwen2-VL-2B. Retire Gemma 3 270M and Qwen3-0.6B.

**Why one model:**
- It is as accurate as Qwen3 at classification, far better than Gemma at extraction, and the only
  model that can read photos.
- With cached instructions it is the faster of the two capable classifiers.
- Two models would add a second model to ship, update and evaluate for no measured benefit.
- Gemma is unusable for classification and extraction, and blocks the fallback.

**Conditions before it can replace them in the app:**
1. **Persistent context with prefix caching in the JNI layer.** `LlamaInference` loads and unloads
   per call today. Without caching, classification takes 37 s, which is unusable.
2. **Fast first request.** Save and restore the cached instruction state (llama.cpp's state
   save/load), or warm the model when the assistant opens; otherwise the first request after
   loading still takes about 37 s.
3. **The out-of-scope problem.** Before any classifier can act on its own, add more `UNKNOWN`
   examples to the prompt, and/or require confirmation before side-effecting actions. Measure with a
   larger, independently written test set.
4. **Memory:** about 1.1–2.1 GB while loaded. Keep it resident only during an interaction and unload
   it otherwise; never alongside other large models.
5. **Build:** dotprod/fp16 flags (the app's current flags are 2–3× slower), 2–4 threads, and
   llama.cpp `mtmd` vendored in for photo reading.
6. **Distribution:** a 1.7 GB model download, against removing Gemma and Qwen3 (0.78 GB) from the
   APK.
7. **Fixes from earlier experiments:** the `groundNumericFields` adjacent-line fix, the duplicate-name
   filter, and a foreground service for the prescription step.

**Interim step, worth doing even before any model switch:** the production classifier's escalation
never fires. Swapping the tier order so Qwen3 classifies directly (no Gemma) would take the LLM tier
from 7/50 to 36/50 today, at 25 s uncached. Alternatively, mark Gemma's fixed 0.9 as untrustworthy.

## Addendum — prompt interpretation (harder requests, compound requests)

`prompt_eval.py` / `score_prompt_eval.py`; tables in `logs/vlm_eval/prompt_eval/PROMPT_EVAL.md`.
- **Setup:** same F34 server build, cached instructions, greedy, each model's app template.
- **Test sets:** written before any model ran (one author).
- **Part A:** the app's classifier prompt on 40 harder single requests.
- **Part B:** 14 compound requests, using a minimal, identical compound variant of that prompt (array
  output, one compound example).

| | Gemma 3 270M | Qwen3-0.6B | **Qwen2-VL-2B** |
|---|---|---|---|
| A: right action / action + all details (of 40) | 6 / 3 | 35 / 29 | **37 / 29** |
| A, by category (full, Qwen2-VL-2B) | — | — | indirect 8/10 · exact details 5/10 · negation 5/6 · speech errors 7/8 · Hindi/Tamil mix 4/6 |
| B: compound fully right (of 14) | 3 (2 single-action controls + 1 by accident) | 7 | **8** |
| B: expected actions found with details (of 23) | 4 | 19 | 17 |
| B: request with an unsupported part handled correctly (of 2) | 1 | 0 | **2** |
| Median latency, single / compound | 1.5 s / 1.6 s | 9.4 s / 20.0 s | **5.8 s / 6.4 s** |

**Qwen2-VL-2B's weak spots:**
- **Time arithmetic:**
  - "half past seven" → 3:30;
  - "quarter to nine at night" → 9:30.
- **Memory vs fitness confusion:** "how active have I been today" → `memory_search`.
- **Slot choice:**
  - Hindi as a category instead of a language;
  - "BBC" as category news, not as the channel;
  - Tamil "paatu podu" → cartoons.
- **Compounds:**
  - it dropped the `send_sms` half of "text Ravi … and play jazz" and of "message Priya …, then call
    Arjun" (Qwen3 got both);
  - it reversed "read my notifications and then clear them" (so did Qwen3);
  - it missed the dependent second step of "look up Meena's number and text her" (so did Qwen3).

**What this suggests:**
- **Let the model choose the action, and let deterministic code extract times and numbers.**
  `core/planning/DateTimePhraseParser.kt` already exists for exactly this.
- **Keep the confirmation step before side-effecting actions,** especially for compounds.
- **Compound support needs its own prompt work and a larger test set** before it can replace the
  hand-written compound rules.
