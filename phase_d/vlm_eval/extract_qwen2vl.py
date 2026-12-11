#!/usr/bin/env python3
"""
Qwen2-VL-2B as the *extraction* model (replacing Gemma 3 270M), on the desktop or on the F34.

Same instructions, examples and grammar as the app: SYSTEM_PROMPT is read verbatim out of
PrescriptionParser.kt and sent as the system turn (Qwen's chat template has one; Gemma's prompt
puts it in the user turn), prescription.gbnf constrains the output, greedy decoding, max 256 tokens.
Not tuned on this data. No repetition penalty (the app primes Gemma's with the prompt; C4 showed
that costs recall). These are template/sampler differences from the Gemma arm, recorded as
confounds.

  X1 text   user turn = 'OCR text: "<text>"' — the app's exact user message. Handwritten captures
            read the hybrid text (PP-OCRv5 + Qwen2-VL re-reading Rx lines on the F34, 64 px —
            score_hybrid.py); typed captures read the PP-OCRv5 text (R0).
  X2 image  user turn = the capture's Rx-line crops (64 px, make_device_crops.py) as images + one
            instruction line; handwritten captures only.

Writes logs/vlm_eval/extract/<run>.jsonl ({capture_id, raw, ms, timings}) and, with --push-dir,
the <id>.raw.txt / <id>.ocr.txt pair FrozenReplayReceiver's BACKSTOP_ONLY config needs, so the
app's own parse + backstop judges the output.

Usage (desktop server already started by eval_vlms.start_server, or the F34 one via device_vlm.py):
    python3 extract_qwen2vl.py --mode X1|X2 --run NAME --port 8091|8092 [--push-dir DIR] [--typed]
"""
from __future__ import annotations

import argparse
import base64
import csv
import json
import os
import re
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
PHASE_D = os.path.dirname(HERE)
APP = os.path.join(PHASE_D, "..", "agentos-android", "app", "src", "main")
SCRATCH = "/tmp/claude-1000/-home-ilan-AgentOS/0eb084d6-8605-4c28-a466-ce302001e4c4/scratchpad"
HYB = os.path.join(SCRATCH, "hybtexts")
CROPS = os.path.join(SCRATCH, "rxcrops")
OUT = os.path.join(PHASE_D, "logs", "vlm_eval", "extract")
X2_INSTRUCTION = ("The images are the medication lines of one prescription, in order. "
                  "Extract the medications from them.")


def system_prompt() -> str:
    src = open(os.path.join(APP, "java", "com", "agentos", "app", "ai", "PrescriptionParser.kt"), encoding="utf-8").read()
    return re.search(r'private const val SYSTEM_PROMPT = """(.*?)"""', src, re.S).group(1)


def ask(port, messages, grammar):
    body = {"messages": messages, "temperature": 0, "top_k": 1, "max_tokens": 256, "grammar": grammar,
            "repeat_penalty": 1.0, "cache_prompt": False}
    req = urllib.request.Request(f"http://127.0.0.1:{port}/v1/chat/completions", json.dumps(body).encode(),
                                 {"Content-Type": "application/json"})
    t0 = time.time()
    with urllib.request.urlopen(req, timeout=3600) as r:
        resp = json.load(r)
    return resp["choices"][0]["message"]["content"], (time.time() - t0) * 1000, resp.get("timings", {})


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--mode", choices=["X1", "X2"], required=True)
    ap.add_argument("--run", required=True)
    ap.add_argument("--port", type=int, default=8091)
    ap.add_argument("--push-dir")
    ap.add_argument("--typed", action="store_true", help="X1 only: the 22 typed captures on R0 text")
    args = ap.parse_args()
    sp, grammar = system_prompt(), open(os.path.join(APP, "assets", "grammars", "prescription.gbnf")).read()
    caps = [m for m in csv.DictReader(open(os.path.join(PHASE_D, "frozen", "manifest.csv"))) if m["condition"] == "clean"]
    caps = [m for m in caps if (m["doc_id"] < "D07") == args.typed]
    r0 = {r["capture_id"]: r["ocr_text"] for r in map(json.loads, open(os.path.join(PHASE_D, "logs", "ocr_eval", "R0.jsonl")))}
    crops = {}
    for x in json.load(open(os.path.join(CROPS, "manifest.json"))):
        crops.setdefault(x["capture_id"], []).append(x["file"])
    os.makedirs(OUT, exist_ok=True)
    with open(os.path.join(OUT, f"{args.run}.jsonl"), "w") as f:
        for i, m in enumerate(caps, 1):
            cid = m["capture_id"]
            ground = r0[cid] if args.typed else open(os.path.join(HYB, f"{cid}_hyb_f34_dotprod_t4_h64.ocr.txt")).read()
            if args.mode == "X1":
                user = [{"type": "text", "text": f'OCR text: "{ground}"'}]
            else:
                files = crops.get(cid, [])
                user = [{"type": "image_url", "image_url": {"url": "data:image/png;base64," +
                         base64.b64encode(open(os.path.join(CROPS, "h64", fn), "rb").read()).decode()}} for fn in files]
                user.append({"type": "text", "text": X2_INSTRUCTION})
            if args.mode == "X2" and not crops.get(cid):
                raw, ms, t = "[]", 0.0, {}  # no Rx line found (D07): nothing to read
            else:
                raw, ms, t = ask(args.port, [{"role": "system", "content": sp}, {"role": "user", "content": user}], grammar)
            f.write(json.dumps({"capture_id": cid, "doc": m["doc_id"], "mode": args.mode, "raw": raw, "ms": ms,
                                "prompt_n": t.get("prompt_n"), "predicted_n": t.get("predicted_n")}, ensure_ascii=False) + "\n")
            f.flush()
            if args.push_dir:
                os.makedirs(args.push_dir, exist_ok=True)
                tag = f"{cid}_{args.run}"
                open(os.path.join(args.push_dir, f"{tag}.raw.txt"), "w").write(raw)
                open(os.path.join(args.push_dir, f"{tag}.ocr.txt"), "w").write(ground)
            print(f"{args.run} {i}/{len(caps)} {cid} {ms / 1000:.1f}s | {raw[:110]}", flush=True)


if __name__ == "__main__":
    main()
