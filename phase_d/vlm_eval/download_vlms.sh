#!/usr/bin/env bash
# Small vision-language models for the VLM screen (phase_d/vlm_eval/RESULTS.md). Official ggml-org
# GGUF conversions; upstream licences all Apache-2.0 (checked 2026-10-29). Not committed.
set -euo pipefail
cd "$(dirname "$0")"; mkdir -p models; cd models
get() { [ -s "$2" ] || curl -sSL -o "$2" "https://huggingface.co/$1/resolve/main/$2"; }
get ggml-org/SmolVLM-256M-Instruct-GGUF SmolVLM-256M-Instruct-Q8_0.gguf
get ggml-org/SmolVLM-256M-Instruct-GGUF mmproj-SmolVLM-256M-Instruct-Q8_0.gguf
get ggml-org/SmolVLM-500M-Instruct-GGUF SmolVLM-500M-Instruct-Q8_0.gguf
get ggml-org/SmolVLM-500M-Instruct-GGUF mmproj-SmolVLM-500M-Instruct-Q8_0.gguf
get ggml-org/InternVL3-1B-Instruct-GGUF InternVL3-1B-Instruct-Q8_0.gguf
get ggml-org/InternVL3-1B-Instruct-GGUF mmproj-InternVL3-1B-Instruct-Q8_0.gguf
get ggml-org/Qwen2-VL-2B-Instruct-GGUF Qwen2-VL-2B-Instruct-Q4_K_M.gguf
get ggml-org/Qwen2-VL-2B-Instruct-GGUF mmproj-Qwen2-VL-2B-Instruct-Q8_0.gguf
