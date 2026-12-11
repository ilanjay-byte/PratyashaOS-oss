#!/usr/bin/env python3
"""
OCR model experiment, step 1 (option 2 — larger / handwriting-specific recognizers), desktop.

Runs every candidate recognizer on *identical* line crops of the 49 clean frozen captures: the
PP-OCRv5 mobile detector plus the rotated-box crops of PaddleOcrEngine(orientedBoxes = true)
(ported from PaddleOcrEngine.kt), so only the recognizer differs between configurations.

  R0  PP-OCRv5 mobile rec (current app model)           CTC, multilingual dict (18 383)
  R1  en_PP-OCRv5 mobile rec                             CTC, English dict
  R2  PP-OCRv5 server rec                                CTC, same dict as R0
  R3  TrOCR-small-handwritten, fp32                      encoder-decoder (IAM handwriting)
  R3q TrOCR-small-handwritten, int8 (Xenova quantized)
  R4q TrOCR-base-handwritten, int8 (Xenova quantized)

Desktop (x86, ONNX Runtime CPU), not the F34: accuracy here screens candidates; on-device
latency and the device check of the winner are steps 2–3. Writes logs/ocr_eval/<config>.jsonl,
one line per capture: {capture_id, doc, lines: [{text, conf}], ocr_text, doc_conf, rec_ms}.

Usage:
    python3 eval_recognizers.py [--configs R0,R1,...] [--threads 4]
"""
from __future__ import annotations

import argparse
import csv
import json
import math
import os
import time
from collections import deque

import numpy as np
import onnxruntime as ort
import yaml
from PIL import Image, ImageDraw

HERE = os.path.dirname(os.path.abspath(__file__))
PHASE_D = os.path.dirname(HERE)
APP_MODELS = os.path.join(PHASE_D, "..", "agentos-android", "app", "src", "main", "assets", "models", "ppocr-v5-mobile")
MODELS = os.path.join(HERE, "models")
OUT = os.path.join(PHASE_D, "logs", "ocr_eval")

DET_LIMIT, THRESH, BOX_THRESH, UNCLIP, MIN_SIDE = 960, 0.3, 0.6, 1.5, 3


def session(path: str, threads: int) -> ort.InferenceSession:
    o = ort.SessionOptions()
    o.log_severity_level = 3
    o.intra_op_num_threads = threads
    return ort.InferenceSession(path, o, providers=["CPUExecutionProvider"])


# --- detection + rotated crops (port of PaddleOcrEngine.kt extractOrientedTextBoxes) ---

def det_probmap(det, im: Image.Image):
    w, h = im.size
    r = min(1.0, DET_LIMIT / max(w, h))
    nw, nh = max(32, round(w * r / 32) * 32), max(32, round(h * r / 32) * 32)
    x = np.asarray(im.resize((nw, nh), Image.BILINEAR), dtype=np.float32)[:, :, ::-1] / 255.0
    x = (x - np.array([0.406, 0.456, 0.485])) / np.array([0.225, 0.224, 0.229])
    p = det.run(None, {det.get_inputs()[0].name: x.transpose(2, 0, 1)[None].astype(np.float32)})[0][0, 0]
    return p, nw / w, nh / h


def convex_hull(pts):
    pts = sorted(set(pts))
    if len(pts) < 3:
        return pts
    cross = lambda o, a, b: (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0])
    lower, upper = [], []
    for p in pts:
        while len(lower) >= 2 and cross(lower[-2], lower[-1], p) <= 0:
            lower.pop()
        lower.append(p)
    for p in reversed(pts):
        while len(upper) >= 2 and cross(upper[-2], upper[-1], p) <= 0:
            upper.pop()
        upper.append(p)
    return lower[:-1] + upper[:-1]


def min_area_rect(hull):
    best, best_area = None, math.inf
    for i in range(len(hull)):
        a, b = hull[i], hull[(i + 1) % len(hull)]
        ln = math.hypot(b[0] - a[0], b[1] - a[1])
        if ln == 0:
            continue
        ux, uy = (b[0] - a[0]) / ln, (b[1] - a[1]) / ln
        us = [p[0] * ux + p[1] * uy for p in hull]
        vs = [-p[0] * uy + p[1] * ux for p in hull]
        area = (max(us) - min(us)) * (max(vs) - min(vs))
        if area < best_area:
            best_area = area
            cu, cv = (max(us) + min(us)) / 2, (max(vs) + min(vs)) / 2
            r = [cu * ux - cv * uy, cu * uy + cv * ux, max(us) - min(us), max(vs) - min(vs), ux, uy]
            if r[3] > r[2]:
                r = [r[0], r[1], r[3], r[2], -uy, ux]
            if r[4] < 0:
                r[4], r[5] = -r[4], -r[5]
            best = r
    return best


def corners(r):
    cx, cy, w, h, ux, uy = r
    ax, ay, bx, by = ux * w / 2, uy * w / 2, -uy * h / 2, ux * h / 2
    return [(cx - ax - bx, cy - ay - by), (cx + ax - bx, cy + ay - by), (cx + ax + bx, cy + ay + by), (cx - ax + bx, cy - ay + by)]


def order_corners(c):
    bx = sorted(c, key=lambda p: p[0])
    tl, bl = sorted(bx[:2], key=lambda p: p[1])
    tr, br = sorted(bx[2:], key=lambda p: p[1])
    return [tl, tr, br, bl]


def oriented_boxes(p):
    h, w = p.shape
    hot = p > THRESH
    seen = np.zeros_like(hot)
    boxes = []
    for y0, x0 in zip(*np.nonzero(hot)):
        if seen[y0, x0]:
            continue
        q = deque([(y0, x0)])
        seen[y0, x0] = True
        rows = {}
        while q:
            y, x = q.popleft()
            lo, hi = rows.get(y, (x, x))
            rows[y] = (min(lo, x), max(hi, x))
            for ny, nx in ((y - 1, x), (y + 1, x), (y, x - 1), (y, x + 1)):
                if 0 <= ny < h and 0 <= nx < w and hot[ny, nx] and not seen[ny, nx]:
                    seen[ny, nx] = True
                    q.append((ny, nx))
        ext = [(float(lo), float(y)) for y, (lo, hi) in rows.items()] + [(float(hi), float(y)) for y, (lo, hi) in rows.items() if hi != lo]
        hull = convex_hull(ext)
        if len(hull) < 2:
            continue
        r = min_area_rect(hull)
        if r is None or min(r[2], r[3]) < MIN_SIDE:
            continue
        quad = corners(r)
        xs, ys = [c[0] for c in quad], [c[1] for c in quad]
        bx0, by0 = max(0, int(min(xs))), max(0, int(min(ys)))
        bx1, by1 = min(w - 1, math.ceil(max(xs))), min(h - 1, math.ceil(max(ys)))
        mask = Image.new("L", (bx1 - bx0 + 1, by1 - by0 + 1), 0)
        ImageDraw.Draw(mask).polygon([(cx - bx0, cy - by0) for cx, cy in quad], fill=1)
        m = np.asarray(mask, dtype=bool)
        if not m.any() or p[by0:by1 + 1, bx0:bx1 + 1][m].mean() < BOX_THRESH:
            continue
        score = float(p[by0:by1 + 1, bx0:bx1 + 1][m].mean())
        d = r[2] * r[3] * UNCLIP / (2 * (r[2] + r[3]))
        g = [r[0], r[1], r[2] + 2 * d, r[3] + 2 * d, r[4], r[5]]
        if min(g[2], g[3]) < MIN_SIDE + 2:
            continue
        boxes.append(([(min(max(cx, 0), w), min(max(cy, 0), h)) for cx, cy in order_corners(corners(g))], score))
    return boxes


def reading_order(boxes):
    b = [(min(c[0] for c in q), min(c[1] for c in q), max(c[0] for c in q), max(c[1] for c in q), q) for q, _ in boxes]
    b.sort(key=lambda t: t[1])
    rows = []
    for t in b:
        cy = (t[1] + t[3]) / 2
        row = next((r for r in reversed(rows) if any(o[1] <= cy <= o[3] for o in r)), None)
        (row.append(t) if row is not None else rows.append([t]))
    rows.sort(key=lambda r: min(o[1] for o in r))
    return [t[4] for r in rows for t in sorted(r, key=lambda o: o[0])]


def perspective_crop(im: Image.Image, quad):
    tl, tr, br, bl = quad
    cw = round(max(math.dist(tl, tr), math.dist(bl, br)))
    ch = round(max(math.dist(tl, bl), math.dist(tr, br)))
    if cw < 1 or ch < 1:
        return None
    # PIL's PERSPECTIVE maps output (x, y) -> input; solve the 8 coefficients.
    dst = [(0, 0), (cw, 0), (cw, ch), (0, ch)]
    A, B = [], []
    for (x, y), (u, v) in zip(dst, quad):
        A.append([x, y, 1, 0, 0, 0, -u * x, -u * y]); B.append(u)
        A.append([0, 0, 0, x, y, 1, -v * x, -v * y]); B.append(v)
    coeffs = np.linalg.solve(np.array(A, dtype=np.float64), np.array(B, dtype=np.float64))
    crop = im.transform((cw, ch), Image.PERSPECTIVE, tuple(coeffs), Image.BILINEAR, fillcolor=(255, 255, 255))
    if ch >= 1.5 * cw:
        crop = crop.rotate(90, expand=True)
    return crop


def line_crops(det, path):
    im = Image.open(path).convert("RGB")  # raw pixels, EXIF ignored — as BitmapFactory does in the app
    p, sx, sy = det_probmap(det, im)
    boxes = [([(x / sx, y / sy) for x, y in q], s) for q, s in oriented_boxes(p)]
    return [c for c in (perspective_crop(im, q) for q in reading_order(boxes)) if c is not None]


# --- recognizers ---

class PaddleRec:
    def __init__(self, model, chars, threads):
        self.s = session(model, threads)
        self.chars = [""] + chars + [" "]

    def __call__(self, crop):
        w = max(1, min(round(crop.width / crop.height * 48), 1600))
        x = np.asarray(crop.resize((w, 48), Image.BILINEAR), dtype=np.float32)[:, :, ::-1] / 255.0
        x = ((x - 0.5) / 0.5).transpose(2, 0, 1)[None].astype(np.float32)
        p = self.s.run(None, {self.s.get_inputs()[0].name: x})[0][0]
        idx, sc = p.argmax(1), p.max(1)
        out, cs, prev = [], [], 0
        for i, s in zip(idx, sc):
            if i != 0 and i != prev:
                out.append(self.chars[i] if i < len(self.chars) else "")
                cs.append(float(s))
            prev = i
        return "".join(out), (sum(cs) / len(cs) if cs else 0.0)


class TrOCR:
    def __init__(self, folder, enc, dec, threads, resample):
        self.enc = session(os.path.join(folder, "onnx", enc), threads)
        self.dec = session(os.path.join(folder, "onnx", dec), threads)
        tok = json.load(open(os.path.join(folder, "tokenizer.json")))
        self.kind = tok["model"]["type"]
        if self.kind == "Unigram":
            self.vocab = [p for p, _ in tok["model"]["vocab"]]
        else:
            v = tok["model"]["vocab"]
            self.vocab = [None] * (max(v.values()) + 1)
            for t, i in v.items():
                self.vocab[i] = t
            bs = list(range(ord("!"), ord("~") + 1)) + list(range(ord("¡"), ord("¬") + 1)) + list(range(ord("®"), ord("ÿ") + 1))
            cs, n = bs[:], 0
            for b in range(256):
                if b not in bs:
                    bs.append(b); cs.append(256 + n); n += 1
            self.byte_dec = {chr(c): b for b, c in zip(bs, cs)}
        self.special = {t["id"] for t in tok.get("added_tokens", [])}
        self.resample = resample

    def decode(self, ids):
        toks = [self.vocab[i] for i in ids if i not in self.special and i < len(self.vocab) and self.vocab[i]]
        if self.kind == "Unigram":
            return "".join(toks).replace("▁", " ").strip()
        return bytes(self.byte_dec.get(ch, 32) for ch in "".join(toks)).decode("utf-8", "replace").strip()

    def __call__(self, crop, max_len=48):
        x = np.asarray(crop.resize((384, 384), self.resample), dtype=np.float32) / 255.0
        x = ((x - 0.5) / 0.5).transpose(2, 0, 1)[None].astype(np.float32)
        h = self.enc.run(None, {"pixel_values": x})[0]
        ids, probs = [2], []
        for _ in range(max_len):
            logits = self.dec.run(["logits"], {"input_ids": np.array([ids], dtype=np.int64), "encoder_hidden_states": h})[0][0, -1]
            e = np.exp(logits - logits.max())
            nxt = int(logits.argmax())
            if nxt == 2:
                break
            probs.append(float(e[nxt] / e.sum()))
            ids.append(nxt)
        return self.decode(ids[1:]), (sum(probs) / len(probs) if probs else 0.0)


def build(name, threads):
    if name in ("R0", "R2"):
        chars = [l.rstrip("\n") for l in open(os.path.join(APP_MODELS, "dict.txt"), encoding="utf-8")]
        model = os.path.join(APP_MODELS, "rec.onnx") if name == "R0" else os.path.join(MODELS, "server_rec", "inference.onnx")
        if name == "R2":
            yml = yaml.safe_load(open(os.path.join(MODELS, "server_rec", "inference.yml"), encoding="utf-8"))
            assert yml["PostProcess"]["character_dict"] == chars, "server rec dict differs from the app's dict.txt"
        return PaddleRec(model, chars, threads)
    if name == "R1":
        yml = yaml.safe_load(open(os.path.join(MODELS, "en_mobile_rec", "inference.yml"), encoding="utf-8"))
        return PaddleRec(os.path.join(MODELS, "en_mobile_rec", "inference.onnx"), [str(c) for c in yml["PostProcess"]["character_dict"]], threads)
    if name == "R3":
        return TrOCR(os.path.join(MODELS, "trocr_small"), "encoder_model.onnx", "decoder_model.onnx", threads, Image.BICUBIC)
    if name == "R3q":
        return TrOCR(os.path.join(MODELS, "trocr_small"), "encoder_model_quantized.onnx", "decoder_model_quantized.onnx", threads, Image.BICUBIC)
    if name == "R4q":
        return TrOCR(os.path.join(MODELS, "trocr_base"), "encoder_model_quantized.onnx", "decoder_model_quantized.onnx", threads, Image.BILINEAR)
    raise SystemExit(f"unknown config {name}")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--configs", default="R0,R1,R2,R3,R3q,R4q")
    ap.add_argument("--threads", type=int, default=4)
    args = ap.parse_args()
    names = args.configs.split(",")
    det = session(os.path.join(APP_MODELS, "det.onnx"), args.threads)
    recs = {n: build(n, args.threads) for n in names}
    caps = [m for m in csv.DictReader(open(os.path.join(PHASE_D, "frozen", "manifest.csv"))) if m["condition"] == "clean"]
    os.makedirs(OUT, exist_ok=True)
    files = {n: open(os.path.join(OUT, f"{n}.jsonl"), "w") for n in names}
    for i, m in enumerate(caps, 1):
        crops = line_crops(det, os.path.join(PHASE_D, "frozen", m["doc_id"], m["capture_id"] + ".jpg"))
        for n, rec in recs.items():
            t0 = time.perf_counter()
            lines = [{"crop": k, "text": t, "conf": c} for k, (t, c) in enumerate(rec(cr) for cr in crops) if t.strip()]
            ms = (time.perf_counter() - t0) * 1000
            chars = sum(len(l["text"]) for l in lines)
            doc_conf = sum(l["conf"] * len(l["text"]) for l in lines) / chars if chars else 0.0
            files[n].write(json.dumps({"capture_id": m["capture_id"], "doc": m["doc_id"], "n_crops": len(crops), "lines": lines,
                                       "ocr_text": "\n".join(l["text"] for l in lines), "doc_conf": doc_conf, "rec_ms": ms},
                                      ensure_ascii=False) + "\n")
            files[n].flush()
        print(f"{i}/{len(caps)} {m['capture_id']} crops={len(crops)}", flush=True)


if __name__ == "__main__":
    main()
