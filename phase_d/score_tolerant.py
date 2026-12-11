#!/usr/bin/env python3
"""
Tolerant name-grounding prototype (BackstopLevel.FULL_TOLERANT, build e0e384b) vs the production
backstop (FULL), scored on the same generations — the backstop is pure post-processing, so each
run carries both levels from one generation. Runs, all on e0e384b:

  C5_e0e384b   saved capture-time (axis-aligned) PaddleOCR text, Gemma 3 270M, all 52 captures
  C7_e0e384b   rotated-box re-OCR of the frozen JPEG, Gemma 3 270M, all 52 captures
  Q7_e0e384b   Qwen3-0.6B on C7's rotated-crop text (pushed as <id>_rot.ocr.txt), 27 handwritten
               captures, gated on C7's re-OCR confidence

Also checks the e0e384b raw outputs equal the 099e403 ones (determinism across the rebuild).
Writes logs/frozen_replay/tolerant/SCORES.md.

Usage:
    python3 score_tolerant.py
"""
from __future__ import annotations

import os

import score_frozen as sf

HERE = os.path.dirname(os.path.abspath(__file__))
BUILD = "e0e384b"
PREV = "099e403"
RAW = os.path.join(HERE, "logs", "frozen_replay", f"raw_{BUILD}")
OUT = os.path.join(HERE, "logs", "frozen_replay", "tolerant")


def rekey_qwen(runs: dict, build: str) -> None:
    c7 = runs[f"C7_{build}"]
    q = {}
    for (cid, rep), r in runs[f"Q7_{build}"].items():
        base = cid.removesuffix("_rot")
        q[(base, rep)] = {**r, "capture_id": base, "ocr_conf": c7[(base, 1)]["ocr_conf"]}
    runs[f"Q7_{build}"] = q


def main():
    runs = sf.load_runs(RAW)
    rekey_qwen(runs, BUILD)
    prev = sf.load_runs(os.path.join(HERE, "logs", "frozen_replay", f"raw_{PREV}"))
    rekey_qwen(prev, PREV)
    truth = sf.load_ground_truth(os.path.join(HERE, "..", "ground_truth_template.csv"))
    tier = {d: r[0]["legibility_tier"] for d, r in truth.items()}
    manifest = sf.load_manifest()
    clean = lambda c: c["condition"] == "clean"
    hand = lambda c: clean(c) and tier[c["doc_id"]] != "clear"
    tau = sf.TAU_PADDLE
    sf.CONFIGS = {
        "C5": (f"C5_{BUILD}", "FULL", "saved", tau),
        "C5-T": (f"C5_{BUILD}", "FULL_TOLERANT", "saved", tau),
        "C7": (f"C7_{BUILD}", "FULL", "replay", tau),
        "C7-T": (f"C7_{BUILD}", "FULL_TOLERANT", "replay", tau),
        "Q7": (f"Q7_{BUILD}", "FULL", "replay", tau),
        "Q7-T": (f"Q7_{BUILD}", "FULL_TOLERANT", "replay", tau),
    }
    desc = {
        "C5": "axis-aligned OCR, Gemma, FULL (production)",
        "C5-T": "axis-aligned OCR, Gemma, FULL_TOLERANT",
        "C7": "rotated OCR, Gemma, FULL",
        "C7-T": "rotated OCR, Gemma, FULL_TOLERANT",
        "Q7": "rotated OCR, Qwen3-0.6B, FULL",
        "Q7-T": "rotated OCR, Qwen3-0.6B, FULL_TOLERANT",
    }
    out = [f"# Tolerant name grounding (FULL_TOLERANT) vs production backstop (FULL) — build `{BUILD}`\n",
           "Same generation scored at both backstop levels. Gate τ 0.87 on the OCR the model read. "
           "Doc-bootstrap 95% CIs; Wilson in SCORES-style columns. Qwen = model + its own chat template.\n"]

    out.append(f"## Determinism across the rebuild ({PREV} → {BUILD})\n")
    for run in ("C5", "C7", "Q7"):
        a, b = prev.get(f"{run}_{PREV}", {}), runs[f"{run}_{BUILD}"]
        keys = [k for k in b if k in a]
        same = sum((a[k].get("raw") or "") == (b[k].get("raw") or "") for k in keys)
        ocr = sum((a[k].get("ocr_text") or "") == (b[k].get("ocr_text") or "") for k in keys)
        out.append(f"- {run}: raw output identical {same}/{len(keys)}; model-input OCR text identical {ocr}/{len(keys)}")

    res = {}
    for title, subset, names in (("All 49 clean captures", clean, ["C5", "C5-T", "C7", "C7-T"]),
                                 ("Handwritten (source C), 27 captures", hand, ["C7", "C7-T", "Q7", "Q7-T"]),
                                 ("Typed (source A), 22 captures", lambda c: clean(c) and tier[c["doc_id"]] == "clear",
                                  ["C5", "C5-T", "C7", "C7-T"])):
        for gated in (True, False):
            out.append(f"\n## {title} — {'gated' if gated else 'ungated'}\n")
            out.append(sf.HEADER)
            for n in names:
                r = sf.evaluate(n, runs, manifest, truth, gated=gated, subset=subset)
                res[(title, gated, n)] = r
                out.append(sf.table_row(f"{n} — {desc[n]}", r))
            out.append("\n| Paired comparison | Δ recall (95% CI) |\n|---|---|")
            pairs = [(names[0], names[1]), (names[2], names[3]), (names[0], names[3])]
            for a, b in pairs:
                d, ci = sf.paired_recall_diff(res[(title, gated, a)], res[(title, gated, b)])
                out.append(f"| {b} − {a} | {d:+.0%} ({ci[0]:+.0%} to {ci[1]:+.0%}) |")

    out.append("\n## What FULL_TOLERANT changed (gated, per capture)\n\n| Config | Capture | Added and matched | Added, not a real match (fabricated) | Removed vs FULL |\n|---|---|---|---|---|")
    for title, names in (("All 49 clean captures", ["C5", "C7"]), ("Handwritten (source C), 27 captures", ["Q7"])):
        for n in names:
            full = {r["capture_id"]: r for r in res[(title, True, n)]["rows"]}
            for r in res[(title, True, n + "-T")]["rows"]:
                f = full[r["capture_id"]]
                fm = {m["med"] for m in f["matched"]}
                tm = {m["med"] for m in r["matched"]}
                add_m = sorted(tm - fm)
                add_f = sorted(set(r["fabricated"]) - set(f["fabricated"]))
                removed = sorted((fm - tm) | (set(f["fabricated"]) - set(r["fabricated"])))
                if add_m or add_f or removed:
                    out.append(f"| {n}-T | {r['capture_id']} | {', '.join(add_m) or '–'} | {', '.join(add_f) or '–'} | {', '.join(removed) or '–'} |")
    os.makedirs(OUT, exist_ok=True)
    report = "\n".join(out)
    open(os.path.join(OUT, "SCORES.md"), "w").write(report + "\n")
    print(report)


if __name__ == "__main__":
    main()
