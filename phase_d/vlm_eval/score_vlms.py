#!/usr/bin/env python3
"""
Scores eval_vlms.py's output against the OCR baselines on the same 27 handwritten captures.

  names     ground-truth drug names recoverable from the text (calibrate_threshold.name_in_ocr)
  CER       per handwritten reference line (ocr_eval/handwritten_reference.tsv), semi-global edit
            distance against the capture's whole text, pooled by style — as score_ocr_eval.py
  invented  share of the output's words (letters only, ≥ 4 long) that match nothing on the sheet:
            no word of the document's reference transcription, of the printed template (clinic,
            doctor, field labels) or of the signatures is within a length-scaled edit distance
            (1 for ≤ 6 letters, else 2). A proxy for hallucination, not an exact count — it
            cannot see an invented word that happens to resemble a real one on the sheet.
  time      desktop wall time per capture (x86 CPU, 8 threads) — relative only

Baselines: OCR R0 (current PP-OCRv5 mobile) and R0|R1 on the desktop (logs/ocr_eval) and F34-R0
on the phone. Doc-bootstrap 95% CIs; paired Δ vs desktop R0.

Usage:
    python3 score_vlms.py
"""
from __future__ import annotations

import csv
import json
import os
import re
import statistics
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
PHASE_D = os.path.dirname(HERE)
sys.path.insert(0, PHASE_D)
sys.path.insert(0, os.path.join(PHASE_D, "ocr_eval"))
from calibrate_threshold import levenshtein, name_in_ocr  # noqa: E402
from score_ocr_eval import load_runs as load_ocr_runs, norm, semiglobal  # noqa: E402
from score_prescriptions import load_ground_truth  # noqa: E402
from stats_ci import cluster_bootstrap, fmt_ci, ratio  # noqa: E402

LOGS = os.path.join(PHASE_D, "logs", "vlm_eval")
VLMS = [("smol256", "SmolVLM-256M"), ("smol500", "SmolVLM-500M"), ("internvl1b", "InternVL3-1B"), ("qwen2vl2b", "Qwen2-VL-2B")]
PRINTED = ("GREEN PARK CLINIC Bangalore SUNRISE FAMILY CLINIC HORAMAVU HEALTH CENTER Dr Suresh Kumar Arvind Rao "
           "Meena Iyer Reg No KMC Patient Age Sex Phone Date Diagnosis Vitals Rx Advice Kumar Rao Iyer")


def words(text: str) -> list[str]:
    return [w for w in re.findall(r"[a-z]+", text.lower()) if len(w) >= 4]


def invented(text: str, vocab: set[str]) -> tuple[int, int]:
    ws = words(text)
    bad = 0
    for w in ws:
        tol = 1 if len(w) <= 6 else 2
        if not any(abs(len(w) - len(v)) <= tol and levenshtein(w, v) <= tol for v in vocab):
            bad += 1
    return bad, len(ws)


def main():
    truth = load_ground_truth(os.path.join(PHASE_D, "..", "ground_truth_template.csv"))
    refs = list(csv.DictReader(open(os.path.join(PHASE_D, "ocr_eval", "handwritten_reference.tsv")), delimiter="\t"))
    caps = [m for m in csv.DictReader(open(os.path.join(PHASE_D, "frozen", "manifest.csv")))
            if m["condition"] == "clean" and m["doc_id"] >= "D07"]
    texts = {}
    ocr = load_ocr_runs()
    for tag in ("R0", "R0|R1", "F34-R0"):
        if tag in ocr:
            texts[f"OCR {tag}"] = {cid: (r["ocr_text"], r.get("rec_ms")) for cid, r in ocr[tag].items()}
    for key, label in VLMS:
        for mode in ("lines", "page"):
            p = os.path.join(LOGS, f"{key}.{mode}.jsonl")
            if os.path.exists(p):
                rows = {r["capture_id"]: (r["ocr_text"], r["ms"]) for r in map(json.loads, open(p))}
                if all(m["capture_id"] in rows for m in caps):
                    texts[f"{label} · {mode}"] = rows
    vocab = {}
    for m in caps:
        v = set(words(PRINTED))
        for r in refs:
            if r["doc"] == m["doc_id"]:
                v |= set(words(r["text"]))
        vocab[m["doc_id"]] = v

    per = {}
    for cfg, rows in texts.items():
        for m in caps:
            text, ms = rows[m["capture_id"]]
            gt = [g["med_name"] for g in truth[m["doc_id"]]]
            found = sum(all(name_in_ocr(p, text) for p in n.split("/")) for n in gt)
            t = norm(text)
            cer = {}
            for r in (x for x in refs if x["doc"] == m["doc_id"]):
                e = cer.setdefault(r["style"], [0, 0])
                rn = norm(r["text"])
                e[0] += semiglobal(rn, t); e[1] += len(rn)
            bad, nw = invented(text, vocab[m["doc_id"]])
            per[(cfg, m["capture_id"])] = {"doc": m["doc_id"], "found": found, "n": len(gt), "cer": cer, "bad": bad, "nw": nw, "ms": ms}

    def cl(cfg, key):
        c = {}
        for m in caps:
            p = per[(cfg, m["capture_id"])]
            v = c.setdefault(p["doc"], [0, 0, 0, 0, 0, 0])
            e = [sum(x[0] for x in p["cer"].values()), sum(x[1] for x in p["cer"].values())] if key == "all" else p["cer"].get(key, [0, 0])
            v[0] += e[0]; v[1] += e[1]; v[2] += p["found"]; v[3] += p["n"]; v[4] += p["bad"]; v[5] += p["nw"]
        return c

    out = ["# VLM screen — small vision-language models on the 27 handwritten captures (desktop)\n",
           "Same 27 captures, same reference lines and scoring as `logs/ocr_eval/SCORES.md`. VLM rows: llama.cpp "
           "b9995 llama-server on the desktop CPU, greedy. *lines* = the PaddleOCR detector's rotated line crops; "
           "*page* = the whole photo. In-sample, one writer. Doc-bootstrap 95% CIs; Δ paired vs OCR R0.\n",
           "| Config | Drug names (45) | CER print | CER mixed | CER cursive | CER all | Invented words | Δ names vs R0 | Δ cursive CER vs R0 | Time / capture (median) |",
           "|---|---|---|---|---|---|---|---|---|---|"]
    base_all, base_cur = cl("OCR R0", "all"), cl("OCR R0", "cursive")
    for cfg in texts:
        cells = []
        for key in ("print", "mixed", "cursive", "all"):
            c = cl(cfg, key)
            tot = [sum(v[k] for v in c.values()) for k in range(6)]
            ci = cluster_bootstrap({k: tuple(v) for k, v in c.items()}, lambda t: ratio(t[0], t[1]))
            cells.append(f"{ratio(tot[0], tot[1]):.0%} ({fmt_ci(ci)})")
        a = cl(cfg, "all")
        tot = [sum(v[k] for v in a.values()) for k in range(6)]
        inv = f"{ratio(tot[4], tot[5]):.0%} ({tot[4]}/{tot[5]})"
        if cfg == "OCR R0":
            dn = dc = "—"
        else:
            jn = {d: tuple(base_all[d]) + tuple(a[d]) for d in a}
            f = lambda t: ratio(t[8], t[9]) - ratio(t[2], t[3])
            tn = tuple(sum(v[k] for v in jn.values()) for k in range(12))
            ci = cluster_bootstrap(jn, f)
            dn = f"{f(tn):+.0%} ({ci[0]:+.0%} to {ci[1]:+.0%})"
            c = cl(cfg, "cursive")
            jc = {d: tuple(base_cur[d]) + tuple(c[d]) for d in c}
            g = lambda t: ratio(t[6], t[7]) - ratio(t[0], t[1])
            tc = tuple(sum(v[k] for v in jc.values()) for k in range(12))
            ci = cluster_bootstrap(jc, g)
            dc = f"{g(tc):+.0%} ({ci[0]:+.0%} to {ci[1]:+.0%})"
        ms = [per[(cfg, m["capture_id"])]["ms"] for m in caps if per[(cfg, m["capture_id"])]["ms"]]
        t = f"{statistics.median(ms) / 1000:.1f} s" if ms else "–"
        out.append(f"| {cfg} | {tot[2]}/{tot[3]} | " + " | ".join(cells) + f" | {inv} | {dn} | {dc} | {t} |")

    out.append("\n## Rx lines, D13–D15 c1 (cursive)\n")
    for cid in [m["capture_id"] for m in caps if m["capture_id"].split("_")[1] == "c1" and m["doc_id"] in ("D13", "D14", "D15")]:
        out.append(f"\n**{cid}**\n")
        for cfg, rows in texts.items():
            rx = [l for l in rows[cid][0].split("\n") if re.search(r"mg|tab|tal|cap|day", l, re.I)]
            out.append(f"- {cfg}: " + " ⏎ ".join(f"`{l.strip()}`" for l in rx[:3]))
    report = "\n".join(out)
    open(os.path.join(LOGS, "SCORES.md"), "w").write(report + "\n")
    print(report)


if __name__ == "__main__":
    main()
