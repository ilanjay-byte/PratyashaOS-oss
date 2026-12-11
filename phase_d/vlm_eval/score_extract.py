#!/usr/bin/env python3
"""
Qwen2-VL-2B as the extraction model vs Gemma 3 270M, both judged by the app's own backstop on the
F34 (Qwen2-VL via FrozenReplayReceiver BACKSTOP_ONLY, Gemma via config C5; build 9683e22 for
BACKSTOP_ONLY and the typed Gemma run, 3927420 for the handwritten Gemma run — the backstop code is
identical between them).

  handwritten (27)  X1 = Qwen2-VL on the hybrid text · X2 = Qwen2-VL on the Rx-line images ·
                    Gemma on the same hybrid text (E2E run) and on PP-OCRv5 text
  typed (22)        X1 = Qwen2-VL on PP-OCRv5 text · Gemma on the same text

Gate: PP-OCRv5 (R0) document confidence ≥ 0.87 for every arm. Levels: NONE (raw model output),
FULL (production), FULL_TOLERANT. Unsafe = fabricated name in the final output that is not a
combination-product component (score_frozen.score_capture). Doc-bootstrap CIs; Δ paired vs Gemma
on the same text.

Usage:
    python3 score_extract.py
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

EX = os.path.join(PHASE_D, "logs", "vlm_eval", "extract")
DEV = os.path.join(PHASE_D, "logs", "vlm_eval", "device")


def load(path, suffix_map):
    """capture-suffixed replay rows -> {arm: {capture_id: row}} (first occurrence wins)."""
    out = {}
    if not os.path.exists(path):
        return out
    for r in map(json.loads, open(path)):
        for suf, arm in suffix_map.items():
            if r["capture_id"].endswith(suf):
                out.setdefault(arm, {}).setdefault(r["capture_id"][: -len(suf)], r)
    return out


def main():
    truth = load_ground_truth(os.path.join(PHASE_D, "..", "ground_truth_template.csv"))
    caps = [m for m in csv.DictReader(open(os.path.join(PHASE_D, "frozen", "manifest.csv"))) if m["condition"] == "clean"]
    r0 = {r["capture_id"]: r for r in map(json.loads, open(os.path.join(PHASE_D, "logs", "ocr_eval", "R0.jsonl")))}
    arms = {}
    arms.update(load(os.path.join(EX, "BS_hand_9683e22.jsonl"), {"_desk_X1": "Qwen2-VL X1 (hybrid text)", "_desk_X2": "Qwen2-VL X2 (Rx-line images)"}))
    arms.update(load(os.path.join(DEV, "E2E_hyb_3927420.jsonl"), {"_hyb64": "Gemma (hybrid text)", "_r0": "Gemma (PP-OCRv5 text)"}))
    arms.update(load(os.path.join(EX, "BS_typed_9683e22.jsonl"), {"_desk_X1_typed": "Qwen2-VL X1 (PP-OCRv5 text)"}))
    arms.update(load(os.path.join(EX, "GEM_typed_9683e22.jsonl"), {"_r0t": "Gemma (PP-OCRv5 text) "}))
    groups = [("Handwritten (27 captures, 45 medications)", lambda m: m["doc_id"] >= "D07",
               ["Gemma (PP-OCRv5 text)", "Gemma (hybrid text)", "Qwen2-VL X1 (hybrid text)", "Qwen2-VL X2 (Rx-line images)"], "Gemma (hybrid text)"),
              ("Typed (22 captures, 31 medications)", lambda m: m["doc_id"] < "D07",
               ["Gemma (PP-OCRv5 text) ", "Qwen2-VL X1 (PP-OCRv5 text)"], "Gemma (PP-OCRv5 text) ")]
    out = ["# Qwen2-VL-2B as the extraction model vs Gemma 3 270M — judged by the app's backstop on the F34\n",
           "Gated at τ 0.87 on PP-OCRv5 document confidence for every arm. In-sample, one writer. Same SYSTEM_PROMPT, "
           "examples and grammar for both models (Qwen2-VL: system turn, no repetition penalty — confounds). "
           "Doc-bootstrap 95% CIs; Δ paired vs the Gemma arm on the same text.\n"]
    for title, sel, names, base in groups:
        sub = [m for m in caps if sel(m)]
        names = [n for n in names if n in arms and all(m["capture_id"] in arms[n] for m in sub)]
        if not names:
            continue
        out.append(f"\n## {title}\n")
        out.append("| Extractor | Backstop | Recall (95% CI) | Precision (95% CI) | Unsafe in output | Dosing errors | Δ recall vs Gemma, same text |\n|---|---|---|---|---|---|---|")
        rows = {}
        for n in names:
            for level in ("NONE", "FULL", "FULL_TOLERANT"):
                rs = []
                for m in sub:
                    rec = arms[n][m["capture_id"]]
                    passed = r0[m["capture_id"]]["doc_conf"] >= 0.87
                    s = score_capture(m["doc_id"], truth[m["doc_id"]], rec["proposed"][level] if passed else [])
                    s.update(capture_id=m["capture_id"], doc=m["doc_id"], n_gt=len(truth[m["doc_id"]]), gate_passed=passed)
                    rs.append(s)
                rows[(n, level)] = rs
        for level in ("NONE", "FULL", "FULL_TOLERANT"):
            for n in names:
                s = summarize(rows[(n, level)])
                if base in names and n != base:
                    cl = {}
                    for a, b in zip(rows[(base, level)], rows[(n, level)]):
                        v = cl.setdefault(a["doc"], [0, 0, 0]); v[0] += len(a["matched"]); v[1] += len(b["matched"]); v[2] += a["n_gt"]
                    f = lambda t: ratio(t[1] - t[0], t[2])
                    tot = tuple(sum(v[k] for v in cl.values()) for k in range(3))
                    ci = cluster_bootstrap({k: tuple(v) for k, v in cl.items()}, f)
                    d = f"{f(tot):+.0%} ({ci[0]:+.0%} to {ci[1]:+.0%})"
                else:
                    d = "—"
                prec = f"{s['precision']:.0%} ({fmt_ci(s['precision_boot'])})" if s["matched"] + s["fabricated"] else "n/a"
                out.append(f"| {n.strip()} | {level} | {s['matched']}/{s['gt']} = **{s['recall']:.0%}** ({fmt_ci(s['recall_boot'])}) | {prec} | "
                           f"{s['unsafe']} | {s['dosing_errors']} | {d} |")
        # what the backstop removed / let through for the Qwen arms
        for n in names:
            if not n.startswith("Qwen"):
                continue
            caught, through = [], []
            for a, b in zip(rows[(n, "NONE")], rows[(n, "FULL_TOLERANT")]):
                caught += [f"{a['capture_id'][:6]} {x}" for x in a["unsafe_fabricated"] if x not in b["unsafe_fabricated"]]
                through += [f"{b['capture_id'][:6]} {x}" for x in b["unsafe_fabricated"]]
            out.append(f"\n**{n.strip()}** — unsafe names in raw output removed by FULL_TOLERANT: {', '.join(caught) or 'none'}. "
                       f"Unsafe names still in the final output: {', '.join(through) or 'none'}.")
    report = "\n".join(out)
    open(os.path.join(EX, "EXTRACT.md"), "w").write(report + "\n")
    print(report)


if __name__ == "__main__":
    main()
