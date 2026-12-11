# :llama — on-device Qwen2-VL-2B inference (Layer 3 AI Runtime)

Thin JNI wrapper around [llama.cpp](https://github.com/ggml-org/llama.cpp), used to run
Qwen2-VL-2B-Instruct — the app's only on-device LLM — through
`app/src/main/java/com/agentos/app/ai/Qwen2VlEngine.kt`. It serves intent classification,
prescription extraction, workout phrasing (text) and handwriting re-reading (images).
Gemma 3 270M and Qwen3-0.6B were removed in the Qwen2-VL integration
(`phase_d/vlm_eval/MODEL_CONSOLIDATION.md`).

## Vendored source

`src/main/cpp/llama.cpp/` is upstream llama.cpp **pinned to release tag `b9995`**
(2026-07-14), downloaded as a source tarball and pruned of everything not needed to
build the `ggml`/`llama` libraries and the `mtmd` multimodal library (tests, examples,
server, CLI tools, Python conversion scripts, docs, sample models). From
`tools/mtmd/` only the library is kept — `mtmd-cli.cpp`, tests and `legacy-models/` are
pruned, and video support is built off (`MTMD_VIDEO=OFF`). There is no maintained
prebuilt Maven/JitPack AAR for llama.cpp — compiling the vendored C++ source via CMake
+ NDK at Android build time is the project's own documented approach
(`docs/android.md` upstream).

To update the pin: download a newer release tarball from
`https://github.com/ggml-org/llama.cpp/archive/refs/tags/<tag>.tar.gz`, replace
`src/main/cpp/llama.cpp/`, re-apply the same pruning, and re-verify `llama_jni.cpp`
against the new `include/llama.h` and `tools/mtmd/mtmd.h` (the C API has changed across
releases before). `CMakeLists.txt` sets `LLAMA_INSTALL_VERSION` itself because mtmd's
CMake expects the top-level llama.cpp project to define it.

## Local patch to the vendored source

One patch, re-apply it when updating the pin:

- **`tools/mtmd/clip.cpp`, guarded by `AGENTOS_CLIP_MMAP`** (defined for the `mtmd` target in
  `src/main/cpp/CMakeLists.txt`). On the CPU backend, the vision projector's weights are pointed
  at a read-only `mmap` of the GGUF file (`ggml_backend_cpu_buffer_from_ptr` +
  `ggml_backend_tensor_alloc`, as llama.cpp's own loader does for the language model), instead of
  being read into an anonymous buffer. On the F34 this took the app's anonymous memory while
  re-reading prescription lines from ~1.85 GB to ~1.0 GB with no slowdown: the 677 MiB of
  projector weights are file-backed, so under memory pressure the kernel can drop and re-read
  them instead of the low-memory killer killing the app
  (`phase_d/qwen2vl_integration/M2_RESULTS.md`). If the mapping fails it falls back to the
  original read path. Find it with `grep -n AGENTOS_CLIP_MMAP`.

## What the JNI layer provides

- **Resident context with per-task prompt caching** (`openContext` / `generateCached`):
  one `llama_context` with a KV-cache sequence per task; each call re-decodes only the
  part of the prompt that differs from that sequence's previous prompt. A persistent
  ggml thread pool is attached to the context (ggml otherwise spawns threads per decode,
  which cost ~30% on the F34).
- **Grammar-constrained sampling**, checked lazily on the greedy token (as llama.cpp's
  `common_sampler` does) rather than applied to the whole vocabulary every step.
- **Image input** (`loadVision` / `generateWithImage`): loads the mmproj vision
  projector and evaluates an image plus prompt through `mtmd_helper_eval_chunks`
  (Qwen2-VL's M-RoPE positions are handled there). The projector loads with warmup off
  and flash attention on by default: Qwen2-VL's warmup reserves buffers for a
  1288×1288 image, which got the app killed by the low-memory killer on the F34.
- ggml/mtmd log output goes to logcat under the tag `AgentOsGgml`, including
  per-stage image timings.

The CPU backend is built for `armv8.2-a+dotprod+fp16` (the F34's Exynos 1280 cores).

Model binaries are git-ignored (GitHub's 100MB limit) — run
`app/src/main/assets/models/qwen2-vl-2b/download-model.sh` after cloning, before
building `:app`, or you'll hit a `FileNotFoundException` on first use, not a code bug.

Generation is **blocking**, not streaming; callers wrap it in a coroutine.
