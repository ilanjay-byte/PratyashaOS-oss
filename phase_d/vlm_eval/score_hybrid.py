#!/usr/bin/env python3
"""
Hybrid PaddleOCR + Qwen2-VL-2B, scored from the F34 runs of device_vlm.py.

Per handwritten capture, the hybrid text is the PP-OCRv5 mobile reading of every line (desktop R0,
logs/ocr_eval/R0.jsonl — the crops make_device_crops.py cut) with the Rx lines and their
neighbours replaced by Qwen2-VL-2B's reading *on the phone*. Fallback guard: when the VLM output
is box coordinates ("(10,10),(985,90)"), empty, or has no letter or digit, the OCR reading stays.
The number of fallbacks is reported.

Metrics as score_vlms.py: drug names, CER on the reference lines by style, invented words. Time per
capture = sum of the phone's wall time over that capture's crops (the OCR itself, ~2 s on the F34,
comes on top). Compared against OCR R0 alone, F34 OCR, and the desktop Qwen2-VL run that re-read
every line.

Also writes <out>/<capture_id>_hyb_<run>.ocr.txt and <capture_id>_r0.ocr.txt for the end-to-end
Gemma replay.

Usage:
    python3 score_hybrid.py --runs f34_dotprod_t4_h64,f34_dotprod_t4_full [--texts-out DIR]
"""
from __future__ import annotations

import argparse
import csv
import json
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
PHASE_D = os.path.dirname(HERE)
sys.path.insert(0, PHASE_D)
sys.path.insert(0, os.path.join(PHASE_D, "ocr_eval"))
from calibrate_threshold import name_in_ocr  # noqa: E402
from score_ocr_eval import load_runs, norm, semiglobal  # noqa: E402
from score_prescriptions import load_ground_truth  # noqa: E402
from stats_ci import cluster_bootstrap, fmt_ci, ratio  # noqa: E402
import score_vlms as SV  # noqa: E402

DEV = os.path.join(PHASE_D, "logs", "vlm_eval", "device")
BOX = re.compile(r"^\s*\(?\s*\d+\s*,\s*\d+\s*\)?\s*,?\s*\(?\s*\d+\s*,\s*\d+")


def usable(text: str) -> bool:
    return bool(text.strip()) and not BOX.match(text) and re.search(r"[A-Za-z0-9]", text) is not None


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--runs", required=True)
    ap.add_argument("--texts-out")
    args = ap.parse_args()
    truth = load_ground_truth(os.path.join(PHASE_D, "..", "ground_truth_template.csv"))
    refs = list(csv.DictReader(open(os.path.join(PHASE_D, "ocr_eval", "handwritten_reference.tsv")), delimiter="\t"))
    caps = [m for m in csv.DictReader(open(os.path.join(PHASE_D, "frozen", "manifest.csv")))
            if m["condition"] == "clean" and m["doc_id"] >= "D07"]
    r0 = {r["capture_id"]: r for r in map(json.loads, open(os.path.join(PHASE_D, "logs", "ocr_eval", "R0.jsonl")))}
    ocr = load_runs()
    texts = {"OCR R0 (desktop)": {c: (r0[c]["ocr_text"], None) for c in r0},
             "OCR F34-R0": {c: (ocr["F34-R0"][c]["ocr_text"], ocr["F34-R0"][c]["rec_ms"] / 1000) for c in ocr["F34-R0"]}}
    q = {r["capture_id"]: r for r in map(json.loads, open(os.path.join(PHASE_D, "logs", "vlm_eval", "qwen2vl2b.lines.jsonl")))}
    texts["Qwen2-VL every line (desktop)"] = {c: (q[c]["ocr_text"], q[c]["ms"] / 1000) for c in q}
    fallbacks = {}
    for run in args.runs.split(","):
        rows = [json.loads(l) for l in open(os.path.join(DEV, f"{run}.jsonl"))]
        by = {}
        for r in rows:
            by.setdefault(r["capture_id"], {})[r["crop"]] = r
        out, fb = {}, 0
        for m in caps:
            cid = m["capture_id"]
            vl = by.get(cid, {})
            lines = []
            for l in r0[cid]["lines"]:
                v = vl.get(l["crop"])
                if v and usable(v["text"]):
                    lines.append(v["text"])
                else:
                    fb += bool(v)
                    lines.append(l["text"])
            out[cid] = ("\n".join(lines), sum(v["wall_s"] for v in vl.values()))
            if args.texts_out:
                os.makedirs(args.texts_out, exist_ok=True)
                open(os.path.join(args.texts_out, f"{cid}_hyb_{run}.ocr.txt"), "w").write(out[cid][0])
                open(os.path.join(args.texts_out, f"{cid}_r0.ocr.txt"), "w").write(r0[cid]["ocr_text"])
        label = f"Hybrid · F34 {run.replace('f34_', '')}"
        texts[label] = out
        fallbacks[label] = (fb, len(rows))

    def stats(cfg):
        c = {}
        for m in caps:
            text = texts[cfg][m["capture_id"]][0]
            d = m["doc_id"]
            v = c.setdefault(d, {"found": 0, "n": 0, "bad": 0, "nw": 0, "cer": {}})
            gt = [g["med_name"] for g in truth[d]]
            v["found"] += sum(all(name_in_ocr(p, text) for p in n.split("/")) for n in gt); v["n"] += len(gt)
            vocab = set(SV.words(SV.PRINTED)); [vocab.update(SV.words(r["text"])) for r in refs if r["doc"] == d]
            b, nw = SV.invented(text, vocab); v["bad"] += b; v["nw"] += nw
            t = norm(text)
            for r in (x for x in refs if x["doc"] == d):
                e = v["cer"].setdefault(r["style"], [0, 0]); rn = norm(r["text"])
                e[0] += semiglobal(rn, t); e[1] += len(rn)
        return c

    base = stats("OCR R0 (desktop)")
    out = ["# Hybrid PaddleOCR + Qwen2-VL-2B on the F34 — 27 handwritten captures\n",
           "Hybrid rows: Qwen2-VL-2B re-reads only the Rx lines and their neighbours (106 crops, 3–8 per capture; none "
           "on D07, whose Rx line the detector never finds) on the phone (llama.cpp b9995 llama-server, dotprod build, "
           "4 threads); every other line keeps its PP-OCRv5 reading. Time = phone VLM seconds per capture on top of "
           "OCR. In-sample, one writer. Δ paired vs OCR R0 (desktop); doc-bootstrap 95% CIs.\n",
           "| Config | Drug names (45) | Δ names | CER cursive | CER all | Invented words | VLM fallbacks | Time / capture |",
           "|---|---|---|---|---|---|---|---|"]
    for cfg in texts:
        s = stats(cfg)
        names = (sum(v["found"] for v in s.values()), sum(v["n"] for v in s.values()))
        joint = {d: (base[d]["found"], base[d]["n"], s[d]["found"], s[d]["n"]) for d in s}
        f = lambda t: ratio(t[2], t[3]) - ratio(t[0], t[1])
        tot = tuple(sum(v[k] for v in joint.values()) for k in range(4))
        ci = cluster_bootstrap(joint, f)
        dn = "—" if cfg == "OCR R0 (desktop)" else f"{f(tot):+.0%} ({ci[0]:+.0%} to {ci[1]:+.0%})"
        cer = lambda key: [sum(v["cer"].get(key, [0, 0])[k] for v in s.values()) for k in (0, 1)]
        allc = [sum(sum(e[k] for e in v["cer"].values()) for v in s.values()) for k in (0, 1)]
        ccl = {d: tuple(v["cer"].get("cursive", [0, 0])) for d, v in s.items()}
        cc = cer("cursive")
        bad, nw = sum(v["bad"] for v in s.values()), sum(v["nw"] for v in s.values())
        ts = sorted(t for _, t in (texts[cfg][m["capture_id"]] for m in caps) if t is not None)
        tt = f"median {ts[len(ts) // 2]:.0f} s (max {ts[-1]:.0f})" if ts else "–"
        fb = f"{fallbacks[cfg][0]}/{fallbacks[cfg][1]}" if cfg in fallbacks else "–"
        out.append(f"| {cfg} | {names[0]}/{names[1]} | {dn} | {ratio(cc[0], cc[1]):.0%} ({fmt_ci(cluster_bootstrap(ccl, lambda t: ratio(t[0], t[1])))}) | "
                   f"{ratio(allc[0], allc[1]):.0%} | {ratio(bad, nw):.0%} ({bad}/{nw}) | {fb} | {tt} |")
    report = "\n".join(out)
    open(os.path.join(DEV, "HYBRID.md"), "w").write(report + "\n")
    print(report)


if __name__ == "__main__":
    main()
