# AgentOS — Camera & Gallery

AgentOS's own camera and gallery: CameraX (Apache-2.0) and MediaStore, no vendor camera SDK and
no other gallery app.

**Decisions (Ilan, 2026-11-04):** captures are saved to shared `DCIM/AgentOS` through MediaStore;
the Gallery shows every photo and video on the phone (plus AgentOS's private OCR scans as a
"Scans" album). Phase 1 ships the hardware-direct modes; Portrait and Panorama come next.

## F34 camera hardware (probed 2026-11-04, `CameraDebugReceiver` PROBE)

| App-visible id | Lens | Notes |
|---|---|---|
| 0 | Back main, 50 MP sensor (4080×3060 output) | AF modes off/auto/continuous-video/continuous-picture (**no AF macro mode**), min focus 10 diopters = 10 cm, flash, OIS, ±2 EV in 0.1 steps, face detection (simple, 16 faces), zoom 1–8×, constrained high-speed video capability |
| 2 | Back ultra-wide, 8 MP | Fixed focus, no flash, zoom 1–4× |
| 1 / 3 | Front | Fixed focus |

Not exposed to apps: the 2 MP macro sensor (HAL ids 4/23/52/58/60 exist, only Samsung Camera
uses them), Camera2 extensions (zero: no vendor Bokeh/HDR/Night), MANUAL_SENSOR (no manual
ISO/shutter "Pro" mode). Hardware level LIMITED.

## Built (phase 1)

- **Camera** (`camera/CameraController`, `CameraScreen`):
  - modes Photo / Macro / Video
  - lenses 0.5× (ultra-wide) / 1× / 2× and selfie
  - flash (off/auto/on; torch in video)
  - tap-to-focus (AF+AE+AWB metering)
  - grid with a live level
  - 1080p video with audio
  - the last-capture thumbnail opens the Gallery
  - **Macro** = main lens at 2× crop with continuous AF, because the macro sensor isn't
    exposed (at 10 cm the 50 MP crop is sharper than a 2 MP sensor would be)
- **Live assist** (`core/camera/CameraAssist`, `FrameAnalyzer`, `TipDebouncer`): rules, no ML
  and no LLM. Inputs:
  - Camera2 capture results: AF state, lens focus distance, faces
  - luma statistics from the analysis stream
  - gravity/gyro sensors

  Tips are small chips on the right edge of the preview. Tapping one applies its fix in place,
  so the camera never closes. A tip appears only after its condition holds for 0.8 s, lingers
  1.5 s, stays hidden 30 s after it's dismissed, and at most 2 show at once.

| Tip | Trigger | One-tap fix |
|---|---|---|
| Out of focus | AF reports unfocused | Focus (re-runs AF/AE on the face or centre = "calibrate") |
| Too close | Unfocused with the lens at its 10 cm limit | Switch to Macro |
| Macro distance | Same, in Macro | "Hold about 10 cm away" + Focus |
| Too dark | Mean luma < 55 and p95 < 150 | Brighten +1 EV |
| Still dark | Already at +2 EV | Flash on |
| Washed out | > 6% of pixels clipped | Darken −1 EV |
| Backlit | Bright edges, dark centre | Fix (meter on subject), or fill flash when a face is present |
| Ultra-wide in low light | Dark on the 8 MP lens | Switch to 1× |
| Selfie too dark | Front lens at max EV | Advice only |
| Flash not needed | Flash forced on in good light | Flash off |
| Hazy lens | Focused, normal light, very low contrast | "Wipe the lens" |
| Hold steady | Gyro > 0.6 rad/s in low light, Macro or 2×+ | Advice only |
| Pan slower | Gyro > 1.2 rad/s while recording | Advice only |
| Tilted | Roll 2.5–15° | Advice only, plus the level line |
| Face cut off | Face box touching the frame edge | Advice only |
| Group doesn't fit | ≥ 3 faces with one at the edge, 1× | Switch to 0.5× |
| Digital zoom | > 2.5× | Back to 1× |
| Turn sideways | Video mode, portrait orientation | Advice only |

- **Gallery** (`gallery/MediaRepository`, `GalleryScreen`):
  - albums All / AgentOS / Camera / Videos / Screenshots / Scans
  - date-grouped 3-column grid with video durations
  - full-screen viewer: swipe, pinch-zoom, video playback (media3), details panel, delete
  - delete of phone media always goes through Android's own consent dialog
    (`MediaStore.createDeleteRequest`); private scans get an in-app confirm
- **Voice/text:**
  - `open_camera` (mode/lens): "open the camera", "open the camera in macro mode",
    "take a selfie", "record a video", "open the ultra-wide camera"
  - "portrait/panorama/night mode" says honestly that the mode isn't available yet
  - `open_gallery` (album): "open my gallery", "show my photos", "show my videos". This replaces
    `view_photos`' OCR-only result card as the target of "show my photos"
  - `ToolCatalog` now has 82 tools
- **Fixes found on the device:**
  - Cancelling `ProcessCameraProvider.getInstance().await()` cancels CameraX's single
    process-wide init future, and every later camera open then hangs. All three call sites
    (including the OCR viewfinder) now await it `NonCancellable`.
  - The keyboard stayed up over the camera; the camera now hides it on open.
  - A double bind on open is now deduplicated.

## Verification (F34, 2026-11-04)

| Item | Status |
|---|---|
| `:core` 317/317 (9 assist/analyzer tests, 3 classifier tests), `:app` 230/230 | ✅ |
| "open the camera" via UI → live preview, flash/grid/zoom/mode controls | ✅ |
| Dark-scene tip appears as a side chip; Brighten applies +1.0 EV in place, camera stays open | ✅ |
| Photo → `DCIM/AgentOS/AgentOS_*.jpg` 4080×3060 in MediaStore; thumbnail updates | ✅ |
| Macro → main lens, 2× crop | ✅ |
| Video → `DCIM/AgentOS/AgentOS_VID_*.mp4` 1920×1080, timer + stop | ✅ |
| Gallery: AgentOS album, All (286 items incl. Scans), viewer, details, video playback | ✅ |
| Delete via Android consent dialog (both test captures removed afterwards) | ✅ |
| Selfie → camera 1, ultra-wide → camera 2, "portrait mode" → honest notice + Photo | ✅ |
| Focus / backlit / washed-out / tilt / face / shake tips on real scenes | ⏳ needs hand-held use in varied light |
| Assist thresholds | ⏳ first drafts, tune on device |

## Phase 2 (2026-11-04): hardware controls, not AI

**Decision (Ilan):** no AI post-processing of photos. Quality comes from the camera's own
controls. An on-device segmentation portrait (U²-Net-p) was built, tested, and **removed**: it
blurred half of a laptop it misjudged as background. A depth-model experiment was stopped.

**F34 main camera controls, probed and verified on hardware** (`CameraDebugReceiver` MANUAL_TEST
reads back each CaptureResult):

| Control | Range | Verified |
|---|---|---|
| ISO | 50–3200 | ISO 800/100/3200 applied exactly |
| Shutter | 1/24000 s – 1/10 s | 1/30, 1/250, 1/10 s applied exactly |
| Manual focus | 0–10 diopters (∞ … 10 cm), calibrated | 10.0 and 0.499 applied exactly |
| White balance | Auto, Daylight, Cloudy, Fluorescent, Tungsten; AWB lock | — |
| Auto-exposure | ±2 EV, AE lock, spot metering, target fps down to 8 (1/8 s auto shutter) | — |
| Aperture | f/1.8, fixed | No iris on the lens, so it can't be controlled |

These work even though the HAL doesn't advertise MANUAL_SENSOR: it lists AE_MODE_OFF and
AF_MODE_OFF, and both are honoured. A saved photo's EXIF matched the manual setting
(ISO 400, 1/60 s, f/1.8, 4080×3060).

**Built:**
- **Pro panel** (PRO button):
  - ISO and shutter chips; manual exposure sets both, the other seeded from the live auto value
  - manual focus slider with distance labels
  - white-balance presets
  - AE lock and long-exposure auto
  - Reset
  - "Aperture f/1.8 (fixed lens)"
- **Live sensor readout** (ISO · shutter · f/1.8 · focus distance · M), always on.
- **Recommendations that apply real settings:**

| Tip | Fix applied |
|---|---|
| Slow shutter + movement | ISO/shutter pair at 1/125 s, ISO raised to keep brightness |
| Dark + phone steady | Longest shutter (1/10 s) + lowest ISO for the same exposure |
| Dark, hand-held | Long-exposure auto |
| ISO at its limit | Flash |
| Orange or blue colour cast (preview Cb/Cr after auto WB) | Tungsten / Cloudy preset, or back to Auto |
| Autofocus fails for 3 s | Manual focus |
| Manual exposure over/under | ISO/shutter fix |
| Portrait subject beyond 1 m | Guidance to get closer for natural f/1.8 blur |

- **Portrait** = main lens at 2× with the camera's FACE_PRIORITY scene mode (face-weighted
  focus, exposure and WB). Nothing is altered after capture.
- **Recommended settings** (`core/camera/SettingsAdvisor`): one chip with a complete hardware
  setting and Apply (e.g. "Recommended: ISO 50 · 1/24 s — phone is still, so a slow shutter keeps
  ISO low", seen on the F34). How it decides:
  - Start from the camera's own metered exposure (auto ISO × shutter).
  - Pick the slowest safe shutter: 1/125 s for people or movement, 1/60 s in Macro, 1/30 s
    hand-held (the lens has OIS), up to 1/10 s when the phone has been still for 2 s.
  - Pick the lowest ⅓-stop ISO that holds the exposure.
  - Flash above ISO 2000 when the subject is within about 3 m (by focus distance), or fill flash
    for a backlit face.
  - White-balance preset from the colour cast.
  - A note on the fixed f/1.8 aperture's thin depth of field up close.

  Shown only when it beats auto by at least one stop, fixes a shutter too slow for movement, or
  changes flash or white balance. On the main lens it replaces the old EV brighten/darken tips.
- **Panorama: parked (2026-11-04).** Removed as a mode after 7 real sweeps. Alignment, exposure,
  seams and tilt were all fixed along the way, but hand-held parallax remains. The stitching
  engine stays in `:core`. Full findings and the revisit plan are in AGENTOS_FEATURE_BACKLOG.md ›
  Camera › Panorama.

## Compound demo: document → scan → calendar / medicine reminders (2026-11-05)

Camera → OCR → whichever service the page belongs to. Every follow-up is a SUGGEST card, so nothing is written without a tap.

- **Detect** (`core/camera/DocumentDetector`, every analysis frame):
  - The luma plane is cut into a 24×32 grid. A *paper* cell is bright for this frame (≥ 110 and ≥ 0.72 × the 90th-percentile cell). An *inked* paper cell has 3–45 % of its samples more than 45 below the cell mean (dark strokes).
  - It's a document when 22–97 % of the frame is paper, ≥ 18 % of that paper is inked, and ≥ 12 cells are inked.
  - Then the assist shows "Looks like a document — scan its text?" with **Scan**. It appears in Photo mode on a rear lens, right after the focus tips.
- **Scan:** `captureBitmap` → `PendingCameraCapture` → camera closes → `scan_document` through the agent pipeline (CONFIRM_ONCE, like `camera_ocr`). Voice works too: "scan this document / letter / appointment slip / invitation".
- **Read** (`ScanDocumentExecutor`): oriented-box PaddleOCR, the same engine as the prescription flow. The photo is saved to Scans.
- **Route** (`core/camera/DocumentReader`):
  - **Prescription** (≥ 3 Rx signals: Rx, tab/cap/syrup, mg/ml, OD/BD/1-0-1, before/after food, Dr./MBBS/clinic) → `MedicineScheduleMemory.proposeFromPageDetached` (existing reminder cards).
  - **Dated page** (dd/mm/yyyy, "12 Nov 2026", "Nov 12", optional 10:30 AM / 7 pm / 18:00; today-but-past and past dates are ignored) → an "Add "<first heading line>" on Thu 12 Nov, 10:30 AM to your calendar?" card. Approving it runs `calendar_write` behind its own CONFIRM. With no time on the page, the event goes at 9 AM and the card says so.
  - **Otherwise:** the text and line count are shown.
- **Verified on the F34** with staged pages (`CaptureDebugReceiver` STAGE_CAPTURE): an appointment slip → event card (12 Nov 10:30, "Smile dental care"), and notes → plain text, both at 0.97–0.99 OCR confidence. The prescription hand-off is unit-tested only, because a device run would create real medicine cards for fake drugs. Test card and scans were removed (DELETE_SCAN).
- **⏳ Open:**
  - The live detector on real frames (thresholds are first drafts).
  - The approve → CONFIRM → calendar path from the home card, tapped by a person.

## More assist ideas (not built yet)

- **Closed eyes / blink:** needs a face-landmark model (Camera2 only gives face boxes).
- **Burst for moving subjects:** high motion in frame → "Subject moving — hold the shutter
  for a burst".
- **Horizon / composition:** "Subject dead-centre — try placing it on a grid line" (rule of thirds).
- **Low storage / battery:** "Storage almost full" before long video.
- **Food / close-up colour:** strong warm cast under indoor lights → white-balance suggestion.
- **Lens blocked:** one corner much darker than the rest → "Finger over the lens?".
- **Mirror selfie text:** text detected on the front camera → "Text will appear mirrored".
- **Night sky:** very dark, gyro still, flash off → "Prop the phone and use a longer exposure".
- **Post-shot review:** a blurry capture (low sharpness vs. the preview) → "That one came out
  blurry — retake?" chip on the thumbnail.
