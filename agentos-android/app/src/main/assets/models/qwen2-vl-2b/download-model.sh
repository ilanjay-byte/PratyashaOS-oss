#!/usr/bin/env bash
# Downloads Qwen2-VL-2B-Instruct (Apache-2.0), the app's only on-device LLM (Qwen2VlEngine): intent
# classification, prescription extraction and workout phrasing. Official ggml-org GGUF conversion,
# Q4_K_M (~986 MB). Replaces Gemma 3 270M and Qwen3-0.6B — see
# phase_d/vlm_eval/MODEL_CONSOLIDATION.md for the on-device comparison. Not committed to git (the
# blanket *.gguf rule in agentos-android/.gitignore). Run once after cloning, before building :app.
set -euo pipefail
cd "$(dirname "$0")"
curl -L -o Qwen2-VL-2B-Instruct-Q4_K_M.gguf \
  "https://huggingface.co/ggml-org/Qwen2-VL-2B-Instruct-GGUF/resolve/main/Qwen2-VL-2B-Instruct-Q4_K_M.gguf"
# The vision projector (image encoder, Q8_0, ~710 MB) — HandwritingReader's photo re-reading.
curl -L -o mmproj-Qwen2-VL-2B-Instruct-Q8_0.gguf \
  "https://huggingface.co/ggml-org/Qwen2-VL-2B-Instruct-GGUF/resolve/main/mmproj-Qwen2-VL-2B-Instruct-Q8_0.gguf"
