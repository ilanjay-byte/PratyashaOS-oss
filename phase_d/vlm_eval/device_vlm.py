#!/usr/bin/env python3
"""
F34 feasibility run for Qwen2-VL-2B: llama.cpp b9995's llama-server, cross-compiled for arm64-v8a
(llama.cpp-b9995/build-android-<variant>, NDK 27.3 — the app's NDK), running *on the phone* from
/data/local/tmp/vlm, reached through `adb forward`. The phone does all inference; the desktop only
sends crops and records results.

Variants: base    — the app's llama build flags (GGML_NATIVE=OFF, baseline arm64)
          dotprod — + GGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16 (Exynos 1280's A78/A55 support both)

Per request: wall time, the server's own timings (prompt_ms covers image-encoder output + text
prefill; predicted_ms is generation), prompt token count. Per run: server VmRSS / VmHWM after load
and at the end, phone MemAvailable before load and after.

Commands:
    python3 device_vlm.py push   --variant dotprod             # binary + models to the phone
    python3 device_vlm.py run    --variant dotprod --set h64 --threads 4 --run NAME [--limit N]
Writes logs/vlm_eval/device/<NAME>.jsonl and <NAME>.summary.json.
"""
from __future__ import annotations

import argparse
import base64
import json
import os
import subprocess
import sys
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
PHASE_D = os.path.dirname(HERE)
DEV_DIR = "/data/local/tmp/vlm"
PORT = 8092
MODEL, MMPROJ = "Qwen2-VL-2B-Instruct-Q4_K_M.gguf", "mmproj-Qwen2-VL-2B-Instruct-Q8_0.gguf"
PROMPT = "Transcribe the text in this image exactly as written. Output only the text, nothing else."
CROPS = os.environ.get("RXCROPS", "/tmp/claude-1000/-home-ilan-AgentOS/0eb084d6-8605-4c28-a466-ce302001e4c4/scratchpad/rxcrops")
OUT = os.path.join(PHASE_D, "logs", "vlm_eval", "device")


def adb(*a, check=True, capture=True):
    r = subprocess.run(["adb", *a], capture_output=capture, text=True)
    if check and r.returncode != 0:
        raise SystemExit(f"adb {' '.join(a)} failed: {r.stderr}")
    return r.stdout.strip() if capture else ""


def push(variant):
    adb("shell", "mkdir", "-p", DEV_DIR)
    adb("push", os.path.join(HERE, "llama.cpp-b9995", f"build-android-{variant}", "bin", "llama-server"), f"{DEV_DIR}/llama-server-{variant}")
    adb("shell", "chmod", "755", f"{DEV_DIR}/llama-server-{variant}")
    for f in (MODEL, MMPROJ):
        if adb("shell", f"[ -s {DEV_DIR}/{f} ] && echo yes || echo no") != "yes":
            adb("push", os.path.join(HERE, "models", f), f"{DEV_DIR}/{f}")
    print(adb("shell", "ls", "-la", DEV_DIR))


def mem_available_kb():
    return int(next(l.split()[1] for l in adb("shell", "cat", "/proc/meminfo").splitlines() if l.startswith("MemAvailable")))


def server_pid():
    return adb("shell", "pidof", "llama-server-" + ARGS.variant, check=False) or None


def proc_mem(pid):
    st = adb("shell", "cat", f"/proc/{pid}/status", check=False)
    get = lambda k: int(next((l.split()[1] for l in st.splitlines() if l.startswith(k)), "0"))
    return {"rss_kb": get("VmRSS:"), "hwm_kb": get("VmHWM:")}


def start(variant, threads, ctx):
    stop(variant)
    before = mem_available_kb()
    t0 = time.time()
    cmd = (f"cd {DEV_DIR} && nohup ./llama-server-{variant} -m {MODEL} --mmproj {MMPROJ} -c {ctx} -t {threads} "
           f"--port {PORT} --host 127.0.0.1 -np 1 --no-webui > server-{variant}.log 2>&1 < /dev/null &")
    # stdin from /dev/null so `adb shell` returns instead of waiting on the background server.
    subprocess.Popen(["adb", "shell", cmd], stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    adb("forward", f"tcp:{PORT}", f"tcp:{PORT}")
    for _ in range(600):
        time.sleep(1)
        try:
            with urllib.request.urlopen(f"http://127.0.0.1:{PORT}/health", timeout=3) as r:
                if json.load(r).get("status") == "ok":
                    pid = server_pid()
                    return {"load_s": time.time() - t0, "mem_available_before_kb": before,
                            "mem_available_after_load_kb": mem_available_kb(), "pid": pid, **{f"after_load_{k}": v for k, v in proc_mem(pid).items()}}
        except Exception:
            if not server_pid() and time.time() - t0 > 20:
                raise SystemExit("server died:\n" + adb("shell", "tail", "-20", f"{DEV_DIR}/server-{variant}.log", check=False))
    raise SystemExit("server never became healthy")


def stop(variant):
    pid = adb("shell", "pidof", f"llama-server-{variant}", check=False)
    if pid:
        adb("shell", "kill", pid, check=False)
        time.sleep(2)


def ask(path):
    data = "data:image/png;base64," + base64.b64encode(open(path, "rb").read()).decode()
    body = {"messages": [{"role": "user", "content": [{"type": "image_url", "image_url": {"url": data}},
                                                      {"type": "text", "text": PROMPT}]}],
            "temperature": 0, "top_k": 1, "max_tokens": 64, "cache_prompt": False}
    req = urllib.request.Request(f"http://127.0.0.1:{PORT}/v1/chat/completions", json.dumps(body).encode(),
                                 {"Content-Type": "application/json"})
    t0 = time.time()
    with urllib.request.urlopen(req, timeout=3600) as r:
        resp = json.load(r)
    return resp["choices"][0]["message"]["content"].strip(), time.time() - t0, resp.get("timings", {})


def run(args):
    os.makedirs(OUT, exist_ok=True)
    manifest = json.load(open(os.path.join(CROPS, "manifest.json")))
    if args.limit:
        manifest = manifest[: args.limit]
    info = start(args.variant, args.threads, args.ctx)
    print("loaded:", json.dumps(info), flush=True)
    rows = []
    with open(os.path.join(OUT, f"{args.run}.jsonl"), "w") as f:
        for i, x in enumerate(manifest, 1):
            text, wall, t = ask(os.path.join(CROPS, args.set, x["file"]))
            row = {**x, "set": args.set, "variant": args.variant, "threads": args.threads, "text": text, "wall_s": wall,
                   "prompt_n": t.get("prompt_n"), "prompt_ms": t.get("prompt_ms"), "predicted_n": t.get("predicted_n"),
                   "predicted_ms": t.get("predicted_ms")}
            rows.append(row)
            f.write(json.dumps(row, ensure_ascii=False) + "\n"); f.flush()
            print(f"{i}/{len(manifest)} {x['file']} {wall:.1f}s prompt_n={t.get('prompt_n')} | {text[:70]!r}", flush=True)
    end = {"mem_available_end_kb": mem_available_kb(), **{f"end_{k}": v for k, v in proc_mem(info["pid"]).items()}}
    stop(args.variant)
    walls = sorted(r["wall_s"] for r in rows)
    summary = {**info, **end, "run": args.run, "variant": args.variant, "set": args.set, "threads": args.threads,
               "n": len(rows), "wall_median_s": walls[len(walls) // 2], "wall_total_s": sum(walls)}
    json.dump(summary, open(os.path.join(OUT, f"{args.run}.summary.json"), "w"), indent=1)
    print(json.dumps(summary, indent=1))


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("cmd", choices=["push", "run"])
    ap.add_argument("--variant", default="dotprod", choices=["base", "dotprod"])
    ap.add_argument("--set", default="h64", choices=["full", "h64"])
    ap.add_argument("--threads", type=int, default=4)
    ap.add_argument("--ctx", type=int, default=4096)
    ap.add_argument("--run", default="smoke")
    ap.add_argument("--limit", type=int, default=0)
    ARGS = ap.parse_args()
    if ARGS.cmd == "push":
        push(ARGS.variant)
    else:
        run(ARGS)
