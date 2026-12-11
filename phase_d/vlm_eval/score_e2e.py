#!/usr/bin/env python3
"""
End-to-end check of the hybrid on the F34: the app's own Gemma 3 270M extraction + backstop
(FrozenReplayReceiver config C5, build 3927420) run on two texts per handwritten capture:

  r0     PP-OCRv5 mobile reading of every line (desktop R0 — the text the hybrid starts from)
  hyb64  the same with the Rx lines and their neighbours replaced by Qwen2-VL-2B's F34 reading
         (64 px crops, dotprod build, fallback guard — score_hybrid.py)

Both arms use the same gate decision (R0's document confidence ≥ 0.87), so the only difference is
the text Gemma reads. Scored with score_frozen.score_capture at the FULL (production) and
FULL_TOLERANT backstop levels; doc-bootstrap CIs; paired Δ hyb64 − r0.

Usage:
    python3 score_e2e.py
"""
from __future__ import annotations

import csv
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
PHASE_D = os.path.dirname(HERE)
sys.path.insert(0, PHASE_D)
from score_frozen import load_ground_truth, score_capture, summarize  # noqa: E402
from stats_ci import cluster_bootstrap, fmt_ci, ratio  # noqa: E402

RUN = os.path.join(PHASE_D, "logs", "vlm_eval", "device", "E2E_hyb_3927420.jsonl")
TAU = 0.87


def main():
    truth = load_ground_truth(os.path.join(PHASE_D, "..", "ground_truth_template.csv"))
    caps = [m for m in csv.DictReader(open(os.path.join(PHASE_D, "frozen", "manifest.csv")))
            if m["condition"] == "clean" and m["doc_id"] >= "D07"]
    r0 = {r["capture_id"]: r for r in map(json.loads, open(os.path.join(PHASE_D, "logs", "ocr_eval", "R0.jsonl")))}
    runs = {}
    for r in map(json.loads, open(RUN)):
        cid, arm = r["capture_id"].rsplit("_", 1)
        runs[(arm, cid)] = r
    out = ["# End-to-end on the F34: Gemma 3 270M extraction on OCR text vs hybrid text (27 handwritten captures)\n",
           "Build 3927420, config C5. Same gate for both arms (R0 document confidence ≥ 0.87). In-sample, one writer.\n"]
    for gated in (True, False):
        out.append(f"\n## {'Gated (τ 0.87 on R0 confidence)' if gated else 'Ungated'}\n")
        out.append("| Text | Backstop | Recall (95% CI) | Precision (95% CI) | Unsafe | Dosing errors | Δ recall vs r0 (95% CI) |\n|---|---|---|---|---|---|---|")
        for level in ("FULL", "FULL_TOLERANT"):
            per_arm = {}
            for arm in ("r0", "hyb64"):
                rows = []
                for m in caps:
                    rec = runs[(arm, m["capture_id"])]
                    passed = (not gated) or r0[m["capture_id"]]["doc_conf"] >= TAU
                    final = rec["proposed"][level] if passed and not rec.get("error") else []
                    s = score_capture(m["doc_id"], truth[m["doc_id"]], final)
                    s.update(capture_id=m["capture_id"], doc=m["doc_id"], n_gt=len(truth[m["doc_id"]]), gate_passed=passed)
                    rows.append(s)
                per_arm[arm] = rows
            for arm in ("r0", "hyb64"):
                s = summarize(per_arm[arm])
                if arm == "r0":
                    d = "—"
                else:
                    cl = {}
                    for a, b in zip(per_arm["r0"], per_arm["hyb64"]):
                        v = cl.setdefault(a["doc"], [0, 0, 0])
                        v[0] += len(a["matched"]); v[1] += len(b["matched"]); v[2] += a["n_gt"]
                    f = lambda t: ratio(t[1] - t[0], t[2])
                    tot = tuple(sum(v[k] for v in cl.values()) for k in range(3))
                    ci = cluster_bootstrap({k: tuple(v) for k, v in cl.items()}, f)
                    d = f"{f(tot):+.0%} ({ci[0]:+.0%} to {ci[1]:+.0%})"
                prec = f"{s['precision']:.0%} ({fmt_ci(s['precision_boot'])})" if s["matched"] + s["fabricated"] else "n/a"
                out.append(f"| {arm} | {level} | {s['matched']}/{s['gt']} = {s['recall']:.0%} ({fmt_ci(s['recall_boot'])}) | {prec} | "
                           f"{s['unsafe']} | {s['dosing_errors']} | {d} |")
    out.append("\n## Per capture (gated, FULL_TOLERANT): final cards\n\n| Capture | r0 | hyb64 |\n|---|---|---|")
    for m in caps:
        passed = r0[m["capture_id"]]["doc_conf"] >= TAU
        cell = lambda arm: ", ".join(f"{c['name']} {c['timesPerDay']}x/{c['durationDays']}d" for c in runs[(arm, m["capture_id"])]["proposed"]["FULL_TOLERANT"]) or "–"
        out.append(f"| {m['capture_id']} {'' if passed else '(gate-rejected)'} | {cell('r0')} | {cell('hyb64')} |")
    report = "\n".join(out)
    open(os.path.join(PHASE_D, "logs", "vlm_eval", "device", "E2E.md"), "w").write(report + "\n")
    print(report)


if __name__ == "__main__":
    main()
