#!/usr/bin/env python3
"""
Scores eval_recognizers.py's output (logs/ocr_eval/<config>.jsonl) — OCR-level only, no LLM:

  names   ground-truth drug names recoverable from the OCR text (calibrate_threshold.name_in_ocr;
          combination products need every component), per source/tier and for the three
          running-hand (cursive) sheets D13–D15
  CER     character error rate of each handwritten line in handwritten_reference.tsv (transcribed
          from the photos for this experiment, one transcription per document, tagged
          print / mixed / cursive), against the capture's whole OCR text with free start and end
          (semi-global edit distance), so a line the detector split or merged still counts.
          Lowercased, whitespace removed, "×"→"x", "。"→".". Pooled: total edits / total
          reference characters.
  gate    document confidence ≥ 0.87 (only meaningful for the CTC recognizers it was set for)
  time    desktop recognition time per capture (x86 CPU, 4 threads) — relative cost only

Also scores two derived rows: DEV, the F34's own rotated-crop OCR (C7, build e0e384b) — the
real-hardware anchor for R0 — and R0|R1, per crop whichever of R0/R1 reports the higher
confidence. Intervals: document-level cluster bootstrap; paired differences vs R0.

Usage:
    python3 score_ocr_eval.py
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
from calibrate_threshold import name_in_ocr  # noqa: E402
from score_prescriptions import load_ground_truth  # noqa: E402
from stats_ci import cluster_bootstrap, fmt_ci, ratio  # noqa: E402

LOGS = os.path.join(PHASE_D, "logs", "ocr_eval")
DEVICE_BUILD = "3927420"
CONFIGS = ["F34-R0", "F34-R1", "F34-R0|R1", "F34-R2", "R0", "R1", "R0|R1", "R2", "R3", "R3q", "R4q"]
DESC = {
    "F34-R0": f"F34, PP-OCRv5 mobile rec (build {DEVICE_BUILD})",
    "F34-R1": f"F34, en_PP-OCRv5 mobile rec (build {DEVICE_BUILD})",
    "F34-R0|R1": "F34, R0 or R1 per line, higher confidence",
    "F34-R2": f"F34, PP-OCRv5 server rec (build {DEVICE_BUILD})",
    "R0": "PP-OCRv5 mobile rec (current)",
    "R1": "en_PP-OCRv5 mobile rec",
    "R0|R1": "R0 or R1 per line, higher confidence",
    "R2": "PP-OCRv5 server rec",
    "R3": "TrOCR-small-handwritten fp32",
    "R3q": "TrOCR-small-handwritten int8",
    "R4q": "TrOCR-base-handwritten int8",
}
CURSIVE_DOCS = {"D13", "D14", "D15"}


def norm(s: str) -> str:
    return "".join(s.lower().replace("×", "x").replace("。", ".").split())


def semiglobal(ref: str, text: str) -> int:
    """Edits to make ref appear somewhere in text (free leading/trailing text)."""
    if not ref:
        return 0
    prev = [0] * (len(text) + 1)
    for i in range(1, len(ref) + 1):
        cur = [i] + [0] * len(text)
        r = ref[i - 1]
        for j in range(1, len(text) + 1):
            cur[j] = min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (r != text[j - 1]))
        prev = cur
    return min(prev)


def load_runs():
    runs = {}
    for c in CONFIGS:
        p = os.path.join(LOGS, f"{c}.jsonl")
        if os.path.exists(p):
            runs[c] = {r["capture_id"]: r for r in map(json.loads, open(p))}
    for tag, rec in (("F34-R0", "mobile"), ("F34-R1", "en"), ("F34-R2", "server")):
        p = os.path.join(LOGS, f"device_{DEVICE_BUILD}", f"acc_{rec}_{DEVICE_BUILD}.jsonl")
        if os.path.exists(p):
            runs[tag] = {r["capture_id"]: {"capture_id": r["capture_id"], "ocr_text": r["ocr_text"], "doc_conf": r["ocr_conf"],
                                           "rec_ms": r["ocr_ms"], "lines": r["lines"]} for r in map(json.loads, open(p))}
    for a_tag, b_tag, out_tag in (("R0", "R1", "R0|R1"), ("F34-R0", "F34-R1", "F34-R0|R1")):
        if a_tag not in runs or b_tag not in runs:
            continue
        combo = {}
        for cid, a in runs[a_tag].items():
            b = {l["crop"]: l for l in runs[b_tag][cid]["lines"]}
            al = {l["crop"]: l for l in a["lines"]}
            lines = [max((x for x in (al.get(k), b.get(k)) if x), key=lambda l: l["conf"]) for k in sorted(set(al) | set(b))]
            chars = sum(len(l["text"]) for l in lines)
            combo[cid] = {"capture_id": cid, "ocr_text": "\n".join(l["text"] for l in lines),
                          "doc_conf": sum(l["conf"] * len(l["text"]) for l in lines) / chars if chars else 0.0,
                          "rec_ms": (a["rec_ms"] or 0) + (runs[b_tag][cid]["rec_ms"] or 0)}
        runs[out_tag] = combo
    return runs


def main():
    truth = load_ground_truth(os.path.join(PHASE_D, "..", "ground_truth_template.csv"))
    tier = {d: r[0]["legibility_tier"] for d, r in truth.items()}
    caps = [m for m in csv.DictReader(open(os.path.join(PHASE_D, "frozen", "manifest.csv"))) if m["condition"] == "clean"]
    refs = [r for r in csv.DictReader(open(os.path.join(HERE, "handwritten_reference.tsv")), delimiter="\t")]
    runs = load_runs()
    names = [c for c in CONFIGS if c in runs and all(m["capture_id"] in runs[c] for m in caps)]

    per = {}  # (config, capture) -> metrics
    for c in names:
        for m in caps:
            r = runs[c][m["capture_id"]]
            text = r["ocr_text"]
            gt = [g["med_name"] for g in truth[m["doc_id"]]]
            found = sum(all(name_in_ocr(p, text) for p in n.split("/")) for n in gt)
            cer = {}
            t = norm(text)
            for ref in (x for x in refs if x["doc"] == m["doc_id"]):
                rn = norm(ref["text"])
                e = cer.setdefault(ref["style"], [0, 0])
                e[0] += semiglobal(rn, t); e[1] += len(rn)
            per[(c, m["capture_id"])] = {"doc": m["doc_id"], "tier": tier[m["doc_id"]], "found": found, "n": len(gt),
                                         "cer": cer, "gate": r["doc_conf"] >= 0.87, "ms": r.get("rec_ms")}

    def subset(sel):
        return [m["capture_id"] for m in caps if sel(m)]

    groups = {
        "typed (A)": subset(lambda m: tier[m["doc_id"]] == "clear"),
        "handwritten (C)": subset(lambda m: tier[m["doc_id"]] != "clear"),
        "cursive sheets D13–D15": subset(lambda m: m["doc_id"] in CURSIVE_DOCS),
    }
    out = ["# OCR model experiment — recognizers on identical rotated crops (desktop screen)\n",
           "Detector and crops fixed (PP-OCRv5 mobile det + PaddleOCR rotated-box crops); only the recognizer "
           "changes. 49 clean captures; CER on 79 reference lines transcribed from the handwritten photos. "
           "F34-* rows ran on the phone (CPU, ORT default session; ms = whole OCR call incl. detection); every "
           "other row ran on the desktop (x86, 4 threads; ms = recognition only). Doc-bootstrap 95% CIs; Δ columns "
           "are paired against the desktop R0, or against F34-R0 for F34 rows.\n"]

    out.append("## Drug names recoverable from the OCR text\n")
    out.append("| Config | " + " | ".join(groups) + " | Gate pass τ 0.87 (all 49) | ms / capture, median (F34: whole OCR call; desktop: recognition only) |\n|---|---|---|---|---|---|")
    for c in names:
        cells = []
        for g, ids in groups.items():
            f = sum(per[(c, i)]["found"] for i in ids); n = sum(per[(c, i)]["n"] for i in ids)
            cells.append(f"{f}/{n}")
        gate = sum(per[(c, m['capture_id'])]["gate"] for m in caps)
        ms = [per[(c, m["capture_id"])]["ms"] for m in caps if per[(c, m["capture_id"])]["ms"]]
        out.append(f"| {c} — {DESC[c]} | " + " | ".join(cells) + f" | {gate}/49 | {statistics.median(ms):.0f} |" if ms else
                   f"| {c} — {DESC[c]} | " + " | ".join(cells) + f" | {gate}/49 | – |")

    hand = groups["handwritten (C)"]
    out.append("\n## Character error rate on the handwritten lines (27 captures)\n")
    out.append("| Config | print | mixed | cursive | all handwritten | Δ cursive CER vs R0 (95% CI) | Δ names (handwritten) vs R0 (95% CI) |\n|---|---|---|---|---|---|---|")

    def clusters(c, key):
        cl = {}
        for i in hand:
            p = per[(c, i)]
            v = cl.setdefault(p["doc"], [0, 0, 0, 0])
            e = p["cer"].get(key, [0, 0]) if key != "all" else [sum(x[0] for x in p["cer"].values()), sum(x[1] for x in p["cer"].values())]
            v[0] += e[0]; v[1] += e[1]; v[2] += p["found"]; v[3] += p["n"]
        return cl

    for c in names:
        cells = []
        for key in ("print", "mixed", "cursive", "all"):
            cl = clusters(c, key)
            tot = [sum(v[k] for v in cl.values()) for k in range(4)]
            ci = cluster_bootstrap({k: tuple(v) for k, v in cl.items()}, lambda t: ratio(t[0], t[1]))
            cells.append(f"{ratio(tot[0], tot[1]):.0%} ({fmt_ci(ci)})")
        base = "F34-R0" if c.startswith("F34") else "R0"
        if c == base:
            out.append(f"| {c} | " + " | ".join(cells) + " | — (baseline) | — |")
            continue
        a, b = clusters(base, "cursive"), clusters(c, "cursive")
        joint = {d: tuple(a[d]) + tuple(b[d]) for d in a}
        dc = lambda t: ratio(t[4], t[5]) - ratio(t[0], t[1])
        dn = lambda t: ratio(t[6], t[7]) - ratio(t[2], t[3])
        tot = tuple(sum(v[k] for v in joint.values()) for k in range(8))
        ci_c, ci_n = cluster_bootstrap(joint, dc), cluster_bootstrap(joint, dn)
        out.append(f"| {c} | " + " | ".join(cells) +
                   f" | {dc(tot):+.0%} ({ci_c[0]:+.0%} to {ci_c[1]:+.0%}) | {dn(tot):+.0%} ({ci_n[0]:+.0%} to {ci_n[1]:+.0%}) |")

    out.append("\n## Sample: D14 c1 (cursive) and D11 c1 (block capitals), Rx lines\n")
    for cid in [m["capture_id"] for m in caps if m["capture_id"].startswith(("D14_c1", "D11_c1"))]:
        out.append(f"\n**{cid}**\n")
        for c in names:
            rx = [l for l in runs[c][cid]["ocr_text"].split("\n") if any(k in l.lower() for k in ("mg", "tab", "cap", "tal", "day"))]
            out.append(f"- {c}: " + " ⏎ ".join(f"`{l}`" for l in rx[:4]))
    report = "\n".join(out)
    open(os.path.join(LOGS, "SCORES.md"), "w").write(report + "\n")
    print(report)


if __name__ == "__main__":
    main()
