#!/usr/bin/env python3
"""
VLM screen (desktop): small vision-language models reading the 27 handwritten frozen captures.

Each model is served once by llama.cpp's llama-server (b9995 — the app's pinned llama.cpp release,
built for the desktop CPU in llama.cpp-b9995/build) and queried greedily over HTTP. Two modes:

  lines  every line crop the PaddleOCR mobile detector finds, with Fix 1's rotated crops
         (eval_recognizers.line_crops — the same crops the OCR screen used), prompt: transcribe
         exactly. Keeps the detector, so line structure and a non-VLM fallback stay available.
  page   the whole photo (long side 1024), prompt: transcribe all text line by line.

Writes logs/vlm_eval/<model>.<mode>.jsonl: {capture_id, doc, ocr_text, lines, ms, n_calls}.
Desktop x86 timings are relative only; F34 feasibility is a separate step.

Usage:
    python3 eval_vlms.py [--models smol256,smol500,internvl1b,qwen2vl2b] [--modes lines,page]
"""
from __future__ import annotations

import argparse
import base64
import csv
import io
import json
import os
import subprocess
import sys
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
PHASE_D = os.path.dirname(HERE)
sys.path.insert(0, os.path.join(PHASE_D, "ocr_eval"))
from eval_recognizers import line_crops, session, APP_MODELS  # noqa: E402
from PIL import Image  # noqa: E402

SERVER = os.path.join(HERE, "llama.cpp-b9995", "build", "bin", "llama-server")
M = os.path.join(HERE, "models")
MODELS = {
    "smol256": ("SmolVLM-256M-Instruct-Q8_0.gguf", "mmproj-SmolVLM-256M-Instruct-Q8_0.gguf"),
    "smol500": ("SmolVLM-500M-Instruct-Q8_0.gguf", "mmproj-SmolVLM-500M-Instruct-Q8_0.gguf"),
    "internvl1b": ("InternVL3-1B-Instruct-Q8_0.gguf", "mmproj-InternVL3-1B-Instruct-Q8_0.gguf"),
    "qwen2vl2b": ("Qwen2-VL-2B-Instruct-Q4_K_M.gguf", "mmproj-Qwen2-VL-2B-Instruct-Q8_0.gguf"),
}
PROMPT_LINE = "Transcribe the text in this image exactly as written. Output only the text, nothing else."
PROMPT_PAGE = ("Transcribe all the text on this page exactly as written, both printed and handwritten, "
               "one line per line of the page. Output only the transcription.")
PORT = 8091
OUT = os.path.join(PHASE_D, "logs", "vlm_eval")


def b64(im: Image.Image) -> str:
    buf = io.BytesIO()
    im.convert("RGB").save(buf, format="PNG")
    return "data:image/png;base64," + base64.b64encode(buf.getvalue()).decode()


def ask(image: Image.Image, prompt: str, max_tokens: int) -> str:
    body = {"messages": [{"role": "user", "content": [
                {"type": "image_url", "image_url": {"url": b64(image)}},
                {"type": "text", "text": prompt}]}],
            "temperature": 0, "top_k": 1, "max_tokens": max_tokens, "cache_prompt": False}
    req = urllib.request.Request(f"http://127.0.0.1:{PORT}/v1/chat/completions", json.dumps(body).encode(),
                                 {"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=900) as r:
        return json.load(r)["choices"][0]["message"]["content"].strip()


def start_server(model: str):
    m, mm = MODELS[model]
    p = subprocess.Popen([SERVER, "-m", os.path.join(M, m), "--mmproj", os.path.join(M, mm), "-c", "8192",
                          "-t", "8", "--port", str(PORT), "--host", "127.0.0.1", "-np", "1", "--no-webui"],
                         stdout=open(os.path.join(OUT, f"{model}.server.log"), "w"), stderr=subprocess.STDOUT)
    for _ in range(240):
        time.sleep(1)
        try:
            with urllib.request.urlopen(f"http://127.0.0.1:{PORT}/health", timeout=2) as r:
                if json.load(r).get("status") == "ok":
                    return p
        except Exception:
            if p.poll() is not None:
                raise SystemExit(f"llama-server exited for {model}; see {model}.server.log")
    p.kill()
    raise SystemExit(f"llama-server for {model} never became healthy")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--models", default=",".join(MODELS))
    ap.add_argument("--modes", default="lines,page")
    args = ap.parse_args()
    os.makedirs(OUT, exist_ok=True)
    caps = [m for m in csv.DictReader(open(os.path.join(PHASE_D, "frozen", "manifest.csv")))
            if m["condition"] == "clean" and m["doc_id"] >= "D07"]
    det = session(os.path.join(APP_MODELS, "det.onnx"), 4)
    crops = {}
    for m in caps:
        path = os.path.join(PHASE_D, "frozen", m["doc_id"], m["capture_id"] + ".jpg")
        crops[m["capture_id"]] = line_crops(det, path)
    for model in args.models.split(","):
        server = start_server(model)
        try:
            for mode in args.modes.split(","):
                with open(os.path.join(OUT, f"{model}.{mode}.jsonl"), "w") as f:
                    for i, m in enumerate(caps, 1):
                        t0 = time.perf_counter()
                        if mode == "lines":
                            lines = [{"crop": k, "text": ask(c, PROMPT_LINE, 64)} for k, c in enumerate(crops[m["capture_id"]])]
                            lines = [l for l in lines if l["text"]]
                            text, calls = "\n".join(l["text"] for l in lines), len(crops[m["capture_id"]])
                        else:
                            im = Image.open(os.path.join(PHASE_D, "frozen", m["doc_id"], m["capture_id"] + ".jpg"))
                            im.thumbnail((1024, 1024))
                            text, lines, calls = ask(im, PROMPT_PAGE, 512), [], 1
                        ms = (time.perf_counter() - t0) * 1000
                        f.write(json.dumps({"capture_id": m["capture_id"], "doc": m["doc_id"], "ocr_text": text,
                                            "lines": lines, "ms": ms, "n_calls": calls}, ensure_ascii=False) + "\n")
                        f.flush()
                        print(f"{model} {mode} {i}/{len(caps)} {m['capture_id']} {ms / 1000:.1f}s", flush=True)
        finally:
            server.terminate()
            server.wait(timeout=30)


if __name__ == "__main__":
    main()
