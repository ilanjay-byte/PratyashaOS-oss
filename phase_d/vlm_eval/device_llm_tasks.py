#!/usr/bin/env python3
"""
Can Qwen2-VL-2B replace the app's text LLMs on the F34? Runs the app's three LLM tasks with each
model through the same llama.cpp b9995 llama-server build on the phone (dotprod, 4 threads, as in
F34_FEASIBILITY.md), using each model's exact app prompt template, grammar and token limit:

  classify   GemmaIntentClassifier / Qwen3IntentClassifier SYSTEM_PROMPT (identical in both, read
             from the source) + classify.gbnf, max 96 tokens, no repetition penalty — as the app.
             Test set: llm_tasks/classify_eval.tsv (50: 2 per action for all 20 actions + 10
             out-of-scope that must come back UNKNOWN), written for this test.
  workout    WorkoutPhrasing's prompt, no grammar, max 64 tokens; 4 sleep scenarios.
  extract    PrescriptionParser SYSTEM_PROMPT + prescription.gbnf, max 256 (Qwen2-VL only, 10 texts:
             timing on the phone; output compared with the desktop run of extract_qwen2vl.py).

Models: gemma (gemma-3-270m-it Q8_0, today's classifier/extractor/phrasing model), qwen3 (Qwen3-0.6B
Q4_K_M, today's escalation classifier), qwen2vl (Qwen2-VL-2B Q4_K_M, text only — the image encoder
is only needed for reading photos). Templates: Gemma's turn format; Qwen3 ChatML + "/no_think";
Qwen2-VL ChatML. No prompt caching (the app's JNI has none).

--cache: llama-server's cache_prompt on — each request reuses the KV cache of the longest prefix it
shares with the previous one (the fixed instructions), so only the changing tail is processed. The
app's JNI has no such cache today; this measures what adding one would buy. Outputs go to
<model>.<task>.cached.jsonl and are compared with the uncached run.

Usage:
    python3 device_llm_tasks.py push
    python3 device_llm_tasks.py run --model gemma|qwen3|qwen2vl [--tasks classify,workout,extract]
Writes logs/vlm_eval/llm_tasks/<model>.<task>.jsonl and <model>.summary.json.
"""
from __future__ import annotations

import argparse
import csv
import json
import os
import re
import subprocess
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
PHASE_D = os.path.dirname(HERE)
APP = os.path.join(PHASE_D, "..", "agentos-android", "app", "src", "main")
AI = os.path.join(APP, "java", "com", "agentos", "app", "ai")
DEV_DIR = "/data/local/tmp/vlm"
SERVER = "llama-server-dotprod"
PORT = 8093
OUT = os.path.join(PHASE_D, "logs", "vlm_eval", "llm_tasks")
SCRATCH = "/tmp/claude-1000/-home-ilan-AgentOS/0eb084d6-8605-4c28-a466-ce302001e4c4/scratchpad"
MODELS = {
    "gemma": ("gemma-3-270m-it-Q8_0.gguf", os.path.join(APP, "assets", "models", "gemma-3-270m-it-Q8_0.gguf")),
    "qwen3": ("Qwen3-0.6B-Q4_K_M.gguf", os.path.join(APP, "assets", "models", "qwen3-0.6b-instruct", "Qwen3-0.6B-Q4_K_M.gguf")),
    "qwen2vl": ("Qwen2-VL-2B-Instruct-Q4_K_M.gguf", os.path.join(HERE, "models", "Qwen2-VL-2B-Instruct-Q4_K_M.gguf")),
}
WORKOUT = [(4.5, True), (5.8, True), (7.5, False), (8.2, False)]


def kotlin_const(path, name):
    return re.search(rf'{name} = """(.*?)"""', open(path, encoding="utf-8").read(), re.S).group(1)


CLASSIFY_SP = kotlin_const(os.path.join(AI, "GemmaIntentClassifier.kt"), "SYSTEM_PROMPT")
EXTRACT_SP = kotlin_const(os.path.join(AI, "PrescriptionParser.kt"), "SYSTEM_PROMPT")
CLASSIFY_G = open(os.path.join(APP, "assets", "grammars", "classify.gbnf")).read()
EXTRACT_G = open(os.path.join(APP, "assets", "grammars", "prescription.gbnf")).read()


def chat(model, system, user):
    if model == "gemma":
        return f"<start_of_turn>user\n{system + chr(10) + chr(10) if system else ''}{user}<end_of_turn>\n<start_of_turn>model\n"
    if model == "qwen3":
        sys_turn = f"<|im_start|>system\n{system}<|im_end|>\n" if system else ""
        return f"{sys_turn}<|im_start|>user\n{user} /no_think<|im_end|>\n<|im_start|>assistant\n"
    sys_turn = f"<|im_start|>system\n{system}<|im_end|>\n" if system else ""
    return f"{sys_turn}<|im_start|>user\n{user}<|im_end|>\n<|im_start|>assistant\n"


def workout_instruction(hours, rest):
    h = f"{hours:.1f}"
    if rest:
        return (f"The user slept only {h} hours last night, below the recommended amount. Write one short, "
                f"encouraging sentence suggesting they rest or keep today's activity light. Output only that one sentence, nothing else.")
    return (f"The user slept {h} hours last night, a healthy amount. Write one short, encouraging sentence "
            f"suggesting a normal or moderate workout today. Output only that one sentence, nothing else.")


def adb(*a, check=True):
    r = subprocess.run(["adb", *a], capture_output=True, text=True)
    if check and r.returncode != 0:
        raise SystemExit(f"adb {' '.join(a)}: {r.stderr}")
    return r.stdout.strip()


def push():
    for name, local in MODELS.values():
        if adb("shell", f"[ -s {DEV_DIR}/{name} ] && echo y || echo n") != "y":
            adb("push", local, f"{DEV_DIR}/{name}")
    print(adb("shell", "ls", "-la", DEV_DIR))


def mem_available():
    return int(next(l.split()[1] for l in adb("shell", "cat", "/proc/meminfo").splitlines() if l.startswith("MemAvailable")))


def proc_mem(pid):
    st = adb("shell", "cat", f"/proc/{pid}/status", check=False)
    g = lambda k: int(next((l.split()[1] for l in st.splitlines() if l.startswith(k)), "0"))
    return g("VmRSS:"), g("VmHWM:")


def start(model):
    stop()
    before = mem_available()
    t0 = time.time()
    cmd = (f"cd {DEV_DIR} && nohup ./{SERVER} -m {MODELS[model][0]} -c 4096 -t 4 --port {PORT} --host 127.0.0.1 "
           f"-np 1 --no-webui > server-{model}.log 2>&1 < /dev/null &")
    subprocess.Popen(["adb", "shell", cmd], stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    adb("forward", f"tcp:{PORT}", f"tcp:{PORT}")
    for _ in range(300):
        time.sleep(1)
        try:
            with urllib.request.urlopen(f"http://127.0.0.1:{PORT}/health", timeout=3) as r:
                if json.load(r).get("status") == "ok":
                    pid = adb("shell", "pidof", SERVER)
                    rss, hwm = proc_mem(pid)
                    return {"load_s": time.time() - t0, "mem_available_before_kb": before, "pid": pid,
                            "after_load_rss_kb": rss, "after_load_hwm_kb": hwm}
        except Exception:
            pass
    raise SystemExit("server never became healthy: " + adb("shell", "tail", "-5", f"{DEV_DIR}/server-{model}.log", check=False))


def stop():
    pid = adb("shell", "pidof", SERVER, check=False)
    if pid:
        adb("shell", "kill", pid, check=False)
        time.sleep(2)


CACHE = False


def complete(prompt, grammar, n):
    body = {"prompt": prompt, "n_predict": n, "temperature": 0, "top_k": 1, "repeat_penalty": 1.0,
            "cache_prompt": CACHE, **({"grammar": grammar} if grammar else {})}
    req = urllib.request.Request(f"http://127.0.0.1:{PORT}/completion", json.dumps(body).encode(), {"Content-Type": "application/json"})
    t0 = time.time()
    with urllib.request.urlopen(req, timeout=3600) as r:
        resp = json.load(r)
    t = resp.get("timings", {})
    return resp["content"], time.time() - t0, t.get("prompt_n"), t.get("prompt_ms"), t.get("predicted_n"), t.get("predicted_ms")


def run(args):
    os.makedirs(OUT, exist_ok=True)
    info = start(args.model)
    print("loaded:", json.dumps(info), flush=True)
    for task in args.tasks.split(","):
        items = []
        if task == "classify":
            for r in csv.DictReader(open(os.path.join(HERE, "llm_tasks", "classify_eval.tsv")), delimiter="\t"):
                items.append((r["id"], chat(args.model, CLASSIFY_SP, f'User said: "{r["utterance"]}"'), CLASSIFY_G, 96))
        elif task == "workout":
            for h, rest in WORKOUT:
                items.append((f"w{h}", chat(args.model, "", workout_instruction(h, rest)), "", 64))
        elif task == "extract":
            hyb = os.path.join(SCRATCH, "hybtexts")
            r0 = {r["capture_id"]: r["ocr_text"] for r in map(json.loads, open(os.path.join(PHASE_D, "logs", "ocr_eval", "R0.jsonl")))}
            caps = [m for m in csv.DictReader(open(os.path.join(PHASE_D, "frozen", "manifest.csv"))) if m["condition"] == "clean"]
            pick = [m for m in caps if m["doc_id"] < "D07"][::5][:5] + [m for m in caps if m["doc_id"] >= "D07"][::6][:5]
            for m in pick:
                text = r0[m["capture_id"]] if m["doc_id"] < "D07" else open(os.path.join(hyb, f"{m['capture_id']}_hyb_f34_dotprod_t4_h64.ocr.txt")).read()
                items.append((m["capture_id"], chat(args.model, EXTRACT_SP, f'OCR text: "{text}"'), EXTRACT_G, 256))
        with open(os.path.join(OUT, f"{args.model}.{task}{'.cached' if CACHE else ''}.jsonl"), "w") as f:
            for i, (iid, prompt, grammar, n) in enumerate(items, 1):
                out, wall, pn, pms, gn, gms = complete(prompt, grammar, n)
                f.write(json.dumps({"id": iid, "task": task, "model": args.model, "output": out, "wall_s": wall,
                                    "prompt_n": pn, "prompt_ms": pms, "predicted_n": gn, "predicted_ms": gms}, ensure_ascii=False) + "\n")
                f.flush()
                print(f"{args.model} {task} {i}/{len(items)} {iid} {wall:.1f}s | {out[:90]!r}", flush=True)
    rss, hwm = proc_mem(info["pid"])
    info.update({"end_rss_kb": rss, "end_hwm_kb": hwm, "mem_available_end_kb": mem_available(), "model": args.model})
    stop()
    json.dump(info, open(os.path.join(OUT, f"{args.model}{'.cached' if CACHE else ''}.summary.json"), "w"), indent=1)
    print(json.dumps(info))


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("cmd", choices=["push", "run"])
    ap.add_argument("--model", choices=list(MODELS))
    ap.add_argument("--tasks", default="classify,workout")
    ap.add_argument("--cache", action="store_true")
    args = ap.parse_args()
    CACHE = args.cache
    push() if args.cmd == "push" else run(args)
