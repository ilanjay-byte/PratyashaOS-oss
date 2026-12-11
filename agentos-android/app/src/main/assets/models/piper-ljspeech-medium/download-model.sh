#!/usr/bin/env bash
# Downloads the Piper "en_US-ljspeech-medium" (int8) voice this app bundles as an
# asset for on-device TTS via sherpa-onnx. Trained from scratch on the LJ Speech
# dataset, which is in the public domain. Not committed to git (see
# ../../../../../.gitignore). Run once after cloning, before building :app.
set -euo pipefail
cd "$(dirname "$0")"
curl -L -o piper.tar.bz2 \
  "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-ljspeech-medium-int8.tar.bz2"
tar -xjf piper.tar.bz2 --strip-components=1
rm piper.tar.bz2
