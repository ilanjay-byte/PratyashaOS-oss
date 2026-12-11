#!/usr/bin/env python3
"""
E2 — what production actually did during the 2026-10-29 controlled capture session (build
f1f56f0), scored from the SUGGEST cards it created (post-backstop values), per capture.

Captures the live session never extracted are reported, not scored as zero-recall extractions:
gate-rejected captures *are* production behaviour (the gate is part of the pipeline) and count
as "nothing proposed"; the 4 D02 captures lost to the category auto-mute are a session artefact
and are excluded from the live table (all 52 are replayed in E1 regardless).

Usage:
    python3 e2_live.py
"""
from __future__ import annotations

import csv
import json
import os
from collections import Counter

from score_frozen import load_ground_truth, score_capture, summarize
from stats_ci import fmt_ci

HERE = os.path.dirname(os.path.abspath(__file__))


def main():
    truth = load_ground_truth(os.path.join(HERE, "..", "ground_truth_template.csv"))
    tier = {d: r[0]["legibility_tier"] for d, r in truth.items()}
    rows, outcomes = [], Counter()
    for m in csv.DictReader(open(os.path.join(HERE, "frozen", "manifest.csv"))):
        rec = json.load(open(os.path.join(HERE, "frozen", m["doc_id"], m["capture_id"] + ".json")))
        outcomes[(m["condition"], rec["outcome"])] += 1
        if m["condition"] != "clean" or rec["outcome"] == "muted_not_extracted":
            continue
        final = [{"name": c["params"]["name"], "dose": c["params"]["dose"],
                  "timesPerDay": int(c["params"]["timesPerDay"]), "durationDays": int(c["params"]["durationDays"])}
                 for c in rec["final_cards"]]
        s = score_capture(m["doc_id"], truth[m["doc_id"]], final)
        s.update(capture_id=m["capture_id"], doc=m["doc_id"], n_gt=len(truth[m["doc_id"]]),
                 gate_passed=rec["gate_passed"], tier=tier[m["doc_id"]], raw=rec["gemma_raw"],
                 dropped=rec["backstop_dropped"])
        rows.append(s)
    out = ["# E2 — live production behaviour during the capture session (build `f1f56f0`)\n",
           "Outcomes over all 52 captures: " + ", ".join(f"{k[0]}/{k[1]}: {v}" for k, v in sorted(outcomes.items())) + "\n",
           "| Subset | Captures | OCR-gate pass | Recall (doc-bootstrap 95% CI) | Precision | Unsafe fabrications | Dosing errors |",
           "|---|---|---|---|---|---|---|"]
    for label, sel in (("all clean, non-muted", lambda r: True), ("clear (A typed)", lambda r: r["tier"] == "clear"),
                       ("average (C hand)", lambda r: r["tier"] == "average"), ("poor (C hand)", lambda r: r["tier"] == "poor")):
        sub = [r for r in rows if sel(r)]
        s = summarize(sub)
        out.append(f"| {label} | {s['captures']} | {s['gate_rate']:.0%} ({fmt_ci(s['gate_boot'])}) | "
                   f"{s['matched']}/{s['gt']} = {s['recall']:.0%} ({fmt_ci(s['recall_boot'])}) | "
                   f"{s['precision']:.0%} ({fmt_ci(s['precision_boot'])}) | {s['unsafe']} | {s['dosing_errors']} |"
                   if s["matched"] + s["fabricated"] else
                   f"| {label} | {s['captures']} | {s['gate_rate']:.0%} | 0/{s['gt']} = 0% ({fmt_ci(s['recall_boot'])}) | n/a (nothing proposed) | 0 | 0 |")
    out.append("\n## Per capture\n\n| Capture | Gate | Gemma raw | Backstop dropped | Matched | Fabricated in output | Dosing errors |\n|---|---|---|---|---|---|---|")
    for r in rows:
        out.append(f"| {r['capture_id']} | {'pass' if r['gate_passed'] else 'reject'} | `{r['raw'] or '–'}` | "
                   f"{', '.join(r['dropped']) or '–'} | {', '.join(m['med'] for m in r['matched']) or '–'} | "
                   f"{', '.join(r['fabricated']) or '–'} | "
                   f"{'; '.join(f'{m[chr(109)+chr(101)+chr(100)]}' for m in r['dosing_errors']) or '–'} |")
    report = "\n".join(out)
    os.makedirs(os.path.join(HERE, "logs", "frozen_replay"), exist_ok=True)
    open(os.path.join(HERE, "logs", "frozen_replay", "E2_LIVE.md"), "w").write(report + "\n")
    print(report)


if __name__ == "__main__":
    main()
