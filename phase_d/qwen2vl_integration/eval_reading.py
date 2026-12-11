#!/usr/bin/env python3
"""
How accurately is the handwritten text read? Character error rate (CER) and invented words on the
27 clean handwritten captures, for the three texts the app has produced on the F34:

  axis      capture-time PP-OCRv5 text, axis-aligned crops (2026-10-29 production)
  rotated   PP-OCRv5 rotated-box crops (M2_hybrid_full_v2.jsonl paddle_text)
  hybrid    rotated + Qwen2-VL-2B re-reading the Rx lines ±1 (M2_hybrid_full_v2.jsonl ocr_text;
            production now)

Metrics exactly as phase_d/vlm_eval (score_vlms.py / score_hybrid.py):
  CER       per handwritten reference line (ocr_eval/handwritten_reference.tsv), semi-global edit
            distance against the capture's whole text, pooled by writing style; "Rx lines" pools
            the prescription lines ("1. Tab ...", "x 10 days"), the lines the re-read targets
  invented  share of the output's words (letters only, >= 4 long) that match nothing on the sheet
Differences are paired over the same captures, document-level cluster bootstrap 95% CIs.
In-sample: one writer, and the CER references are the author's own transcriptions.

Usage:
    python3 eval_reading.py
"""
from __future__ import annotations

import csv
import json
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
PHASE_D = os.path.dirname(HERE)
sys.path.insert(0, PHASE_D)
sys.path.insert(0, os.path.join(PHASE_D, "ocr_eval"))
sys.path.insert(0, os.path.join(PHASE_D, "vlm_eval"))
from score_ocr_eval import norm, semiglobal  # noqa: E402
from stats_ci import cluster_bootstrap, fmt_ci, ratio  # noqa: E402
import score_vlms as SV  # noqa: E402

RX_LINE = re.compile(r"^\s*(\d\.|x\s*\d)", re.IGNORECASE)


def main():
    refs = list(csv.DictReader(open(os.path.join(PHASE_D, "ocr_eval", "handwritten_reference.tsv")), delimiter="\t"))
    for r in refs:
        r["group"] = "Rx lines" if RX_LINE.match(r["text"]) else None
    caps = [m for m in csv.DictReader(open(os.path.join(PHASE_D, "frozen", "manifest.csv")))
            if m["condition"] == "clean" and m["doc_id"] >= "D07"]
    m2 = {r["capture_id"]: r for r in map(json.loads, open(os.path.join(PHASE_D, "logs", "qwen2vl_integration", "M2_hybrid_full_v2.jsonl")))}
    texts = {
        "axis": {c["capture_id"]: open(os.path.join(PHASE_D, "frozen", c["doc_id"], c["capture_id"] + ".ocr.txt")).read() for c in caps},
        "rotated": {c["capture_id"]: m2[c["capture_id"]]["paddle_text"] for c in caps},
        "hybrid": {c["capture_id"]: m2[c["capture_id"]]["ocr_text"] for c in caps},
    }
    groups = ["cursive", "mixed", "print", "Rx lines", "all"]
    n_rx = sum(1 for r in refs if r["group"])
    by_style = ", ".join(f"{s} {sum(r['style'] == s for r in refs)}" for s in ("cursive", "mixed", "print"))
    print(f"{len(caps)} handwritten captures; {len(refs)} reference lines ({by_style}; Rx lines {n_rx})\n")

    # per source: doc -> group -> [errors, chars]; doc -> [invented, words]
    stats = {}
    for src, by_cap in texts.items():
        cer, inv = {}, {}
        for c in caps:
            d = c["doc_id"]
            text = by_cap[c["capture_id"]]
            t = norm(text)
            for r in (x for x in refs if x["doc"] == d):
                rn = norm(r["text"])
                e = semiglobal(rn, t)
                for g in (r["style"], r["group"], "all"):
                    if g:
                        v = cer.setdefault(d, {}).setdefault(g, [0, 0])
                        v[0] += e; v[1] += len(rn)
            vocab = set(SV.words(SV.PRINTED))
            for r in (x for x in refs if x["doc"] == d):
                vocab.update(SV.words(r["text"]))
            b, nw = SV.invented(text, vocab)
            w = inv.setdefault(d, [0, 0]); w[0] += b; w[1] += nw
        stats[src] = (cer, inv)

    print("| Text | " + " | ".join(f"CER {g}" for g in groups) + " | Invented words |")
    print("|---|" + "---|" * (len(groups) + 1))
    for src, (cer, inv) in stats.items():
        cells = []
        for g in groups:
            cl = {d: tuple(v.get(g, [0, 0])) for d, v in cer.items() if v.get(g, [0, 0])[1]}
            e = sum(v[0] for v in cl.values()); n = sum(v[1] for v in cl.values())
            cells.append(f"{ratio(e, n):.1%} ({fmt_ci(cluster_bootstrap(cl, lambda t: ratio(t[0], t[1])))})")
        b = sum(v[0] for v in inv.values()); nw = sum(v[1] for v in inv.values())
        print(f"| {src} | " + " | ".join(cells) + f" | {ratio(b, nw):.1%} ({b}/{nw}) |")

    print("\nPaired change in CER (negative = fewer errors), doc-bootstrap 95% CI")
    for a, b in (("axis", "rotated"), ("rotated", "hybrid"), ("axis", "hybrid")):
        row = []
        for g in groups:
            ca, cb = stats[a][0], stats[b][0]
            cl = {d: (*ca[d].get(g, [0, 0]), *cb[d].get(g, [0, 0])) for d in ca if ca[d].get(g, [0, 0])[1]}
            f = lambda t: ratio(t[2], t[3]) - ratio(t[0], t[1])
            tot = tuple(sum(v[k] for v in cl.values()) for k in range(4))
            ci = cluster_bootstrap(cl, f)
            row.append(f"{g} {f(tot) * 100:+.1f} pts ({ci[0] * 100:+.1f} to {ci[1] * 100:+.1f})")
        print(f"  {a} -> {b}: " + "; ".join(row))


if __name__ == "__main__":
    main()
