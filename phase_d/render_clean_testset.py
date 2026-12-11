#!/usr/bin/env python3
"""
Frozen-replay Step 0 — build the label-free capture set from three sources.

Earlier runs photographed AGENTOS_PHASE_D_MOCK_PRESCRIPTIONS.md off a laptop screen, so test-set
labels ("PHONE BAIT: yes", the "D01_clear.jpg" header, neighbouring entries) and editor chrome
were in frame; on D18 Gemma extracted "Phone Bait" as a drug. Every source below puts ONLY the
prescription on the page.

  Source A  D01-D06  typed print. The fenced prescription block of each entry, verbatim, one A4
                     page each -> frozen/source_A/source_A_print.pdf
  Source C  D07-D15  written by hand on paper by Ilan from the mock text. Nothing is generated.
                     D07-D12 at everyday speed (average tier), D13-D15 hurried (poor tier).

  Not captured: B'   D07-D10 AI-generated handwriting-style renders, rebuilt from the 2026-09-24
                     phone photos (rebuild_source_b_from_phone.py) and laid out one per A4 page ->
                     frozen/source_B/source_B_print.pdf. Ilan chose (2026-10-29) to capture his own
                     handwriting for D07-D10 instead; the renders are kept for an optional
                     camera-free E1 replay and are never part of the E2 capture set.

Also writes frozen/source_manifest.csv (doc_id, source, tier, ...). No page carries a page
number, filename or label; INDEX.md (operator only, never photographed) maps page -> document.

Usage:
    python3 render_clean_testset.py            # Source A + manifest; B' prints if renders exist
"""
from __future__ import annotations

import argparse
import csv
import glob
import os
import re

from PIL import Image
from reportlab.lib.pagesizes import A4
from reportlab.lib.utils import ImageReader
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.pdfgen import canvas

ENTRY_RE = re.compile(r"^### (D\d\d)_(clear|average|poor)\.jpg\n```\n(.*?)\n```", re.M | re.S)
FONT_PATH = "/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf"
FONT_SIZE = 12
LEADING = 19

SOURCE_A = [f"D{i:02d}" for i in range(1, 7)]
SOURCE_B = [f"D{i:02d}" for i in range(7, 11)]
SOURCE_C = [f"D{i:02d}" for i in range(7, 16)]
SOURCE_DESC = {"A": "typed print", "C": "human handwriting on paper"}
# Source B' watermark removal: pixels to cut from each edge, (left, top, right, bottom), per doc.
# The originals weren't available; rebuild_source_b_from_phone.py already cropped each image to
# the prescription card (the watermark sat outside it), so no further crop is needed. A doc
# missing here is not prepared.
CROPS: dict[str, tuple[int, int, int, int]] = {doc: (0, 0, 0, 0) for doc in SOURCE_B}
_PHOTO_NOTE = ("second-generation: screen photo (moire/glare baked in) -> print -> photo; "
               "see rebuild_source_b_from_phone.py")
B_RENDER_NOTES = {
    "D07": f"{_PHOTO_NOTE}; render adds 'mmHg' after BP (non-Rx line, ground truth unchanged)",
    "D08": f"{_PHOTO_NOTE}; render contains a garbled header line not in the mock file "
           "('Address / Contact Info., Bangalore, B?rd, 304 90000' (one glyph garbled)) and an added "
           "'Registration No. (KMC-84231)' line (non-Rx, ground truth unchanged); macOS I-beam "
           "cursor visible beside the header, not retouched",
    "D09": _PHOTO_NOTE,
    "D10": f"{_PHOTO_NOTE}; render adds 'MBBS, MD' to the doctor line (non-Rx, ground truth "
           "unchanged); macOS I-beam cursor visible below the patient name, not retouched",
}
C_STYLE = {"average": "everyday speed, legible but not careful",
           "poor": "hurried, letters running together"}


def load_entries(src: str) -> dict[str, tuple[str, str]]:
    with open(src) as f:
        entries = {doc: (tier, body) for doc, tier, body in ENTRY_RE.findall(f.read())}
    expected = SOURCE_A + SOURCE_C
    if sorted(entries) != expected:
        raise SystemExit(f"expected {expected}, found {sorted(entries)}")
    for doc, (_, body) in entries.items():
        # Whole-word: D12's patient "Neha Kapoor" contains "poor".
        for banned in ("PHONE BAIT", "jpg", "TIER", "clear", "average", "poor"):
            if re.search(rf"\b{banned}\b", body, re.I):
                raise SystemExit(f"{doc}: label text {banned!r} would be in frame")
    return entries


def render_source_a(entries, path: str) -> None:
    pdfmetrics.registerFont(TTFont("Mono", FONT_PATH))
    c = canvas.Canvas(path, pagesize=A4)
    c.setTitle("Prescriptions")
    _, height = A4
    for doc in SOURCE_A:
        c.setFont("Mono", FONT_SIZE)
        y = height - 72
        for line in entries[doc][1].split("\n"):
            c.drawString(48, y, line)
            y -= LEADING
        c.showPage()
    c.save()


def find_render(renders_dir: str, doc: str) -> str | None:
    hits = [p for p in glob.glob(os.path.join(renders_dir, f"{doc}*"))
            if p.lower().endswith((".png", ".jpg", ".jpeg", ".webp"))]
    if len(hits) > 1:
        raise SystemExit(f"{doc}: more than one render in {renders_dir}: {hits}")
    return hits[0] if hits else None


def render_source_b(renders_dir: str, out_dir: str) -> list[str]:
    """Crops each supplied image and lays it out one per A4 page (36pt margin, aspect kept).
    Returns the docs prepared."""
    prepared = []
    for doc in SOURCE_B:
        src = find_render(renders_dir, doc)
        if src is None or doc not in CROPS:
            continue
        img = Image.open(src).convert("RGB")
        l, t, r, b = CROPS[doc]
        img.crop((l, t, img.width - r, img.height - b)).save(
            os.path.join(out_dir, f"{doc}_cropped.png"))
        prepared.append(doc)
    if not prepared:
        return prepared
    c = canvas.Canvas(os.path.join(out_dir, "source_B_print.pdf"), pagesize=A4)
    c.setTitle("Prescriptions")
    width, height = A4
    for doc in prepared:
        img = Image.open(os.path.join(out_dir, f"{doc}_cropped.png"))
        scale = min((width - 72) / img.width, (height - 72) / img.height)
        w, h = img.width * scale, img.height * scale
        c.drawImage(ImageReader(img), (width - w) / 2, height - 36 - h, w, h)
        c.showPage()
    c.save()
    return prepared


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    frozen = os.path.join(here, "frozen")
    ap = argparse.ArgumentParser()
    ap.add_argument("--src", default=os.path.join(here, "..", "AGENTOS_PHASE_D_MOCK_PRESCRIPTIONS.md"))
    ap.add_argument("--renders", default=os.path.join(frozen, "source_renders"))
    args = ap.parse_args()

    entries = load_entries(args.src)
    for d in ("source_A", "source_B", "source_C", "source_renders"):
        os.makedirs(os.path.join(frozen, d), exist_ok=True)

    render_source_a(entries, os.path.join(frozen, "source_A", "source_A_print.pdf"))
    prepared_b = render_source_b(args.renders, os.path.join(frozen, "source_B"))

    # Source C: the exact text Ilan copies by hand, one block per document (a printout he writes
    # from, never photographed). Same verbatim block as the ground truth was built from.
    with open(os.path.join(frozen, "source_C", "WRITE_THESE.md"), "w") as f:
        f.write("# Source C — write each on its own sheet of plain paper (do not photograph this file)\n\n")
        for doc in SOURCE_C:
            tier, body = entries[doc]
            f.write(f"## {doc} — {tier}: {C_STYLE[tier]}\n\n```\n{body}\n```\n\n")

    rows = []
    for doc in SOURCE_A + SOURCE_C:
        tier, body = entries[doc]
        src = "A" if doc in SOURCE_A else "C"
        # Ilan, 2026-10-29: the D01-D06 sheets he printed are his own layout (box border, bold
        # centred header, bold "Rx", proportional font), not source_A_print.pdf; text checked
        # against the mock file from the E2 photos.
        artefact = ("printed sheet (Ilan's layout, not source_A_print.pdf)" if src == "A"
                    else "handwritten sheet")
        notes = [C_STYLE[tier]] if src == "C" else [
            "printed layout: box border, bold centred header, bold 'Rx', proportional font; "
            "Rx lines verified against ground truth from E2 photos"]
        if src == "C":
            # Ilan, 2026-10-29: some handwritten headers may deviate from the mock text by mistake;
            # sheets are used as written. Ground truth covers Rx lines only, so a header deviation
            # doesn't change scoring; each sheet's Rx lines are checked against ground truth from
            # its E2 photos (recorded in the capture manifest).
            notes.append("header may deviate from mock text (writing slip, used as written); "
                         "Rx lines verified against ground truth from E2 photos")
        if doc in prepared_b:
            notes.append(f"B' render source_B/{doc}_cropped.png prepared but NOT captured (Ilan's "
                         f"choice, 2026-10-29); camera-free E1 replay only. Render: "
                         f"{B_RENDER_NOTES[doc]}")
        rows.append({"doc_id": doc, "source": src, "source_desc": SOURCE_DESC[src], "tier": tier,
                     "patient": re.search(r"Patient: (.+?)\s{2,}", body).group(1),
                     "artefact": artefact, "notes": "; ".join(n for n in notes if n)})
    with open(os.path.join(frozen, "source_manifest.csv"), "w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0]))
        w.writeheader()
        w.writerows(rows)

    with open(os.path.join(frozen, "INDEX.md"), "w") as f:
        f.write("# Capture-set index (operator only — never photograph this file)\n\n")
        f.write("| Doc | Source | Tier | Patient | Where it comes from |\n|---|---|---|---|---|\n")
        for r in rows:
            f.write(f"| {r['doc_id']} | {r['source']} ({r['source_desc']}) | {r['tier']} | "
                    f"{r['patient']} | {r['artefact']} |\n")
    print(f"Source A: {len(SOURCE_A)} pages. Source C: {len(SOURCE_C)} handwritten. "
          f"B' renders prepared (not captured): {prepared_b or 'none'}.")


if __name__ == "__main__":
    main()
