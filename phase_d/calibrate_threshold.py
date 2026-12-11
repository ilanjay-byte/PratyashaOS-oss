#!/usr/bin/env python3
"""
Phase C calibration — coverage-risk curve for the OCR confidence gate (τ).

ReadPrescriptionExecutor only hands OCR text to extraction when ocrConfidence >= τ
(OCR_CONFIDENCE_THRESHOLD, currently 0.55). This treats that gate as a selective-classification
problem: for every τ, what fraction of captures does it accept (coverage), and what fraction of
the accepted ones had OCR text that was actually inadequate (selective risk)?

Each logged capture is labelled at the OCR level, independent of Gemma, so captures from every
build can be pooled:
  - adequate   = every ground-truth medication name for that document is recoverable from the
                 OCR text (OCR-typo tolerant, same edit-distance rule as the scorer)
  - name_recall = fraction of the document's medication names recoverable

Every OCR line in phase_d/logs/ is used, de-duplicated by timestamp (the *.accepted.log files are
excerpts of the session logs). Engine is inferred from location: top-level logs predate the
PaddleOCR integration (Tesseract); subdirectories are PaddleOCR. A capture is attributed to a
document by the patient name in its OCR text, falling back to the live BEGIN marker it sits under;
captures that neither identifies are counted and reported, not silently dropped.

Usage:
    python3 calibrate_threshold.py [--logs logs] [--truth ../ground_truth_template.csv]
                                   [--out calibration]
"""
from __future__ import annotations

import argparse
import csv
import os
import re
import sys
from collections import defaultdict

from score_prescriptions import levenshtein, normalize_name
from segment_session import OUT_OF_SCOPE, PATIENTS, best_window_ratio, identify

OCR_RE = re.compile(r"^(\S+ \S+).*ocrConfidence=([\d.]+) ocrText=(.*)$")
BEGIN_RE = re.compile(r"BEGIN (D\d\d)")
DEPLOYED_TAU = 0.55
# Swept at 0.01 for the CSVs; the console table and figure show the 0.05 grid plus PaddleOCR's
# compressed 0.85-0.95 band, where all of its discriminating signal lives.
TAUS = [round(i * 0.01, 2) for i in range(101)]
SHOWN = lambda tau: round(tau * 100) % 5 == 0 or 0.85 <= tau <= 0.95
RECOMMENDED_TAU = {"tesseract": 0.55, "paddleocr": 0.87}


FILE_DOC_RE = re.compile(r"^(D\d\d)_")


def name_in_ocr(name: str, ocr_text: str, slack: int = 0) -> bool:
    """Is a ground-truth medication name recoverable from the OCR text? Compares against each
    letters-only token (OCR often fuses words: "Tab.Cetirizne1m"), allowing the scorer's
    length-scaled edit distance, or the name appearing inside a longer fused token."""
    target = normalize_name(name)
    max_dist = (1 if len(target) <= 5 else 2) + slack
    for token in re.findall(r"[a-z]+", ocr_text.replace("\\n", " ").lower()):
        if target in token:
            return True
        if abs(len(token) - len(target)) <= max_dist and levenshtein(token, target) <= max_dist:
            return True
    return False


def load_truth(path: str) -> dict[str, list[str]]:
    names: dict[str, list[str]] = defaultdict(list)
    with open(path, newline="") as f:
        for row in csv.DictReader(f):
            names[row["doc_id"]].extend(row["med_name"].split("/"))
    return names


def collect(logs_dir: str, truth: dict[str, list[str]]):
    samples: dict[tuple[str, str], dict] = {}
    unidentified = []
    for root, _, files in os.walk(logs_dir):
        engine = "tesseract" if os.path.abspath(root) == os.path.abspath(logs_dir) else "paddleocr"
        for fn in sorted(files):
            if not fn.endswith(".log"):
                continue
            path = os.path.join(root, fn)
            # Per-document excerpts ("D15_poor.accepted.log") name their document.
            m = FILE_DOC_RE.match(fn)
            marker = m.group(1) if m else None
            for line in open(path, errors="replace"):
                m = BEGIN_RE.search(line)
                if m:
                    marker = m.group(1)
                    continue
                m = OCR_RE.search(line)
                if not m:
                    continue
                ts, conf, text = m.group(1), float(m.group(2)), m.group(3)
                key = (ts, f"{conf:.6f}")
                if key in samples:
                    continue
                doc, _, how = identify(text, truth)
                if doc is None and not how.startswith("out-of-scope"):
                    doc = marker
                if doc is None or doc not in truth:
                    reason = how if how.startswith("out-of-scope") else "unidentified"
                    unidentified.append((engine, conf, reason, os.path.relpath(path, logs_dir)))
                    samples[key] = None
                    continue
                found = [n for n in truth[doc] if name_in_ocr(n, text)]
                found_loose = [n for n in truth[doc] if name_in_ocr(n, text, slack=1)]
                samples[key] = {
                    "timestamp": ts, "engine": engine, "doc": doc, "confidence": conf,
                    "names_total": len(truth[doc]), "names_found": len(found),
                    "name_recall": len(found) / len(truth[doc]),
                    "adequate": len(found) == len(truth[doc]),
                    "adequate_loose": len(found_loose) == len(truth[doc]),
                    "source": os.path.relpath(path, logs_dir),
                }
    return [s for s in samples.values() if s], unidentified


def sweep(samples: list[dict], label: str = "adequate") -> list[dict]:
    n = len(samples)
    n_adequate = sum(s[label] for s in samples)
    rows = []
    for tau in TAUS:
        accepted = [s for s in samples if s["confidence"] >= tau]
        bad = sum(not s[label] for s in accepted)
        rejected_good = sum(s[label] for s in samples if s["confidence"] < tau)
        rows.append({
            "tau": tau,
            "accepted": len(accepted),
            "coverage": len(accepted) / n if n else 0.0,
            "selective_risk": bad / len(accepted) if accepted else 0.0,
            "inadequate_accepted": bad,
            "adequate_rejected": rejected_good,
            "false_reject_rate": rejected_good / n_adequate if n_adequate else 0.0,
            "mean_name_recall_accepted":
                sum(s["name_recall"] for s in accepted) / len(accepted) if accepted else 0.0,
        })
    return rows


def write_svg(curves: dict[str, list[dict]], path: str) -> None:
    """Risk-coverage figure, stdlib only (no plotting dependency in this repo). Each engine is
    one line of τ-swept points; engines differ by marker shape and dash as well as colour, are
    direct-labelled, and each point carries a <title> tooltip. The deployed τ is ringed."""
    W, H, L, R, T, B = 680, 440, 64, 150, 48, 56
    pw, ph = W - L - R, H - T - B
    y_max = 0.7
    x = lambda c: L + c * pw
    y = lambda r: T + ph - (r / y_max) * ph
    style = {"tesseract": ("#2a78d6", "", "circle", "Tesseract"),
             "paddleocr": ("#eb6834", "6 4", "square", "PaddleOCR PP-OCRv5")}
    out = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {W} {H}" width="{W}" '
           f'height="{H}" font-family="Calibri, system-ui, sans-serif">',
           f'<rect width="{W}" height="{H}" fill="#fcfcfb"/>',
           f'<text x="{L}" y="24" font-size="15" font-weight="600" fill="#1f1f1d">'
           f'OCR confidence gate: selective risk vs coverage</text>',
           f'<text x="{L}" y="40" font-size="11.5" fill="#5f5e58">Each point is one τ '
           f'(step 0.05); solid ring = deployed τ {DEPLOYED_TAU}, dashed ring = recommended '
           f'PaddleOCR τ {RECOMMENDED_TAU["paddleocr"]}. Lower-right is better.'
           f'</text>']
    for i in range(8):
        r = i * 0.1
        out.append(f'<line x1="{L}" x2="{L + pw}" y1="{y(r):.1f}" y2="{y(r):.1f}" '
                   f'stroke="#e6e5e0" stroke-width="1"/>')
        out.append(f'<text x="{L - 8}" y="{y(r) + 4:.1f}" font-size="11" fill="#5f5e58" '
                   f'text-anchor="end">{r:.1f}</text>')
    for i in range(6):
        c = i * 0.2
        out.append(f'<text x="{x(c):.1f}" y="{T + ph + 18}" font-size="11" fill="#5f5e58" '
                   f'text-anchor="middle">{c:.1f}</text>')
    out.append(f'<line x1="{L}" x2="{L + pw}" y1="{T + ph}" y2="{T + ph}" stroke="#8a8980"/>')
    out.append(f'<text x="{L + pw / 2}" y="{H - 14}" font-size="12" fill="#1f1f1d" '
               f'text-anchor="middle">Coverage (fraction of captures passed to extraction)</text>')
    out.append(f'<text transform="translate(18 {T + ph / 2}) rotate(-90)" font-size="12" '
               f'fill="#1f1f1d" text-anchor="middle">Selective risk (accepted with '
               f'inadequate OCR)</text>')
    for engine, rows in curves.items():
        color, dash, shape, label = style[engine]
        pts = [(r["coverage"], r["selective_risk"], r) for r in rows
               if r["accepted"] and (round(r["tau"] * 100) % 5 == 0
                                     or r["tau"] == RECOMMENDED_TAU[engine])]
        poly = " ".join(f"{x(c):.1f},{y(r):.1f}" for c, r, _ in pts)
        out.append(f'<polyline points="{poly}" fill="none" stroke="{color}" stroke-width="2" '
                   f'stroke-dasharray="{dash}" stroke-linejoin="round"/>')
        seen = set()
        for c, r, row in pts:
            key = (round(c, 3), round(r, 3))
            tip = (f"{label} τ={row['tau']:.2f}: coverage {c:.2f}, risk {r:.2f}, "
                   f"good captures rejected {row['false_reject_rate']:.0%}")
            px, py = x(c), y(r)
            if row["tau"] == RECOMMENDED_TAU[engine] and row["tau"] != DEPLOYED_TAU:
                out.append(f'<circle cx="{px:.1f}" cy="{py:.1f}" r="9" fill="none" '
                           f'stroke="#1f1f1d" stroke-width="1.5" stroke-dasharray="3 2"/>')
            if row["tau"] == DEPLOYED_TAU:
                out.append(f'<circle cx="{px:.1f}" cy="{py:.1f}" r="9" fill="none" '
                           f'stroke="#1f1f1d" stroke-width="1.5"/>')
            if key in seen and row["tau"] != DEPLOYED_TAU:
                continue
            seen.add(key)
            mark = (f'<circle cx="{px:.1f}" cy="{py:.1f}" r="4.5"' if shape == "circle" else
                    f'<rect x="{px - 4:.1f}" y="{py - 4:.1f}" width="8" height="8" rx="1"')
            out.append(f'{mark} fill="{color}" stroke="#fcfcfb" stroke-width="2">'
                       f'<title>{tip}</title></{"circle" if shape == "circle" else "rect"}>')
        lc, lr, _ = pts[0]
        out.append(f'<text x="{x(lc) + 12:.1f}" y="{y(lr) + 4:.1f}" font-size="12" '
                   f'font-weight="600" fill="#1f1f1d">{label}</text>')
    # τ annotations at the points that drive the recommendation.
    notes = [("tesseract", 0.55, "τ 0.55", -46, -10), ("tesseract", 0.75, "τ 0.75", -40, -10),
             ("paddleocr", 0.55, "τ 0.55 (no-op)", -96, -12),
             ("paddleocr", 0.87, "τ 0.87", 12, 4), ("paddleocr", 0.90, "τ 0.90", 10, 4),
             ("paddleocr", 0.95, "τ 0.95", 10, -8)]
    for engine, tau, text, dx, dy in notes:
        row = next(r for r in curves[engine] if r["tau"] == tau)
        out.append(f'<text x="{x(row["coverage"]) + dx:.1f}" y="{y(row["selective_risk"]) + dy:.1f}" '
                   f'font-size="11" fill="#5f5e58">{text}</text>')
    lx, ly = L + pw + 20, T + 10
    for i, engine in enumerate(curves):
        color, dash, shape, label = style[engine]
        yy = ly + i * 22
        out.append(f'<line x1="{lx}" x2="{lx + 26}" y1="{yy}" y2="{yy}" stroke="{color}" '
                   f'stroke-width="2" stroke-dasharray="{dash}"/>')
        out.append(f'<text x="{lx + 32}" y="{yy + 4}" font-size="11.5" fill="#1f1f1d">'
                   f'{label.split()[0]}</text>')
    out.append("</svg>")
    with open(path, "w") as f:
        f.write("\n".join(out))


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    ap = argparse.ArgumentParser()
    ap.add_argument("--logs", default=os.path.join(here, "logs"))
    ap.add_argument("--truth", default=os.path.join(here, "..", "ground_truth_template.csv"))
    ap.add_argument("--out", default=os.path.join(here, "calibration"))
    args = ap.parse_args()

    truth = load_truth(args.truth)
    samples, unidentified = collect(args.logs, truth)
    os.makedirs(args.out, exist_ok=True)

    with open(os.path.join(args.out, "samples.csv"), "w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(samples[0]))
        w.writeheader()
        w.writerows(sorted(samples, key=lambda s: (s["engine"], s["confidence"])))

    curves = {}
    for engine in ("tesseract", "paddleocr"):
        subset = [s for s in samples if s["engine"] == engine]
        rows = curves[engine] = sweep(subset)
        with open(os.path.join(args.out, f"sweep_{engine}.csv"), "w", newline="") as f:
            w = csv.DictWriter(f, fieldnames=list(rows[0]))
            w.writeheader()
            w.writerows(rows)
        n_bad = sum(not s["adequate"] for s in subset)
        print(f"\n== {engine}: {len(subset)} labelled captures, {n_bad} inadequate OCR")
        print(f"{'tau':>5} {'cov':>6} {'risk':>6} {'bad_in':>6} {'good_out':>8} {'FRR':>6}")
        for r in (r for r in rows if SHOWN(r["tau"])):
            mark = "  <- deployed" if r["tau"] == DEPLOYED_TAU else ""
            if r["tau"] == RECOMMENDED_TAU[engine] and r["tau"] != DEPLOYED_TAU:
                mark = "  <- recommended"
            print(f"{r['tau']:>5.2f} {r['coverage']:>6.2f} {r['selective_risk']:>6.2f} "
                  f"{r['inadequate_accepted']:>6} {r['adequate_rejected']:>8} "
                  f"{r['false_reject_rate']:>6.2f}{mark}")
        loose = {r["tau"]: r for r in sweep(subset, "adequate_loose")}[DEPLOYED_TAU]
        print(f"sensitivity (+1 edit tolerance): at tau={DEPLOYED_TAU} risk "
              f"{loose['selective_risk']:.2f}, inadequate accepted {loose['inadequate_accepted']}")

    write_svg(curves, os.path.join(args.out, "risk_coverage.svg"))
    n_oos = sum(u[2].startswith("out-of-scope") for u in unidentified)
    print(f"\nexcluded: {n_oos} out-of-scope (D16-D18) capture(s), "
          f"{len(unidentified) - n_oos} unattributable — see calibration/excluded.csv")
    with open(os.path.join(args.out, "excluded.csv"), "w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["engine", "confidence", "reason", "source"])
        w.writerows(unidentified)


if __name__ == "__main__":
    main()
