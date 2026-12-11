package com.agentos.core.model

/**
 * The mobile-native feature area an intent belongs to. SETTINGS (change_setting,
 * set_timer) remains dropped — no real tool exists for it yet, so that route stays
 * disabled rather than kept simulated (see docs/ARCHITECTURE.md). MEDIA covers
 * `play_archive_media`/`pause_media`/etc — real archive.org playback via
 * JamendoConnector/PixabayConnector (see PlayArchiveMediaExecutor) — and, since 2026-08-31,
 * `play_iptv_media`, a second real playback source (github.com/iptv-org/iptv live TV/radio)
 * routed through the exact same two connectors (see PlayIptvMediaExecutor/IptvConnector).
 * `play_media`/`play_video` (Spotify/Jamendo-search/Pixabay-direct) used to live here too,
 * removed 2026-08-24 as reachable user options, see AGENTOS_FEATURE_BACKLOG.md. MEMORY is the
 * Context DB's Tier 3 semantic recall (see MemorySearchExecutor). FITNESS is the real
 * step-counter + activity-classifier insight (see FitnessInsightsExecutor). DEVICE is
 * the other passively-collected AgentContext fields (battery, network, proximity)
 * surfaced as a query, distinct from FITNESS's steps/activity (see
 * DeviceStatusQueryExecutor). CONNECTIVITY is real radio control (Bluetooth so far) —
 * distinct from DEVICE's passive AgentContext reads: these are live BluetoothAdapter
 * calls, not sensor-snapshot fields (see BluetoothExecutors.kt). WEB is AgentOS's own browser
 * (AGENTOS_WEB_AND_ANSWERS_PLAN.md Part A): open a site, search, navigate, read a page aloud.
 * ASSISTANT is Part B: answers from the on-device model, and requests AgentOS can't do yet.
 */
enum class Domain { TELEPHONY, MESSAGING, CLOCK, CONTACTS, CALENDAR, LOCATION, NOTIFICATIONS, CAMERA, MEDIA, MEMORY, FITNESS, DEVICE, CONNECTIVITY, WEB, ASSISTANT, UNKNOWN }

/**
 * The output of intent classification: what the user wants, plus any slots pulled from the
 * text. [confidence] is null for the rule-based path (not applicable — an exact regex match
 * has no notion of confidence) and a real self-reported 0-1 score from an LLM path (Gemma/Qwen)
 * — see ConfidenceFallbackIntentClassifier for how it's used.
 */
data class ClassifiedIntent(
    val domain: Domain,
    val action: String,
    val slots: Map<String, String> = emptyMap(),
    val rawText: String,
    val confidence: Float? = null,
)
