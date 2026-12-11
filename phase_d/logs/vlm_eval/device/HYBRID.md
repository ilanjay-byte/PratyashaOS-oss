# Hybrid PaddleOCR + Qwen2-VL-2B on the F34 — 27 handwritten captures

Hybrid rows: Qwen2-VL-2B re-reads only the Rx lines and their neighbours (106 crops, 3–8 per capture; none on D07, whose Rx line the detector never finds) on the phone (llama.cpp b9995 llama-server, dotprod build, 4 threads); every other line keeps its PP-OCRv5 reading. Time = phone VLM seconds per capture on top of OCR. In-sample, one writer. Δ paired vs OCR R0 (desktop); doc-bootstrap 95% CIs.

| Config | Drug names (45) | Δ names | CER cursive | CER all | Invented words | VLM fallbacks | Time / capture |
|---|---|---|---|---|---|---|---|
| OCR R0 (desktop) | 29/45 | — | 12% (9%–13%) | 12% | 8% (45/563) | – | – |
| OCR F34-R0 | 34/45 | +11% (+0% to +29%) | 13% (9%–14%) | 12% | 8% (44/565) | – | median 2 s (max 7) |
| Qwen2-VL every line (desktop) | 41/45 | +27% (+0% to +58%) | 2% (0%–8%) | 7% | 2% (9/568) | – | median 143 s (max 266) |
| Hybrid · F34 dotprod_t4_h64 | 41/45 | +27% (+0% to +58%) | 9% (8%–11%) | 9% | 4% (22/565) | 4/106 | median 24 s (max 66) |
| Hybrid · F34 dotprod_t4_full | 41/45 | +27% (+0% to +58%) | 8% (6%–11%) | 8% | 4% (23/567) | 1/106 | median 327 s (max 781) |
