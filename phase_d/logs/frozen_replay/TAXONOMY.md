# Failure taxonomy — frozen replay, gated, 49 clean captures (build `fdf42e8`)

| Config | Missed | gate rejected | name not in OCR text | model emitted it, backstop dropped it | model emitted nothing | model emitted dosage-form word | model emitted other text | Dosing errors: by model | by grounding | Grounding fixed / broke (fields) |
|---|---|---|---|---|---|---|---|---|---|---|
| C1 | 74 | 44 | 0 | 0 | 0 | 2 | 28 | 0 | 0 | 0 / 0 |
| C3 | 70 | 30 | 16 | 0 | 0 | 6 | 18 | 2 | 0 | 0 / 0 |
| C4 | 63 | 30 | 16 | 0 | 0 | 0 | 17 | 0 | 1 | 3 / 1 |
| C5 | 70 | 30 | 16 | 0 | 0 | 6 | 18 | 0 | 0 | 2 / 0 |
| C6 | 61 | 30 | 15 | 0 | 0 | 10 | 6 | 1 | 1 | 10 / 1 |
| Q5 | 48 | 30 | 15 | 0 | 1 | 0 | 2 | 0 | 5 | 5 / 5 |
