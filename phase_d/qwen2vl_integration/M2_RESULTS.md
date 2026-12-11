# Qwen2-VL-2B integration — Milestone 2 (photo reading): F34 verification

Date 2026-11-02. Branch `qwen2vl-vision`, stacked on `qwen2vl-integration` (Milestone 1, PR #7).

**Device:** Samsung Galaxy F34 (SM-E346B, 5.5 GB RAM), app in the foreground (`top-app`) unless
stated otherwise.

**Status:**
- **Real-hardware-verified:** everything below ran in the app on the F34, through the frozen-replay
  harness (`FrozenReplayReceiver`, config `HYBRID`) or the live capture path on a saved photo
  (`TEST_READ_PRESCRIPTION_PHOTO`).
- **Unit-tested:** `HandwritingReaderTest` (5 tests), grounding tests in `PrescriptionParserTest`; app 226 (1 skipped: the opt-in `BackstopReplayTest` tool) / core 273 passing.
- **In-sample only:** the 49 captures are the 15 documents (one writer for the handwritten ones)
  the whole prescription study was tuned on. No other writer's handwriting was available, so
  real-world accuracy on new handwriting will be lower than below.

Logs are in `logs/qwen2vl_integration/`. Scored with `score_m2_hybrid.py`.

## What changed

- **Native layer:** llama.cpp's `mtmd` library (vendored from the same b9995 tag, video off) gives
  `nativeLoadVision` / `nativeGenerateWithImage`: an image plus prompt evaluated into the resident
  context's `READ` sequence. ggml/mtmd logs go to logcat (`AgentOsGgml`).
- **`HandwritingReader`:** PaddleOCR (rotated crops) reads every line; Qwen2-VL re-reads, from the
  pixels at 64 px height, each line with prescription-line evidence plus the line before and after.
  Its reading replaces the OCR text for those lines; blank or box-coordinate answers fall back to
  OCR. Extraction (Milestone 1) then runs on that hybrid text.
- **Memory:** the vision projector (677 MiB) is unloaded as soon as a photo's re-reads finish.
- **Running it:** `PrescriptionReading` runs the re-read and extraction while AgentOS is on screen,
  pauses between steps while it is not, and resumes when the user returns. The home screen shows a
  "Reading your prescription… line n of m · keep AgentOS open" row. This replaced an Android 14
  `shortService` foreground service (see "Locked screen").
- **APK:** 2.12 GB (Qwen2-VL-2B Q4_K_M 986 MB + mmproj Q8_0 710 MB bundled).

## Accuracy (49 clean captures, 76 medicines)

Run `M2_v2` (final build); the earlier run `M2_full` (before the memory and pause changes) gave
identical hybrid text and identical proposals on all 49 captures.

| Subset | OCR-confidence gate | Medicines found (doc-bootstrap 95% CI) | Precision | Unsafe | Dosing errors |
|---|---|---|---|---|---|
| Typed (22 captures, 31 meds) | on or off | 31/31 = 100% | 94% | 0 | 6 |
| Handwritten (27, 45 meds) | **off** | **41/45 = 91%** (72–100%) | 100% | 0 | 11 |
| Handwritten | on (τ 0.87) | 20/45 = 44% (23–73%) | 100% | 0 | 6 |
| All (49, 76 meds) | off | 72/76 = 95% (84–100%) | 97% | 0 | 17 |
| All | on | 51/76 = 67% (45–89%) | 96% | 0 | 12 |

- **Against Milestone 1:** handwritten ungated 37/45 → 41/45; typed unchanged. Both runs extract
  from re-read ("hybrid") text: Milestone 1's was made on the desktop (`_hyb64` texts), this one by
  the app on the phone. (An earlier version of this note called Milestone 1's text "OCR-only",
  which was wrong.) Against the 2026-10-29 Gemma production, see
  `phase_d/FROZEN_REPLAY_RESULTS.md`, "Update 2026-11-03".
- **The re-read never fell back to OCR:** 0 of 190 re-read lines.
- **Dosing errors** (right medicine, wrong frequency or duration): 17 in this run, cut to 6 by the
  grounding fix below.
- **The OCR-confidence gate now blocks a third of handwritten photos** before the re-read can
  help (gate pass 67%). It was added to stop garbled OCR text turning into wrong medicines; with
  the re-read that risk is lower, and loosening it is an open decision.

## Dosing errors: grounding fix

Of the 17 dosing errors above, most were on correctly read text. The deterministic backstop
(`groundNumericFields`) replaces the model's frequency and duration with what the text states, but
it searched a ±50-character window around the drug name and took the first pattern it found. On
a tightly written prescription that window starts on the previous line, so a drug took its
neighbour's numbers: D15 Metformin "1-0-1 (BD)" proposed once a day (Avas's "0-0-1" one line up),
D03 Cetirizine "x 5 days" proposed for 3 days (Azithromycin's), D01 Atorvastatin "0-0-1 (OD)"
proposed twice a day.

The fix (`PrescriptionParser.kt`):
- **Read forward only,** from the drug name to where the next numbered item starts ("2. Tab ...").
  A list number inside brackets — "(1-0-1)", "(0.1)", "(01)" — does not count as the next item.
- **A zero read as the letter O** in a dosing pattern ("O-0-1") counts as 0.
- **A line that states no duration** takes the prescription's duration when at least two other
  lines state the same one (D11: Losartan's line has none; every other line says 90 days).

Scored by re-applying the backstop to the model output each run logged
(`BackstopReplayTest`, which reproduces the logged proposals exactly with the old code):

| Run | Dosing errors before | After | Typed | Handwritten |
|---|---|---|---|---|
| `M2_v2` (this milestone, ungated) | 17 | **6** | 6 → 0 | 11 → 6 |
| `M1_extract_576e19d` (Milestone 1, ungated) | 16 | **6** | 6 → 0 | 10 → 6 |

Medicines found, precision and unsafe proposals are unchanged (the fix only touches numbers).
The six left in `M2_v2`:
- **D09 (5 of the 6):** the OCR reading order puts the dosing lines after both drugs
  ("1. Cap Pantoprazole 40mg / 2. Cap Amoxicillin 500mg / Rx / -1-0-0 × 14 days"), so the text
  itself does not say which line belongs to which drug. Amoxicillin was already wrong; Pantoprazole
  is **newly wrong in 2 captures** (14 → 7 days): the old wide window happened to reach its
  numbers past the Amoxicillin line.
- **D08_c3 Shelcal:** the duration was read as "8 x 60" without "days", which the pattern does not
  accept. It gets the default 7 days, as before.

Checked on the phone: in the kill-recovery run below, D11's Losartan was proposed at 1×/day for
90 days (before: 2×/day, from the Metformin line). In-sample caveat as above: the fix was written
looking at these documents' errors.

## Time per photo (foreground)

| Step | Median | p90 | Max |
|---|---|---|---|
| OCR | 2.6 s | 3.3 s | 3.5 s |
| Qwen2-VL re-read (median 3 lines) | 42.5 s | 62.3 s | 83.8 s |
| Extraction | 12.1 s | 22.7 s | 31.4 s |
| **Whole photo** | **61.1 s** | 87.0 s | 107.6 s |

- Each 64-px line takes ~7–13 s in the app (image encode 4–7 s, image decode 1–2 s, a few
  generated tokens). `llama-server` on the same phone took ~5–7 s per line.
- The first extraction after the model loads takes ~40 s: its ~780-token prompt has no cached
  prefix yet. Later ones reuse ~580 tokens (~9 s).
- Unloading the projector after each photo adds ~4 s per photo (median 57.1 s before).
- `-O3` was not pursued for the image encoder: free memory moved per-line times by ~2×, so a
  compiler-flag A/B could not be measured cleanly, and `-O3` gave nothing on text (Milestone 1).

## Memory

From llama.cpp's load logs and `/proc/<pid>/smaps_rollup` sampled every 3 s (runs `M2_mem_*`):

| Part | Size |
|---|---|
| Language model, memory-mapped file | 927 MiB (pages mostly dropped after repacking) |
| Language model, repacked copy for the faster CPU kernels | 934 MiB (anonymous) |
| KV cache (6,144 tokens) | 168 MiB |
| Compute buffer (n_ubatch 512) | 303 MiB reserved, mostly untouched |
| Vision projector | 677 MiB |

Final build, two-photo run (`logs/qwen2vl_integration/M2_mem_trace_final.txt`):

| Phase | App's anonymous memory |
|---|---|
| Loading the models + first re-reads | ~1.85 GB |
| Re-reading lines (second photo, projector reloaded) | ~2.03 GB |
| Extraction, projector unloaded | **~1.22 GB** |

Before the change the projector stayed loaded through extraction and afterwards, so that phase
held ~1.9 GB as well (the projector's 677 MiB on top of ~1.22 GB).

- **Low-memory kills before the change:** Android's low-memory killer killed the app three times
  while it was in front: in a two-photo run during the first re-reads, during the first 49-photo
  run (after 13 photos; lowest free memory 551 MB), and in the next single-photo run while the
  models were loading.
- **After:** the 49-photo run completed with no kill; lowest free memory 890 MB. Cached
  background apps were cleared before both runs, so this is a better case than a phone in daily
  use. **Kills are less likely, not ruled out:** the re-read phase still needed ~1.9 GB (reduced
  further by the follow-up below).
- **Tried and not kept:**
  - n_ubatch 128 shrinks the reserved compute buffer to 76 MiB but did not change resident memory
    (only output tokens' logits are touched), and was slightly slower.
  - No repacking frees the 934 MiB copy, but extraction was ~65% slower (43.8 → 66.9 s on the
    first photo) and re-reads ~20% slower. Both remain switchable (`--ez repack`, `--ei ubatch`)
    in the debug harnesses.

### Follow-up, 2026-11-03: the projector's weights mapped from the file

llama.cpp's image-encoder loader (`clip.cpp`) read the projector's 677 MiB into anonymous memory,
unlike the language model, whose file is memory-mapped. A small patch to the vendored source
(`AGENTOS_CLIP_MMAP`, `agentos-android/llama/README.md`) maps it read-only instead. The pages are
file-backed, so under pressure the kernel can drop and re-read them rather than the low-memory
killer killing the app.

| Two-photo run | Before | Mapped |
|---|---|---|
| Anonymous memory while re-reading lines | ~1.85–2.03 GB | **~1.0–1.35 GB** |
| Peak anonymous memory | 2.05 GB | **1.35 GB** |
| Lowest free memory on the phone | 1,077 MB | 1,220 MB |

The app's total footprint is about the same; what changed is that ~0.7 GB of it can now be
reclaimed. Trace: `logs/qwen2vl_integration/M2_mem_trace_mmap.txt`.

49-capture replay with the mapped projector (`M2_hybrid_full_mmap.jsonl`):
- **identical** re-read text, raw model output and proposals to `M2_v2` on 49/49 captures;
- **no low-memory kill**; lowest free memory 915 MB;
- on the 36 photos read with the screen on, median re-read 43.6 → 40.2 s and whole photo
  65.6 → 59.1 s: no slowdown (the projector file stays in the page cache between photos). The
  screen went to sleep for photos 37–42, so those are excluded from the timing comparison.

**Kills are now less likely still, but not ruled out:** ~1.0–1.35 GB of anonymous memory remains
(mostly the 934 MiB repacked language-model weights).

## Locked screen

- **With the `shortService`:** photo D11_c2 started in front; screen locked 6 s in. The app moved
  to `cpu:/background` despite the foreground service, and line re-reads took 55, 110, 217 and
  88 s (8–13 s in front). Android stopped the service at its 3-minute limit with half the lines
  still unread. The service did not do its job, so it was removed.
- **With `PrescriptionReading` (final):** same photo, locked ~25 s in for 60 s. The line in
  progress finished (19 s), the reading paused at line 3 of 8 and posted "Prescription reading
  paused — Open AgentOS to finish reading your prescription.", unloaded the model after 20 s, and
  resumed on unlock (model reload 7 s). The remaining lines read at normal speed; 3 medicines
  proposed, as in the foreground runs.
- **Recovery after a kill:** a reading is recorded as pending (the saved photo's path) when it
  starts and cleared when it finishes. If Android kills the app first, the next time AgentOS opens
  it runs OCR on the saved photo again and resumes the reading; a reading resumed twice without
  finishing is dropped, so one that keeps getting the app killed cannot do so on every launch.
  Tested on the F34: photo D11_c2, app force-killed (`kill -9`, as the low-memory killer does)
  after 2 of 8 lines, reopened — "resuming the reading of D11_c2…", 8 lines re-read, 3 medicines
  proposed, pending record cleared.
- **Not handled:** if the app is killed after some suggestions were written but before the
  reading finished, the resumed reading proposes them again (a duplicate card). The window is the
  last few milliseconds of a reading.

## Open items

- Kill risk during the re-read phase on phones with less free memory (see Memory).
- The OCR-confidence gate threshold now that the re-read exists.
- Dosing errors left: D09's reading order (5) and D08's "x 60" without "days" (1).
- ~2.3 GB of stale model copies from earlier experiments in the F34's app storage (not in the APK).
