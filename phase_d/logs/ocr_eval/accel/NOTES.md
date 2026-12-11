# OCR accelerator benchmark — F34 (SM-E346B, Exynos 1280), ONNX Runtime 1.22.0, capture D14_c1

Builds: `1a5ea9b` (first XNNPACK crash), `eb62127` (documented XNNPACK threading; smoke2_*),
`72bc070` (NNAPI verbose node logging; smoke3_*), `3927420` (fixed-shape models; fx_*).
One capture each — a feasibility/latency probe, not an accuracy result.

| Run | Accelerator | Models | Outcome |
|---|---|---|---|
| smoke2_mobile_CPU | CPU (ORT default) | dynamic det + rec | OK — 2.0 s (det 0.69, rec 1.02) |
| smoke2/smoke3 NNAPI, NNAPI_FP16 | NNAPI | dynamic | NNAPI took **0/280 det and 0/346 rec nodes** (dynamic input shapes) — all CPU; same text |
| (no file) XNNPACK, two thread setups | XNNPACK | dynamic | **SIGSEGV in libonnxruntime.so** (process killed) |
| fx_CPU_det | CPU | fixed 736x960 det | OK — identical text to dynamic (fixed model is correct) |
| fx_NNAPI_det | NNAPI fp32 | fixed det | NNAPI took 244/280 det nodes in 31 partitions; det 1.86 s (2.5x slower) and **0 lines — wrong output** |
| fx_NNAPI_FP16_det | NNAPI fp16 | fixed det | det 1.79 s, **0 lines — wrong output** |
| (no file) NNAPI both | NNAPI fp32 | fixed det + 48x960 rec | **process died** |
| fx_NNAPI_FP16_both | NNAPI fp16 | fixed det + rec | 16.5 s, **0 lines — wrong output** |
| fx_CPU_both | CPU | fixed det + rec | OK, same Rx text; rec 3.7 s (padding every line to 960 px) |
| (no file) XNNPACK fixed det only | XNNPACK | fixed det + dynamic rec | **SIGSEGV** |
| fx_XNNPACK_both | XNNPACK | fixed det + rec | OK, same Rx text; 3.2 s (det 0.62, rec 2.27) — slower than dynamic CPU 2.0 s |
