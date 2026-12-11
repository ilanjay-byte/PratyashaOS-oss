#!/usr/bin/env python3
"""
Prompt interpretation: Qwen2-VL-2B vs Gemma 3 270M on harder requests, on the F34.

Part A (llm_tasks/prompt_eval_single.tsv, 40): the app's intent-classifier prompt and
classify.gbnf, unchanged, on harder single requests — indirect phrasing, exact details (times,
numbers, message bodies), negation/corrections, speech-recognition errors, Hindi/Tamil–English mix.

Part B (llm_tasks/prompt_eval_compound.jsonl, 14): compound requests. The app has no LLM prompt for
these (compounds are hand-written rules today), so both models get the same minimal variant of the
classifier prompt, derived mechanically from it: the first instruction asks for a JSON array of
action objects in execution order; every example answer is wrapped in [...]; one compound example
("call Sarah and clear my notifications", overlapping no test item) is added. Grammar = the
classify.gbnf object, wrapped in an array.

Test sets were written before either model ran. Same llama-server build (dotprod, 4 threads),
greedy, cached instructions (cache_prompt — device_llm_tasks.CACHE), each model's app template.

Usage:
    python3 prompt_eval.py run --model gemma|qwen2vl|qwen3
Writes logs/vlm_eval/prompt_eval/<model>.{single,compound}.jsonl.
"""
from __future__ import annotations

import argparse
import csv
import json
import os
import re

import device_llm_tasks as D

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(os.path.dirname(HERE), "logs", "vlm_eval", "prompt_eval")
FIRST_LINE = re.compile(r"Read the user's request and output ONLY a JSON object with this exact shape: (\{.*?\})\n")
COMPOUND_EXAMPLE = ('User said: "call Sarah and clear my notifications"\n'
                    '[{"domain": "TELEPHONY", "action": "make_call", "slots": {"target": "Sarah"}, "confidence": 0.9}, '
                    '{"domain": "NOTIFICATIONS", "action": "clear_notifications", "slots": {}, "confidence": 0.9}]\n')


def compound_prompt() -> str:
    sp = D.CLASSIFY_SP
    m = FIRST_LINE.search(sp)
    assert m, "classifier prompt's first instruction not found"
    sp = sp.replace(m.group(0),
                    "Read the user's request and output ONLY a JSON array with one object per action the user asked for, "
                    f"in the order they should happen, each with this exact shape: {m.group(1)}. A request with one action "
                    "is an array with one object. Leave out any part of the request that matches no domain below; if nothing "
                    "matches, output an array with one UNKNOWN object.\n")
    sp = re.sub(r"^(\{\"domain\".*\})$", r"[\1]", sp, flags=re.M)
    marker = 'User said: "what\'s the meaning of life"'
    assert marker in sp
    return sp.replace(marker, COMPOUND_EXAMPLE + marker)


def compound_grammar() -> str:
    g = D.CLASSIFY_G
    root = re.search(r"^root\s*::=\s*(.*)$", g, re.M)
    body = root.group(1).strip()
    g = g.replace(root.group(0), 'root ::= "[" ws intent ("," ws intent)* "]" ws\nintent ::= ' + body)
    return g


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("cmd", choices=["run", "show-prompt"])
    ap.add_argument("--model", choices=list(D.MODELS))
    args = ap.parse_args()
    if args.cmd == "show-prompt":
        print(compound_prompt()); print("-----"); print(compound_grammar()); return
    D.CACHE = True
    os.makedirs(OUT, exist_ok=True)
    info = D.start(args.model)
    print("loaded:", json.dumps(info), flush=True)
    parts = [("single", [(r["id"], r["utterance"]) for r in csv.DictReader(open(os.path.join(HERE, "llm_tasks", "prompt_eval_single.tsv")), delimiter="\t")],
              D.CLASSIFY_SP, D.CLASSIFY_G, 96),
             ("compound", [(r["id"], r["utterance"]) for r in map(json.loads, open(os.path.join(HERE, "llm_tasks", "prompt_eval_compound.jsonl")))],
              compound_prompt(), compound_grammar(), 256)]
    for name, items, sp, g, n in parts:
        with open(os.path.join(OUT, f"{args.model}.{name}.jsonl"), "w") as f:
            for i, (iid, utt) in enumerate(items, 1):
                out, wall, pn, pms, gn, gms = D.complete(D.chat(args.model, sp, f'User said: "{utt}"'), g, n)
                f.write(json.dumps({"id": iid, "output": out, "wall_s": wall, "prompt_n": pn, "predicted_n": gn}, ensure_ascii=False) + "\n")
                f.flush()
                print(f"{args.model} {name} {i}/{len(items)} {iid} {wall:.1f}s | {out[:100]!r}", flush=True)
    rss, hwm = D.proc_mem(info["pid"])
    D.stop()
    print(json.dumps({**info, "end_rss_kb": rss, "end_hwm_kb": hwm}))


if __name__ == "__main__":
    main()
