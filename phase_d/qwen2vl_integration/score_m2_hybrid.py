#!/usr/bin/env python3
"""
Milestone 2 check: the live photo path on the 49 clean frozen captures, run on the F34 by
FrozenReplayReceiver config HYBRID — PP-OCRv5 rotated-crop OCR with crops, Qwen2-VL re-reading the
Rx lines (+/-1) at 64 px (HandwritingReader), production extraction (Qwen2-VL-2B + duplicate filter
+ FULL backstop) from that hybrid text.

Gate: the production OCR-confidence gate (tau 0.87) on the rotated-crop OCR confidence the run
recorded; also ungated. Compared with the pre-integration production result on the same captures
(phase_d/FROZEN_REPLAY_RESULTS.md, C5: axis-aligned OCR + Gemma 3 270M, gated 6/76).

Usage:
    python3 score_m2_hybrid.py <M2 jsonl>
"""
from __future__ import annotations

import csv
import json
import os
import statistics
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
PHASE_D = os.path.dirname(HERE)
sys.path.insert(0, PHASE_D)
from score_frozen import load_ground_truth, score_capture, summarize  # noqa: E402
from stats_ci import fmt_ci  # noqa: E402

TAU = 0.87


def main():
    rows = {r["capture_id"]: r for r in map(json.loads, open(sys.argv[1]))}
    truth = load_ground_truth(os.path.join(PHASE_D, "..", "ground_truth_template.csv"))
    caps = [m for m in csv.DictReader(open(os.path.join(PHASE_D, "frozen", "manifest.csv"))) if m["condition"] == "clean"]
    print(f"captures: {len(rows)}; errors: {sum(1 for r in rows.values() if r.get('error'))}")
    for label, sel in (("all 49 (76 meds)", lambda m: True), ("typed (22, 31 meds)", lambda m: m["doc_id"] < "D07"),
                       ("handwritten (27, 45 meds)", lambda m: m["doc_id"] >= "D07")):
        sub = [m for m in caps if sel(m)]
        for gated in (True, False):
            res = []
            for m in sub:
                r = rows[m["capture_id"]]
                passed = (not gated) or r["ocr_conf"] >= TAU
                s = score_capture(m["doc_id"], truth[m["doc_id"]], r["proposed"]["FULL"] if passed and not r.get("error") else [])
                s.update(capture_id=m["capture_id"], doc=m["doc_id"], n_gt=len(truth[m["doc_id"]]), gate_passed=passed)
                res.append(s)
            S = summarize(res)
            prec = f"{S['precision']:.0%} ({fmt_ci(S['precision_boot'])})" if S["matched"] + S["fabricated"] else "n/a"
            print(f"{label:26s} {'gated  ' if gated else 'ungated'}: recall {S['matched']}/{S['gt']} = {S['recall']:.0%} "
                  f"({fmt_ci(S['recall_boot'])}), precision {prec}, unsafe {S['unsafe']}, dosing errors {S['dosing_errors']}, "
                  f"gate pass {S['gate_rate']:.0%}")
    ok = [r for r in rows.values() if not r.get("error")]
    total = [(r["ocr_ms"] + r["vlm_ms"] + (r.get("generate_ms") or 0)) / 1000 for r in ok]
    q = lambda xs: f"median {statistics.median(xs):.1f} s, p90 {sorted(xs)[int(0.9 * len(xs))]:.1f} s, max {max(xs):.1f} s"
    print(f"OCR: {q([r['ocr_ms'] / 1000 for r in ok])}")
    print(f"VLM re-read: {q([r['vlm_ms'] / 1000 for r in ok])}; lines re-read median {statistics.median(r['reread'] for r in ok)}, "
          f"fallbacks to OCR {sum(r['fallbacks'] for r in ok)}/{sum(r['reread'] for r in ok)}")
    print(f"extraction: {q([(r.get('generate_ms') or 0) / 1000 for r in ok])}")
    print(f"whole photo (OCR + re-read + extraction): {q(total)}")


if __name__ == "__main__":
    main()
