#!/usr/bin/env python3
"""
E1 preconditions for the frozen-replay comparison, from the pulled replay JSONL and frozen set:

  1. Determinism   C5 replayed 3x on every capture's saved OCR text: is Gemma's raw output
                   byte-identical across repeats?
  2. Live = replay For every capture the live E2 session extracted (build f1f56f0), is the replay's
                   rep-1 raw output (build fdf42e8, the harness build) byte-identical? This is what
                   licenses treating replay numbers as "what production would have done".
  3. D06           The three D06 extractions overlapped live, so which output belonged to which
                   capture was ambiguous; if 1-2 hold, the replay resolves it.
  4. OCR replay    PaddleOCR re-run on each frozen JPEG (PADDLE_REOCR): same text and confidence as
                   the capture-time OCR?

Usage:
    python3 replay_checks.py [--raw logs/frozen_replay/raw]
"""
from __future__ import annotations

import argparse
import csv
import json
import os
from collections import Counter

HERE = os.path.dirname(os.path.abspath(__file__))


def load(path):
    return [json.loads(l) for l in open(path) if l.strip()] if os.path.exists(path) else []


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--raw", default=os.path.join(HERE, "logs", "frozen_replay", "raw"))
    args = ap.parse_args()
    manifest = list(csv.DictReader(open(os.path.join(HERE, "frozen", "manifest.csv"))))
    live = {}
    for m in manifest:
        rec = json.load(open(os.path.join(HERE, "frozen", m["doc_id"], m["capture_id"] + ".json")))
        live[m["capture_id"]] = rec
    out = ["# Frozen-replay preconditions\n"]

    c5 = load(os.path.join(args.raw, "C5_x3.jsonl"))
    by = {}
    for r in c5:
        by.setdefault(r["capture_id"], {})[r["rep"]] = r["raw"]
    complete = {k: v for k, v in by.items() if len(v) == 3}
    same = [k for k, v in complete.items() if len(set(v.values())) == 1]
    out.append(f"## 1. Determinism (C5, 3 repeats, build fdf42e8)\n\n{len(same)}/{len(complete)} captures "
               f"produced byte-identical raw output on all 3 repeats.")
    for k, v in complete.items():
        if k not in same:
            out.append(f"- **differs**: {k}: " + " | ".join(f"rep{i}: {v[i]}" for i in sorted(v)))

    out.append("\n## 2. Live E2 (f1f56f0) vs replay rep 1 (fdf42e8)\n")
    agree, differ, amb = [], [], []
    for cid, rec in live.items():
        if rec["outcome"] != "extracted" or cid not in by or 1 not in by[cid]:
            continue
        if rec["gemma_attribution"] == "ambiguous":
            amb.append(cid)
            continue
        (agree if rec["gemma_raw"].strip() == by[cid][1].strip() else differ).append(cid)
    out.append(f"{len(agree)}/{len(agree) + len(differ)} unambiguously-attributed live extractions are "
               f"byte-identical to the replay.")
    for cid in differ:
        out.append(f"- **differs**: {cid}\n  - live: `{live[cid]['gemma_raw']}`\n  - replay: `{by[cid][1]}`")

    out.append("\n## 3. D06 attribution (live extractions overlapped)\n")
    live_outputs = [live[c]["gemma_raw"].strip() for c in amb]
    out.append("| Capture | Replay raw output (rep 1) | Matches one of the live D06 outputs |\n|---|---|---|")
    pool = Counter(live_outputs)
    for cid in amb:
        r = by.get(cid, {}).get(1, "").strip()
        hit = pool[r] > 0
        if hit:
            pool[r] -= 1
        out.append(f"| {cid} | `{r}` | {'yes' if hit else '**no**'} |")
    out.append(f"\nLive D06 outputs (in completion order): " + " / ".join(f"`{o}`" for o in live_outputs))

    re_ocr = load(os.path.join(args.raw, "PADDLE_REOCR.jsonl"))
    if re_ocr:
        exact = 0
        rows = []
        for r in re_ocr:
            m = next(x for x in manifest if x["capture_id"] == r["capture_id"])
            saved = open(os.path.join(HERE, "frozen", m["doc_id"], r["capture_id"] + ".ocr.txt")).read()
            same_text = r.get("ocr_text") == saved
            exact += same_text
            if not same_text:
                rows.append(f"- {r['capture_id']}: saved conf {float(m['doc_confidence']):.4f}, re-OCR {r['ocr_conf']:.4f}")
        out.append(f"\n## 4. PaddleOCR re-run on the frozen JPEG\n\n{exact}/{len(re_ocr)} re-OCR texts are "
                   f"identical to the capture-time text.")
        out += rows
    report = "\n".join(out)
    os.makedirs(os.path.join(HERE, "logs", "frozen_replay"), exist_ok=True)
    open(os.path.join(HERE, "logs", "frozen_replay", "CHECKS.md"), "w").write(report + "\n")
    print(report)


if __name__ == "__main__":
    main()
