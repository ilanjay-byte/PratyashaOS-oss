#!/usr/bin/env bash
# Downloads PP-OCRv5 mobile (Apache-2.0) detection + recognition ONNX models and their
# character dictionary — bundled for PaddleOcrEngine, which replaces TesseractOcrEngine for
# read_prescription only (see AGENTOS_HANDWRITTEN_PRESCRIPTION_OCR_PLAN.md Phase 4). Not
# committed to git (see ../../../../../.gitignore) — same "redownload via script, don't commit
# heavy model binaries" pattern as the Gemma/Whisper/Piper/MiniLM models next to this directory.
#
# det.onnx/rec.onnx: a community ONNX conversion of PaddlePaddle's own PP-OCRv5 mobile det/rec
# models (paddle2onnx), not converted by this project. dict.txt is PaddleOCR's own official
# ppocrv5_dict.txt (18,383 entries) — verified to exactly match rec.onnx's real 18,385 output
# classes (blank + dict + space), not assumed.
set -euo pipefail
cd "$(dirname "$0")"
curl -L -o det.onnx "https://huggingface.co/ilaylow/PP_OCRv5_mobile_onnx/resolve/main/ppocrv5_det.onnx"
curl -L -o rec.onnx "https://huggingface.co/ilaylow/PP_OCRv5_mobile_onnx/resolve/main/ppocrv5_rec.onnx"
curl -L -o dict.txt "https://raw.githubusercontent.com/PaddlePaddle/PaddleOCR/main/ppocr/utils/dict/ppocrv5_dict.txt"
