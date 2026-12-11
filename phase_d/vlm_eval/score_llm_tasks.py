#!/usr/bin/env python3
"""
Scores device_llm_tasks.py: can Qwen2-VL-2B replace the app's text LLMs?

classify   correct = domain and action both right; slot = the expected slot holds the expected value
           (case-insensitive containment; items without an expected slot only need domain/action).
           "Production" row = today's ConfidenceFallbackIntentClassifier, simulated from the same
           outputs: Gemma's answer unless its confidence < 0.6, then Qwen3's (latency = Gemma's,
           plus Qwen3's when escalated; Qwen3's model load not included — the app also loads it
           per escalation, so the real escalation cost is higher). The rule-based classifier
           that runs before any LLM in the app is out of scope here.
workout    one sentence, ≤ 220 chars, and on the right side (rest/light vs workout/exercise).
extract    phone timing; output identical to the desktop run of extract_qwen2vl.py?

Usage:
    python3 score_llm_tasks.py
"""
from __future__ import annotations

import csv
import json
import os
import re
import statistics

HERE = os.path.dirname(os.path.abspath(__file__))
PHASE_D = os.path.dirname(HERE)
LOGS = os.path.join(PHASE_D, "logs", "vlm_eval", "llm_tasks")
NAMES = {"gemma": "Gemma 3 270M", "qwen3": "Qwen3-0.6B", "qwen2vl": "Qwen2-VL-2B (text)"}


def load(model, task):
    p = os.path.join(LOGS, f"{model}.{task}.jsonl")
    return {r["id"]: r for r in map(json.loads, open(p))} if os.path.exists(p) else {}


def parse(out):
    try:
        j = json.loads(out)
        return j["domain"], j["action"], {k.lower(): str(v).lower() for k, v in j.get("slots", {}).items()}, float(j.get("confidence", 0))
    except Exception:
        return "PARSE_ERROR", "", {}, 0.0


def main():
    gold = list(csv.DictReader(open(os.path.join(HERE, "llm_tasks", "classify_eval.tsv")), delimiter="\t"))
    runs = {m: load(m, "classify") for m in NAMES}
    out = ["# Can Qwen2-VL-2B replace the app's text LLMs on the F34?\n",
           "Same llama.cpp b9995 llama-server build on the phone (dotprod, 4 threads) for every model; each model's exact app "
           "prompt template, grammar and token limit; no prompt caching. Classification test set: 50 utterances written for this "
           "test (40 in-scope covering all 20 actions twice, 10 out-of-scope). In-sample to nobody — but small, and one author.\n",
           "## Intent classification (the LLM tiers only; the rule-based tier that runs first is out of scope)\n",
           "| Classifier | In-scope domain+action (40) | Key slot right (of in-scope with a slot) | Out-of-scope → UNKNOWN (10) | Overall (50) | Median latency | p90 latency |",
           "|---|---|---|---|---|---|---|"]
    rows = {}
    for m in NAMES:
        if len(runs[m]) == len(gold):
            rows[m] = {g["id"]: (parse(runs[m][g["id"]]["output"]), runs[m][g["id"]]["wall_s"]) for g in gold}
    if "gemma" in rows and "qwen3" in rows:
        rows["prod"] = {}
        for g in gold:
            (gp, gt) = rows["gemma"][g["id"]]
            if gp[3] < 0.6:
                qp, qt = rows["qwen3"][g["id"]]
                rows["prod"][g["id"]] = (qp, gt + qt)
            else:
                rows["prod"][g["id"]] = (gp, gt)
    labels = {**NAMES, "prod": "Production today: Gemma → Qwen3 if confidence < 0.6"}
    detail = {}
    for m in ["gemma", "qwen3", "prod", "qwen2vl"]:
        if m not in rows:
            continue
        ins = [g for g in gold if g["domain"] != "UNKNOWN"]
        oos = [g for g in gold if g["domain"] == "UNKNOWN"]
        ok = lambda g: rows[m][g["id"]][0][0] == g["domain"] and rows[m][g["id"]][0][1] == g["action"]
        slotted = [g for g in ins if g["slot_key"]]
        slot_ok = [g for g in slotted if ok(g) and g["slot_value"].lower() in rows[m][g["id"]][0][2].get(g["slot_key"].lower(), "")]
        n_in, n_oos = sum(ok(g) for g in ins), sum(ok(g) for g in oos)
        lat = sorted(rows[m][g["id"]][1] for g in gold)
        out.append(f"| {labels[m]} | {n_in}/40 | {len(slot_ok)}/{len(slotted)} | {n_oos}/10 | {n_in + n_oos}/50 | "
                   f"{statistics.median(lat):.1f} s | {lat[int(0.9 * len(lat))]:.1f} s |")
        detail[m] = [g for g in gold if not ok(g)]
    if "prod" in rows:
        esc = sum(rows["gemma"][g["id"]][0][3] < 0.6 for g in gold)
        out.append(f"\nProduction path escalated {esc}/50 utterances to Qwen3 (Gemma confidence < 0.6).")
    for m in ["prod", "qwen2vl"]:
        if m in detail:
            out.append(f"\n**{labels[m]} — wrong:** " + "; ".join(
                f"`{g['utterance']}` → {rows[m][g['id']][0][0]}/{rows[m][g['id']][0][1]}" for g in detail[m]) or "none")

    out.append("\n## Workout phrasing (WorkoutPhrasing's prompt, free text)\n")
    out.append("| Case | " + " | ".join(NAMES[m] for m in ("gemma", "qwen2vl")) + " |\n|---|---|---|")
    w = {m: load(m, "workout") for m in ("gemma", "qwen2vl")}
    good = {m: 0 for m in w}
    for iid in ("w4.5", "w5.8", "w7.5", "w8.2"):
        rest = float(iid[1:]) < 7
        cells = []
        for m in ("gemma", "qwen2vl"):
            r = w[m].get(iid)
            if not r:
                cells.append("–"); continue
            first = next((l for l in r["output"].strip().splitlines() if l.strip()), "")[:220]
            on_side = bool(re.search(r"rest|light|easy|recover|gentle|relax", first, re.I)) if rest else bool(re.search(r"workout|exercise|active|train|move|run|gym", first, re.I))
            ok = on_side and len(re.findall(r"[.!?](\s|$)", first)) <= 1
            good[m] += ok
            cells.append(f"{'✓' if ok else '✗'} {first} ({r['wall_s']:.1f} s)")
        out.append(f"| {iid[1:]} h, {'rest' if rest else 'workout'} | " + " | ".join(cells) + " |")
    out.append("\nOn-topic single sentence: " + ", ".join(f"{NAMES[m]} {good[m]}/4" for m in good))

    e = load("qwen2vl", "extract")
    if e:
        desk = {}
        for f in ("desk_X1.jsonl", "desk_X1_typed.jsonl"):
            p = os.path.join(PHASE_D, "logs", "vlm_eval", "extract", f)
            if os.path.exists(p):
                desk.update({r["capture_id"]: r["raw"] for r in map(json.loads, open(p))})
        same = sum(desk.get(i) == r["output"] for i, r in e.items())
        walls = sorted(r["wall_s"] for r in e.values())
        out.append(f"\n## Prescription extraction on the phone (Qwen2-VL-2B, 10 texts: 5 typed, 5 handwritten hybrid)\n\n"
                   f"Median {statistics.median(walls):.1f} s, max {walls[-1]:.1f} s per text (prompt ≈ "
                   f"{statistics.median(r['prompt_n'] for r in e.values()):.0f} tokens). Output identical to the desktop run: {same}/{len(e)}.")

    cached = {m: load(m, "classify.cached") for m in NAMES}
    if any(cached.values()):
        out.append("\n## Classification with the fixed instructions cached (llama-server cache_prompt)\n")
        out.append("| Model | Median latency, no cache → cached | p90 cached | Prompt tokens processed per request (median), no cache → cached | Same answers as uncached | Resident memory while loaded |\n|---|---|---|---|---|---|")
        for m in NAMES:
            c, u = cached[m], runs[m]
            if not c or not u:
                continue
            ids = [i for i in c if i != gold[0]["id"]]  # the first request warms the cache
            lc = sorted(c[i]["wall_s"] for i in ids)
            same = sum(c[i]["output"] == u[i]["output"] for i in c)
            sp = os.path.join(LOGS, f"{m}.cached.summary.json")
            mem = f"{json.load(open(sp))['end_rss_kb'] / 1024:.0f} MB" if os.path.exists(sp) else "–"
            out.append(f"| {NAMES[m]} | {statistics.median(r['wall_s'] for r in u.values()):.1f} s → **{statistics.median(lc):.1f} s** | "
                       f"{lc[int(0.9 * len(lc))]:.1f} s | {statistics.median(r['prompt_n'] for r in u.values()):.0f} → "
                       f"{statistics.median(c[i]['prompt_n'] for i in ids):.0f} | {same}/{len(c)} | {mem} |")

    out.append("\n## Memory and load (server process on the phone)\n\n| Model | Load | Peak RSS | RSS at end |\n|---|---|---|---|")
    for m in NAMES:
        p = os.path.join(LOGS, f"{m}.summary.json")
        if os.path.exists(p):
            s = json.load(open(p))
            out.append(f"| {NAMES[m]} | {s['load_s']:.1f} s | {max(s['after_load_hwm_kb'], s['end_hwm_kb']) / 1024:.0f} MB | {s['end_rss_kb'] / 1024:.0f} MB |")
    report = "\n".join(out)
    open(os.path.join(LOGS, "REPLACE.md"), "w").write(report + "\n")
    print(report)


if __name__ == "__main__":
    main()
