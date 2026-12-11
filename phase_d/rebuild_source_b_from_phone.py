#!/usr/bin/env python3
"""
Frozen-replay Step 0, Source B' — rebuild D07-D10 from the 2026-09-24 phone photos.

The original AI-generated images (shown in macOS Preview during the paddleocr_full run) weren't
available, so each document is recovered from the F34's own saved capture of the screen
(PhotoStore, frozen/source_renders/phone_originals/, pulled unmodified via `run-as`). Per photo:
apply EXIF orientation, crop an axis-aligned box just outside the white prescription card (removes
the Dock, Preview toolbar, title-bar filename and menu bar — and the generator's corner
watermark, which was outside the photographed card), then rotate 90° counter-clockwise to
upright. No pixel is painted over or retouched, so the text is unaltered — but it is a photo of a
screen, so screen moiré/glare/blur from 2026-09-24 is baked in. That makes this a second-
generation stimulus, recorded as source B' and reported separately from typed (A) and
handwritten (C) documents.

Boxes were set by eye on a coordinate grid of each photo (full-resolution px, after EXIF
transpose) and checked by viewing the output; they're fixed here so the result is reproducible.

Usage:
    python3 rebuild_source_b_from_phone.py   # writes frozen/source_renders/D07.png .. D10.png
"""
from __future__ import annotations

import os

from PIL import Image, ImageOps

# doc -> (device PhotoStore filename, logcat ocrConfidence line it matches, crop box l,t,r,b)
SOURCES = {
    "D07": ("1790238708775_868e98e3-b741-4e5e-98bd-7f3e2396ddf8.jpg",
            "paddleocr_full/D07_average.accepted.log 09-24 14:01:48.773", (380, 740, 2560, 3200)),
    "D08": ("1790236811107_593eda76-c473-48ac-bf0f-83d6a2f8627a.jpg",
            "paddleocr_full/D08_average.accepted.log 09-24 13:30:11.105", (608, 1080, 2860, 3200)),
    "D09": ("1790238931102_e0b4a237-692f-4abb-9c50-86d6119d62c2.jpg",
            "paddleocr_full/D09_average.accepted.log 09-24 14:05:31.101", (440, 320, 2600, 4000)),
    "D10": ("1790239049174_3cd37e30-5f90-4495-951b-43ba01a0f593.jpg",
            "paddleocr_full/D10_average.accepted.log 09-24 14:07:29.173", (420, 560, 2560, 3840)),
}


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    renders = os.path.join(here, "frozen", "source_renders")
    for doc, (fn, _, box) in SOURCES.items():
        img = ImageOps.exif_transpose(Image.open(os.path.join(renders, "phone_originals", fn)))
        img.convert("RGB").crop(box).rotate(90, expand=True).save(os.path.join(renders, f"{doc}.png"))
        print(f"{doc}: {fn} crop={box}")


if __name__ == "__main__":
    main()
