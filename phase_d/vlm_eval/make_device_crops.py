#!/usr/bin/env python3
"""
F34 feasibility test inputs: the line crops a hybrid PaddleOCR + Qwen2-VL design would send to the
VLM, written as PNGs to push to the phone.

Which lines: the crops whose PP-OCRv5 mobile reading (desktop R0, logs/ocr_eval/R0.jsonl, same
rotated crops as the desktop VLM screen) carries prescription-line evidence — the
PRESCRIPTION_LINE_EVIDENCE regex PrescriptionParser.kt grounds on (dose unit, 1-0-1 pattern,
frequency code, dosage-form word), ported in e5_rx_gate.py — plus the crop before and after each
in reading order, as selectRxLines(contextLines = 1) does: handwriting splits one Rx line into
several crops, and the OCR reading that would qualify a crop is itself often garbled ("SHELCAL
5OOmg" has no digit before "mg"). Everything else on the page keeps its OCR reading.

Two copies of each crop: full resolution ("full") and downscaled so its height is at most 64 px
("h64") — fewer image tokens; the test is whether accuracy survives.

Writes <out>/{full,h64}/<capture_id>__<crop>.png and <out>/manifest.json.

Usage:
    python3 make_device_crops.py --out <dir> [--typed]   (default: the 27 handwritten captures)
"""
from __future__ import annotations

import argparse
import csv
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
PHASE_D = os.path.dirname(HERE)
sys.path.insert(0, PHASE_D)
sys.path.insert(0, os.path.join(PHASE_D, "ocr_eval"))
from e5_rx_gate import RX_EVIDENCE  # noqa: E402
from eval_recognizers import APP_MODELS, line_crops, session  # noqa: E402
from PIL import Image  # noqa: E402

MAX_H = 64


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", required=True)
    ap.add_argument("--typed", action="store_true", help="also include the 22 typed captures")
    args = ap.parse_args()
    r0 = {r["capture_id"]: r for r in map(json.loads, open(os.path.join(PHASE_D, "logs", "ocr_eval", "R0.jsonl")))}
    caps = [m for m in csv.DictReader(open(os.path.join(PHASE_D, "frozen", "manifest.csv")))
            if m["condition"] == "clean" and (args.typed or m["doc_id"] >= "D07")]
    det = session(os.path.join(APP_MODELS, "det.onnx"), 4)
    for v in ("full", "h64"):
        os.makedirs(os.path.join(args.out, v), exist_ok=True)
    manifest = []
    for m in caps:
        crops = line_crops(det, os.path.join(PHASE_D, "frozen", m["doc_id"], m["capture_id"] + ".jpg"))
        lines = {l["crop"]: l["text"] for l in r0[m["capture_id"]]["lines"]}
        hits = {k for k, t in lines.items() if RX_EVIDENCE.search(t)}
        chosen = sorted({j for k in hits for j in (k - 1, k, k + 1) if 0 <= j < len(crops)})
        for k in chosen:
            im = crops[k]
            name = f"{m['capture_id']}__{k:02d}.png"
            im.save(os.path.join(args.out, "full", name))
            small = im if im.height <= MAX_H else im.resize((max(1, round(im.width * MAX_H / im.height)), MAX_H), Image.LANCZOS)
            small.save(os.path.join(args.out, "h64", name))
            manifest.append({"capture_id": m["capture_id"], "doc": m["doc_id"], "crop": k, "file": name,
                             "ocr_text": lines.get(k, ""), "rx_evidence": k in hits, "full_wh": im.size, "h64_wh": small.size})
    json.dump(manifest, open(os.path.join(args.out, "manifest.json"), "w"), indent=1, ensure_ascii=False)
    per = {}
    for x in manifest:
        per[x["capture_id"]] = per.get(x["capture_id"], 0) + 1
    print(f"{len(manifest)} Rx crops over {len(per)} of {len(caps)} captures; per capture: "
          f"min {min(per.values())} max {max(per.values())}; captures with none: "
          f"{sorted(set(m['capture_id'] for m in caps) - set(per))}")


if __name__ == "__main__":
    main()
