#!/usr/bin/env python3
"""
Did the model change improve reading handwritten prescriptions? An ablation over the 27 clean
handwritten captures (D07–D15, 45 medication slots), separating the three things that changed
between the 2026-10-29 production pipeline and the Qwen2-VL-2B one:

  OCR crops     axis-aligned -> rotated boxes (an OCR fix, not a model change)
  re-read       Qwen2-VL-2B reads the Rx lines from the image (the new model's vision)
  extraction    Gemma 3 270M -> Qwen2-VL-2B (the new model's language side)

Stage 1, reading — is each drug name recoverable from the text the extractor is given?
(calibrate_threshold.name_in_ocr, as in the Fix 1 study.)
  axis      capture-time PP-OCRv5 text, axis-aligned crops     frozen/<doc>/<capture>.ocr.txt
  rotated   PP-OCRv5 rotated crops, on the F34                 M2_hybrid_full_v2.jsonl paddle_text
  hybrid    rotated + Qwen2-VL-2B re-read, on the F34          M2_hybrid_full_v2.jsonl ocr_text

Stage 2, extraction — proposed correctly after the production backstop, gated (tau 0.87, as
production) and ungated. All generation ran on the F34 in the app:
  G-axis    Gemma, axis text          raw_099e403/C5_099e403.jsonl   gate: capture-time confidence
  G-rot     Gemma, rotated text       raw_099e403/C7_099e403.jsonl   gate: rotated confidence
  Q-rot     Qwen2-VL, rotated text    <q_rot.jsonl> (config C5 on the <capture>_rot texts)
  Q-hybrid  Qwen2-VL, hybrid text     M2_hybrid_full_v2_segment_grounding.jsonl (production)
The rotated text and its confidence are identical in C7_099e403 and the M2 run on all 27
captures, so G-rot, Q-rot and Q-hybrid share one gate.

Differences are paired over the same captures, with document-level cluster bootstrap 95% CIs.
All in-sample: one writer, the documents the pipeline was tuned on.

Usage:
    python3 eval_handwriting.py <q_rot.jsonl>
"""
from __future__ import annotations

import csv
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
PHASE_D = os.path.dirname(HERE)
sys.path.insert(0, PHASE_D)
from calibrate_threshold import name_in_ocr  # noqa: E402
from score_frozen import load_ground_truth, names_match, score_capture  # noqa: E402
from stats_ci import cluster_bootstrap, fmt_ci, ratio  # noqa: E402

TAU = 0.87
LOGS = os.path.join(PHASE_D, "logs")


def jsonl(path, key=lambda r: r["capture_id"]):
    return {key(r): r for r in map(json.loads, open(path)) if r}


def paired(per_doc_a, per_doc_b, per_doc_n):
    clusters = {d: (per_doc_a[d], per_doc_b[d], per_doc_n[d]) for d in per_doc_n}
    diff = lambda t: ratio(t[1] - t[0], t[2])
    total = tuple(sum(v[i] for v in clusters.values()) for i in range(3))
    return diff(total), cluster_bootstrap(clusters, diff)


def per_doc(counts, caps):
    out = {}
    for c in caps:
        out[c["doc_id"]] = out.get(c["doc_id"], 0) + counts[c["capture_id"]]
    return out


def main():
    q_rot_path = sys.argv[1]
    truth = load_ground_truth(os.path.join(PHASE_D, "..", "ground_truth_template.csv"))
    caps = [m for m in csv.DictReader(open(os.path.join(PHASE_D, "frozen", "manifest.csv")))
            if m["condition"] == "clean" and m["doc_id"] >= "D07"]
    m2 = jsonl(os.path.join(LOGS, "qwen2vl_integration", "M2_hybrid_full_v2.jsonl"))
    q_hyb = jsonl(os.path.join(LOGS, "qwen2vl_integration", "M2_hybrid_full_v2_segment_grounding.jsonl"))
    g_axis = jsonl(os.path.join(LOGS, "frozen_replay", "raw_099e403", "C5_099e403.jsonl"))
    g_rot = jsonl(os.path.join(LOGS, "frozen_replay", "raw_099e403", "C7_099e403.jsonl"))
    q_rot = jsonl(q_rot_path, key=lambda r: r["capture_id"].removesuffix("_rot"))
    n_slots = {c["capture_id"]: len(truth[c["doc_id"]]) for c in caps}
    n_doc = per_doc(n_slots, caps)
    total = sum(n_slots.values())
    print(f"{len(caps)} handwritten captures, {total} medication slots, {len(n_doc)} documents\n")

    # --- Stage 1: reading
    found = lambda name, text: all(name_in_ocr(p, text) for p in name.split("/"))
    texts = {
        "axis": {c["capture_id"]: open(os.path.join(PHASE_D, "frozen", c["doc_id"], c["capture_id"] + ".ocr.txt")).read() for c in caps},
        "rotated": {c["capture_id"]: m2[c["capture_id"]]["paddle_text"] for c in caps},
        "hybrid": {c["capture_id"]: m2[c["capture_id"]]["ocr_text"] for c in caps},
    }
    readable = {k: {c["capture_id"]: sum(found(r["med_name"], t[c["capture_id"]]) for r in truth[c["doc_id"]]) for c in caps}
                for k, t in texts.items()}
    print("Stage 1 — drug names recoverable from the text")
    for k in texts:
        print(f"  {k:8s} {sum(readable[k].values())}/{total}")
    for a, b in (("axis", "rotated"), ("rotated", "hybrid"), ("axis", "hybrid")):
        d, ci = paired(per_doc(readable[a], caps), per_doc(readable[b], caps), n_doc)
        print(f"  {a} -> {b}: {d:+.0%} ({fmt_ci(ci)})")

    # --- Stage 2: extraction
    conf_axis = {c["capture_id"]: float(c["doc_confidence"]) for c in caps}
    conf_rot = {c["capture_id"]: m2[c["capture_id"]]["ocr_conf"] for c in caps}
    cells = {
        "G-axis": (g_axis, conf_axis), "G-rot": (g_rot, conf_rot),
        "Q-rot": (q_rot, conf_rot), "Q-hybrid": (q_hyb, conf_rot),
    }
    print("\nStage 2 — proposed correctly after the production backstop")
    results = {}
    for gated in (True, False):
        tag = "gated" if gated else "ungated"
        for name, (rows, conf) in cells.items():
            matched, fab, unsafe = {}, 0, 0
            for c in caps:
                rec = rows[c["capture_id"]]
                passed = not gated or conf[c["capture_id"]] >= TAU
                final = rec["proposed"]["FULL"] if passed and not rec.get("error") else []
                s = score_capture(c["doc_id"], truth[c["doc_id"]], final)
                matched[c["capture_id"]] = len(s["matched"])
                fab += len(s["fabricated"])
                unsafe += len(s["unsafe_fabricated"])
            results[(name, gated)] = matched
            m = sum(matched.values())
            prec = f"{ratio(m, m + fab):.0%}" if m + fab else "n/a"
            boot = cluster_bootstrap({d: (v, n_doc[d]) for d, v in per_doc(matched, caps).items()}, lambda t: ratio(t[0], t[1]))
            gate = sum(conf[c["capture_id"]] >= TAU for c in caps)
            print(f"  {tag:7s} {name:9s} {m}/{total} = {ratio(m, total):.0%} ({fmt_ci(boot)}), precision {prec}, "
                  f"unsafe {unsafe}" + (f", gate pass {gate}/{len(caps)}" if gated else ""))
        for a, b in (("G-axis", "G-rot"), ("G-rot", "Q-rot"), ("Q-rot", "Q-hybrid"), ("G-axis", "Q-hybrid")):
            d, ci = paired(per_doc(results[(a, gated)], caps), per_doc(results[(b, gated)], caps), n_doc)
            print(f"  {tag:7s} {a} -> {b}: {d:+.0%} ({fmt_ci(ci)})")

    # --- Where production (Q-hybrid, gated) loses the remaining slots
    print("\nProduction (Q-hybrid, gated): where each of the 45 slots ends up")
    buckets = {"matched": 0, "not in the text": 0, "readable, gate rejects the capture": 0,
               "readable and gated in, extraction missed it": 0}
    for c in caps:
        rec = q_hyb[c["capture_id"]]
        passed = conf_rot[c["capture_id"]] >= TAU
        final = rec["proposed"]["FULL"] if passed else []
        for r in truth[c["doc_id"]]:
            if any(names_match(r["med_name"], p["name"]) for p in final):
                buckets["matched"] += 1
            elif not found(r["med_name"], texts["hybrid"][c["capture_id"]]):
                buckets["not in the text"] += 1
            elif not passed:
                buckets["readable, gate rejects the capture"] += 1
            else:
                buckets["readable and gated in, extraction missed it"] += 1
    for k, v in buckets.items():
        print(f"  {k:45s} {v}")


if __name__ == "__main__":
    main()
