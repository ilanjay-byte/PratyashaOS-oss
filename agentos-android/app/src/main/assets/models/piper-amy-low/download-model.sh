#!/usr/bin/env bash
# Downloads the Piper "en_US-amy-low" (int8) voice this app bundles as an
# asset for on-device TTS via sherpa-onnx. Not committed to git (see
# ../../../../../.gitignore) — same "redownload via script, don't commit
# heavy model binaries" pattern as the Gemma/Whisper models next to this
# directory. Run once after cloning, before building :app.
set -euo pipefail
cd "$(dirname "$0")"
curl -L -o piper.tar.bz2 \
  "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-amy-low-int8.tar.bz2"
tar -xjf piper.tar.bz2 --strip-components=1
rm piper.tar.bz2
