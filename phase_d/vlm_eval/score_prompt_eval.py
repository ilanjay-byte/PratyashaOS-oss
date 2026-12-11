#!/usr/bin/env python3
"""
Scores prompt_eval.py (logs/vlm_eval/prompt_eval/<model>.{single,compound}.jsonl).

Single: action = domain and action right; full = action right and every expected slot right
("key=v": the slot equals v, compared as an integer when both are numbers; "key~v": the slot
contains v, case-insensitive). Reported per category.
Compound: the predicted array with UNKNOWN objects dropped is compared with the expected list —
exact (same length, same order, every action and slot right), actions (same actions in the same
order, slots ignored), and recall (expected actions present anywhere, with their slots).

Usage:
    python3 score_prompt_eval.py
"""
from __future__ import annotations

import csv
import json
import os
import statistics

HERE = os.path.dirname(os.path.abspath(__file__))
LOGS = os.path.join(os.path.dirname(HERE), "logs", "vlm_eval", "prompt_eval")
MODELS = [("gemma", "Gemma 3 270M"), ("qwen3", "Qwen3-0.6B"), ("qwen2vl", "Qwen2-VL-2B")]
CATS = {"indirect": "Indirect phrasing", "details": "Exact details", "negation": "Negation / correction",
        "asr": "Speech-recognition errors", "mixed": "Hindi/Tamil–English mix"}


def slot_ok(spec_key, spec, slots):
    v = str(slots.get(spec_key, slots.get(spec_key.lower(), ""))).strip().lower()
    op, want = spec[0], spec[1:].lower()
    if op == "=":
        try:
            return int(float(v)) == int(want)
        except ValueError:
            return v == want
    return want in v


def parse_obj(o):
    return o.get("domain"), o.get("action"), {k: str(v) for k, v in (o.get("slots") or {}).items()}


def main():
    single = list(csv.DictReader(open(os.path.join(HERE, "llm_tasks", "prompt_eval_single.tsv")), delimiter="\t"))
    comp = [json.loads(l) for l in open(os.path.join(HERE, "llm_tasks", "prompt_eval_compound.jsonl"))]
    out = ["# Prompt interpretation on the F34 — Qwen2-VL-2B vs Gemma 3 270M (and Qwen3-0.6B)\n",
           "Same llama-server build, cached instructions, greedy, each model's app template. Test sets written before any "
           "model ran (one author). Part A: the app's classifier prompt and grammar. Part B: a minimal compound variant of it, "
           "identical for every model.\n",
           "## Part A — harder single requests (40)\n",
           "| Category | " + " | ".join(f"{n}: action / full" for _, n in MODELS) + " |", "|---" * (len(MODELS) + 1) + "|"]
    res, lat = {}, {}
    for m, _ in MODELS:
        p = os.path.join(LOGS, f"{m}.single.jsonl")
        if not os.path.exists(p):
            continue
        rows = {r["id"]: r for r in map(json.loads, open(p))}
        lat[(m, "single")] = statistics.median(r["wall_s"] for r in rows.values())
        for g in single:
            try:
                d, a, s = parse_obj(json.loads(rows[g["id"]]["output"]))
            except Exception:
                d, a, s = "PARSE", "", {}
            act = d == g["domain"] and a == g["action"]
            specs = [x for x in g["slots"].split(";") if x]
            full = act and all(slot_ok(x.split("~" if "~" in x else "=")[0], x[len(x.split("~" if "~" in x else "=")[0]):], s) for x in specs)
            res[(m, g["id"])] = (act, full, d, a, s)
    present = [m for m, _ in MODELS if (m, single[0]["id"]) in res]
    for cat, label in list(CATS.items()) + [("all", "**All 40**")]:
        ids = [g["id"] for g in single if cat == "all" or g["category"] == cat]
        cells = []
        for m, _ in MODELS:
            if m not in present:
                cells.append("–"); continue
            cells.append(f"{sum(res[(m, i)][0] for i in ids)} / {sum(res[(m, i)][1] for i in ids)} of {len(ids)}")
        out.append(f"| {label} | " + " | ".join(cells) + " |")
    out.append("| Median latency | " + " | ".join(f"{lat[(m, 'single')]:.1f} s" if (m, "single") in lat else "–" for m, _ in MODELS) + " |")

    out.append("\n## Part B — compound requests (14: 10 two-action, 2 single-action controls, 2 with an unsupported part)\n")
    out.append("| | " + " | ".join(n for _, n in MODELS) + " |\n|---" + "|---" * len(MODELS) + "|")
    cres = {}
    for m, _ in MODELS:
        p = os.path.join(LOGS, f"{m}.compound.jsonl")
        if not os.path.exists(p):
            continue
        rows = {r["id"]: r for r in map(json.loads, open(p))}
        lat[(m, "compound")] = statistics.median(r["wall_s"] for r in rows.values())
        for c in comp:
            try:
                pred = [parse_obj(o) for o in json.loads(rows[c["id"]]["output"]) if o.get("domain") != "UNKNOWN"]
            except Exception:
                pred = None
            exp = c["expect"]
            if pred is None:
                cres[(m, c["id"])] = (False, False, 0, len(exp), "PARSE ERROR"); continue
            match = lambda e, p: p[0] == e[0] and p[1] == e[1]
            full = lambda e, p: match(e, p) and all(slot_ok(k, v, p[2]) for k, v in e[2].items())
            exact = len(pred) == len(exp) and all(full(e, p) for e, p in zip(exp, pred))
            acts = len(pred) == len(exp) and all(match(e, p) for e, p in zip(exp, pred))
            found = sum(any(full(e, p) for p in pred) for e in exp)
            cres[(m, c["id"])] = (exact, acts, found, len(exp), " + ".join(f"{p[1]}" for p in pred) or "(nothing)")
    for label, f in (("Fully right (actions, order, details)", lambda m: sum(cres[(m, c["id"])][0] for c in comp)),
                     ("Right actions in right order", lambda m: sum(cres[(m, c["id"])][1] for c in comp)),
                     ("Expected actions found with details", lambda m: f"{sum(cres[(m, c['id'])][2] for c in comp)}/{sum(len(c['expect']) for c in comp)}")):
        out.append(f"| {label} | " + " | ".join(str(f(m)) + ("/14" if "Fully" in label or "order" in label else "") if (m, comp[0]["id"]) in cres else "–" for m, _ in MODELS) + " |")
    out.append("| Median latency | " + " | ".join(f"{lat[(m, 'compound')]:.1f} s" if (m, "compound") in lat else "–" for m, _ in MODELS) + " |")
    out.append("\n### Compound outputs (actions, UNKNOWN dropped)\n\n| Request | " + " | ".join(n for _, n in MODELS) + " |\n|---" + "|---" * len(MODELS) + "|")
    for c in comp:
        cells = [(("✓ " if cres[(m, c["id"])][0] else "✗ ") + cres[(m, c["id"])][4]) if (m, c["id"]) in cres else "–" for m, _ in MODELS]
        out.append(f"| {c['utterance']} | " + " | ".join(cells) + " |")
    out.append("\n### Part A misses for Qwen2-VL-2B\n")
    if "qwen2vl" in present:
        for g in single:
            act, full, d, a, s = res[("qwen2vl", g["id"])]
            if not full:
                out.append(f"- `{g['utterance']}` ({g['category']}): got {d}/{a} {json.dumps(s)}; expected {g['domain']}/{g['action']} {g['slots']}")
    report = "\n".join(out)
    open(os.path.join(LOGS, "PROMPT_EVAL.md"), "w").write(report + "\n")
    print(report)


if __name__ == "__main__":
    main()
