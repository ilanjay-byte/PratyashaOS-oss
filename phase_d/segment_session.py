#!/usr/bin/env python3
"""
Phase D session segmenter — adds BEGIN/END markers after the fact.

score_prescriptions.py expects each capture wrapped in "BEGIN <doc_id>" / "END <doc_id>"
markers written live during the session. When documents are captured in an unknown order,
this script reconstructs those markers instead: it splits a raw logcat capture at each
ReadPrescriptionExecutor "ocrConfidence=" line (one per capture), identifies the document from
the OCR text by its unique patient name (OCR-typo tolerant, drug names as a fallback), and
writes a marked log the scorer can read unchanged.

Any live PhaseD BEGIN/END markers already in the input are dropped, since they may not match
what was actually captured. If a document was captured more than once, --keep picks which
attempt is scored (default last, since the scorer keeps the last block it sees), and every
retake is reported on stderr.

Usage:
    python3 segment_session.py <session_log> <ground_truth_csv> <out_marked_log> [--keep first|last]
"""
from __future__ import annotations

import argparse
import csv
import difflib
import re
import sys

OCR_RE = re.compile(r"ocrConfidence=([\d.]+) ocrText=(.*)$")
MARKER_RE = re.compile(r"PhaseD.*\b(BEGIN|END) ")

# Patient names from AGENTOS_PHASE_D_MOCK_PRESCRIPTIONS.md — unique per document.
PATIENTS = {
    "D01": "Ramesh Sharma", "D02": "Sunita Verma", "D03": "Arjun Nair",
    "D04": "Kavita Joshi", "D05": "Deepak Menon", "D06": "Priya Iyer",
    "D07": "Mohammed Farhan", "D08": "Lakshmi Pillai", "D09": "Rajesh Gupta",
    "D10": "Anitha Reddy", "D11": "Vikram Singh", "D12": "Neha Kapoor",
    "D13": "Ganesh Iyer", "D14": "Fatima Sheikh", "D15": "Suresh Babu",
}
# Dropped from scope 2026-09-24 but still present in the older 18-entry draft
# (mock_prescriptions.md) — recognised only so they're skipped, not misattributed by drug name.
OUT_OF_SCOPE = {"D16": "Divya Krishnan", "D17": "Ashok Reddy", "D18": "Meera Nambiar"}
TIERS = {**{f"D{i:02d}": "clear" for i in range(1, 7)},
         **{f"D{i:02d}": "average" for i in range(7, 13)},
         **{f"D{i:02d}": "poor" for i in range(13, 16)}}


def best_window_ratio(needle: str, haystack: str) -> float:
    """Best fuzzy similarity of `needle` against any same-length word window of `haystack`."""
    n_words = needle.split()
    h_words = re.findall(r"[a-z]+", haystack)
    best = 0.0
    for i in range(max(1, len(h_words) - len(n_words) + 1)):
        window = " ".join(h_words[i:i + len(n_words)])
        best = max(best, difflib.SequenceMatcher(None, needle, window).ratio())
    return best


def best_compact_ratio(needle: str, haystack: str) -> float:
    """Same as best_window_ratio but ignoring spaces, for OCR that runs words together
    ("AnithaRdyAe/Sex" for "Anitha Reddy")."""
    n = re.sub(r"[^a-z]", "", needle)
    h = re.sub(r"[^a-z]", "", haystack)
    best = 0.0
    for i in range(max(1, len(h) - len(n) + 1)):
        best = max(best, difflib.SequenceMatcher(None, n, h[i:i + len(n)]).ratio())
    return best


def identify(ocr_text: str, drugs: dict[str, list[str]]) -> tuple[str | None, float, str]:
    text = ocr_text.replace("\\n", " ").lower()
    scores = {d: max(best_window_ratio(p.lower(), text), best_compact_ratio(p.lower(), text))
              for d, p in {**PATIENTS, **OUT_OF_SCOPE}.items()}
    doc, score = max(scores.items(), key=lambda kv: kv[1])
    if score >= 0.8:
        if doc in OUT_OF_SCOPE:
            return None, score, f"out-of-scope {doc}"
        return doc, score, "patient"
    # Fallback: the document whose full drug list best appears in the text.
    drug_scores = {
        d: sum(best_window_ratio(m.lower(), text) for m in meds) / len(meds)
        for d, meds in drugs.items()
    }
    doc, score = max(drug_scores.items(), key=lambda kv: kv[1])
    if score >= 0.8:
        return doc, score, "drugs"
    return None, score, "none"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("session_log")
    ap.add_argument("ground_truth_csv")
    ap.add_argument("out_marked_log")
    ap.add_argument("--keep", choices=["first", "last"], default="last",
                    help="which attempt to score when a document was captured more than once")
    args = ap.parse_args()

    drugs: dict[str, list[str]] = {}
    with open(args.ground_truth_csv, newline="") as f:
        for row in csv.DictReader(f):
            drugs.setdefault(row["doc_id"], []).extend(
                part for part in row["med_name"].split("/"))

    with open(args.session_log, errors="replace") as f:
        lines = [l for l in f if not MARKER_RE.search(l)]

    # Split into captures: each starts at an OCR line and runs until the next one.
    captures: list[list[str]] = []
    for line in lines:
        if OCR_RE.search(line):
            captures.append([])
        if captures:
            captures[-1].append(line)

    seen: dict[str, int] = {}
    out = []
    for i, block in enumerate(captures, 1):
        conf, text = OCR_RE.search(block[0]).groups()
        doc, score, how = identify(text, drugs)
        if doc is None and how.startswith("out-of-scope"):
            print(f"capture {i}: {how} (conf {float(conf):.2f}) — skipped", file=sys.stderr)
            continue
        if doc is None:
            print(f"capture {i}: UNIDENTIFIED (best score {score:.2f}, conf {conf}) — "
                  f"skipped; OCR starts: {text[:120]!r}", file=sys.stderr)
            continue
        seen[doc] = seen.get(doc, 0) + 1
        tag = f"{doc}_{TIERS[doc]}"
        retake = f" (retake #{seen[doc]}, scoring the {args.keep})" if seen[doc] > 1 else ""
        print(f"capture {i}: {tag} via {how} match {score:.2f}, conf {float(conf):.2f}{retake}",
              file=sys.stderr)
        # Flag frames that caught a neighbouring entry. A neighbour's patient or drug lines can
        # be scored as fabrication, so that's a retake; test-set labels alone are only noted.
        flat = text.replace("\\n", " ").lower()
        own = {m.lower() for m in drugs.get(doc, [])}
        severe = [f"{d} patient" for d, p in PATIENTS.items()
                  if d != doc and best_window_ratio(p.lower(), flat) >= 0.9]
        severe += [f"{m} (from {d})" for d, meds in drugs.items() if d != doc
                   for m in meds if m.lower() not in own
                   and best_window_ratio(m.lower(), flat) >= 0.9]
        labels = [l for l in re.findall(r"PHONE BAIT|D\d\d_(?:clear|average|poor)", text)
                  if l != tag]
        if severe:
            print(f"    RETAKE — neighbour Rx content: {', '.join(sorted(set(severe)))}",
                  file=sys.stderr)
        elif labels:
            print(f"    note — test-set labels in frame: {', '.join(sorted(set(labels)))}",
                  file=sys.stderr)
        if args.keep == "first" and seen[doc] > 1:
            continue
        out.append(f"-- I/PhaseD: BEGIN {tag}\n")
        out.extend(block)
        out.append(f"-- I/PhaseD: END {tag}\n")

    missing = sorted(set(PATIENTS) - set(seen))
    print(f"\n{len(seen)}/15 documents captured" +
          (f"; missing: {', '.join(missing)}" if missing else ""), file=sys.stderr)

    with open(args.out_marked_log, "w") as f:
        f.writelines(out)


if __name__ == "__main__":
    main()
