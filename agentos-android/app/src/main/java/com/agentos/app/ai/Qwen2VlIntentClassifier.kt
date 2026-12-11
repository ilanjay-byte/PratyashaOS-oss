package com.agentos.app.ai

import android.content.Context
import android.util.Log
import com.agentos.core.classify.IntentClassifier
import com.agentos.core.model.ClassifiedIntent
import com.agentos.core.model.Domain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val TAG = "Qwen2VlIntentClassifier"

private const val GRAMMAR_ASSET = "grammars/classify.gbnf"

/**
 * Supported domain/action pairs are meant to mirror
 * [com.agentos.core.classify.RuleBasedIntentClassifier]'s rule table, so the LLM's coverage
 * is a superset of the fast path, not a mismatch — that invariant broke for real 2026-08-24:
 * play_media/play_video were removed from the rule table (and the product entirely, see
 * AGENTOS_FEATURE_BACKLOG.md) along with their tools, but this prompt still taught the model
 * they existed. Real hardware symptom: "Play ilayaraja songs" (no rule match, since it doesn't
 * say "archive") fell through to this classifier, which — cut loose from its own stale
 * MEDIA/play_media anchor — hallucinated CAMERA/camera_ocr instead and opened the camera.
 * Fixed by replacing play_media/play_video with the real play_archive_media/
 * archive_genre_query entries below, so "play X" phrasing that doesn't literally say
 * "archive" still routes somewhere real via this fallback instead of free-associating.
 * NOT a full audit against the rule table — the many compound telephony/messaging actions
 * (make_call_and_save_contact, who_called_and_texted, etc.) were already missing from this
 * list before today and still are; fixing the actively-wrong entries this session's own
 * change created, not attempting that larger, separate cleanup here.
 *
 * Few-shot examples added after AGENTOS_F34_DEVICE_PLAN.md Phase 2's real-hardware audit
 * caught both this and QwenIntentClassifier's identical-in-spirit prompt consistently
 * failing their own canonical example ("call mom" -> UNKNOWN instead of TELEPHONY/
 * make_call) — root-caused to the model parroting the single literal fallback JSON that
 * used to sit right before the query as the nearest, most memorable example, rather than
 * reasoning across the domain table above it. Fix is two-part: (1) show several worked
 * examples spanning different domains so there's no single dominant JSON blob to copy,
 * and (2) express the UNKNOWN case as one more worked example rather than a standalone
 * "if it doesn't match, output X" instruction with the exact target JSON spelled out —
 * that instruction was very plausibly the attractor itself.
 */
private const val SYSTEM_PROMPT = """You are AgentOS's intent classifier. Read the user's request and output ONLY a JSON object with this exact shape: {"domain": "<DOMAIN>", "action": "<action>", "slots": {...}, "confidence": <0-1>}

Supported domain/action pairs and their slots:
- TELEPHONY / make_call - slots: target (a contact name OR a phone number mentioned in the text)
- MESSAGING / send_sms - slots: target (a contact name OR a phone number mentioned in the text), message
- CLOCK / set_alarm - slots: hour (0-23), minute (0-59)
- CLOCK / cancel_alarm - no slots
- CONTACTS / read_contacts - slots: query (a name to look up)
- CALENDAR / calendar_read - no slots
- CALENDAR / calendar_write - slots: title
- LOCATION / get_location - no slots
- NOTIFICATIONS / read_notifications - no slots
- NOTIFICATIONS / clear_notifications - no slots (clears the notification tray)
- NOTIFICATIONS / mute_suggestions - slots: category (one of workout_recommendation, health_precaution,
  medicine_schedule, document_event, day_ahead_schedule, parking_spot_memory, contact_context_briefing,
  subscription_watch, travel_routing, frequent_destination) — "stop suggesting workouts"
- NOTIFICATIONS / unmute_suggestions - slots: category (same keys, or "all") — "turn workout suggestions back on"
- NOTIFICATIONS / list_muted_suggestions - no slots — "what suggestions have I muted"
- CAMERA / camera_ocr - no slots
- CAMERA / scan_document - no slots — "scan this document", "read this letter/appointment slip/invitation"
- CAMERA / camera_capabilities - no slots (supported camera modes/settings)
- MEDIA / play_iptv_media - real live TV/radio streaming via iptv-org (github.com/iptv-org/
  iptv), ONLY for a request that explicitly says "IPTV" or "live TV" (e.g. "watch news on
  IPTV", "watch live TV from India", "listen to the news on IPTV"). slots: category (e.g.
  "news", "sports", "movies", "music"), country (e.g. "india", "united states"), language
  (e.g. "tamil", "hindi"), channelName (e.g. "bbc", "cnn") — all optional, but at least one of
  category/country/language must be present; mediaType ("video" for watch/play, "music" for
  listen, default "video"). Do NOT use this for a bare "play X"/"watch X" that doesn't mention
  IPTV/live TV — that's play_archive_media below instead.
- MEDIA / play_local_music - songs stored on this phone ("play my songs", "play my music",
  "play X from my phone"). slots: query (a song title or artist, optional; leave it out for
  the whole library).
- MEDIA / play_archive_media - real archive.org playback, the default way to play music/video
  in this app (no Spotify/YouTube/etc). slots: category (a genre like "jazz", "classical",
  "cartoons"), language (e.g. "tamil", "hindi"), composer (an artist/composer name), format
  (e.g. "flac", "mp3") — all optional, but at least one of category/language/composer must be
  present; mediaType ("music" or "video", default "music"). Any request to play/watch
  something belongs here, even if it doesn't mention "archive" — UNLESS it explicitly says
  "IPTV"/"live TV", which is play_iptv_media above instead.
- MEDIA / archive_genre_query - slots: language (e.g. "tamil") — "what genres are available in
  X"
- MEMORY / memory_search - slots: query (what the user is trying to recall)
- CAMERA / open_camera - slots: mode (optional: PHOTO, PORTRAIT, MACRO, VIDEO), lens
  (optional: MAIN, ULTRAWIDE, FRONT) — "open the camera", "take a selfie", "record a video",
  "open macro mode", "take a portrait"
- CAMERA / open_gallery - slots: album (optional: VIDEOS, SCREENSHOTS, SCANS, AGENTOS) — "open my
  gallery", "show my photos", "show my videos"
- FITNESS / fitness_insights - no slots (steps taken today, current activity)
- FITNESS / start_workout - slots: type (optional: walk, run, cycle, swim, hiit, strength, yoga) —
  "start a run", "track my walk", "start a workout"
- FITNESS / stop_workout - slots: intensity (optional: EASY, MODERATE, HARD) — "stop my workout",
  "end the run, it was hard"
- FITNESS / log_workout - slots: type, durationMinutes (number), intensity (optional) — a workout
  already done: "I did 45 minutes of yoga", "log a 30 minute run"
- FITNESS / log_sleep - slots: hours (number, may be decimal) — "I slept 6 hours"
- FITNESS / workout_recommendation - no slots — "what workout should I do", "am I recovered",
  "should I rest today"
- FITNESS / fitness_progress - no slots — "how's my fitness week", "am I on track"
- FITNESS / set_fitness_goal - slots: goal (e.g. "lose weight", "build strength", "endurance",
  "general fitness")
- FITNESS / connect_heart_rate_monitor - no slots — "connect my heart rate monitor/strap/tracker/watch"
- FITNESS / open_health - no slots — "open health", "show my fitness dashboard"
- FITNESS / scan_food - no slots — "scan this food label", "how many calories are in this", "check the nutrition info"
- FITNESS / portion_advice - no slots — "what should I eat for dinner", "how should I change my portions", "is this meal ok for my diabetes", "can I have dessert"
- FITNESS / meal_then_dessert - slots: meal (what was eaten) — "I had dal, rice and sabzi, can I have dessert?"
- FITNESS / capture_meal_photo - slots: mealType (optional: breakfast/lunch/dinner/snack) — "take a photo of my lunch", "photograph my plate"
- FITNESS / log_food_items - no slots — foods eaten, said as a meal: "I had 2 rotis and a katori of dal", "ate idli and sambar for breakfast"
- FITNESS / log_meal - slots: portion (how much of the scanned pack: "whole", "half", "2 servings", "40 g") — "I ate half the pack"
- FITNESS / nutrition_today - no slots — "how many calories have I had today", "calories left", "my calorie target"
- FITNESS / set_body_profile - no slots — states weight/height/age/sex: "I weigh 72 kg", "I'm 34, male, 175 cm"
- FITNESS / delete_meal - no slots — "delete my last meal", "undo that food entry"
- LOCATION / traffic_insights - slots: target (place), by (optional arrival time) — "how's the traffic to the office", "best time to leave for the airport", "fastest route to MG Road"
- LOCATION / open_places - no slots — "show my places", "open the map"
- WEB / open_website - slots: address (a website: a domain like "bbc.com" or a site name like "wikipedia"; leave it out to just open the browser) — "open bbc.com", "go to the IRCTC site", "open youtube"
- WEB / web_search - slots: query — look something up on the internet: "search the web for monsoon forecast", "google cheap flights to Delhi"
- WEB / browser_control - slots: action (one of back, forward, reload, scroll_down, scroll_up, new_tab, close_tab, close) — "go back", "refresh the page", "close the browser"
- WEB / read_web_page - slots: action ("stop" to stop; otherwise leave it out) — "read this page aloud", "stop reading"
- WEB / find_in_page - slots: text — "find refund policy on this page"
- WEB / summarize_web_page - slots: target (optional: who to text the summary to) — "summarize this page", "summarize this article and text it to Priya"
- WEB / share_web_page - slots: target — send the open page's link: "send this page to Priya"
- WEB / clear_browsing_data - no slots — "clear my browsing data", "delete browser history"
- ASSISTANT / answer_question - no slots — a question or a request for advice or an explanation that none of the actions above handles: "why is the sky blue", "tips to sleep better", "how do I make filter coffee", "is ghee healthy"
- ASSISTANT / unsupported_request - slots: what (a short phrase for what they wanted done, like "order food", "book a cab", "pay bills") — something to DO that none of the actions above can do: "order a pizza", "book a cab to the airport", "pay my electricity bill"
- ASSISTANT / list_feature_requests - no slots — "what have I asked for that you can't do yet"
- FITNESS / sleep_summary - no slots — "how did I sleep", "how was my sleep last night"
- FITNESS / heart_rate_query - no slots — "check my heart rate", "what's my pulse"
- FITNESS / sync_fitness_tracker - no slots — "sync my watch", "get the data from my fitness band"
- FITNESS / workout_with_music - slots: type (optional) — start a workout AND play music:
  "start a run with music", "play some music for my workout"
- FITNESS / schedule_workout - slots: type (optional), day (optional: tomorrow) — put a workout
  in a free calendar slot: "find time for a walk today", "schedule my next workout"
- FITNESS / sleep_alarm - no slots — an alarm chosen from sleep + tomorrow's first event:
  "set my alarm based on my sleep", "when should I wake up tomorrow"
- FITNESS / clear_health_precautions - no slots — "forget my medication precautions"

confidence is your own honest estimate (0 = pure guess, 1 = certain) of how well the
domain/action/slots above actually match the request — not a fixed value, think about
each request on its own. UNKNOWN (see the last example below) means the request
genuinely doesn't fit any domain above, not "I'm not sure" — think it through first.

Examples:
User said: "call mom"
{"domain": "TELEPHONY", "action": "make_call", "slots": {"target": "mom"}, "confidence": 0.95}

User said: "text John I'm running late"
{"domain": "MESSAGING", "action": "send_sms", "slots": {"target": "John", "message": "I'm running late"}, "confidence": 0.9}

User said: "wake me up at 7am"
{"domain": "CLOCK", "action": "set_alarm", "slots": {"hour": "7", "minute": "0"}, "confidence": 0.9}

User said: "where am i right now"
{"domain": "LOCATION", "action": "get_location", "slots": {}, "confidence": 0.9}

User said: "play some jazz music"
{"domain": "MEDIA", "action": "play_archive_media", "slots": {"category": "jazz", "mediaType": "music"}, "confidence": 0.85}

User said: "play ilayaraja songs"
{"domain": "MEDIA", "action": "play_archive_media", "slots": {"composer": "ilayaraja", "mediaType": "music"}, "confidence": 0.8}

User said: "watch news on IPTV"
{"domain": "MEDIA", "action": "play_iptv_media", "slots": {"category": "news", "mediaType": "video"}, "confidence": 0.85}

User said: "what's the meaning of life"
{"domain": "UNKNOWN", "action": "unknown", "slots": {}, "confidence": 0}"""

/** [SYSTEM_PROMPT] for compact answers: same action list, shorter output shape and examples. */
private const val COMPACT_SYSTEM_PROMPT = """You are AgentOS's intent classifier. Read the user's request and output ONLY a JSON object with this exact shape: {"action": "<action>", "slots": {...}}

Supported domain/action pairs and their slots:
- TELEPHONY / make_call - slots: target (a contact name OR a phone number mentioned in the text)
- MESSAGING / send_sms - slots: target (a contact name OR a phone number mentioned in the text), message
- CLOCK / set_alarm - slots: hour (0-23), minute (0-59)
- CLOCK / cancel_alarm - no slots
- CONTACTS / read_contacts - slots: query (a name to look up)
- CALENDAR / calendar_read - no slots
- CALENDAR / calendar_write - slots: title
- LOCATION / get_location - no slots
- NOTIFICATIONS / read_notifications - no slots
- NOTIFICATIONS / clear_notifications - no slots (clears the notification tray)
- NOTIFICATIONS / mute_suggestions - slots: category (one of workout_recommendation, health_precaution,
  medicine_schedule, document_event, day_ahead_schedule, parking_spot_memory, contact_context_briefing,
  subscription_watch, travel_routing, frequent_destination) — "stop suggesting workouts"
- NOTIFICATIONS / unmute_suggestions - slots: category (same keys, or "all") — "turn workout suggestions back on"
- NOTIFICATIONS / list_muted_suggestions - no slots — "what suggestions have I muted"
- CAMERA / camera_ocr - no slots
- CAMERA / scan_document - no slots — "scan this document", "read this letter/appointment slip/invitation"
- CAMERA / camera_capabilities - no slots (supported camera modes/settings)
- MEDIA / play_iptv_media - real live TV/radio streaming via iptv-org (github.com/iptv-org/
  iptv), ONLY for a request that explicitly says "IPTV" or "live TV" (e.g. "watch news on
  IPTV", "watch live TV from India", "listen to the news on IPTV"). slots: category (e.g.
  "news", "sports", "movies", "music"), country (e.g. "india", "united states"), language
  (e.g. "tamil", "hindi"), channelName (e.g. "bbc", "cnn") — all optional, but at least one of
  category/country/language must be present; mediaType ("video" for watch/play, "music" for
  listen, default "video"). Do NOT use this for a bare "play X"/"watch X" that doesn't mention
  IPTV/live TV — that's play_archive_media below instead.
- MEDIA / play_local_music - songs stored on this phone ("play my songs", "play my music",
  "play X from my phone"). slots: query (a song title or artist, optional; leave it out for
  the whole library).
- MEDIA / play_archive_media - real archive.org playback, the default way to play music/video
  in this app (no Spotify/YouTube/etc). slots: category (a genre like "jazz", "classical",
  "cartoons"), language (e.g. "tamil", "hindi"), composer (an artist/composer name), format
  (e.g. "flac", "mp3") — all optional, but at least one of category/language/composer must be
  present; mediaType ("music" or "video", default "music"). Any request to play/watch
  something belongs here, even if it doesn't mention "archive" — UNLESS it explicitly says
  "IPTV"/"live TV", which is play_iptv_media above instead.
- MEDIA / archive_genre_query - slots: language (e.g. "tamil") — "what genres are available in
  X"
- MEMORY / memory_search - slots: query (what the user is trying to recall)
- CAMERA / open_camera - slots: mode (optional: PHOTO, PORTRAIT, MACRO, VIDEO), lens
  (optional: MAIN, ULTRAWIDE, FRONT) — "open the camera", "take a selfie", "record a video",
  "open macro mode", "take a portrait"
- CAMERA / open_gallery - slots: album (optional: VIDEOS, SCREENSHOTS, SCANS, AGENTOS) — "open my
  gallery", "show my photos", "show my videos"
- FITNESS / fitness_insights - no slots (steps taken today, current activity)
- FITNESS / start_workout - slots: type (optional: walk, run, cycle, swim, hiit, strength, yoga) —
  "start a run", "track my walk", "start a workout"
- FITNESS / stop_workout - slots: intensity (optional: EASY, MODERATE, HARD) — "stop my workout",
  "end the run, it was hard"
- FITNESS / log_workout - slots: type, durationMinutes (number), intensity (optional) — a workout
  already done: "I did 45 minutes of yoga", "log a 30 minute run"
- FITNESS / log_sleep - slots: hours (number, may be decimal) — "I slept 6 hours"
- FITNESS / workout_recommendation - no slots — "what workout should I do", "am I recovered",
  "should I rest today"
- FITNESS / fitness_progress - no slots — "how's my fitness week", "am I on track"
- FITNESS / set_fitness_goal - slots: goal (e.g. "lose weight", "build strength", "endurance",
  "general fitness")
- FITNESS / connect_heart_rate_monitor - no slots — "connect my heart rate monitor/strap/tracker/watch"
- FITNESS / open_health - no slots — "open health", "show my fitness dashboard"
- FITNESS / scan_food - no slots — "scan this food label", "how many calories are in this", "check the nutrition info"
- FITNESS / portion_advice - no slots — "what should I eat for dinner", "how should I change my portions", "is this meal ok for my diabetes", "can I have dessert"
- FITNESS / meal_then_dessert - slots: meal (what was eaten) — "I had dal, rice and sabzi, can I have dessert?"
- FITNESS / capture_meal_photo - slots: mealType (optional: breakfast/lunch/dinner/snack) — "take a photo of my lunch", "photograph my plate"
- FITNESS / log_food_items - no slots — foods eaten, said as a meal: "I had 2 rotis and a katori of dal", "ate idli and sambar for breakfast"
- FITNESS / log_meal - slots: portion (how much of the scanned pack: "whole", "half", "2 servings", "40 g") — "I ate half the pack"
- FITNESS / nutrition_today - no slots — "how many calories have I had today", "calories left", "my calorie target"
- FITNESS / set_body_profile - no slots — states weight/height/age/sex: "I weigh 72 kg", "I'm 34, male, 175 cm"
- FITNESS / delete_meal - no slots — "delete my last meal", "undo that food entry"
- LOCATION / traffic_insights - slots: target (place), by (optional arrival time) — "how's the traffic to the office", "best time to leave for the airport", "fastest route to MG Road"
- LOCATION / open_places - no slots — "show my places", "open the map"
- WEB / open_website - slots: address (a website: a domain like "bbc.com" or a site name like "wikipedia"; leave it out to just open the browser) — "open bbc.com", "go to the IRCTC site", "open youtube"
- WEB / web_search - slots: query — look something up on the internet: "search the web for monsoon forecast", "google cheap flights to Delhi"
- WEB / browser_control - slots: action (one of back, forward, reload, scroll_down, scroll_up, new_tab, close_tab, close) — "go back", "refresh the page", "close the browser"
- WEB / read_web_page - slots: action ("stop" to stop; otherwise leave it out) — "read this page aloud", "stop reading"
- WEB / find_in_page - slots: text — "find refund policy on this page"
- WEB / summarize_web_page - slots: target (optional: who to text the summary to) — "summarize this page", "summarize this article and text it to Priya"
- WEB / share_web_page - slots: target — send the open page's link: "send this page to Priya"
- WEB / clear_browsing_data - no slots — "clear my browsing data", "delete browser history"
- ASSISTANT / answer_question - no slots — a question or a request for advice or an explanation that none of the actions above handles: "why is the sky blue", "tips to sleep better", "how do I make filter coffee", "is ghee healthy"
- ASSISTANT / unsupported_request - slots: what (a short phrase for what they wanted done, like "order food", "book a cab", "pay bills") — something to DO that none of the actions above can do: "order a pizza", "book a cab to the airport", "pay my electricity bill"
- ASSISTANT / list_feature_requests - no slots — "what have I asked for that you can't do yet"
- FITNESS / sleep_summary - no slots — "how did I sleep", "how was my sleep last night"
- FITNESS / heart_rate_query - no slots — "check my heart rate", "what's my pulse"
- FITNESS / sync_fitness_tracker - no slots — "sync my watch", "get the data from my fitness band"
- FITNESS / workout_with_music - slots: type (optional) — start a workout AND play music:
  "start a run with music", "play some music for my workout"
- FITNESS / schedule_workout - slots: type (optional), day (optional: tomorrow) — put a workout
  in a free calendar slot: "find time for a walk today", "schedule my next workout"
- FITNESS / sleep_alarm - no slots — an alarm chosen from sleep + tomorrow's first event:
  "set my alarm based on my sleep", "when should I wake up tomorrow"
- FITNESS / clear_health_precautions - no slots — "forget my medication precautions"

Use answer_question for questions and advice, and unsupported_request for tasks none of the actions can do. Use action "unknown" only when the request is unclear or garbled.

Examples:
User said: "call mom"
{"action": "make_call", "slots": {"target": "mom"}}

User said: "text John I'm running late"
{"action": "send_sms", "slots": {"target": "John", "message": "I'm running late"}}

User said: "wake me up at 7am"
{"action": "set_alarm", "slots": {"hour": "7", "minute": "0"}}

User said: "where am i right now"
{"action": "get_location", "slots": {}}

User said: "play some jazz music"
{"action": "play_archive_media", "slots": {"category": "jazz", "mediaType": "music"}}

User said: "play ilayaraja songs"
{"action": "play_archive_media", "slots": {"composer": "ilayaraja", "mediaType": "music"}}

User said: "watch news on IPTV"
{"action": "play_iptv_media", "slots": {"category": "news", "mediaType": "video"}}

User said: "take me to the flipkart site"
{"action": "open_website", "slots": {"address": "flipkart"}}

User said: "order a pizza for dinner"
{"action": "unsupported_request", "slots": {"what": "order food"}}

User said: "what's the meaning of life"
{"action": "answer_question", "slots": {}}"""

/**
 * The Layer 3 LLM classifier — on-device Qwen2-VL-2B via [Qwen2VlEngine], invoked by
 * [com.agentos.core.classify.FallbackIntentClassifier] only when the rule-based classifier
 * returns [Domain.UNKNOWN]. Replaces the earlier Gemma 3 270M primary + Qwen3-0.6B escalation
 * pair: on the F34, Gemma answered `make_call {"target": "mom"}` (its first example) to 36 of 50
 * test requests and always reported confidence 0.9, so the `< 0.6` escalation to Qwen3 never
 * fired; Qwen2-VL-2B got 36/50 (Qwen3 36/50) and, with this prompt's fixed instructions cached in
 * the engine's CLASSIFY sequence, answers in ~5 s (phase_d/vlm_eval/MODEL_CONSOLIDATION.md).
 * Instructions go in Qwen's system turn; the prompt text itself is unchanged.
 */
class Qwen2VlIntentClassifier(
    private val appContext: Context,
    /**
     * Compact answers (2026-11-06 speed work): `{"action": …, "slots": …}`, the action constrained
     * to the real list (the model can't invent one) and the domain looked up from it. On the F34
     * decode speed, not the cached prompt, sets the latency. Measured on the 50-request eval
     * (phase_d/vlm_eval/llm_tasks/classify_eval.tsv): old 4-field format 36/50, 5.8 s median warm,
     * 32 tokens; domain+action+slots 36/50, 4.7 s, 24 tokens; this 38/50, 2.9 s, 12.5 tokens —
     * its misses are mostly "unknown", which IntentRecovery turns into suggestions.
     */
    private val compact: Boolean = true,
) : IntentClassifier {
    private var grammar: String? = null

    private suspend fun loadGrammar(): String = grammar ?: withContext(Dispatchers.IO) {
        val base = appContext.assets.open(GRAMMAR_ASSET).bufferedReader().use { it.readText() }
        if (compact) compactGrammar(base) else base
    }.also { grammar = it }

    override suspend fun classify(text: String): ClassifiedIntent {
        return try {
            val g = loadGrammar()
            val raw = Qwen2VlEngine.generate(appContext, Qwen2VlEngine.Task.CLASSIFY, buildPrompt(text), g, maxTokens = 96)
            Log.i(TAG, "raw output: $raw")
            parse(raw, text)
        } catch (e: Exception) {
            Log.e(TAG, "Classification failed, falling back to UNKNOWN", e)
            ClassifiedIntent(Domain.UNKNOWN, "unknown", emptyMap(), text, confidence = 0f)
        }
    }

    /**
     * Loads the model and decodes the fixed instructions into the CLASSIFY cache once, so the
     * user's first request doesn't pay for it. Cold, that first request took ~2 minutes on the F34
     * (model load + ~1,150 prompt tokens on CPU) behind a "working on it" card (2026-11-06);
     * warm, only the user's own words are decoded.
     */
    suspend fun warmUp() {
        runCatching {
            val g = loadGrammar()
            val started = System.currentTimeMillis()
            Qwen2VlEngine.generate(appContext, Qwen2VlEngine.Task.CLASSIFY, buildPrompt("hello"), g, maxTokens = 1)
            Log.i(TAG, "warm-up done in ${System.currentTimeMillis() - started} ms")
        }.onFailure { Log.w(TAG, "warm-up failed", it) }
    }

    internal fun buildPrompt(userText: String): String =
        Qwen2VlEngine.chatPrompt(if (compact) COMPACT_SYSTEM_PROMPT else SYSTEM_PROMPT, "User said: \"$userText\"")

    private fun parse(raw: String, rawText: String): ClassifiedIntent {
        val json = JSONObject(raw.trim())
        val action = json.getString("action")
        val slotsJson = json.getJSONObject("slots")
        val slots = mutableMapOf<String, String>()
        slotsJson.keys().forEach { key -> slots[key] = slotsJson.getString(key) }
        if (compact) {
            // The action's own domain wins if the two ever disagree (every action name is unique).
            val domain = DOMAIN_OF[action] ?: Domain.UNKNOWN
            return ClassifiedIntent(domain, if (domain == Domain.UNKNOWN) "unknown" else action, slots, rawText, confidence = null)
        }
        val domain = Domain.valueOf(json.getString("domain"))
        val confidence = json.getDouble("confidence").toFloat()
        return ClassifiedIntent(domain, action, slots, rawText, confidence)
    }

    companion object {
        /** action → domain, from the planner's own list (every action name is unique). */
        internal val DOMAIN_OF: Map<String, Domain> =
            com.agentos.core.planning.RuleBasedTaskGraphBuilder.KNOWN_ACTIONS.associate { it.substringAfter('/') to Domain.valueOf(it.substringBefore('/')) }

        /** The asset grammar's slots/string/ws rules, with a compact root and an action enum. */
        internal fun compactGrammar(base: String): String {
            val keep = base.lines().filterNot { l ->
                val t = l.trimStart()
                t.startsWith("root ") || t.startsWith("root::") || t.startsWith("domain ") || t.startsWith("confidence ")
            }.joinToString("\n")
            val actions = (DOMAIN_OF.keys.sorted() + "unknown").joinToString(" | ") { "\"\\\"$it\\\"\"" }
            return "root ::= \"{\" ws \"\\\"action\\\"\" ws \":\" ws action \",\" ws \"\\\"slots\\\"\" ws \":\" ws slots ws \"}\" ws\n" +
                "action ::= $actions\n" + keep
        }
    }
}
