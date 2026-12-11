# AgentOS — Backlog Overview (consolidated index)

**This is a generated index, not a source of truth.** It answers "what's open, what's done" in
one place. The detail, reasoning and real-hardware write-ups live in the source docs below.
Regenerate it whenever they change; don't hand-maintain it as a parallel copy.

| Source | Covers |
|---|---|
| `AGENTOS_FEATURE_BACKLOG.md` | Reactive, per-domain tool gaps (things a user asks for); Camera › Panorama (parked) |
| `AGENTOS_PROACTIVE_BACKLOG.md` | Proactive SUGGEST-tier features, numbered 1–12 (numbers are fixed by citation) |
| `AGENTOS_PROACTIVE_LAYER_PLAN.md` | The proactive layer's phases and human checkpoints |
| `AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md` | Connector layer: Nominatim / OSRM / TomTom, `open_navigation` (items 4, 5; 10's no-go) |
| `AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md` | Item 11 |
| `AGENTOS_HANDWRITTEN_PRESCRIPTION_OCR_PLAN.md`, `phase_d/FROZEN_REPLAY_RESULTS.md`, `AGENTOS_PRESCRIPTION_SIGNOFF.md` | Item 8: prescription reading (Qwen2-VL-2B pipeline) and its sign-off sheet |
| `AGENTOS_HEALTH_FITNESS_PLAN.md` | Health & fitness (no Health Connect), Noise watch connector, health compound demos |
| `AGENTOS_CAMERA_PLAN.md` | Camera, gallery, hardware Pro controls, document-scan compound demo |
| `AGENTOS_NUTRITION_PLAN.md` | Nutrition Phases 0–6: labels, barcodes, food database, meal photos, portion advice, Food tab |
| `AGENTOS_SWIGGY_PLAN.md` | Food ordering via Swiggy Builders Club — **backlogged**, plan only. The file lives on the open PR #44 (branch `backlog-swiggy-ordering`), not yet on `main` |
| `AGENTOS_WEB_AND_ANSWERS_PLAN.md` | AgentOS's own browser (Part A: A1–A3) and open answers (Part B: B1 answers and the "can't do yet" log, B2 streaming), with F34 results |
| `AGENTOS_ARXIV_SUBSTANCE_PLAN.md` | Paper track (Phases A–F) |

Last regenerated: **2026-12-10, after #52–#57 merged** (previous: 2026-12-10, after #48–#51). Tools in the catalog: **119**.

---

## Open — proactive (`AGENTOS_PROACTIVE_BACKLOG.md`)

| # | Item | Status |
|---|---|---|
| 8 | Medicine schedule from a photographed prescription | Built and **live in the normal app** (original checkpoint passed 2026-09-11; no debug gate). Qwen2-VL-2B re-read + extraction since 2026-11-03; on the frozen set, **in-sample, one writer**, gated recall 8% → 67% with 0 unsafe outputs. **Dosing asks, never guesses** (PR #47): in the production replay, silently wrong frequency/duration 9 → 0, with 11 cards asking instead. The drug-name lexicon was dropped (no gap left for it). **Open:** Ilan's re-review on `AGENTOS_PRESCRIPTION_SIGNOFF.md` of what ships now. |

Closed since last regeneration:
- **#5** leave-now alerts, **closed 2026-12-04** (PR #46): heavy-traffic wording verified live on the F34 in the Bangalore morning rush (48 min against a usual 40). Same PR: geocoding biased to the phone's area, leave-by to the minute, forecast vs right-now drive times worded apart, one re-plan about 1 h before leave-by.
- **#9** vitals-aware workout recommendation: superseded 2026-11-04 by the AgentOS-owned health capability (Health Connect removed).
- **#10** service-provider discount recommendation: **closed as won't build** 2026-11-06 (Ilan). There's no free/generic offer API; reopen only for a specific merchant integration.
- **#12** suggestion preferences, done 2026-11-05 (voice-first):
  - "stop suggesting workouts" / "turn … back on" / "unmute all suggestions" / "what have I muted".
  - Feature-level mutes cover per-merchant, per-place and per-event cards.
  - The auto-mute toast says how to undo it.
  - A visual settings screen is not built.

## Open — needs a person or a second device

| Item | Area | What's needed |
|---|---|---|
| `merge_calls` | Telephony Tier 2 | Two simultaneous real calls |
| Live silence of unknown callers | Telephony Tier 1 | A real incoming call from a second device |
| Audible mute/speakerphone result | Telephony Tier 1 | A live two-party call |
| Missed-call auto-text, live ringing path | Compound demos | A real unanswered call from a second device, with the switch in Your profile → Missed calls turned on (off by default since #50) |
| Missed-calls switch on screen | Security (#50) | Look at the new Your profile switch on the F34 (not yet viewed) |
| Debug receivers refuse other apps | Security (#50) | A broadcast from a separate test app (only the adb path was checked) |
| Home-card buttons that create alarms | Look and feel (#48) | Tap "Set reminders" / a sending answer chip on the F34 (skipped because it creates real medicine alarms) |
| Noise watch values | Health | Wear it (incl. overnight), sync, compare steps/HR/sleep with the watch face; confirms distance/calorie and sleep-timestamp units |
| Document detector on real pages; approving a document → calendar card | Camera | A real printed page in front of the camera; one tap on the home card |
| Camera assist tips in varied light | Camera | Hand-held use; thresholds are first drafts |
| Cadence auto-detect on a real walk/run | Health | A walk or run with the phone |
| Streamed answers heard aloud | Open answers (#55) | Listen on the F34: sentences spoken in order while the answer is written, and the result card saying only the rest (only timing was logged) |
| Browser mic button | Web (#54) | Speak a command from the browser's own mic button |
| `tel:` link → call confirm sheet; blocked `mailto:`/other schemes; site permission prompts; `target=_blank` new tabs | Web (#54) | A test page with those links on screen (none could be shown without publishing one) |
| Feature-request log clean-up | Open answers (#56) | The F34's log holds test entries, one wrong ("take for a headache", from before the fix); clear or keep |

## Open — not yet built

- **Security, low findings** (left open by #50): API keys compiled into the APK, the debuggable build, CI `permissions:`, and pinning GitHub Actions to exact commits. The old test number is still in git history (removing it needs a history rewrite).
- **Release build:** `assembleRelease` fails lint (`InvalidFragmentVersionForActivityResult` in `MainActivity.kt`).
- **Food ordering via Swiggy** (backlogged 2026-12-04, `AGENTOS_SWIGGY_PLAN.md`): blocked on Ilan's Swiggy developer application and Swiggy's answers (static IPs, `agentos://` redirect, staging, payment methods, cancellation). ONDC and Zomato ruled out.
- **Nutrition:** labels OCR can't read are refused (no vision fallback); `read_prescription`/`camera_ocr` still ignore EXIF rotation (needs a frozen-replay re-run); a curved barcode can be misread consistently; low-battery NOTIFY says "ran automatically" for user-tapped actions.
- **Calendar:** the confirm sheet follows reversibility, but `block_number` stays irreversible (no unblock tool).
- **Health:** auto-detect unrecorded walks/runs; ONNX activity model (cycling/strength); HR-zone intensity; diagnosis-line extraction from prescriptions; the precaution card on every read; distance/calories once units are confirmed.
- **Camera:** Panorama (parked 2026-11-04, 4 recorded next steps); 9 assist-tip ideas (lens blocked, blurry-shot retake, burst, warm-light WB, night sky, closed eyes, composition, low storage, mirrored selfie text).
- **Web and answers** (`AGENTOS_WEB_AND_ANSWERS_PLAN.md`):
  - "call me a cab" still dials (the call rule runs before the "can't do yet" rule).
  - Qwen2-VL on its own still makes "book a cab" a call; the rules catch it first.
  - Answers come from the 2B model and are sometimes wrong (labelled on every answer).
  - Summaries read only the first 3,000 characters of a page and stop at 110 tokens.
  - Out of scope for now: acting on pages (clicking, typing, submitting), downloads and uploads, per-site camera/mic/location, saved passwords, bookmarks and history search.
- **Compound demo ideas:** prescription → reminders and precautions in one step; missed call → "call back after your meeting"; scanned bill → due-date reminder.

## Human checkpoints (Ilan's review, no code needed)

- Health: `MedicationPrecautions` flag mapping and caution strings; `RecoveryModel` cut-offs; `FitnessGoal` targets and the beginner cap.
- Nutrition: the 24 Indian recipes and 241 aliases, USDA paneer values, household measures, `EnergyModel` constants, `PortionAdvisor` medicine→food table, thresholds and wording, dessert and workout-fuel wording (`WorkoutFuel`: 2 h fed window, 20 min recovery).
- Health compound demos: 75-min prep before the first event, 7.5 h sleep target, +30 min catch-up rule, 06:30–21:00 workout window.
- Prescriptions: re-review `AGENTOS_PRESCRIPTION_SIGNOFF.md` (wording incl. the "Check this matches your prescription" line, proposal rules, dosing asks). The feature is already live; this signs off what ships now.

## Paper track (`AGENTOS_ARXIV_SUBSTANCE_PLAN.md`)

- **Phase E scope decision** awaiting go-ahead, then the Phase A Related Work rewrite.
- Open: Phase C item 3 (registration-gate τ), Phase D items 3 (capture-method confound) and 5 (OCR related-work paragraph).
- **Phase F patent filing** is time-sensitive.

**Permanently out of scope** (unchanged): voicemail, video calling, crowd-sourced spam DB, MMS/RCS (carrier-dependent); Bluetooth profile-level connect (signature permission); live call-screening transcript (no public call-audio API); Health Connect / Samsung Health / Google Fit; AI photo post-processing.

---

## Shipped since 2026-11-05

| Date | PR | What |
|---|---|---|
| 11-06 | #19 | Suggestion mute/unmute by voice, live-traffic fix, free-text music requests, spoken medicine schedules |
| 11-06 | #20, #23 | Voice robustness: closest real actions instead of dead ends; "play a song" asks what to play |
| 11-06 | #21 | **Health section and maps**: Material 3 screens (Today/Trends/Workouts), OpenStreetMap trip preview and places |
| 11-06 | #22, #24 | "Working on it" feedback, model warm-up, naming frequent places; faster voice (prompt cached on disk, more instant rules) |
| 11-09 | #25, #26 | Fixes from real use; suggestion chips that need details pre-fill the input |
| 11-09 | #27 | **Sleep summary** and derived resting heart rate |
| 11-09 | #28 | **Traffic insights**: best time to leave, faster routes, Google Maps hand-off |
| 11-09 | #29 | Compound demo: calendar event → leave-now + workout |
| 11-19 → 12-03 | #30–#33, #37–#39 | **Nutrition** (`AGENTOS_NUTRITION_PLAN.md`): body profile and daily energy target; packaged-food label scan; barcode + Open Food Facts + manual entry; on-device food database (USDA + Indian recipes) and spoken meal logging; plain coffee/tea asks black or with milk; meal photo kept with the meal (dish recognition measured and dropped); portion advice from confirmed medicines and activity; "I had … can I have dessert?" compound; workout ↔ food notes; **Food tab** in Health |
| 11-20 | #34 | CI: CMake 3.31.6 / NDK 27.3 installed; artifact-upload quota no longer fails the build |
| 12-03 | #35, #36 | Classifier: "call" as a noun no longer dials; call target stops at the first linking word |
| 12-03 | #40 | **Your profile** (user level, tap the greeting or "open my profile"): name for the greeting, weight/height/age/sex, fitness goal, daily target, medicines with Remove |
| 12-03 | #41, #42 | Confirm sheet follows each tool's real reversibility (plain "PLEASE CONFIRM" for undoable actions; `save_contact`/`calendar_write` relabelled reversible) |
| 12-03 | #43 | Calendar: "add a meeting tomorrow at 5 pm" handled by rules; clean event titles |
| 12-04 | #44 | Backlog: food ordering via Swiggy (plan only) |
| 12-04 | #45 | Docs: backlog overview and capability summary regenerated |
| 12-04 | #46 | **Leave-now** closed (proactive #5): live heavy-traffic check, local geocoding, exact leave-by, one re-plan |
| 12-04 | #47 | **Prescriptions: ask for dosing that can't be read, never guess**; sign-off sheet; medicine cards end "Check this matches your prescription." |
| 12-04 | #48 | **Look and feel**: direction A "Briefing" home (today tiles, "Needs you" cards with named buttons, Today grid and "You could ask" when empty), tap-to-answer chips on medicine ask cards, home backgrounds (plain, 5 public-domain photos, or your own), one type scale and radii, dark system bars, Places map zoom capped at 19, no off-palette colours; sign-off sheet describes the new cards |
| 12-04 | #49 | Docs: backlog overview regenerated after #45–#47 |
| 12-04 | #50 | **Security pass**: debug receivers require `DUMP`; test number moved to `local.properties`; missed-call auto-text off by default (switch in Your profile; Indian mobiles only, once per number, ≤ 3 a day); no cloud backup or device transfer; Numverify removed, so `caller_id_lookup` is on-device and there's no cleartext exception |
| 12-04 | #51 | **Play the user's own music**: `play_local_music` (108th tool) plays FLAC/MP3/… from the phone's MediaStore, ranked title match, download-site watermarks stripped, rest of the library queued, skip-to-next; a bare "play X" tries a local song before Jamendo. Verified on the F34 (FLAC decoder, 15 queued). Personal test number scrubbed from core tests and docs |
| 12-10 | #52 | Docs: everything brought current after #48–#51; AI Runtime diagrams redrawn for the single Qwen2-VL-2B runtime |
| 12-10 | #54 | **Web browsing**: AgentOS's own browser for any website — `open_website` (domains, bare names via DuckDuckGo's first result), `web_search`, `browser_control`, `read_web_page` (spoken through Piper), `find_in_page`, `clear_browsing_data` (CONFIRM); tabs, no JavaScript bridge, other link schemes blocked, site permissions denied; plain HTTP opens after a warning (108 → 114 tools) |
| 12-10 | #55 | **Open answers**: questions and advice answered by Qwen2-VL on the phone (live topics never guessed, no medicine doses, health/legal/money caveats, "Search the web" chip); requests AgentOS can't do yet say so and are logged as feature requests (`list_feature_requests`); answers stream sentence by sentence onto the screen and into speech (114 → 117 tools) |
| 12-10 | #56 | Open-answers phone tests: 12 questions answered, 10 "can't do yet" requests logged; out-of-scope set now 0 of 10 real actions (9 of 10 in October); ride requests no longer dial; Bluetooth/Wi-Fi on/off accept "the"/"switch"; classify-only debug action |
| 12-10 | #57 | **Web A3**: `summarize_web_page` (streamed into a panel over the browser) and `share_web_page`; "send this page to Priya" and "summarize this page and text it to Priya" end in the SMS confirm sheet; confirm sheet keeps Cancel on screen for long messages and Back cancels it (117 → 119 tools) |

## Shipped 2026-09-24 → 2026-11-05

| Date | PR | What |
|---|---|---|
| 10-29 → 11-03 | #2–#11 | Prescription reading: frozen-replay study; OCR/accelerator experiments; **Qwen2-VL-2B as the only on-device LLM** (prompt caching, mapped vision projector), handwriting re-read, per-line grounding, kill/resume, home-screen progress |
| 11-04 | #12 | **Health & fitness capability**, AgentOS-owned (Health Connect removed): record/auto-detect/log workouts, sleep log and phone-use estimate, recovery + recommendation, goals, medication precautions, BLE heart-rate monitors, daily workout card |
| 11-04 | #13 | **Camera** (Photo/Macro/Video/Portrait, lenses, live assist tips) and **Gallery**; startup sweep of orphaned medication alarms |
| 11-04 | #14 | Camera **hardware Pro controls** (ISO, shutter, focus, WB, flash) and recommended settings; Panorama parked |
| 11-05 | #15, #16 | **Noise watch connector**: decoded protocol, steps/HR/sleep sync into AgentOS's store, all-day HR enabled at connect, clock offset fix |
| 11-05 | #17 | **Health compound demos**: workout + Jamendo mood/tempo music; workout into a free calendar slot; sleep-aware alarm |
| 11-05 | #18 | **Camera compound demo**: document → scan → medicine reminders / calendar card / Scans |

## Shipped earlier (to 2026-09-24)

- **Compound demos:**
  - `make_call_and_save_contact`, `decline_call_with_message`, `callback_last_call`
  - `call_log_query`, `reply_to_last_message`, `read_message_and_call_back`, `who_called_and_texted`
  - `send_sms_and_schedule_call`, `block_and_delete_thread`
  - missed-call auto-text, "text my location"
- **Telephony:**
  - silence unknown callers, dual-SIM, mute/speaker
  - default-Dialer role with `InCallService`/`CallActivity`, dial pad, hold/resume/DTMF
- **Messaging:** contact resolution, log query, reply, group send, mark-read, delete thread, conversation query (default-SMS role).
- **Calendar/Clock/Contacts/Media/Notifications:**
  - date-aware `calendar_write`, timer, next-alarm, native AgentOS alarms
  - contact edit/delete
  - archive.org + IPTV playback with mini player
  - notification clear
- **Connectivity & sensors:** Bluetooth/WiFi status and toggles, sensor queries, SafetyEvaluator.
- **Proactive** (all real-hardware-verified): 1 day-ahead prompting, 2 parking spot, 3 contact briefing, 4 travel routing, 5 leave-now, 6 subscription watch, 7 alarm messages, 11 frequent destinations. Plus the dismiss-streak auto-mute (2026-09-18).
- **Distribution path:** permission-recovery flow, runtime-prompt fallback for startup grants.

## Decisions log

- **Proactive numbering is fixed by citation**, not by tier; a shipped item keeps its number (items 4/5/10 are cited by `AGENTOS_PROACTIVE_LAYER_PLAN.md` Phase 3).
- **Compound cross-service demos are the priority** over single-service depth.
- **No cloud backup** (2026-12-04, #50): health, prescription, places and photo data stay on the phone. **Cleartext:** connectors never use plain HTTP (one that only offers it is dropped); since 2026-12-10 (#54, Ilan) the browser may open a plain-HTTP site after a warning, and a unit test keeps `http://` out of every other code path.
- **Automatic texts to strangers are opt-in** (2026-12-04, #50): missed-call auto-text is off by default and rate-limited, because a spoofed caller ID could otherwise make the phone text numbers an attacker chose.
- **Health data is AgentOS-owned.** Trackers connect via open BLE. The Noise watch's protocol was decoded once from NoiseFit, which is never a runtime dependency.
- **Camera quality comes from hardware controls**, never AI post-processing.
- **Prescription results are in-sample** (one writer). Don't propose new captures from another writer.
- **Nutrition: no AI dish recognition from photos** (measured ~4/15 right, 36–119 s); photos are kept as the meal's record. Health/nutrition data stays on the phone.
- **Food ordering: Swiggy, not ONDC or Zomato** (2026-12-04). ONDC needs a registered business with a server; Zomato's MCP is personal-use only. Swiggy's PKCE sign-in needs no AgentOS server. Backlogged.
- **Confirmations follow real reversibility**: a tool marked `REVERSIBLE` must have an undo.
- **Prescription dosing: ask, never guess** (2026-12-04). An unread or conflicting frequency/duration becomes a question on the card, never a default.
- **UI direction A "Briefing"** (2026-12-04, Ilan), plus tap-to-answer chips and user-selectable backgrounds; standard backgrounds must be CC0/public domain with credits in the repo.
- **Web browsing is browse and read only** (2026-12-10, Ilan): AgentOS never clicks, types or submits on a page; search uses DuckDuckGo's results page; sign-ins are kept until "clear browsing data".
- **Open answers use the on-device model** (2026-12-10): no cloud model; live facts (weather, news, prices, scores) go to a web search instead of a guess; medicine doses are never given; requests AgentOS can't do are logged for the backlog.
