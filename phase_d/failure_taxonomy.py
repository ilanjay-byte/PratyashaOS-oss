#!/usr/bin/env python3
"""
Failure taxonomy for the frozen-replay runs (gated, 49 clean captures): every ground-truth
medication a configuration missed is assigned to the first stage that lost it, and every dosing
error on a matched medication is attributed to the model or to groundNumericFields.

  gate rejected                     capture's OCR confidence < tau, nothing extracted
  name not in OCR text              calibrate_threshold.name_in_ocr is false — OCR lost it
  model emitted it, backstop dropped it
  model emitted nothing
  model emitted dosage-form word    e.g. "Cap." as the name (backstop then drops it)
  model emitted other text          clinic/header/advice text instead of the drug

Dosing errors: compared on the pre-backstop (NONE) list vs the final list; "introduced by numeric
grounding" means the model's timesPerDay/durationDays were right and groundNumericFields changed
them. "fixed"/"broken" count individual fields grounding changed in each direction.

Usage:
    python3 failure_taxonomy.py
"""
from __future__ import annotations

import os
from collections import Counter

from calibrate_threshold import name_in_ocr
from score_frozen import CONFIGS, load_ground_truth, load_manifest, load_runs, score_capture

HERE = os.path.dirname(os.path.abspath(__file__))
FORMS = {"tab", "tab.", "tabs", "cap", "cap.", "caps", "syp", "syp.", "inj", "inj."}
ORDER = ["gate rejected", "name not in OCR text", "model emitted it, backstop dropped it",
         "model emitted nothing", "model emitted dosage-form word", "model emitted other text"]


def main():
    truth = load_ground_truth(os.path.join(HERE, "..", "ground_truth_template.csv"))
    runs = load_runs(os.path.join(HERE, "logs", "frozen_replay", "raw"))
    caps = [m for m in load_manifest() if m["condition"] == "clean"]
    out = ["# Failure taxonomy — frozen replay, gated, 49 clean captures (build `fdf42e8`)\n",
           "| Config | Missed | " + " | ".join(ORDER) + " | Dosing errors: by model | by grounding | Grounding fixed / broke (fields) |",
           "|---" * (len(ORDER) + 5) + "|"]
    for cfg in ["C1", "C3", "C4", "C5", "C6", "Q5"]:
        run, level, src, tau = CONFIGS[cfg]
        tax, dose, fixed, broke = Counter(), Counter(), 0, 0
        for m in caps:
            rec = runs[run][(m["capture_id"], 1)]
            conf = rec["ocr_conf"] if src == "replay" else float(m["doc_confidence"])
            text = (rec.get("ocr_text") or "") if src == "replay" else \
                open(os.path.join(HERE, "frozen", m["doc_id"], m["capture_id"] + ".ocr.txt")).read()
            passed = conf >= tau
            raw, final = rec["proposed"]["NONE"], rec["proposed"][level]
            s_fin = score_capture(m["doc_id"], truth[m["doc_id"]], final if passed else [])
            s_raw = score_capture(m["doc_id"], truth[m["doc_id"]], raw)
            raw_hit = {x["med"]: x for x in s_raw["matched"]}
            for med in s_fin["missed"]:
                if not passed:
                    tax[ORDER[0]] += 1
                elif not all(name_in_ocr(part, text) for part in med.split("/")):  # combos: every component
                    tax[ORDER[1]] += 1
                elif med in raw_hit:
                    tax[ORDER[2]] += 1
                elif not raw:
                    tax[ORDER[3]] += 1
                elif any((x.get("name") or "").strip().lower() in FORMS for x in raw):
                    tax[ORDER[4]] += 1
                else:
                    tax[ORDER[5]] += 1
            for e in s_fin["dosing_errors"]:
                r = raw_hit.get(e["med"])
                dose["grounding" if r and r["freq_ok"] is not False and r["dur_ok"] else "model"] += 1
            if passed:
                for x in s_fin["matched"]:
                    r = raw_hit.get(x["med"])
                    for f in ("freq_ok", "dur_ok"):
                        fixed += bool(r and r[f] is False and x[f])
                        broke += bool(r and r[f] and x[f] is False)
        out.append(f"| {cfg} | {sum(tax.values())} | " + " | ".join(str(tax[k]) for k in ORDER) +
                   f" | {dose['model']} | {dose['grounding']} | {fixed} / {broke} |")
    report = "\n".join(out)
    open(os.path.join(HERE, "logs", "frozen_replay", "TAXONOMY.md"), "w").write(report + "\n")
    print(report)


if __name__ == "__main__":
    main()
