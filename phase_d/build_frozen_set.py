#!/usr/bin/env python3
"""
E2 — turn the 2026-10-29 controlled capture session into the frozen capture set.

Inputs (all under frozen/e2_raw/, written live during the session):
  e2_session_2026-10-29.log   adb logcat, with PhaseD BEGIN/END/NOTE markers
  photos/                     every new PhotoStore JPEG, pulled unmodified (filename = epoch ms)
  agentos.db (+ -wal)         copied from the device after the session: the SUGGEST cards, whose
                              params are the *post-backstop* values (groundNumericFields can
                              rewrite timesPerDay/durationDays), which no log line records

Per capture, writes frozen/<doc>/<doc>_c<n>_<YYYYMMDD>_<HHMMSS>.{jpg,ocr.txt,lines.json,json}:
  .jpg        the raw camera JPEG
  .ocr.txt    the OCR text handed to extraction (logcat "\\n" escapes restored)
  .lines.json per-line OCR confidences, in OCR order
  .json       document confidence, gate outcome, Gemma raw output, backstop drops, final card(s),
              condition, attribution confidence, notes
and frozen/manifest.csv (one row per capture).

Attribution rules (nothing is silently guessed):
  - document: the PhaseD BEGIN marker the capture sits under, cross-checked against the patient
    name in the OCR text; disagreement -> the patient name wins and the row says so
  - photo: the PhotoStore file whose epoch-ms name is within 2 s of the OCR log line
  - Gemma output: a parse runs detached (MedicineScheduleMemory.proposeFromOcrTextDetached), so
    outputs are matched to captures in order; when a capture's extraction had not finished before
    the next capture's OCR line, the order is not guaranteed and the row is marked
    attribution=ambiguous (resolved later by deterministic E1 replay, not here)
  - card: scheduled_intent rows created within 1 s of the propose line

Usage:
    python3 build_frozen_set.py [--db path/to/agentos.db]
"""
from __future__ import annotations

import argparse
import csv
import datetime as dt
import json
import os
import re
import shutil
import sqlite3
import sys

from segment_session import identify
from calibrate_threshold import load_truth

HERE = os.path.dirname(os.path.abspath(__file__))
FROZEN = os.path.join(HERE, "frozen")
RAW = os.path.join(FROZEN, "e2_raw")
LOG = os.path.join(RAW, "e2_session_2026-10-29.log")
YEAR = 2026
TAU = 0.87  # production OCR_CONFIDENCE_THRESHOLD on the build captured (f1f56f0)
BUILD = "f1f56f0"

LINE_RE = re.compile(r"^(\d\d-\d\d \d\d:\d\d:\d\d\.\d{3})\s+\d+\s+\d+ \S (\S+?)\s*: (.*)$")

# Capture conditions decided during the session (see PhaseD NOTE markers in the log).
CLUTTERED_UNTIL = "10-29 11:06:57.446"  # D01 captures before the redo marker
NOTES_BY_DOC = {
    "D07": "Rx line not detected by OCR in captures 1 and 3",
    "D11": "sheet writes Metformin as '0-0-1 (BD)' (self-contradictory; mock 1-0-1 BD): "
           "Metformin frequency excluded from frequency scoring",
}


def ts(s: str) -> dt.datetime:
    return dt.datetime.strptime(f"{YEAR}-{s}", "%Y-%m-%d %H:%M:%S.%f")


def parse_log():
    events = []
    for raw in open(LOG, errors="replace"):
        m = LINE_RE.match(raw.rstrip("\n"))
        if m:
            events.append(m.groups())
    return events


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--db", default=os.path.join(RAW, "agentos.db"))
    args = ap.parse_args()
    truth = load_truth(os.path.join(HERE, "..", "ground_truth_template.csv"))

    captures, marker = [], None
    pending = []  # captures awaiting their extraction outcome, oldest first
    for t, tag, msg in parse_log():
        if tag == "PhaseD":
            m = re.match(r"BEGIN (D\d\d)", msg)
            marker = m.group(1) if m else (None if msg.startswith("END") else marker)
            continue
        if tag == "ReadPrescriptionExecutor" and msg.startswith("ocrConfidence="):
            conf, text = re.match(r"ocrConfidence=(\S+) ocrText=(.*)", msg).groups()
            cap = {"time": t, "marker": marker, "doc_conf": float(conf),
                   "ocr_text": text.replace("\\n", "\n"), "lines": [], "gemma_raw": None,
                   "dropped": [], "proposed": None, "outcome": None, "overlap": bool(pending)}
            captures.append(cap)
            pending.append(cap)
            continue
        if tag == "ReadPrescriptionExecutor" and msg.startswith("ocrLine "):
            m = re.match(r"ocrLine (\d+)/(\d+) conf=(\S+) text=(.*)", msg)
            captures[-1]["lines"].append({"i": int(m.group(1)), "n": int(m.group(2)),
                                          "conf": float(m.group(3)), "text": m.group(4)})
            continue
        if not pending:
            continue
        if tag == "MedicineScheduleMemory" and "below threshold" in msg:
            # Synchronous with its own OCR line: the gate runs before any parse is launched.
            cap = next(c for c in reversed(pending) if f"{c['doc_conf']}" in msg)
            cap["outcome"] = "gate_rejected"; pending.remove(cap)
        elif tag == "MedicineScheduleMemory" and "is muted" in msg:
            cap = pending[-1]
            cap["outcome"] = "muted_not_extracted"; pending.remove(cap)
        elif tag == "PrescriptionParser" and msg.startswith("Gemma raw output: "):
            cap = pending[0]
            cap["gemma_raw"] = msg[len("Gemma raw output: "):]
            cap["gemma_time"] = t
        elif tag == "PrescriptionParser" and msg.startswith("dropped "):
            pending[0]["dropped"] = re.search(r"\[(.*)\]$", msg).group(1).split(", ")
        elif tag == "MedicineScheduleMemory" and msg.startswith("propose: "):
            cap = pending.pop(0)
            cap["proposed"] = int(re.search(r"propose: (\d+)", msg).group(1))
            cap["outcome"] = "extracted"; cap["propose_time"] = t
    # A capture overlapped if the *next* capture's OCR arrived before its own outcome too.
    for a, b in zip(captures, captures[1:]):
        if a["outcome"] == "extracted" and ts(b["time"]) < ts(a["propose_time"]):
            a["overlap"] = b["overlap"] = True

    photos = {int(f.split("_")[0]): f for f in os.listdir(os.path.join(RAW, "photos"))}
    db = sqlite3.connect(args.db)
    cards = [(r[0], json.loads(r[1])["nodes"][0]["params"], r[2]) for r in db.execute(
        "select createdAt, taskGraphJson, status from scheduled_intent order by createdAt")]

    rows, counter = [], {}
    for cap in captures:
        doc_by_name, _, how = identify(cap["ocr_text"], truth)
        doc = doc_by_name or cap["marker"]
        notes = []
        if doc_by_name and cap["marker"] and doc_by_name != cap["marker"]:
            notes.append(f"taken under the {cap['marker']} marker; patient name identifies {doc_by_name}")
        if doc in NOTES_BY_DOC:
            notes.append(NOTES_BY_DOC[doc])
        t = ts(cap["time"])
        ms = int(t.timestamp() * 1000)
        photo_ms = min(photos, key=lambda p: abs(p - ms))
        if abs(photo_ms - ms) > 2000:
            sys.exit(f"no photo within 2 s of capture {cap['time']}")
        counter[doc] = counter.get(doc, 0) + 1
        n = counter[doc]
        stem = f"{doc}_c{n}_{t:%Y%m%d_%H%M%S}"
        condition = "cluttered_background" if ts(cap["time"]) < ts(CLUTTERED_UNTIL) else "clean"
        card = []
        if cap.get("propose_time"):
            pt = ts(cap["propose_time"]).timestamp() * 1000
            card = [{"params": p, "status": s} for c, p, s in cards if abs(c - pt) <= 1000]
        attribution = "ambiguous" if cap["overlap"] and cap["outcome"] == "extracted" else "sequential"
        record = {
            "doc": doc, "capture": n, "build": BUILD, "time": f"{t:%Y-%m-%d %H:%M:%S.%f}"[:-3],
            "condition": condition, "photo_device_file": photos[photo_ms],
            "doc_confidence": cap["doc_conf"], "gate_tau": TAU,
            "gate_passed": cap["doc_conf"] >= TAU, "outcome": cap["outcome"],
            "gemma_raw": cap["gemma_raw"], "backstop_dropped": cap["dropped"],
            "proposed_count": cap["proposed"], "final_cards": card,
            "gemma_attribution": attribution, "notes": notes,
        }
        out = os.path.join(FROZEN, doc)
        os.makedirs(out, exist_ok=True)
        shutil.copy2(os.path.join(RAW, "photos", photos[photo_ms]), os.path.join(out, stem + ".jpg"))
        open(os.path.join(out, stem + ".ocr.txt"), "w").write(cap["ocr_text"])
        json.dump(cap["lines"], open(os.path.join(out, stem + ".lines.json"), "w"), indent=1, ensure_ascii=False)
        json.dump(record, open(os.path.join(out, stem + ".json"), "w"), indent=1, ensure_ascii=False)
        rows.append({"capture_id": stem, "doc_id": doc, "capture_no": n, "time": record["time"],
                     "build": BUILD, "condition": condition, "doc_confidence": f"{cap['doc_conf']:.4f}",
                     "gate_passed": record["gate_passed"], "outcome": cap["outcome"],
                     "n_ocr_lines": len(cap["lines"]), "proposed_count": cap["proposed"],
                     "gemma_attribution": attribution if cap["outcome"] == "extracted" else "",
                     "photo_device_file": photos[photo_ms], "notes": "; ".join(notes)})

    with open(os.path.join(FROZEN, "manifest.csv"), "w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0]))
        w.writeheader()
        w.writerows(rows)
    by = {}
    for r in rows:
        by.setdefault(r["doc_id"], []).append(r["outcome"][:4])
    for d in sorted(by):
        print(d, by[d])
    print(f"{len(rows)} captures written; ambiguous attribution: "
          f"{[r['capture_id'] for r in rows if r['gemma_attribution'] == 'ambiguous']}")


if __name__ == "__main__":
    main()
