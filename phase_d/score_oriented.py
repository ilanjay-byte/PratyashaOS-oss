#!/usr/bin/env python3
"""
Fix 1 follow-up to FROZEN_REPLAY_RESULTS.md — PaddleOCR rotated-box crops (C7) vs the current
axis-aligned crops, both on build 099e403 so no table mixes builds:

  C5  C5_099e403     saved capture-time PaddleOCR text (axis-aligned) + production extraction
  C7  C7_099e403     PaddleOCR re-run on the frozen JPEG with orientedBoxes = true + production
                     extraction, gated on its own re-OCR confidence at the unchanged tau 0.87
  REOCR_099e403      axis-aligned re-OCR on this build: must equal the saved text (shows the
                     flag-off path is untouched)
  Q7  Q7_099e403     Qwen3-0.6B (config Q5) on C7's rotated-crop OCR text, handwritten captures
                     only (D07–D15); its inputs were pushed as <capture_id>_rot.ocr.txt, so it is
                     re-keyed here and gated on C7's re-OCR confidence

Writes logs/frozen_replay/oriented/{SCORES.md,OCR.md}. The scoring itself is score_frozen.py's,
unchanged.

Usage:
    python3 score_oriented.py
"""
from __future__ import annotations

import json
import os
import sys

import score_frozen
from calibrate_threshold import name_in_ocr
from stats_ci import cluster_bootstrap, fmt_ci, ratio

HERE = os.path.dirname(os.path.abspath(__file__))
BUILD = "099e403"
RAW = os.path.join(HERE, "logs", "frozen_replay", f"raw_{BUILD}")
OUT = os.path.join(HERE, "logs", "frozen_replay", "oriented")


def ocr_report() -> str:
    runs = score_frozen.load_runs(RAW)
    truth = score_frozen.load_ground_truth(os.path.join(HERE, "..", "ground_truth_template.csv"))
    caps = [m for m in score_frozen.load_manifest() if m["condition"] == "clean"]
    found = lambda name, text: all(name_in_ocr(p, text) for p in name.split("/"))
    out = [f"# OCR-level effect of rotated-box crops (build `{BUILD}`, {len(caps)} clean captures)\n"]
    same = sum(runs["REOCR_" + BUILD][(m["capture_id"], 1)]["ocr_text"] ==
               open(os.path.join(HERE, "frozen", m["doc_id"], m["capture_id"] + ".ocr.txt")).read() for m in caps)
    out.append(f"Flag off (axis-aligned) re-OCR on this build identical to the capture-time text: **{same}/{len(caps)}**.\n")
    out.append("Drug names recoverable from the OCR text (calibrate_threshold.name_in_ocr; combination "
               "products need every component), and OCR-gate pass at τ 0.87:\n")
    out.append("| Subset | Names, axis-aligned | Names, rotated (95% CI of Δ) | Gate pass, axis | Gate pass, rotated |\n|---|---|---|---|---|")
    tier = {d: r[0]["legibility_tier"] for d, r in truth.items()}
    per_capture = []
    for m in caps:
        axis = open(os.path.join(HERE, "frozen", m["doc_id"], m["capture_id"] + ".ocr.txt")).read()
        rec = runs["C7_" + BUILD][(m["capture_id"], 1)]
        names = [r["med_name"] for r in truth[m["doc_id"]]]
        per_capture.append({
            "capture_id": m["capture_id"], "doc": m["doc_id"], "tier": tier[m["doc_id"]], "n": len(names),
            "axis": [n for n in names if found(n, axis)], "rot": [n for n in names if found(n, rec["ocr_text"])],
            "axis_conf": float(m["doc_confidence"]), "rot_conf": rec["ocr_conf"],
        })
    for label, sel in (("all", lambda c: True), ("A typed, clear", lambda c: c["tier"] == "clear"),
                       ("C hand, average", lambda c: c["tier"] == "average"), ("C hand, poor", lambda c: c["tier"] == "poor"),
                       ("C hand, all", lambda c: c["tier"] != "clear")):
        sub = [c for c in per_capture if sel(c)]
        n = sum(c["n"] for c in sub)
        a = sum(len(c["axis"]) for c in sub)
        r = sum(len(c["rot"]) for c in sub)
        clusters = {}
        for c in sub:
            v = clusters.setdefault(c["doc"], [0, 0, 0])
            v[0] += len(c["axis"]); v[1] += len(c["rot"]); v[2] += c["n"]
        ci = cluster_bootstrap({k: tuple(v) for k, v in clusters.items()}, lambda t: ratio(t[1] - t[0], t[2]))
        ga = sum(c["axis_conf"] >= 0.87 for c in sub)
        gr = sum(c["rot_conf"] >= 0.87 for c in sub)
        out.append(f"| {label} | {a}/{n} | {r}/{n} ({r - a:+d}; Δ {fmt_ci(ci)}) | {ga}/{len(sub)} | {gr}/{len(sub)} |")
    out.append("\n## Per capture (where anything differs)\n\n| Capture | Names axis | Names rotated | Conf axis | Conf rotated |\n|---|---|---|---|---|")
    for c in per_capture:
        if c["axis"] != c["rot"] or (c["axis_conf"] >= 0.87) != (c["rot_conf"] >= 0.87):
            out.append(f"| {c['capture_id']} | {', '.join(c['axis']) or '–'} | {', '.join(c['rot']) or '–'} | "
                       f"{c['axis_conf']:.3f} | {c['rot_conf']:.3f} |")
    json.dump(per_capture, open(os.path.join(OUT, "ocr_per_capture.json"), "w"), indent=1)
    return "\n".join(out)


def qwen_report() -> str:
    path = os.path.join(RAW, f"Q7_{BUILD}.jsonl")
    if not os.path.exists(path):
        return ""
    runs = score_frozen.load_runs(RAW)
    c7 = runs[f"C7_{BUILD}"]
    q7 = {}
    for (cid, rep), r in runs[f"Q7_{BUILD}"].items():
        base = cid.removesuffix("_rot")
        q7[(base, rep)] = {**r, "capture_id": base, "ocr_conf": c7[(base, 1)]["ocr_conf"]}
    runs[f"Q7_{BUILD}"] = q7
    truth = score_frozen.load_ground_truth(os.path.join(HERE, "..", "ground_truth_template.csv"))
    tier = {d: r[0]["legibility_tier"] for d, r in truth.items()}
    manifest = score_frozen.load_manifest()
    score_frozen.CONFIGS["Q7"] = (f"Q7_{BUILD}", "FULL", "replay", score_frozen.TAU_PADDLE)
    score_frozen.CONFIGS["C7r"] = (f"C7_{BUILD}", "FULL", "replay", score_frozen.TAU_PADDLE)
    out = [f"# Qwen3-0.6B vs Gemma 3 270M on rotated-crop OCR — handwritten captures (build `{BUILD}`)\n",
           "Both read the same C7 OCR text; gate = C7's re-OCR confidence at τ 0.87. Qwen runs with its own "
           "chat template (system turn + /no_think), so this is model + template, as in E4.\n"]
    results = {}
    for label, sel in (("C hand, all", lambda c: tier[c["doc_id"]] != "clear"),
                       ("C hand, average", lambda c: tier[c["doc_id"]] == "average"),
                       ("C hand, poor", lambda c: tier[c["doc_id"]] == "poor")):
        for gated in (True, False):
            out.append(f"\n## {label} — {'gated' if gated else 'ungated'}\n")
            out.append(score_frozen.HEADER)
            for n, desc in (("C7r", "Gemma 3 270M"), ("Q7", "Qwen3-0.6B")):
                r = score_frozen.evaluate(n, runs, manifest, truth, gated=gated,
                                          subset=lambda c: c["condition"] == "clean" and sel(c))
                results[(label, gated, n)] = r
                out.append(score_frozen.table_row(f"{n} — {desc}", r))
            d, ci = score_frozen.paired_recall_diff(results[(label, gated, "C7r")], results[(label, gated, "Q7")])
            out.append(f"\nPaired Δ recall (Qwen − Gemma): {d:+.0%} ({ci[0]:+.0%} to {ci[1]:+.0%})")
    out.append("\n## Per capture (ungated final output)\n\n| Capture | Gate | Gemma final | Qwen final | Qwen raw |\n|---|---|---|---|---|")
    g = {r["capture_id"]: r for r in results[("C hand, all", False, "C7r")]["rows"]}
    for r in results[("C hand, all", False, "Q7")]["rows"]:
        cid = r["capture_id"]
        raw = runs[f"Q7_{BUILD}"][(cid, 1)]["raw"] or ""
        fmt = lambda x: ", ".join([m["med"] + " ✓" for m in x["matched"]] + x["fabricated"]) or "–"
        out.append(f"| {cid} | {'pass' if r['conf'] >= 0.87 else 'reject'} | {fmt(g[cid])} | {fmt(r)} | `{raw[:120]}` |")
    gen = sorted(r["generate_ms"] for r in q7.values() if r.get("generate_ms"))
    if gen:
        out.append(f"\nQwen generate time: median {gen[len(gen) // 2] / 1000:.1f} s, max {gen[-1] / 1000:.1f} s.")
    return "\n".join(out)


def main():
    score_frozen.BUILD = BUILD
    score_frozen.CONFIGS = {
        "C5": (f"C5_{BUILD}", "FULL", "saved", score_frozen.TAU_PADDLE),
        "C7": (f"C7_{BUILD}", "FULL", "replay", score_frozen.TAU_PADDLE),
    }
    score_frozen.DESC = {
        "C5": "axis-aligned crops, saved text (production)",
        "C7": "rotated-box crops, re-OCR (Fix 1)",
    }
    os.makedirs(OUT, exist_ok=True)
    sys.argv = [sys.argv[0], "--raw", RAW, "--out", OUT]
    score_frozen.main()
    report = ocr_report()
    open(os.path.join(OUT, "OCR.md"), "w").write(report + "\n")
    print(report)
    q = qwen_report()
    if q:
        open(os.path.join(OUT, "QWEN.md"), "w").write(q + "\n")
        print(q)


if __name__ == "__main__":
    main()
