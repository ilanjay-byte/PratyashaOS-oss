#!/usr/bin/env python3
"""
Production before vs after the Qwen2-VL-2B integration, on the 49 clean frozen captures, gated as
production gates (OCR confidence >= 0.87) and ungated.

- Before: C5 (build fdf42e8) — axis-aligned PP-OCRv5, Gemma 3 270M, FULL backstop, gated on the
  capture-time document confidence (FROZEN_REPLAY_RESULTS.md, "What production does today").
- After: Milestone 2 final — rotated-crop PP-OCRv5, Qwen2-VL-2B re-read of the Rx lines, Qwen2-VL-2B
  extraction, FULL backstop with per-line numeric grounding; gated on the rotated-crop confidence
  the run recorded (M2_RESULTS.md).

Paired recall difference: document-level cluster bootstrap (B = 10 000), as everywhere in phase_d.

Usage:
    python3 compare_production.py [after.jsonl]
"""
from __future__ import annotations

import csv
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
PHASE_D = os.path.dirname(HERE)
sys.path.insert(0, PHASE_D)
from score_frozen import evaluate, load_ground_truth, load_runs, paired_recall_diff, score_capture, summarize  # noqa: E402
from stats_ci import fmt_ci  # noqa: E402

TAU = 0.87
AFTER = os.path.join(PHASE_D, "logs", "qwen2vl_integration", "M2_hybrid_full_v2_segment_grounding.jsonl")


def evaluate_after(rows_by_id, manifest, truth, gated, subset):
    rows = []
    for cap in manifest:
        if not subset(cap):
            continue
        rec = rows_by_id[cap["capture_id"]]
        passed = not gated or rec["ocr_conf"] >= TAU
        final = rec["proposed"]["FULL"] if passed and not rec.get("error") else []
        s = score_capture(cap["doc_id"], truth[cap["doc_id"]], final)
        s.update(capture_id=cap["capture_id"], doc=cap["doc_id"], gate_passed=passed, n_gt=len(truth[cap["doc_id"]]))
        rows.append(s)
    return {"rows": rows, **summarize(rows)}


def line(label, s):
    prec = f"{s['precision']:.0%}" if s["matched"] + s["fabricated"] else "n/a"
    return (f"  {label:7s} recall {s['matched']}/{s['gt']} = {s['recall']:.0%} ({fmt_ci(s['recall_boot'])}), "
            f"precision {prec}, unsafe {s['unsafe']}, dosing errors {s['dosing_errors']}, gate pass {s['gate_rate']:.0%}")


def main():
    after_path = sys.argv[1] if len(sys.argv) > 1 else AFTER
    truth = load_ground_truth(os.path.join(PHASE_D, "..", "ground_truth_template.csv"))
    manifest = [m for m in csv.DictReader(open(os.path.join(PHASE_D, "frozen", "manifest.csv"))) if m["condition"] == "clean"]
    runs = load_runs(os.path.join(PHASE_D, "logs", "frozen_replay", "raw"))
    after_rows = {r["capture_id"]: r for r in map(json.loads, open(after_path))}
    for label, sel in (("all 49 (76 meds)", lambda m: True), ("typed (22, 31 meds)", lambda m: m["doc_id"] < "D07"),
                       ("handwritten (27, 45 meds)", lambda m: m["doc_id"] >= "D07")):
        print(label)
        for gated in (True, False):
            before = evaluate("C5", runs, manifest, truth, gated=gated, subset=sel)
            after = evaluate_after(after_rows, manifest, truth, gated, sel)
            d, ci = paired_recall_diff(before, after)
            tag = "gated" if gated else "ungated"
            print(line(f"before", before) + f"  [{tag}]")
            print(line(f"after", after) + f"  [{tag}]")
            print(f"  paired recall difference: {d:+.0%} ({fmt_ci(ci)})")


if __name__ == "__main__":
    main()
