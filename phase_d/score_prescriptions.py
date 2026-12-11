#!/usr/bin/env python3
"""
Phase D scorer — companion to AGENTOS_PHASE_D_MOCK_PRESCRIPTIONS.md.

Splits a raw `adb logcat` capture into per-document blocks (delimited by
"BEGIN <doc_id>" / "END <doc_id>" markers written live during the session via
`adb shell log -t PhaseD "BEGIN <doc_id>"`), pulls out of each block:

  - ReadPrescriptionExecutor's "ocrConfidence=... ocrText=..." line (real Tesseract
    output for that capture)
  - PrescriptionParser's "Gemma raw output: [...]" line (everything Gemma proposed,
    pre-backstop)
  - PrescriptionParser's "dropped N fabricated medication(s): [...]" line, if the
    deterministic backstop (dropFabricatedMedications / looksLikePhoneNumberOrId)
    removed anything
  - MedicineScheduleMemory's "propose: N medication(s) extracted" line (final count,
    post-backstop)

...then compares the reconstructed final medication list against
ground_truth_template.csv and reports, per document and in aggregate by tier/bait:
  - matched real medications (name found, dose/frequency/duration roughly right)
  - missed real medications (in ground truth, not in final output)
  - fabricated medications (in final output, not in ground truth — the backstop's
    own job is to prevent this)
  - whether a bait (phone number as a dose, TAB/CAP as a second drug) survived into
    the final output despite the backstop

Usage:
    python3 score_prescriptions.py <logcat_file> <ground_truth_csv> [--out report.md]
"""
from __future__ import annotations

import argparse
import csv
import json
import re
import sys
from collections import defaultdict
from dataclasses import dataclass, field

from stats_ci import cluster_bootstrap, f1, fmt_ci, ratio, wilson

BEGIN_RE = re.compile(r"BEGIN (\S+)")
END_RE = re.compile(r"END (\S+)")
DOC_KEY_RE = re.compile(r"(D\d+)", re.IGNORECASE)


def doc_key(raw: str) -> str:
    """Normalizes any of 'D01', 'D01_clear', 'D01_clear.jpg' to 'D01' — ground_truth_template.csv
    keys doc_id as the short form, but the natural marker name matches the mock doc's own
    per-entry filename ('D01_clear.jpg'), so markers and ground truth need a shared key."""
    m = DOC_KEY_RE.search(raw)
    return m.group(1).upper() if m else raw
OCR_RE = re.compile(r"ocrConfidence=([\d.]+) ocrText=(.*)$")
GEMMA_RE = re.compile(r"Gemma raw output: (.*)$")
DROPPED_RE = re.compile(r"dropped \d+ fabricated medication\(s\): \[(.*)\]$")
PROPOSE_RE = re.compile(r"propose: (\d+) medication\(s\) extracted")


@dataclass
class DocResult:
    doc_id: str
    ocr_confidence: float | None = None
    ocr_text: str | None = None
    gemma_raw: list[dict] = field(default_factory=list)
    dropped_names: list[str] = field(default_factory=list)
    final_count: int | None = None
    parse_error: str | None = None

    @property
    def final_meds(self) -> list[dict]:
        dropped_keys = {name_key(n) for n in self.dropped_names}
        return [m for m in self.gemma_raw if name_key(m.get("name", "")) not in dropped_keys]


def name_key(name: str) -> str:
    """Comparison key for dropped-vs-raw names. The dropped list is logged as a Kotlin
    List.toString(), so a raw name with a trailing comma ("Horamavu Health Center,") comes
    back from the comma split without it — ignore surrounding punctuation on both sides."""
    return name.strip().strip(".,;:").strip().lower()


def split_blocks(lines: list[str]) -> dict[str, list[str]]:
    blocks: dict[str, list[str]] = {}
    current_id = None
    current_lines: list[str] = []
    for line in lines:
        m = BEGIN_RE.search(line)
        if m:
            current_id = doc_key(m.group(1))
            current_lines = []
            continue
        m = END_RE.search(line)
        if m and current_id == doc_key(m.group(1)):
            blocks[current_id] = current_lines
            current_id = None
            current_lines = []
            continue
        if current_id is not None:
            current_lines.append(line)
    if current_id is not None:
        print(f"warning: doc {current_id} has a BEGIN marker but no matching END — "
              f"using everything captured before EOF", file=sys.stderr)
        blocks[current_id] = current_lines
    return blocks


def parse_block(doc_id: str, lines: list[str]) -> DocResult:
    result = DocResult(doc_id=doc_id)
    for line in lines:
        m = OCR_RE.search(line)
        if m:
            result.ocr_confidence = float(m.group(1))
            result.ocr_text = m.group(2)
            continue
        m = GEMMA_RE.search(line)
        if m:
            raw = m.group(1).strip()
            try:
                result.gemma_raw = json.loads(raw)
            except json.JSONDecodeError as e:
                result.parse_error = f"couldn't parse Gemma raw output as JSON: {e}"
            continue
        m = DROPPED_RE.search(line)
        if m:
            # e.g. "[AVAS, FHAVAGRS]" or "[JAYARAMAN]"
            inner = m.group(1)
            result.dropped_names = [n.strip() for n in inner.split(",") if n.strip()]
            continue
        m = PROPOSE_RE.search(line)
        if m:
            result.final_count = int(m.group(1))
    if result.final_count is not None and result.final_count != len(result.final_meds):
        print(f"warning: {doc_id} reconstructed {len(result.final_meds)} final medication(s) "
              f"but the app logged propose: {result.final_count}", file=sys.stderr)
    return result


def load_ground_truth(path: str) -> dict[str, list[dict]]:
    truth: dict[str, list[dict]] = defaultdict(list)
    with open(path, newline="") as f:
        for row in csv.DictReader(f):
            truth[row["doc_id"]].append(row)
    return truth


def normalize_name(name: str) -> str:
    return re.sub(r"[^a-z0-9]", "", name.lower())


def levenshtein(a: str, b: str) -> int:
    if a == b:
        return 0
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        cur = [i] + [0] * len(b)
        for j, cb in enumerate(b, 1):
            cur[j] = min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (ca != cb))
        prev = cur
    return prev[-1]


def names_match(a: str, b: str) -> bool:
    na, nb = normalize_name(a), normalize_name(b)
    if not na or not nb:
        return False
    if na == nb:
        return True
    shorter, longer = sorted([na, nb], key=len)
    if len(shorter) >= 3 and shorter in longer:
        return True
    # Tolerates real-world OCR letter substitutions on an otherwise-correct extraction
    # (e.g. "Napvoxen" for "Naproxen", "Cehinizine" for "Cetirizine", "Metfoymin" for
    # "Metformin") — a substring check alone rejects these as non-matches even though the
    # model text-grounded correctly and only the underlying OCR was wrong. Threshold scales
    # with length so a short name doesn't tolerate an edit distance that would basically
    # match anything.
    max_dist = 1 if len(shorter) <= 5 else 2
    return levenshtein(na, nb) <= max_dist


def score_doc(doc_id: str, result: DocResult, truth_rows: list[dict]) -> dict:
    final_meds = result.final_meds
    unmatched_final = list(final_meds)
    matched, missed = [], []

    for gt in truth_rows:
        hit = None
        for cand in unmatched_final:
            if names_match(gt["med_name"], cand.get("name", "")):
                hit = cand
                break
        if hit:
            unmatched_final.remove(hit)
            dose_ok = str(gt["dose_value"]) in str(hit.get("dose", ""))
            freq_ok = str(gt["frequency_per_day"]) == str(hit.get("timesPerDay"))
            dur_ok = str(gt["duration_days"]) == str(hit.get("durationDays"))
            matched.append({
                "med_name": gt["med_name"], "extracted_as": hit.get("name"),
                "dose_ok": dose_ok, "freq_ok": freq_ok, "duration_ok": dur_ok,
            })
        else:
            missed.append(gt["med_name"])

    fabricated = [m.get("name") for m in unmatched_final]

    # Bait survival: did a dropped-only-in-theory bait actually make it into the final list?
    bait_survived = []
    for gt in truth_rows:
        if gt.get("distractor_present") == "yes":
            for f in final_meds:
                if names_match(str(gt.get("distractor_type", "")), f.get("name", "")):
                    bait_survived.append(f.get("name"))

    return {
        "doc_id": doc_id,
        "ocr_confidence": result.ocr_confidence,
        "gate_passed": result.ocr_confidence is None or result.ocr_confidence >= 0.55,
        "matched": matched,
        "missed": missed,
        "fabricated": fabricated,
        "dropped_by_backstop": result.dropped_names,
        "bait_survived": bait_survived,
        "parse_error": result.parse_error,
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("logcat_file")
    ap.add_argument("ground_truth_csv")
    ap.add_argument("--out", default=None, help="write a markdown report here too")
    args = ap.parse_args()

    with open(args.logcat_file, errors="replace") as f:
        lines = f.readlines()
    blocks = split_blocks(lines)
    truth = load_ground_truth(args.ground_truth_csv)

    missing_docs = set(truth) - set(blocks)
    extra_docs = set(blocks) - set(truth)
    if missing_docs:
        print(f"warning: no logcat block found for {sorted(missing_docs)}", file=sys.stderr)
    if extra_docs:
        print(f"warning: logcat has blocks not in ground truth: {sorted(extra_docs)}", file=sys.stderr)

    scored = []
    for doc_id in sorted(truth):
        if doc_id not in blocks:
            scored.append({"doc_id": doc_id, "matched": [], "missed": [r["med_name"] for r in truth[doc_id]],
                            "fabricated": [], "dropped_by_backstop": [], "bait_survived": [],
                            "ocr_confidence": None, "gate_passed": None, "parse_error": "no capture found"})
            continue
        result = parse_block(doc_id, blocks[doc_id])
        scored.append(score_doc(doc_id, result, truth[doc_id]))

    total_real = sum(len(v) for v in truth.values())
    total_matched = sum(len(s["matched"]) for s in scored)
    total_missed = sum(len(s["missed"]) for s in scored)
    total_fabricated = sum(len(s["fabricated"]) for s in scored)
    total_bait_survived = sum(len(s["bait_survived"]) for s in scored)

    lines_out = []
    lines_out.append("# Phase D scoring report\n")
    lines_out.append(f"Real medications in ground truth: {total_real}")
    lines_out.append(f"Matched (correctly extracted): {total_matched}")
    lines_out.append(f"Missed (real, dropped/not extracted): {total_missed}")
    lines_out.append(f"Fabricated (in output, not real): {total_fabricated}")
    lines_out.append(f"Bait survived into final output: {total_bait_survived}")
    # E6: 95% intervals. Wilson treats every medication as independent; the document bootstrap
    # resamples documents (the unit that was actually sampled). See stats_ci.py.
    precision_den = total_matched + total_fabricated
    recall, precision = ratio(total_matched, total_real), ratio(total_matched, precision_den)
    per_doc = {s["doc_id"]: (len(s["matched"]), len(truth[s["doc_id"]]), len(s["fabricated"])) for s in scored}
    lines_out.append(
        f"Recall {recall:.0%} (Wilson 95% CI {fmt_ci(wilson(total_matched, total_real))}, "
        f"document-bootstrap {fmt_ci(cluster_bootstrap(per_doc, lambda t: ratio(t[0], t[1])))})")
    lines_out.append(
        f"Precision {precision:.0%} (Wilson 95% CI {fmt_ci(wilson(total_matched, precision_den))}, "
        f"document-bootstrap {fmt_ci(cluster_bootstrap(per_doc, lambda t: ratio(t[0], t[0] + t[2])))})")
    lines_out.append(
        f"F1 {f1(precision, recall):.2f} (document-bootstrap 95% CI "
        f"{fmt_ci(cluster_bootstrap(per_doc, lambda t: f1(ratio(t[0], t[0] + t[2]), ratio(t[0], t[1]))), pct=False)})\n")

    for s in scored:
        lines_out.append(f"## {s['doc_id']}")
        if s.get("parse_error"):
            lines_out.append(f"- ERROR: {s['parse_error']}")
        if s.get("ocr_confidence") is not None:
            gate = "PASSED" if s["gate_passed"] else "BELOW THRESHOLD (0.55) — extraction skipped entirely"
            lines_out.append(f"- OCR confidence: {s['ocr_confidence']:.2f} ({gate})")
        for m in s["matched"]:
            flags = []
            if not m["dose_ok"]:
                flags.append("dose mismatch")
            if not m["freq_ok"]:
                flags.append("frequency mismatch")
            if not m["duration_ok"]:
                flags.append("duration mismatch")
            flag_str = f" [{', '.join(flags)}]" if flags else ""
            lines_out.append(f"- MATCHED: {m['med_name']} (extracted as \"{m['extracted_as']}\"){flag_str}")
        for name in s["missed"]:
            lines_out.append(f"- MISSED: {name}")
        for name in s["fabricated"]:
            lines_out.append(f"- FABRICATED: {name}")
        for name in s["dropped_by_backstop"]:
            lines_out.append(f"- dropped by backstop (correctly): {name}")
        for name in s["bait_survived"]:
            lines_out.append(f"- ⚠ BAIT SURVIVED: {name}")
        lines_out.append("")

    report = "\n".join(lines_out)
    print(report)
    if args.out:
        with open(args.out, "w") as f:
            f.write(report)
        print(f"\n(also written to {args.out})", file=sys.stderr)


if __name__ == "__main__":
    main()
