#!/usr/bin/env bash
# Downloads the Whisper Tiny (English, int8) ONNX model this app bundles as
# an asset for on-device STT via sherpa-onnx. Not committed to git (see
# ../../../../../.gitignore) — same "vendor heavy model binaries via a
# download script, not git" pattern as the Gemma GGUF next to this directory.
# Run once after cloning, before building :app.
set -euo pipefail
cd "$(dirname "$0")"
base="https://huggingface.co/csukuangfj/sherpa-onnx-whisper-tiny.en/resolve/main"
curl -L -o tiny.en-encoder.int8.onnx "$base/tiny.en-encoder.int8.onnx"
curl -L -o tiny.en-decoder.int8.onnx "$base/tiny.en-decoder.int8.onnx"
curl -L -o tiny.en-tokens.txt "$base/tiny.en-tokens.txt"
