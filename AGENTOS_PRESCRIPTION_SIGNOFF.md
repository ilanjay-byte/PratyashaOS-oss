# Prescription → medicine reminders: sign-off sheet (proactive item 8)

**For:** Ilan, HUMAN CHECKPOINT. **Prepared:** 2026-12-04, with PR #47 (dosing asks).
**Status today:** the original copy checkpoint passed on 2026-09-11, and `read_prescription` is
**live in the normal app**. "Scan this prescription" opens the camera; there is no debug-only gate
in code, whatever the backlog overview says. Since that sign-off, the pipeline has been replaced:
Qwen2-VL-2B extraction, handwriting re-read (Phase 7), and dosing asks (Phase 8). This sheet
re-reviews **what ships now**. Tick each box, or write what to change.

## 1. What the user sees

1. "Scan this prescription" → camera → shutter (that tap is the confirmation).
2. If the OCR confidence is under 0.87: *"Couldn't read that clearly enough to find any
   medications — try a well-lit, in-focus photo"*. Nothing is proposed.
3. Otherwise: *"Scanned prescription — check "Needs you" on the home screen for reminders to set up"*.
   Then one card per medicine in the home screen's "Needs you" section (redesigned in PR #48,
   2026-12-04). Each card shows a label, the medicine as its title, and the text below as the body:

| Case | Label · title | Body (exact) | Buttons |
|---|---|---|---|
| Dosing read | PRESCRIPTION · Amoxicillin 500mg | 3 times a day for 7 days. Check this matches your prescription. | **Set reminders** sets them · **Not now** dismisses |
| Frequency unread | PRESCRIPTION · CHECK · Amoxicillin 500mg for 7 days | I couldn't read how many times a day. Check the prescription, then pick: | **Once a day / Twice / 3 times** send "Remind me to take Amoxicillin 500mg for 7 days, twice a day" (etc.) and set the reminders · **Other…** fills the input box with "… for 7 days, " · **Dismiss** |
| Duration unread | PRESCRIPTION · CHECK · SHELCAL 500mg once a day | I couldn't read for how many days. Check the prescription, then pick: | **5 / 7 / 10 days** send "… once a day for 7 days" (etc.) · **Other…** fills the box with "… once a day for " · **Dismiss** |
| Neither read | PRESCRIPTION · CHECK · Losartan 50 mg | I couldn't read how often or for how long to take it. Check the prescription, then pick: | **Once a day / Twice / 3 times** fill the box with "… once a day for " so the user types how long; nothing is sent · **Other…** fills "Remind me to take Losartan 50 mg " · **Dismiss** |

A chip that sends is the user's answer: it sets the reminders straight away, with no further
confirmation (`set_medication_schedule` is SILENT; the tap is the confirmation, as before).

4. After reminders are set: *"Reminders set for Amoxicillin 500mg 3 times a day at 8:00 AM, 2:00 PM,
   8:00 PM — first one …, for 7 days. Delete it from the medicines list on the home screen
   anytime"*. If the user gave no duration, 30 days is used and the message adds "(say how long if
   it's different)".

- [ ] Card and message wording approved as written

## 2. Rules that decide what's proposed

- **Names** are proposed only if the name appears in the text, on a line with prescription
  evidence (a dose unit, 1-0-1, OD/BD/TDS/QID, Tab/Cap). It also must not be a stoplist word, a
  prompt example, or a phone-number-shaped dose.
- **Frequency** comes from the drug's own line (1-0-1 summed, or a code). **The card asks** when
  neither is there, when the two disagree, or when 2+ drugs have no dosing on their own line.
- **Duration** is "x N days" on the drug's line, or the value every other line agrees on. Otherwise
  **the card asks**.
- **Dose times:** 1/day 9:00 · 2/day 9:00, 21:00 · 3/day 8:00, 14:00, 20:00 · 4/day 8:00, 12:00,
  16:00, 20:00.

- [ ] Rules approved · [ ] Dose times approved

## 3. Evidence (all in-sample: one writer, 15 documents, 49 captures; no held-out set possible)

Replay of the production pipeline (M2), per expected medicine:

| | Found | Right and confirmed | Card asks | **Silently wrong** |
|---|---|---|---|---|
| Before PR #47 | 72/76 | 63 | 0 | **9** |
| After PR #47 | 72/76 | 61 | 11 | **0** |

- No wrong drug names were proposed.
- The 4 misses are D07 (3 captures, a medicine line the OCR never reads) and one D08 Shelcal.

## 4. Known limits (accept, or ask for a fix first)

- **Safety line on the regular card:** decided 2026-12-04 (Ilan): **added**. The card now ends with
  *"Check this matches your prescription."*
  - [x] Add it · [ ] Leave as is
- A photo taken with the phone rotated isn't straightened before reading (EXIF rotation ignored).
  This needs a re-run of the saved test photos on the phone.
- Not verified on this build: a fresh camera capture end to end, and a chip or "Set reminders" tap
  that actually sets reminders. Verified on the F34: "Once a day" on a neither-read card removed
  the card and pre-filled the input, sending nothing.
- The 0.87 confidence gate was calibrated on this same set.

## Decision

- [ ] **Signed off** — keep live as is (plus any ticks above)
- [ ] **Signed off with changes** (listed above)
- [ ] **Not yet** — hide "Scan this prescription" until: ______

Signed: __________ Date: __________
