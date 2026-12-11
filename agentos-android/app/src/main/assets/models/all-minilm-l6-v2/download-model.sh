#!/usr/bin/env bash
# Downloads all-MiniLM-L6-v2 (ONNX + tokenizer) this app bundles as an asset for
# Context DB Tier 3 embeddings (see MiniLmEmbedder). Not committed to git (see
# ../../../../../.gitignore) — same "redownload via script, don't commit heavy
# model binaries" pattern as the Gemma/Whisper/Piper models next to this directory.
# Source URLs match io.gitlab.shubham0204/Sentence-Embeddings-Android's own
# download_models.sh, the library this app uses to load these files.
set -euo pipefail
cd "$(dirname "$0")"
base="https://huggingface.co/sentence-transformers/all-MiniLM-L6-v2/resolve/main"
curl -L -o model.onnx "$base/onnx/model.onnx"
curl -L -o tokenizer.json "$base/tokenizer.json"
