# Frozen-replay preconditions

## 1. Determinism (C5, 3 repeats, build fdf42e8)

52/52 captures produced byte-identical raw output on all 3 repeats.

## 2. Live E2 (f1f56f0) vs replay rep 1 (fdf42e8)

32/32 unambiguously-attributed live extractions are byte-identical to the replay.

## 3. D06 attribution (live extractions overlapped)

| Capture | Replay raw output (rep 1) | Matches one of the live D06 outputs |
|---|---|---|
| D06_c1_20261029_113345 | `[{"name":"Montelukast","dose":"10mg","timesPerDay":1, "durationDays": 15}, {"name":"Levocetirizine","dose":"10mg","timesPerDay":1, "durationDays": 15}]` | yes |
| D06_c2_20261029_113409 | `[{"name":"Montelukast","dose":"10mg","timesPerDay":1, "durationDays": 15}, {"name":"Levocetirizine","dose":"10mg","timesPerDay":1, "durationDays": 15}]` | yes |
| D06_c3_20261029_113438 | `[{"name":"Sunrises Family Clinic,","dose":"10mg","timesPerDay":1, "durationDays": 90}]` | yes |

Live D06 outputs (in completion order): `[{"name":"Montelukast","dose":"10mg","timesPerDay":1, "durationDays": 15}, {"name":"Levocetirizine","dose":"10mg","timesPerDay":1, "durationDays": 15}]` / `[{"name":"Montelukast","dose":"10mg","timesPerDay":1, "durationDays": 15}, {"name":"Levocetirizine","dose":"10mg","timesPerDay":1, "durationDays": 15}]` / `[{"name":"Sunrises Family Clinic,","dose":"10mg","timesPerDay":1, "durationDays": 90}]`

## 4. PaddleOCR re-run on the frozen JPEG

52/52 re-OCR texts are identical to the capture-time text.
