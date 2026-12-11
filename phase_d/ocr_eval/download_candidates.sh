#!/usr/bin/env bash
# Candidate recognizers for the OCR model experiment (ocr_eval/README in FROZEN_REPLAY_RESULTS.md).
# Pre-converted ONNX files, same "download, don't commit model binaries" pattern as
# agentos-android/app/src/main/assets/models/*/download-model.sh. All Apache-2.0 (PaddleOCR) or
# MIT (TrOCR).
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p models && cd models
get() { mkdir -p "$(dirname "$2")"; [ -s "$2" ] || curl -sSL -o "$2" "https://huggingface.co/$1/resolve/main/$3"; }
get PaddlePaddle/en_PP-OCRv5_mobile_rec_onnx en_mobile_rec/inference.onnx inference.onnx
get PaddlePaddle/en_PP-OCRv5_mobile_rec_onnx en_mobile_rec/inference.yml inference.yml
get PaddlePaddle/PP-OCRv5_server_rec_onnx server_rec/inference.onnx inference.onnx
get PaddlePaddle/PP-OCRv5_server_rec_onnx server_rec/inference.yml inference.yml
for f in config.json generation_config.json preprocessor_config.json tokenizer.json \
         onnx/encoder_model.onnx onnx/decoder_model.onnx onnx/encoder_model_quantized.onnx onnx/decoder_model_quantized.onnx; do
  get Xenova/trocr-small-handwritten "trocr_small/$f" "$f"
done
for f in config.json generation_config.json preprocessor_config.json tokenizer.json \
         onnx/encoder_model_quantized.onnx onnx/decoder_model_quantized.onnx; do
  get Xenova/trocr-base-handwritten "trocr_base/$f" "$f"
done
