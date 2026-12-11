#!/usr/bin/env python3
"""
E1/E3/E4 scorer — scores frozen-replay runs (phase_d/logs/frozen_replay/raw/<run>.jsonl, pulled
from the device) against ground_truth_template.csv, per configuration, with E6 intervals.

Differences from score_prescriptions.py, all deliberate:
  - Scores what reaches the SUGGEST card: the post-backstop list *including* groundNumericFields'
    rewritten timesPerDay/durationDays. score_prescriptions.py scores Gemma's raw numbers, which
    the backstop can overwrite in either direction (D01: 1 -> 2, right; D08: 10 -> 60, wrong).
  - Applies the OCR gate offline from the confidence recorded with the capture (or Tesseract's own
    re-OCR confidence for C1), so every config is also reported ungated.
  - Name matching, combo handling and the precision definition are imported/kept unchanged
    (names_match; precision = matched / (matched + fabricated in final output)), so numbers stay
    comparable with the earlier runs.

Configurations (one generation can serve several — the backstop is pure post-processing):
  C1  run C1     Tesseract re-OCR of the frozen JPEG, full backstop, Tesseract gate tau 0.55
  C2  run C5_x3  rep 1, saved PaddleOCR text, no backstop, gate disabled
  C3  run C5_x3  rep 1, Phase 0 stoplist only, tau 0.87
  C4  run C4     full backstop, repetition penalty off, tau 0.87
  C5  run C5_x3  rep 1, full backstop, repetition penalty on, tau 0.87 (production)
  C6  run C6     C5 + line-scoped prompt (E3)
  Q5  run Q5     C5 with Qwen3-0.6B (E4)

Usage:
    python3 score_frozen.py [--raw logs/frozen_replay/raw] [--out logs/frozen_replay]
"""
from __future__ import annotations

import argparse
import csv
import json
import math
import os
import statistics
from collections import defaultdict

from score_prescriptions import load_ground_truth, names_match, normalize_name
from stats_ci import cluster_bootstrap, f1, fmt_ci, ratio, wilson

HERE = os.path.dirname(os.path.abspath(__file__))
BUILD = "fdf42e8"
TAU_PADDLE, TAU_TESS = 0.87, 0.55
CONFIGS = {
    # name: (run, backstop level, gate source, tau or None)
    "C1": ("C1", "FULL", "replay", TAU_TESS),
    "C2": ("C5_x3", "NONE", "saved", None),
    "C3": ("C5_x3", "STOPLIST_ONLY", "saved", TAU_PADDLE),
    "C4": ("C4", "FULL", "saved", TAU_PADDLE),
    "C5": ("C5_x3", "FULL", "saved", TAU_PADDLE),
    "C6": ("C6", "FULL", "saved", TAU_PADDLE),
    "Q5": ("Q5", "FULL", "saved", TAU_PADDLE),
}
DESC = {
    "C1": "Tesseract OCR + full backstop (τ 0.55)",
    "C2": "PaddleOCR, no backstop, gate disabled",
    "C3": "PaddleOCR + Phase 0 stoplist only",
    "C4": "PaddleOCR + full backstop, rep. penalty OFF",
    "C5": "PaddleOCR + full backstop, rep. penalty ON (production)",
    "C6": "C5 + line-scoped extraction (E3)",
    "Q5": "C5 with Qwen3-0.6B (E4)",
}
# D11's handwritten sheet writes Metformin as "0-0-1 (BD)" — self-contradictory, so its frequency
# is not scored (name, dose and duration still are). See frozen/manifest.csv notes.
FREQ_UNSCORABLE = {("D11", "Metformin")}
TIERS = {"clear": "A typed", "average": "C handwritten", "poor": "C handwritten"}


def load_runs(raw_dir: str) -> dict[str, dict[tuple[str, int], dict]]:
    runs = {}
    for fn in os.listdir(raw_dir):
        if fn.endswith(".jsonl"):
            rows = [json.loads(line) for line in open(os.path.join(raw_dir, fn)) if line.strip()]
            runs[fn[:-6]] = {(r["capture_id"], r["rep"]): r for r in rows}
    return runs


def load_manifest() -> list[dict]:
    with open(os.path.join(HERE, "frozen", "manifest.csv"), newline="") as f:
        return list(csv.DictReader(f))


def score_capture(doc: str, truth_rows: list[dict], final: list[dict]) -> dict:
    unmatched = list(final)
    matched, missed = [], []
    for gt in truth_rows:
        hit = next((c for c in unmatched if names_match(gt["med_name"], c.get("name", ""))), None)
        if hit is None:
            missed.append(gt["med_name"])
            continue
        unmatched.remove(hit)
        freq_scored = (doc, gt["med_name"]) not in FREQ_UNSCORABLE
        matched.append({
            "med": gt["med_name"], "as": hit["name"],
            "dose_ok": str(gt["dose_value"]) in str(hit.get("dose", "")),
            "freq_ok": (str(gt["frequency_per_day"]) == str(hit.get("timesPerDay"))) if freq_scored else None,
            "dur_ok": str(gt["duration_days"]) == str(hit.get("durationDays")),
        })
    # A leftover that names one component of a combination product (D06's
    # "Montelukast/Levocetirizine" split in two) is the benign duplicate every earlier run saw;
    # it still counts against precision, exactly as before, but is not an unsafe fabrication.
    components = [p for r in truth_rows for p in r["med_name"].split("/") if "/" in r["med_name"]]
    benign = [m["name"] for m in unmatched if any(names_match(c, m["name"]) for c in components)]
    unsafe = [m["name"] for m in unmatched if m["name"] not in benign]
    return {"matched": matched, "missed": missed, "fabricated": [m["name"] for m in unmatched],
            "benign_combo_split": benign, "unsafe_fabricated": unsafe,
            "dosing_errors": [m for m in matched if m["freq_ok"] is False or not m["dur_ok"]]}


def evaluate(name: str, runs, manifest, truth, gated: bool = True, subset=lambda r: True) -> dict:
    run, level, gate_src, tau = CONFIGS[name]
    rows = []
    for cap in manifest:
        if not subset(cap):
            continue
        rec = runs[run].get((cap["capture_id"], 1))
        if rec is None:
            raise SystemExit(f"{run}: missing {cap['capture_id']}")
        conf = rec["ocr_conf"] if gate_src == "replay" else float(cap["doc_confidence"])
        passed = tau is None or not gated or conf >= tau
        final = rec["proposed"][level] if passed and not rec.get("error") else []
        s = score_capture(cap["doc_id"], truth[cap["doc_id"]], final)
        s.update(capture_id=cap["capture_id"], doc=cap["doc_id"], conf=conf, gate_passed=passed,
                 n_gt=len(truth[cap["doc_id"]]), error=rec.get("error"),
                 generate_ms=rec.get("generate_ms"), load_ms=rec.get("load_ms"),
                 rss_delta_kb=(rec["rss_after_kb"] - rec["rss_before_kb"]) if rec.get("rss_after_kb", -1) > 0 else None)
        rows.append(s)
    return {"config": name, "gated": gated, "rows": rows, **summarize(rows)}


def summarize(rows: list[dict]) -> dict:
    m = sum(len(r["matched"]) for r in rows)
    g = sum(r["n_gt"] for r in rows)
    fab = sum(len(r["fabricated"]) for r in rows)
    per_doc = defaultdict(lambda: [0, 0, 0, 0, 0])
    for r in rows:
        d = per_doc[r["doc"]]
        d[0] += len(r["matched"]); d[1] += r["n_gt"]; d[2] += len(r["fabricated"])
        d[3] += r["gate_passed"]; d[4] += 1
    clusters = {k: tuple(v) for k, v in per_doc.items()}
    rec, prec = ratio(m, g), ratio(m, m + fab)
    gate_k = sum(r["gate_passed"] for r in rows)
    return {
        "captures": len(rows), "gt": g, "matched": m, "fabricated": fab,
        "unsafe": sum(len(r["unsafe_fabricated"]) for r in rows),
        "benign": sum(len(r["benign_combo_split"]) for r in rows),
        "dosing_errors": sum(len(r["dosing_errors"]) for r in rows),
        "recall": rec, "precision": prec, "f1": f1(prec, rec),
        "recall_wilson": wilson(m, g), "precision_wilson": wilson(m, m + fab),
        "recall_boot": cluster_bootstrap(clusters, lambda t: ratio(t[0], t[1])),
        "precision_boot": cluster_bootstrap(clusters, lambda t: ratio(t[0], t[0] + t[2])),
        "f1_boot": cluster_bootstrap(clusters, lambda t: f1(ratio(t[0], t[0] + t[2]), ratio(t[0], t[1]))),
        "gate_rate": ratio(gate_k, len(rows)), "gate_wilson": wilson(gate_k, len(rows)),
        "gate_boot": cluster_bootstrap(clusters, lambda t: ratio(t[3], t[4])),
        "docs_with_any_match": len({r["doc"] for r in rows if r["matched"]}),
    }


def paired_recall_diff(a: dict, b: dict) -> tuple[float, tuple[float, float]]:
    """Recall(b) - recall(a) over the same captures, document-bootstrap CI."""
    per_doc = defaultdict(lambda: [0, 0, 0])
    for ra, rb in zip(a["rows"], b["rows"]):
        assert ra["capture_id"] == rb["capture_id"]
        d = per_doc[ra["doc"]]
        d[0] += len(ra["matched"]); d[1] += len(rb["matched"]); d[2] += ra["n_gt"]
    clusters = {k: tuple(v) for k, v in per_doc.items()}
    diff = lambda t: ratio(t[1], t[2]) - ratio(t[0], t[2])
    return diff(tuple(sum(x) for x in zip(*clusters.values()))), cluster_bootstrap(clusters, diff)


def table_row(label: str, s: dict) -> str:
    if math.isnan(s["precision"]):  # nothing proposed: precision and F1 are undefined, not 0
        return (f"| {label} | {s['captures']} | {s['gate_rate']:.0%} ({fmt_ci(s['gate_boot'])}) | "
                f"{s['matched']}/{s['gt']} = **{s['recall']:.0%}** ({fmt_ci(s['recall_boot'])}; W {fmt_ci(s['recall_wilson'])}) | "
                f"n/a (nothing proposed) | n/a | {s['unsafe']} | {s['benign']} | {s['dosing_errors']} |")
    f1_txt = "n/a" if math.isnan(s["f1"]) else f"{s['f1']:.2f}"
    return (f"| {label} | {s['captures']} | {s['gate_rate']:.0%} ({fmt_ci(s['gate_boot'])}) | "
            f"{s['matched']}/{s['gt']} = **{s['recall']:.0%}** ({fmt_ci(s['recall_boot'])}; W {fmt_ci(s['recall_wilson'])}) | "
            f"{s['precision']:.0%} ({fmt_ci(s['precision_boot'])}; W {fmt_ci(s['precision_wilson'])}) | "
            f"{f1_txt} ({fmt_ci(s['f1_boot'], pct=False)}) | {s['unsafe']} | {s['benign']} | {s['dosing_errors']} |")


HEADER = ("| Config | Captures | OCR-gate pass (95% CI) | Recall (doc-bootstrap 95% CI; Wilson) | "
          "Precision (doc-bootstrap; Wilson) | F1 (95% CI) | Unsafe fabrications | Benign combo split | "
          "Dosing errors on matched |\n|---|---|---|---|---|---|---|---|---|")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--raw", default=os.path.join(HERE, "logs", "frozen_replay", "raw"))
    ap.add_argument("--out", default=os.path.join(HERE, "logs", "frozen_replay"))
    ap.add_argument("--configs", default=",".join(CONFIGS))
    args = ap.parse_args()
    runs = load_runs(args.raw)
    manifest = load_manifest()
    truth = load_ground_truth(os.path.join(HERE, "..", "ground_truth_template.csv"))
    tier = {d: rows[0]["legibility_tier"] for d, rows in truth.items()}
    clean = lambda c: c["condition"] == "clean"
    names = [c for c in args.configs.split(",") if CONFIGS[c][0] in runs]

    out = [f"# Frozen-replay scoring — build `{BUILD}`, {sum(map(clean, manifest))} clean captures "
           f"of D01–D15\n",
           "Recall = matched ÷ ground-truth medications summed over captures (each capture is scored "
           "against its document's full medication list). Precision = matched ÷ (matched + fabricated "
           "in final output). Intervals: document-level cluster bootstrap (headline) and Wilson "
           "(treats medications as independent — too narrow here). Final output = what reaches the "
           "SUGGEST card, after the backstop's numeric grounding.\n"]
    results = {}
    for gated in (True, False):
        out.append(f"\n## {'Gated (production-like)' if gated else 'Ungated (every capture extracted)'}\n")
        out.append(HEADER)
        for n in names:
            s = evaluate(n, runs, manifest, truth, gated=gated, subset=clean)
            results[(n, gated)] = s
            out.append(table_row(f"{n} — {DESC[n]}", s))
    out.append("\n## Per tier / source (gated)\n")
    for t in ("clear", "average", "poor"):
        out.append(f"\n### {t} — source {TIERS[t]}\n")
        out.append(HEADER)
        for n in names:
            s = evaluate(n, runs, manifest, truth, subset=lambda c: clean(c) and tier[c["doc_id"]] == t)
            out.append(table_row(n, s))
    out.append("\n## Paired recall differences vs C5 (same captures, gated; document-bootstrap 95% CI)\n")
    out.append("| Comparison | Δ recall | 95% CI |\n|---|---|---|")
    for n in names:
        if n != "C5" and ("C5", True) in results:
            d, ci = paired_recall_diff(results[("C5", True)], results[(n, True)])
            out.append(f"| {n} − C5 | {d:+.0%} | {ci[0]:+.0%} to {ci[1]:+.0%} |")
    out.append("\n## Cost (ungated runs, per capture that generated)\n")
    out.append("| Config | median load ms | median generate ms | median RSS growth MB |\n|---|---|---|---|")
    for n in names:
        rows = [r for r in results[(n, False)]["rows"] if r["generate_ms"]]
        if rows:
            rss = [r["rss_delta_kb"] / 1024 for r in rows if r["rss_delta_kb"] is not None]
            out.append(f"| {n} | {statistics.median(r['load_ms'] for r in rows):.0f} | "
                       f"{statistics.median(r['generate_ms'] for r in rows):.0f} | "
                       f"{statistics.median(rss):.0f} |" if rss else f"| {n} | – | – | – |")

    os.makedirs(args.out, exist_ok=True)
    for (n, gated), s in results.items():
        with open(os.path.join(args.out, f"{n}.{'gated' if gated else 'ungated'}.scored.json"), "w") as f:
            json.dump({k: v for k, v in s.items()}, f, indent=1, ensure_ascii=False, default=list)
    report = "\n".join(out)
    open(os.path.join(args.out, "SCORES.md"), "w").write(report + "\n")
    print(report)


if __name__ == "__main__":
    main()
