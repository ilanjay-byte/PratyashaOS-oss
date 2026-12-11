# Hardware (Layer 1)

**Update (2026-08-19):** the "no physical device" premise below is stale — a Samsung
Galaxy F34 5G (SM-E346B) bring-up unit now exists and is the primary target; see
`AGENTOS_F34_DEVICE_PLAN.md` for the full bring-up plan and hardware audit results
(sensor set, camera/AI-runtime latency, RAM budget — all measured on real F34
hardware, not the emulator). CLAUDE.md's "Development environment" section reflects
this too.

Original text, kept for history: no physical device. Local dev target is the Android
Emulator (arm64-v8a, API 34); Firebase Test Lab (Spark free tier) is used for
automated instrumented-test validation only.
