#!/usr/bin/env python3
"""
E5 — per-Rx-line OCR confidence gate vs the document-level gate, offline from the E2 frozen
captures' per-line confidences (phase_d/frozen/<doc>/<capture>.lines.json).

Same framing as calibrate_threshold.py (selective classification): a capture is *adequate* when
every ground-truth medication name for its document is recoverable from its OCR text
(calibrate_threshold.name_in_ocr — OCR-typo tolerant, independent of Gemma). For a gate:
  coverage = passed / all · selective risk = inadequate among passed · FRR = adequate rejected /
  adequate.

  DOC gate  document confidence (character-weighted mean of line confidences) >= tau.
  RX gate   (i) at least one Rx line detected — a line with a dose unit, a 1-0-1 dosing pattern,
            a frequency code or a dosage-form word (the PRESCRIPTION_LINE_EVIDENCE regex in
            PrescriptionParser.kt, ported verbatim) — and (ii) min confidence over Rx lines >= t.

Both are swept. Because sweeping on these captures and quoting the best point is in-sample
tuning, a leave-one-document-out estimate is also reported: for each held-out document the
threshold is chosen on the other 14 (maximising Youden's J = TPR - FPR for "adequate") and
applied to the held-out document's captures; the same procedure is applied to both gates.

Usage:
    python3 e5_rx_gate.py [--out logs/frozen_replay/e5]
"""
from __future__ import annotations

import argparse
import csv
import json
import os
import re

from calibrate_threshold import load_truth, name_in_ocr
from stats_ci import cluster_bootstrap, fmt_ci, ratio

HERE = os.path.dirname(os.path.abspath(__file__))
PRODUCTION_TAU = 0.87
# Verbatim port of PrescriptionParser.kt's PRESCRIPTION_LINE_EVIDENCE (Kotlin raw strings).
RX_EVIDENCE = re.compile(
    r"\d+\s*(mg|mcg|ml|iu)\b"
    r"|(?<!\d)[0-3]\s*-\s*[0-3]\s*-\s*[0-3](?!\d)"
    r"|\b(od|bd|bid|tds|tid|qid)\b"
    r"|\b(tab|tabs|cap|caps|syp|inj)\b",
    re.IGNORECASE,
)
GRID = [round(i * 0.01, 2) for i in range(0, 101)]


def load_captures(clean_only: bool = True) -> list[dict]:
    truth = load_truth(os.path.join(HERE, "..", "ground_truth_template.csv"))
    caps = []
    with open(os.path.join(HERE, "frozen", "manifest.csv"), newline="") as f:
        for row in csv.DictReader(f):
            if clean_only and row["condition"] != "clean":
                continue
            base = os.path.join(HERE, "frozen", row["doc_id"], row["capture_id"])
            lines = json.load(open(base + ".lines.json"))
            text = open(base + ".ocr.txt").read()
            rx = [l for l in lines if RX_EVIDENCE.search(l["text"])]
            names = truth[row["doc_id"]]
            caps.append({
                "id": row["capture_id"], "doc": row["doc_id"], "doc_conf": float(row["doc_confidence"]),
                "rx_lines": [(l["conf"], l["text"]) for l in rx],
                "rx_min": min((l["conf"] for l in rx), default=None),
                "adequate": all(name_in_ocr(n, text) for n in names),
                "names_found": sum(name_in_ocr(n, text) for n in names), "names_total": len(names),
            })
    return caps


def doc_gate(c, t):
    return c["doc_conf"] >= t


def rx_gate(c, t):
    return c["rx_min"] is not None and c["rx_min"] >= t


def metrics(caps, gate, t) -> dict:
    passed = [c for c in caps if gate(c, t)]
    n_adequate = sum(c["adequate"] for c in caps)
    bad_in = sum(not c["adequate"] for c in passed)
    good_out = sum(c["adequate"] for c in caps if not gate(c, t))
    return {"t": t, "passed": len(passed), "coverage": ratio(len(passed), len(caps)),
            "risk": ratio(bad_in, len(passed)), "bad_in": bad_in, "good_out": good_out,
            "frr": ratio(good_out, n_adequate)}


def youden_threshold(caps, gate) -> float:
    pos = [c for c in caps if c["adequate"]]
    neg = [c for c in caps if not c["adequate"]]
    best = max(GRID, key=lambda t: (ratio(sum(gate(c, t) for c in pos), len(pos)) -
                                    ratio(sum(gate(c, t) for c in neg), len(neg)), -t))
    return best


def lodo(caps, gate) -> dict:
    docs = sorted({c["doc"] for c in caps})
    decisions, chosen = [], {}
    for d in docs:
        train = [c for c in caps if c["doc"] != d]
        t = youden_threshold(train, gate)
        chosen[d] = t
        decisions += [(c, gate(c, t)) for c in caps if c["doc"] == d]
    passed = [c for c, p in decisions if p]
    n_adequate = sum(c["adequate"] for c in caps)
    per_doc = {}
    for c, p in decisions:
        v = per_doc.setdefault(c["doc"], [0, 0, 0, 0, 0])
        v[0] += p; v[1] += 1; v[2] += p and not c["adequate"]; v[3] += (not p) and c["adequate"]; v[4] += c["adequate"]
    clusters = {k: tuple(v) for k, v in per_doc.items()}
    return {
        "coverage": ratio(len(passed), len(caps)),
        "coverage_ci": cluster_bootstrap(clusters, lambda t: ratio(t[0], t[1])),
        "risk": ratio(sum(not c["adequate"] for c in passed), len(passed)),
        "risk_ci": cluster_bootstrap(clusters, lambda t: ratio(t[2], t[0])),
        "frr": ratio(sum(c["adequate"] for c, p in decisions if not p), n_adequate),
        "frr_ci": cluster_bootstrap(clusters, lambda t: ratio(t[3], t[4])),
        "thresholds": chosen,
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default=os.path.join(HERE, "logs", "frozen_replay", "e5"))
    args = ap.parse_args()
    caps = load_captures()
    os.makedirs(args.out, exist_ok=True)
    n_ad = sum(c["adequate"] for c in caps)
    out = [f"# E5 — per-Rx-line gate vs document gate ({len(caps)} clean E2 captures, "
           f"{n_ad} adequate / {len(caps) - n_ad} inadequate)\n"]

    out.append("## Captures\n\n| Capture | Doc conf | Rx lines found (min conf) | Names recoverable | Adequate |\n|---|---|---|---|---|")
    for c in caps:
        rx = f"{len(c['rx_lines'])} ({c['rx_min']:.2f})" if c["rx_lines"] else "**0 — none detected**"
        out.append(f"| {c['id']} | {c['doc_conf']:.3f} | {rx} | {c['names_found']}/{c['names_total']} | {'yes' if c['adequate'] else 'no'} |")

    for label, gate in (("DOC gate (document confidence ≥ τ)", doc_gate), ("RX gate (≥1 Rx line and min Rx-line confidence ≥ t)", rx_gate)):
        rows = [metrics(caps, gate, t) for t in GRID]
        with open(os.path.join(args.out, f"sweep_{'doc' if gate is doc_gate else 'rx'}.csv"), "w", newline="") as f:
            w = csv.DictWriter(f, fieldnames=list(rows[0])); w.writeheader(); w.writerows(rows)
        out.append(f"\n## {label} — in-sample sweep\n\n| threshold | coverage | selective risk | inadequate passed | adequate rejected | FRR |\n|---|---|---|---|---|---|")
        shown = [0.0, 0.5, 0.6, 0.65, 0.7, 0.75, 0.8, 0.82, 0.84, 0.85, 0.86, 0.87, 0.88, 0.89, 0.9, 0.92, 0.94]
        for r in rows:
            if r["t"] in shown:
                mark = " ← production τ" if gate is doc_gate and r["t"] == PRODUCTION_TAU else ""
                mark = " ← presence check only" if gate is rx_gate and r["t"] == 0.0 else mark
                out.append(f"| {r['t']:.2f}{mark} | {r['coverage']:.2f} | {r['risk']:.2f} | {r['bad_in']} | {r['good_out']} | {r['frr']:.2f} |")

    out.append("\n## Held-out estimate (leave one document out, threshold by Youden's J on the other 14)\n")
    out.append("| Gate | Coverage (95% CI) | Selective risk (95% CI) | FRR (95% CI) | Thresholds chosen |\n|---|---|---|---|---|")
    for label, gate in (("DOC", doc_gate), ("RX", rx_gate)):
        r = lodo(caps, gate)
        ts = sorted(set(r["thresholds"].values()))
        out.append(f"| {label} | {r['coverage']:.2f} ({fmt_ci(r['coverage_ci'], False)}) | {r['risk']:.2f} ({fmt_ci(r['risk_ci'], False)}) | "
                   f"{r['frr']:.2f} ({fmt_ci(r['frr_ci'], False)}) | {', '.join(f'{t:.2f}' for t in ts)} |")
    prod = metrics(caps, doc_gate, PRODUCTION_TAU)
    out.append(f"| DOC at production τ 0.87 (fixed, not tuned here) | {prod['coverage']:.2f} | {prod['risk']:.2f} | {prod['frr']:.2f} | 0.87 |")

    # Paired, parameter-free comparison: the presence check alone (t = 0, nothing tuned) against
    # the production document gate, on the same captures, document-bootstrap CI of the difference.
    per_doc = {}
    for c in caps:
        v = per_doc.setdefault(c["doc"], [0] * 6)
        pd, pr = doc_gate(c, PRODUCTION_TAU), rx_gate(c, 0.0)
        v[0] += pd; v[1] += pd and not c["adequate"]; v[2] += pr; v[3] += pr and not c["adequate"]
        v[4] += c["adequate"]; v[5] += c["adequate"] and not pr and 1 or 0
        v[5] -= c["adequate"] and not pd and 1 or 0
    clusters = {k: tuple(v) for k, v in per_doc.items()}
    d_risk = lambda t: ratio(t[3], t[2]) - ratio(t[1], t[0])
    d_frr = lambda t: ratio(t[5], t[4])
    tot = tuple(sum(x) for x in zip(*clusters.values()))
    out.append("\n## Paired: presence check alone (no threshold) − production DOC τ 0.87\n")
    out.append("| Δ selective risk (95% CI) | Δ FRR (95% CI) |\n|---|---|")
    lo, hi = cluster_bootstrap(clusters, d_risk)
    flo, fhi = cluster_bootstrap(clusters, d_frr)
    out.append(f"| {d_risk(tot):+.2f} ({lo:+.2f} to {hi:+.2f}) | {d_frr(tot):+.2f} ({flo:+.2f} to {fhi:+.2f}) |")

    none = [c for c in caps if not c["rx_lines"]]
    out.append(f"\n## D14-style captures (no Rx line detected at all): {len(none)}\n")
    out.append(f"Adequate: {sum(c['adequate'] for c in none)} · passed the production document gate (τ 0.87): "
               f"{sum(doc_gate(c, PRODUCTION_TAU) for c in none)} · passed the RX gate's presence check: 0 by construction\n")
    out.append("| Capture | Doc conf | Passes τ 0.87 |\n|---|---|---|")
    for c in none:
        out.append(f"| {c['id']} | {c['doc_conf']:.3f} | {'yes' if doc_gate(c, PRODUCTION_TAU) else 'no'} |")
    report = "\n".join(out)
    open(os.path.join(args.out, "E5.md"), "w").write(report + "\n")
    json.dump(caps, open(os.path.join(args.out, "captures.json"), "w"), indent=1, ensure_ascii=False)
    print(report)


if __name__ == "__main__":
    main()
