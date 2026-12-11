package com.agentos.core.model

/** Single source of truth for tool-name string constants. */
object ToolNames {
    const val MAKE_CALL = "make_call"
    // Resolves a contact name (or passes a raw number straight through) before
    // MAKE_CALL runs — see ResolveContactTool / TaskGraphBuilder's 2-node make_call graph.
    const val RESOLVE_CONTACT = "resolve_contact"
    // AGENTOS_FEATURE_BACKLOG.md's "text Priya saying I'm on my way and call her in 10
    // minutes" compound demo — unblocked by AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 0's
    // ScheduledIntent primitive, which didn't exist when that item was first written.
    // Deliberately reuses that primitive exactly as-is rather than inventing an
    // auto-executing "deferred action" concept: the deferred call becomes a real SUGGEST
    // card at the requested time (same ScheduledIntentScheduler.schedule() every Phase 1/2
    // feature already uses), which the user taps to approve, itself still hitting
    // MAKE_CALL's own normal CONFIRM gate — "none of them execute without a tap" holds even
    // for a user-authorized deferred call, not just an AgentOS-initiated proposal. See
    // ScheduleDelayedCallExecutor.
    const val SCHEDULE_DELAYED_CALL = "schedule_delayed_call"
    const val SEND_SMS = "send_sms"
    const val READ_CONTACTS = "read_contacts"
    // Writes a new local contact (name + number) — "with user prompt" per the product ask, so
    // it's CONFIRM-gated same as CALENDAR_WRITE. See SaveContactExecutor.
    const val SAVE_CONTACT = "save_contact"
    // ContentResolver.delete on ContactsContract.RawContacts by id (resolved via
    // ResolveContactTool's "contactId", same as make_call/send_sms's own "number") — see
    // DeleteContactExecutor.
    const val DELETE_CONTACT = "delete_contact"
    // Updates an existing local contact's number and/or name via ContentResolver.update —
    // same "contactId" resolution as DELETE_CONTACT. See UpdateContactExecutor.
    const val UPDATE_CONTACT = "update_contact"
    // Saved-contact + local block-list check, on-device only — see CallerIdLookupExecutor.
    const val CALLER_ID_LOOKUP = "caller_id_lookup"
    // Adds a number to the local spam/block list — CONFIRM-gated ("with user confirmation" per
    // the product ask). See BlockNumberExecutor.
    const val BLOCK_NUMBER = "block_number"
    // TelecomManager.acceptRingingCall() — see AnswerCallExecutor. #5 of the call-capability
    // ask ("call answer/reject"), the item CALLER_ID_LOOKUP/BLOCK_NUMBER (#6/#7) left pending.
    const val ANSWER_CALL = "answer_call"
    // TelecomManager.endCall() while ringing — see RejectCallExecutor.
    const val REJECT_CALL = "reject_call"
    // AudioManager.setMicrophoneMute()/setSpeakerphoneOn() during an active call — Telephony
    // Tier 1 (2026-09-01, see AGENTOS_FEATURE_BACKLOG.md). No default-Dialer/InCallService role
    // needed, unlike hold/DTMF/live call-screening (Tier 2) — these are universal AudioManager
    // controls, same "control the real stream, not a specific role" reasoning
    // SET_MEDIA_VOLUME/CANCEL_ALARM's own STREAM_MUSIC/STREAM_ALARM calls document for
    // themselves. 4 discrete no-param tools, not 2 tools with a boolean param — same shape
    // PAUSE_MEDIA/RESUME_MEDIA already use over here. See CallAudioExecutors.kt.
    const val MUTE_CALL = "mute_call"
    const val UNMUTE_CALL = "unmute_call"
    const val SPEAKERPHONE_ON = "speakerphone_on"
    const val SPEAKERPHONE_OFF = "speakerphone_off"
    // AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2, Phase 3 — needs the InCallService/Dialer-role
    // lift MUTE_CALL/SPEAKERPHONE_ON above don't; see CallControlActions.holdCall/resumeCall.
    // Two discrete tools, not one toggle param — same "MUTE_CALL/UNMUTE_CALL as separate tools"
    // shape this file already uses just above, for the same reason: a spoken "put the call on
    // hold" and "take it off hold" are two distinct, unambiguous phrasings.
    const val HOLD_CALL = "hold_call"
    const val RESUME_CALL = "resume_call"
    // Merges the current call with a second, currently-held/waiting call — only meaningful with
    // two live calls; see CallControlActions.mergeCalls. No params: like ANSWER_CALL/REJECT_CALL,
    // there is at most one real "the other call" this can mean.
    const val MERGE_CALLS = "merge_calls"
    // Call.playDtmfTone() — sends one or more DTMF digits during an active call (IVR
    // navigation). "digits" param is the literal string to send (e.g. "1234#") — see
    // SendDtmfExecutor.
    const val SEND_DTMF = "send_dtmf"
    // Persisted on/off policy read by AgentOsCallScreeningService alongside its existing
    // SpamListStore check — same Tier 1 batch, "extends the AgentOsCallScreeningService role
    // already held, one more policy alongside the spam-list check it already does" per
    // AGENTOS_FEATURE_BACKLOG.md. Android's CallScreeningService can only allow/disallow before
    // ringing, not silently divert to voicemail — "silencing" here means the same real reject
    // BLOCK_NUMBER's spam path already uses, just gated on "not a saved contact" instead of "on
    // the spam list". See UnknownCallerPolicy.
    const val SILENCE_UNKNOWN_CALLERS = "silence_unknown_callers"
    const val STOP_SILENCING_UNKNOWN_CALLERS = "stop_silencing_unknown_callers"
    // Resolves "the call" (whatever's currently ringing) into a real number — internal
    // plumbing for decline_call_with_message's task graph, same role RESOLVE_CONTACT plays for
    // MAKE_CALL. See ResolveRingingNumberExecutor / CurrentRingingCall.
    const val RESOLVE_RINGING_NUMBER = "resolve_ringing_number"
    // Real android.provider.CallLog.Calls query ("who called me", "any missed calls", "call
    // log") — see CallLogLookup / CallLogQueryExecutor.
    const val CALL_LOG_QUERY = "call_log_query"
    // Resolves "them"/"that call" in callback_last_call into the most recent call-log entry's
    // number — internal plumbing, same role RESOLVE_RINGING_NUMBER plays for
    // decline_call_with_message but reading history instead of live ringing state. See
    // CallLogLookup / ResolveLastCallerExecutor.
    const val RESOLVE_LAST_CALLER = "resolve_last_caller"
    // Real content://sms query ("read my messages", "any new texts", "who texted me") — see
    // SmsLogLookup / MessageLogQueryExecutor.
    const val MESSAGE_LOG_QUERY = "message_log_query"
    // Resolves "that"/"the last text" in reply_to_last_message into the most recent inbound
    // SMS's sender address — internal plumbing, same role RESOLVE_LAST_CALLER plays for
    // callback_last_call but reading the SMS provider instead of the call log. See
    // SmsLogLookup / ResolveLastMessageSenderExecutor.
    const val RESOLVE_LAST_MESSAGE_SENDER = "resolve_last_message_sender"
    // Marks every currently-unread inbound SMS as read — the "unread messages" summary card's
    // "Clear all" action. Attempts a real content://sms READ=1 update (works only if AgentOS is
    // ever made the default SMS app — a real Android restriction, not a bug) AND unconditionally
    // records each message in a local "seen" table so message_log_query(filter="unread") is
    // honest about what AgentOS itself has cleared either way. See MarkMessagesReadExecutor.
    const val MARK_MESSAGES_READ = "mark_messages_read"
    // AGENTOS_FEATURE_BACKLOG.md Messaging Tier 2 — real ContentResolver.delete on content://sms
    // by thread (all messages to/from one resolved address), not just the local "seen" table
    // mark_messages_read falls back to. Genuinely restricted to the default SMS app — unlike
    // mark_messages_read there's no honest local-only fallback for a delete (a message that
    // still exists in the real inbox isn't actually "deleted"), so this tool is only reachable
    // once AgentOS holds that role. See DeleteMessageThreadExecutor.
    const val DELETE_MESSAGE_THREAD = "delete_message_thread"
    // Real content://sms query, both inbox and sent, for one resolved address — "show me my
    // whole conversation with Priya", distinct from message_log_query's own filter="last"/
    // "unread"/"all" (inbox-only, most-recent-first). Chronological (oldest first), the way a
    // real conversation reads. See ConversationQueryExecutor.
    const val CONVERSATION_QUERY = "conversation_query"
    // ContentResolver.delete on content://call_log/calls by id — the home-screen notifications
    // summary's "delete" action on a missed-call entry. IRREVERSIBLE/CONFIRM, needs
    // WRITE_CALL_LOG. See DeleteCallLogEntryExecutor.
    const val DELETE_CALL_LOG_ENTRY = "delete_call_log_entry"
    const val CALENDAR_READ = "calendar_read"
    const val CALENDAR_WRITE = "calendar_write"
    // ContentResolver.delete on CalendarContract.Events by id — the home-screen reminders
    // summary's "delete" action on a calendar event. IRREVERSIBLE/CONFIRM, same tier as
    // SAVE_CONTACT. Deleting a recurring event's base row removes the whole series (real,
    // documented Calendar Provider behavior). See DeleteCalendarEventExecutor.
    const val DELETE_CALENDAR_EVENT = "delete_calendar_event"
    const val SET_ALARM = "set_alarm"
    const val CANCEL_ALARM = "cancel_alarm"
    // AlarmClock.ACTION_SET_TIMER — distinct from SET_ALARM (a countdown, not a clock time),
    // same "dispatch to whatever app handles it" caveat. See SetTimerExecutor.
    const val SET_TIMER = "set_timer"
    // AlarmManager.getNextAlarmClock() — the real, honest scope here: Android has no public
    // API to list *all* alarms (they live in the Clock app's own private DB), only the
    // system-wide next AlarmClockInfo across whatever app(s) scheduled one via
    // setAlarmClock(), which is what the stock Clock app's user-visible alarms use. See
    // NextAlarmQueryExecutor.
    const val NEXT_ALARM_QUERY = "next_alarm_query"
    const val READ_NOTIFICATIONS = "read_notifications"
    // NotificationListenerService.cancelAllNotifications() — the real status-bar tray's own
    // "Clear all" action, gated the same way READ_NOTIFICATIONS is (fails honestly if the
    // listener AppOps toggle was never granted). See ClearNotificationsExecutor.
    const val CLEAR_NOTIFICATIONS = "clear_notifications"
    const val GET_LOCATION = "get_location"
    // Proactive-only for now (AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 2) — no classifier
    // rule routes to this; it's only ever reached via a SUGGEST card's stored TaskGraph
    // (ParkingSpotMemory), ScheduledIntentScheduler.approve()'s real call into
    // AgentFlowController.submitDirectAction. A voice "where's my car" retrieval query is a
    // natural follow-up, deliberately not built in this pass.
    const val SAVE_PARKING_SPOT = "save_parking_spot"
    // AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md Phase 1 — resolves+launches a real geo:
    // ACTION_VIEW intent, letting Android's own chooser pick whatever maps app is installed
    // (same "let the OS resolve it" precedent the Dialer-role work's tel:/ACTION_DIAL intents
    // already established — no hardcoded Google Maps dependency). Reachable both as a direct
    // voice command ("navigate to the gym") and as a SUGGEST card's stored TaskGraph
    // (TravelRoutingPrompt). params: lat, lng, label. See OpenNavigationExecutor.
    const val OPEN_NAVIGATION = "open_navigation"
    // Internal plumbing for OPEN_NAVIGATION — resolves a spoken/typed place name (e.g. "the
    // gym") to real coordinates via GeocodingConnector (Nominatim), same "resolve first, act
    // second" role RESOLVE_CONTACT plays for MAKE_CALL. Not reached when OPEN_NAVIGATION is
    // instead built directly from already-known coordinates (TravelRoutingPrompt's own
    // SUGGEST-card TaskGraph already has them from its own geocode step).
    const val RESOLVE_PLACE = "resolve_place"
    // Traffic insights for a trip (2026-11-09): live drive time vs usual, the biggest hold-up,
    // faster alternative routes, and the best time to leave (TomTom predicted traffic), or
    // leave-by for "to reach by 6 pm". Speaks the summary and opens the trip preview. Built as
    // resolve_place -> traffic_insights. params: lat, lng, label (from resolve_place), by (optional clock time).
    const val TRAFFIC_INSIGHTS = "traffic_insights"
    // AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md Phase 1 — saves the device's current
    // location under a user-voiced nickname ("save this place as the gym"). params: label
    // only; lat/lng come from AgentContext.location directly (same live-read pattern
    // GET_LOCATION already uses), not from a param. RESOLVE_PLACE checks this store before
    // ever falling back to a real Nominatim geocode — a personal nickname isn't something any
    // geocoding API could resolve on its own. See SaveNamedPlaceExecutor.
    const val SAVE_NAMED_PLACE = "save_named_place"
    const val CAMERA_OCR = "camera_ocr"
    // Lists recently captured camera_ocr photos (persisted, see PhotoStore) for the "view my
    // photos" gallery. Read-only, no camera session opened — unlike CAMERA_OCR itself.
    const val VIEW_PHOTOS = "view_photos"
    // Real Camera2 Extensions query (Bokeh/HDR/Night/Face Retouch/Auto — not every
    // device supports any), falling back to raw aperture/focus-distance
    // characteristics. See CameraCapabilitiesExecutor.
    const val CAMERA_CAPABILITIES = "camera_capabilities"
    // Real MiniLM-embedding + cosine-similarity executor — see MemorySearchExecutor.
    const val MEMORY_SEARCH = "memory_search"
    // RESOLVE_MEDIA_PROVIDER (Spotify/Jamendo picker) and PLAY_MEDIA/PLAY_VIDEO (Jamendo-search/
    // Pixabay-direct playback) used to live here — removed entirely 2026-08-24 per the product
    // decision to keep only archive.org as a reachable playback option, see
    // AGENTOS_FEATURE_BACKLOG.md. JamendoConnector/PixabayConnector themselves are untouched:
    // PLAY_ARCHIVE_MEDIA below still routes real audio/video through them.
    // Real archive.org connector (advancedsearch.php -> metadata -> a stable
    // archive.org/download/<id>/<file> URL, verified live 2026-08-21) — DRM-free like
    // Jamendo/Pixabay, so this plays natively too, routed to JamendoPlaybackService for
    // audio or PixabayConnector's player for video depending on "category". Single node,
    // no resolve/clarify step: naming "archive"/"archive.org" in the utterance is already
    // unambiguous. See PlayArchiveMediaExecutor / ArchiveOrgConnector.
    const val PLAY_ARCHIVE_MEDIA = "play_archive_media"
    // Songs stored on the phone (MediaStore audio: FLAC, MP3, …), played on-device through
    // the same media3 service as Jamendo. Optional "query" (title/artist/album); without one it
    // plays the whole library shuffled. See LocalMusicExecutor. Added 2026-12-04.
    const val PLAY_LOCAL_MUSIC = "play_local_music"
    // Real, live-sampled "what's available" query — scrapes a real sample of matching items
    // via archive.org's services/search/v1/scrape endpoint (advancedsearch.php's own facet
    // params are broken — verified 2026-08-21, every facet_field naming variant tried
    // returned UNSUPPORTED_VALUE) and tallies their real subject tags client-side. Presented
    // as "commonly tagged as", not an authoritative genre taxonomy — there's no ground truth
    // for that on a user-tagged corpus, same honesty bar NEXT_ALARM_QUERY's "no public API to
    // list all alarms" caveat already documents. See ArchiveOrgConnector#queryGenres.
    const val ARCHIVE_GENRE_QUERY = "archive_genre_query"
    // Real live TV/radio streaming via iptv-org's own public, DRM-free (Unlicense) catalog
    // of user-submitted stream URLs (github.com/iptv-org/iptv) — a second real playback
    // source alongside archive.org, not a replacement for it. Same dual-path routing as
    // PLAY_ARCHIVE_MEDIA: audio via JamendoPlaybackService, video via PixabayConnector's
    // player — the SAME stream URL either way here (unlike archive.org's separate audio/
    // video catalogs), since mediaType is purely a rendering choice (watch vs. listen), not
    // a search facet. Single node, no resolve/clarify step: naming "iptv"/"live tv" in the
    // utterance is already unambiguous, same reasoning PLAY_ARCHIVE_MEDIA documents for
    // "archive"/"archive.org" — except IPTV never became a bare "play X"/"watch X" default
    // (that stays archive.org, see AGENTOS_FEATURE_BACKLOG.md's 2026-08-24 entry), so this
    // one keeps requiring the explicit trigger word. See PlayIptvMediaExecutor / IptvConnector.
    const val PLAY_IPTV_MEDIA = "play_iptv_media"
    // Real transport controls for whatever's currently playing — archive.org audio (via
    // JamendoConnector) or video (via PixabayConnector) — see NowPlayingRegistry. SILENT
    // ("playback itself isn't risky") and, separately, the same "live moment, no CONFIRM"
    // reasoning ANSWER_CALL/REJECT_CALL document — a pause/skip command mid-playback can't
    // wait on a tap. PAUSE/RESUME/STOP fail gracefully ("nothing is playing") when
    // NowPlayingRegistry has nothing active; SKIP additionally needs a next candidate from
    // the active connector's last search (or, for Spotify, its own real queue).
    const val PAUSE_MEDIA = "pause_media"
    const val RESUME_MEDIA = "resume_media"
    const val STOP_MEDIA = "stop_media"
    const val SKIP_MEDIA = "skip_media"
    // Universal — unlike the 4 above, doesn't need NowPlayingRegistry at all:
    // AudioManager.setStreamVolume(STREAM_MUSIC, ...) controls whatever's actually making
    // sound regardless of which playback path produced it, same real pattern
    // CancelAlarmExecutor already uses for STREAM_ALARM. See SetMediaVolumeExecutor.
    const val SET_MEDIA_VOLUME = "set_media_volume"
    // Real step-counter (Sensor.TYPE_STEP_COUNTER) + the existing ActivityClassifier
    // combined into one read-only insight. See FitnessInsightsExecutor.
    const val FITNESS_INSIGHTS = "fitness_insights"
    // Read-only: battery level, network online/offline, deviceInPocket — all already
    // populated passively by SensorFusionService into AgentContext, just not previously
    // exposed as an agent-invocable query. See DeviceStatusQueryExecutor.
    const val DEVICE_STATUS_QUERY = "device_status_query"
    // Real BluetoothAdapter read: isEnabled + bonded (paired) device names. See
    // BluetoothStatusQueryExecutor.
    const val BLUETOOTH_STATUS_QUERY = "bluetooth_status_query"
    // Real BluetoothAdapter.ACTION_REQUEST_ENABLE dispatch — same "fire the system UI, don't
    // wait for a result" shape SET_TIMER uses for ACTION_SET_TIMER. There is no equivalent
    // request-to-disable intent (see BLUETOOTH_OFF); this one only turns Bluetooth on.
    const val BLUETOOTH_ON = "bluetooth_on"
    // Real BluetoothAdapter.disable() attempt — unlike BLUETOOTH_ON, Android has no
    // user-facing "request disable" intent for a non-privileged app; this calls the direct
    // API. Real F34 hardware verification (2026-09-02) confirmed it actually works on this
    // device — genuinely powers the radio off, not just returns success — despite
    // disable() being BLUETOOTH_PRIVILEGED-gated on AOSP since API 31 (a signature
    // permission Device Owner's silent-grant can't normally reach). See
    // BluetoothOffExecutor's kdoc for the finding.
    const val BLUETOOTH_OFF = "bluetooth_off"
    // Real WifiManager + ConnectivityManager read: isWifiEnabled, whether the active network's
    // transport is actually WIFI (not just any network), SSID/signal when connected. See
    // WifiStatusQueryExecutor.
    const val WIFI_STATUS_QUERY = "wifi_status_query"
    // Real WifiManager.setWifiEnabled(true) attempt — unlike BLUETOOTH_ON, no system consent
    // dialog exists or is needed here: setWifiEnabled() has been a no-op for regular apps since
    // API 29, but Device Owner/Profile Owner apps are a documented exception (unlike Bluetooth's
    // enable()/disable(), which has no such carve-out) — AgentOS being Device Owner on the F34
    // means this is expected to actually work, not just fire a UI and hope. See WifiOnExecutor.
    const val WIFI_ON = "wifi_on"
    const val WIFI_OFF = "wifi_off"
    // Real WifiManager#addNetworkPrivileged + #enableNetwork — connects to a specific network
    // by SSID (optional password; absent means open network). addNetworkPrivileged is API 30+
    // and, per its own Android docs, explicitly requires the caller be Device Owner/Profile
    // Owner/system/a carrier app — a real, documented exception unlike the WIFI_ON/WIFI_OFF
    // Device Owner carve-out, which is Android's more general (undocumented at the disable()
    // call site) toggle behavior. See WifiConnectExecutor.
    const val WIFI_CONNECT = "wifi_connect"

    // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 1 — captures+OCRs a photographed
    // prescription (same CameraX/Tesseract pipeline CAMERA_OCR uses) and hands the raw text to
    // PrescriptionParser (few-shot Gemma extraction), proposing one SUGGEST card per medication
    // found via MedicineScheduleMemory. This is a distinct tool from CAMERA_OCR, not a mode flag
    // on it — the classifier rule ("scan my prescription") is what picks this route instead of
    // plain camera_ocr, same "distinct action, same underlying capture" shape ANSWER_CALL/
    // REJECT_CALL have relative to a bare phone call. See ReadPrescriptionExecutor.
    const val READ_PRESCRIPTION = "read_prescription"
    // The medicine-schedule SUGGEST card's approval action — creates real recurring
    // AlarmManager alarms (one per computed dose time) plus a MedicationScheduleEntity row so
    // DELETE_MEDICATION_SCHEDULE has something to act on later. SILENT, same reasoning
    // SAVE_PARKING_SPOT documents: the SUGGEST card tap IS the confirmation. See
    // SetMedicationScheduleExecutor.
    const val SET_MEDICATION_SCHEDULE = "set_medication_schedule"
    // The explicit on-device delete control the plan calls for, given this is health data —
    // cancels every alarm SET_MEDICATION_SCHEDULE registered for this record and removes the
    // row. CONFIRM-gated like DELETE_CALENDAR_EVENT/DELETE_CALL_LOG_ENTRY — a real, deliberate
    // user action from the home-screen medication summary, not proposed by AgentOS itself. See
    // DeleteMedicationScheduleExecutor.
    const val DELETE_MEDICATION_SCHEDULE = "delete_medication_schedule"

    // AGENTOS_HEALTH_FITNESS_PLAN.md — AgentOS's own health capability (no Health Connect /
    // Samsung Health / Google Fit). All SILENT, SELF_ONLY, reversible local writes/reads except
    // CLEAR_HEALTH_PRECAUTIONS. See com.agentos.core.health for the pure decision logic.
    // Starts a foreground recording session (steps, cadence, optional BLE heart rate); "type" is
    // optional — omitted means auto-detect from cadence at stop. See StartWorkoutExecutor.
    const val START_WORKOUT = "start_workout"
    // Ends the active session, saves it as a workout. Optional "intensity" ("it was hard").
    const val STOP_WORKOUT = "stop_workout"
    // Manual entry for a workout the phone didn't record ("I did 45 minutes of yoga").
    const val LOG_WORKOUT = "log_workout"
    // Manual sleep entry ("I slept 6 hours") — always wins over the phone-use estimate.
    const val LOG_SLEEP = "log_sleep"
    // Goals 3–6: readiness + next-workout recommendation. healthAdvisory (disclaimer appended).
    const val WORKOUT_RECOMMENDATION = "workout_recommendation"
    // Goal 5: this week's progress against the user's fitness goal.
    const val FITNESS_PROGRESS = "fitness_progress"
    const val SET_FITNESS_GOAL = "set_fitness_goal"
    // Goal 2: scans for and remembers a standard Bluetooth Heart Rate Service (0x180D) device.
    const val CONNECT_HEART_RATE_MONITOR = "connect_heart_rate_monitor"
    // Goal 2: pulls steps, heart rate and sleep off a connected fitness watch (the Noise
    // Pulse Go Buzz's decoded protocol, health/noise) into AgentOS's own store. Read-only on the
    // watch apart from setting its clock.
    const val SYNC_FITNESS_TRACKER = "sync_fitness_tracker"
    // "check my heart rate": the latest reading from the connected watch (synced if stale),
    // or one live reading from a paired 0x180D strap. Read-only.
    const val HEART_RATE_QUERY = "heart_rate_query"
    // "how did I sleep": last night's sleep with the watch's stages/score and the derived resting
    // heart rate against the personal baseline (syncs the watch first if stale). Read-only.
    const val SLEEP_SUMMARY = "sleep_summary"
    // Opens the Health section (Today / Trends / Workouts tabs). SILENT, read-only UI.
    const val OPEN_HEALTH = "open_health"
    // Asks "what would you like to listen to?" when a music request is too vague ("play a song").
    const val CHOOSE_MUSIC = "choose_music"
    // Opens the Places map (saved + frequent places, parking spot, one-tap routes). Optional
    // "tab". SILENT, read-only UI; navigation itself still goes through open_navigation's preview.
    const val OPEN_PLACES = "open_places"
    // Opens "Your profile" — the phone owner's name, body details, fitness goal and the medicines
    // suggestions account for. User level, not inside any one feature. SILENT, read-only UI.
    const val OPEN_PROFILE = "open_profile"
    // AGENTOS_NUTRITION_PLAN.md Phase 0/1 — nutrition. All self-only health data.
    // "I'm 34, male, 175 cm, 72 kg": weight/height/age/sex for the energy target. Slot "text".
    const val SET_BODY_PROFILE = "set_body_profile"
    // Today's intake against today's energy target (profile + steps + workouts + goal). Read-only.
    const val NUTRITION_TODAY = "nutrition_today"
    // Camera → nutrition panel OCR → "how much did you have?" card. CONFIRM_ONCE (viewfinder).
    // Phase 1 reads packaged-food labels only; the plate path joins in Phase 4.
    const val SCAN_FOOD = "scan_food"
    // Logs an amount of a scanned food ("foodId" + "amount", or "portion": whole/half/serving[s]).
    const val LOG_MEAL = "log_meal"
    // Deletes the most recently logged meal. CONFIRM — health data, explicit delete.
    const val DELETE_MEAL = "delete_meal"
    // Phase 2: the manual-entry card's Save — values typed from the pack (per 100 g/ml), saved under
    // the scan's barcode. Card-only (no voice rule). SILENT: the user just typed them.
    const val ENTER_FOOD_LABEL = "enter_food_label"
    // Phase 3: a spoken meal ("I had 2 rotis and a katori of dal") → foods matched in the on-device
    // food database → a draft card to check. Logs nothing by itself. Slot "text".
    const val LOG_FOOD_ITEMS = "log_food_items"
    // Phase 3: the draft card's "Log meal" — "items" = "foodId@grams|…", optional "mealType".
    const val CONFIRM_MEAL = "confirm_meal"
    // Phase 4: "take a photo of my lunch" — the meal's photo (live viewfinder, CONFIRM_ONCE), kept
    // with the meal the user then describes. The photo is a record; it isn't read for dishes
    // (the on-device vision model wasn't accurate enough on real plates, 2026-12-03).
    const val CAPTURE_MEAL_PHOTO = "capture_meal_photo"
    // Phase 5: "what should I eat for dinner?" — today vs the target, plus confirmed medicines'
    // food rules (FoodPrecautions). SILENT, read-only, healthAdvisory.
    const val PORTION_ADVICE = "portion_advice"
    // Health compound demos (AGENTOS_HEALTH_FITNESS_PLAN.md): read-only planning nodes whose
    // outputs flow by context-merge into another service's tool — plan_workout_slot →
    // calendar_write (title/startMillis/endMillis), plan_wake_time → set_alarm
    // (hour/minute/label/message). Decisions live in core health/HealthCompoundPlanning.kt.
    const val PLAN_WORKOUT_SLOT = "plan_workout_slot"
    const val PLAN_WAKE_TIME = "plan_wake_time"
    // Health → media: music matched to the workout (type from start_workout's output via the
    // context-merge). Jamendo tag + tempo search when JAMENDO_CLIENT_ID is configured, else
    // archive.org netlabel music.
    const val PLAY_WORKOUT_MUSIC = "play_workout_music"
    // Goal 6: the medication-precaution SUGGEST card's approval action — records a user-confirmed
    // drug-class precaution. SILENT, same "the SUGGEST tap IS the confirmation" reasoning
    // SET_MEDICATION_SCHEDULE documents.
    const val CONFIRM_HEALTH_PRECAUTION = "confirm_health_precaution"
    // Deletes every confirmed precaution — health data, so an explicit, CONFIRM-gated control.
    const val CLEAR_HEALTH_PRECAUTIONS = "clear_health_precautions"

    // AGENTOS_CAMERA_PLAN.md — opens AgentOS's own full-screen camera (live assist tips, modes
    // Photo/Macro/Video, lenses 0.5×/1×/2×/selfie). Optional "mode" (PHOTO/MACRO/VIDEO) and "lens"
    // (MAIN/ULTRAWIDE/FRONT). SILENT: opening a viewfinder captures nothing by itself.
    const val OPEN_CAMERA = "open_camera"
    // Opens the full-screen Gallery (every photo/video on the phone via MediaStore, plus OCR scans).
    // Optional "album" (ALL/AGENTOS/CAMERA/VIDEOS/SCREENSHOTS/SCANS).
    const val OPEN_GALLERY = "open_gallery"
    // Camera compound demo: reads a page (the camera's staged capture, or a headless one) and
    // routes it — prescription → medicine-reminder SUGGEST cards (the read_prescription flow),
    // a dated notice/appointment → an "add to calendar" SUGGEST card, anything else → saved to
    // Scans. Decisions in core camera/DocumentReader.kt. CONFIRM_ONCE like camera_ocr.
    const val SCAN_DOCUMENT = "scan_document"
    // AGENTOS_PROACTIVE_BACKLOG.md item 12 — the user's own control over proactive SUGGEST
    // categories (core proactive/SuggestionCategories.kt names them). "category" is a feature key
    // from that table, or "all" for unmute. SILENT and reversible: muting only stops future cards.
    const val MUTE_SUGGESTIONS = "mute_suggestions"
    const val UNMUTE_SUGGESTIONS = "unmute_suggestions"
    const val LIST_MUTED_SUGGESTIONS = "list_muted_suggestions"

    // AGENTOS_WEB_AND_ANSWERS_PLAN.md Part A — AgentOS's own browser (a WebView screen). All
    // SILENT except clear_browsing_data: opening, navigating and reading change nothing outside
    // the browser. AgentOS never clicks, types or submits on a page; the person does.
    // "open bbc.com" / "open wikipedia": slot "address" (a domain, URL or bare site name; empty
    // just shows the browser). Resolved by core web/WebAddress.
    const val OPEN_WEBSITE = "open_website"
    // "search the web for X": DuckDuckGo's results page in the browser. Slot "query".
    const val WEB_SEARCH = "web_search"
    // back / forward / reload / scroll_up / scroll_down / new_tab / close_tab / close. Slot "action".
    const val BROWSER_CONTROL = "browser_control"
    // Reads the open page's main text aloud through Piper; slot "action" = "stop" stops it.
    const val READ_WEB_PAGE = "read_web_page"
    // Highlights a word or phrase on the open page and says how many matches. Slot "text".
    const val FIND_IN_PAGE = "find_in_page"
    // Cookies, site storage, cache, history and HTTP allowances. CONFIRM: it signs you out of sites.
    const val CLEAR_BROWSING_DATA = "clear_browsing_data"

    // AGENTOS_WEB_AND_ANSWERS_PLAN.md Part B — open answers. All SILENT and self-only.
    // A question or request for advice no other tool handles: Qwen2-VL answers (core
    // assistant/OpenAnswers guards it). Slot "question" (the request as said).
    const val ANSWER_QUESTION = "answer_question"
    // Something to *do* that AgentOS can't yet ("order a pizza"): says so and logs it as a
    // future-feature candidate. Slots "request" (as said) and "what" (short: "order food").
    const val UNSUPPORTED_REQUEST = "unsupported_request"
    // "what have I asked for that you can't do yet": the logged requests, most asked first.
    const val LIST_FEATURE_REQUESTS = "list_feature_requests"
    // AGENTOS_WEB_AND_ANSWERS_PLAN.md Phase A3. summarize_web_page: the open page's main text
    // summarized by Qwen2-VL on the phone (shown and spoken; with a recipient, also handed to
    // send_sms as "message"). share_web_page: the open page's title and link as "message", for
    // "send this page to Priya" — read-only, the SMS keeps its own CONFIRM.
    const val SUMMARIZE_WEB_PAGE = "summarize_web_page"
    const val SHARE_WEB_PAGE = "share_web_page"

    // Reserved — depends on further Layer 3 (AI Runtime) work, no executor yet.
    const val SUMMARIZE_TEXT = "summarize_text"
}
