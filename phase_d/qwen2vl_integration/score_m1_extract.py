#!/usr/bin/env python3
"""
Milestone 1 check: prescription extraction through the app's production PrescriptionParser
(Qwen2-VL-2B via Qwen2VlEngine, cached EXTRACT sequence, duplicate filter, FULL backstop) on the
F34, run by FrozenReplayReceiver config C5 over the same 49 texts the evaluation used
(phase_d/vlm_eval/EXTRACTION.md, on branch qwen2vl-extraction): the 27 handwritten hybrid texts
(<capture>_hyb64) and the 22 typed PP-OCRv5 texts (<capture>_r0t).

Reports recall/precision/unsafe/dosing errors gated (PP-OCRv5 document confidence >= 0.87) and
ungated, the app's per-text time, and how many raw outputs equal the desktop evaluation's
(desk_X1 / desk_X1_typed, read with `git show` from qwen2vl-extraction).

Usage:
    python3 score_m1_extract.py <M1 jsonl>
"""
from __future__ import annotations

import csv
import json
import os
import statistics
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
PHASE_D = os.path.dirname(HERE)
sys.path.insert(0, PHASE_D)
from score_frozen import load_ground_truth, score_capture, summarize  # noqa: E402
from stats_ci import fmt_ci  # noqa: E402

EVAL_BRANCH = "qwen2vl-extraction"


def git_jsonl(path):
    out = subprocess.run(["git", "-C", PHASE_D, "show", f"{EVAL_BRANCH}:phase_d/{path}"], capture_output=True, text=True, check=True).stdout
    return [json.loads(l) for l in out.splitlines() if l.strip()]


def main():
    rows = {}
    for r in map(json.loads, open(sys.argv[1])):
        for suf in ("_hyb64", "_r0t"):
            if r["capture_id"].endswith(suf):
                rows[r["capture_id"][: -len(suf)]] = r
    truth = load_ground_truth(os.path.join(PHASE_D, "..", "ground_truth_template.csv"))
    caps = [m for m in csv.DictReader(open(os.path.join(PHASE_D, "frozen", "manifest.csv"))) if m["condition"] == "clean"]
    r0 = {r["capture_id"]: r for r in map(json.loads, open(os.path.join(PHASE_D, "logs", "ocr_eval", "R0.jsonl")))}
    desk = {r["capture_id"]: r["raw"] for r in git_jsonl("logs/vlm_eval/extract/desk_X1.jsonl") + git_jsonl("logs/vlm_eval/extract/desk_X1_typed.jsonl")}
    print(f"texts: {len(rows)}; errors: {sum(1 for r in rows.values() if r.get('error'))}")
    for label, sel in (("handwritten (27, 45 meds)", lambda m: m["doc_id"] >= "D07"), ("typed (22, 31 meds)", lambda m: m["doc_id"] < "D07")):
        sub = [m for m in caps if sel(m)]
        for gated in (True, False):
            res = []
            for m in sub:
                rec = rows[m["capture_id"]]
                passed = (not gated) or r0[m["capture_id"]]["doc_conf"] >= 0.87
                s = score_capture(m["doc_id"], truth[m["doc_id"]], rec["proposed"]["FULL"] if passed else [])
                s.update(capture_id=m["capture_id"], doc=m["doc_id"], n_gt=len(truth[m["doc_id"]]), gate_passed=passed)
                res.append(s)
            S = summarize(res)
            prec = f"{S['precision']:.0%}" if S["matched"] + S["fabricated"] else "n/a"
            print(f"{label:28s} {'gated  ' if gated else 'ungated'}: recall {S['matched']}/{S['gt']} = {S['recall']:.0%} "
                  f"({fmt_ci(S['recall_boot'])}), precision {prec}, unsafe {S['unsafe']}, dosing errors {S['dosing_errors']}")
    same = sum(desk.get(c) == r["raw"] for c, r in rows.items())
    gen = sorted(r["generate_ms"] / 1000 for r in rows.values() if r.get("generate_ms"))
    print(f"raw output identical to the desktop evaluation: {same}/{len(rows)}")
    print(f"app time per text: median {statistics.median(gen):.1f} s, p90 {gen[int(0.9 * len(gen))]:.1f} s, max {gen[-1]:.1f} s; "
          f"first call load {max(r['load_ms'] for r in rows.values()) / 1000:.1f} s")


if __name__ == "__main__":
    main()
