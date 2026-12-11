package com.agentos.app.orchestration

import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.sensor.AgentContextRepository
import com.agentos.app.proactive.MedicineScheduleMemory
import com.agentos.core.model.CapabilityTag
import com.agentos.core.model.ParamValue
import com.agentos.core.model.Tool
import com.agentos.core.model.ToolCallResult
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolOutcome
import com.agentos.core.model.ToolSpec

/**
 * Which string params a given tool actually expects as a non-string [ParamValue] — everything
 * else defaults to [ParamValue.StringValue]. This lives here, not on [ToolSpec], because it's
 * purely a detail of bridging the orchestration engine's flat string params into a real
 * [ToolExecutor]'s typed ones.
 */
private val intParams: Map<String, Set<String>> = mapOf(
    ToolNames.SET_ALARM to setOf("hour", "minute"),
    ToolNames.SET_TIMER to setOf("seconds"),
    // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 1 — real dose-count/duration ints from
    // PrescriptionParser's structured extraction, not user-typed text; SetMedicationScheduleExecutor
    // needs them as real Ints.
    ToolNames.SET_MEDICATION_SCHEDULE to setOf("timesPerDay", "durationDays", "intervalDays", "hour", "minute"),
    // AGENTOS_FEATURE_BACKLOG.md's "text + call later" compound demo.
    ToolNames.SCHEDULE_DELAYED_CALL to setOf("delayMinutes"),
    // AGENTOS_HEALTH_FITNESS_PLAN.md
    ToolNames.LOG_WORKOUT to setOf("durationMinutes"),
    ToolNames.CONFIRM_HEALTH_PRECAUTION to setOf("durationDays"),
)
private val longParams: Map<String, Set<String>> = mapOf(
    ToolNames.CALENDAR_READ to setOf("startMillis", "endMillis"),
    ToolNames.CALENDAR_WRITE to setOf("startMillis", "endMillis"),
    ToolNames.DELETE_CALENDAR_EVENT to setOf("eventId"),
    ToolNames.DELETE_CALL_LOG_ENTRY to setOf("callId"),
    ToolNames.DELETE_CONTACT to setOf("contactId"),
    ToolNames.UPDATE_CONTACT to setOf("contactId"),
)
private val doubleParams: Map<String, Set<String>> = mapOf(
    // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 2 — real lat/lng from a sensor-fusion
    // location fix, not user-typed text; SaveParkingSpotExecutor needs them as real Doubles.
    ToolNames.SAVE_PARKING_SPOT to setOf("lat", "lng"),
    ToolNames.LOG_SLEEP to setOf("hours"),
)

/**
 * Bridges a real Layer 2 [ToolExecutor] into the orchestration engine's [Tool] contract. The
 * two sides differ for good reasons that don't go away: [ToolExecutor] takes a typed
 * [ParamValue] map and the sensor-snapshot `AgentContext`; [Tool] takes a flat string map (so
 * a result can chain into a dependent [com.agentos.core.model.ToolCall]'s params). This is the
 * one place that difference gets bridged — see docs/ARCHITECTURE.md.
 */
class ToolExecutorAdapter(
    override val name: String,
    override val spec: ToolSpec,
    private val executor: ToolExecutor,
) : Tool {

    override fun describe(params: Map<String, String>): String = when (name) {
        ToolNames.MAKE_CALL -> "Call ${params["number"]}" + (params["sim"]?.let { " on SIM $it" } ?: "")
        ToolNames.SEND_SMS -> "Send \"${params["message"]}\" to ${params["number"]}"
        ToolNames.CALENDAR_WRITE -> "Add \"${params["title"]}\" to your calendar${calendarWhen(params["startMillis"])}"
        // "title"/"name" here are display-only extras the reminders/notifications summary UI
        // passes alongside the real id param — the executor itself only reads eventId/callId,
        // ignoring these — so the CONFIRM sheet can say what's being deleted, not just its id.
        ToolNames.DELETE_CALENDAR_EVENT -> "Delete \"${params["title"] ?: "this event"}\" from your calendar"
        ToolNames.DELETE_CALL_LOG_ENTRY -> "Delete the call log entry for ${params["name"] ?: "this number"}"
        ToolNames.SAVE_CONTACT -> "Save ${params["number"]} as \"${params["name"]}\" in your contacts"
        // "name" here isn't a display-only extra like DELETE_CALENDAR_EVENT's "title" — it's
        // resolve_contact's own real output, already flowing through the same context-merge
        // that supplies "contactId".
        ToolNames.DELETE_CONTACT -> "Delete \"${params["name"] ?: "this contact"}\" from your contacts"
        ToolNames.UPDATE_CONTACT -> when {
            params["newNumber"] != null -> "Update \"${params["name"] ?: "this contact"}\"'s number to ${params["newNumber"]}"
            else -> "Rename \"${params["name"] ?: "this contact"}\" to \"${params["newName"]}\""
        }
        ToolNames.BLOCK_NUMBER -> "Block ${params["number"]} as spam"
        // Only reached via RuleBasedSafetyEvaluator's low-battery SILENT->NOTIFY escalation
        // (these are SILENT at baseline, see ToolCatalog — no CONFIRM sheet ever shows this),
        // same reason MEMORY_SEARCH/VIEW_PHOTOS have entries here despite also being SILENT.
        ToolNames.ANSWER_CALL -> "Answer the call"
        ToolNames.REJECT_CALL -> "Decline the call"
        ToolNames.MUTE_CALL -> "Mute the call"
        ToolNames.UNMUTE_CALL -> "Unmute the call"
        ToolNames.SPEAKERPHONE_ON -> "Turn on speakerphone"
        ToolNames.SPEAKERPHONE_OFF -> "Turn off speakerphone"
        // SILENT, same "only reached via a rare escalation" reasoning as the mute/speakerphone
        // entries above — see ToolCatalog.
        ToolNames.HOLD_CALL -> "Put the call on hold"
        ToolNames.RESUME_CALL -> "Resume the call"
        ToolNames.MERGE_CALLS -> "Merge the calls"
        ToolNames.SEND_DTMF -> "Send DTMF tones \"${params["digits"] ?: ""}\""
        // The only one of this group that's actually CONFIRM-gated (see ToolCatalog) — this is
        // the text a real confirm sheet shows.
        ToolNames.SILENCE_UNKNOWN_CALLERS -> "Silence calls from numbers not in your contacts"
        ToolNames.STOP_SILENCING_UNKNOWN_CALLERS -> "Stop silencing unknown callers"
        // SILENT, same "only reached via a rare escalation, kept for consistency" reasoning
        // ANSWER_CALL/REJECT_CALL document — never actually shown in a CONFIRM sheet.
        ToolNames.SCHEDULE_DELAYED_CALL -> "Set a reminder to call ${params["name"] ?: "them"} in ${params["delayMinutes"]} minute(s)"
        ToolNames.CAMERA_OCR -> "Scan text with the camera"
        ToolNames.READ_PRESCRIPTION -> "Scan a prescription with the camera"
        ToolNames.DELETE_MEDICATION_SCHEDULE -> "Delete the reminder schedule for \"${params["name"] ?: "this medication"}\""
        // AGENTOS_HEALTH_FITNESS_PLAN.md — only CLEAR_HEALTH_PRECAUTIONS is CONFIRM-gated; the rest
        // are SILENT and only reach a sheet via an escalation, kept for consistency.
        ToolNames.CLEAR_HEALTH_PRECAUTIONS -> params["displayName"]?.let { "Stop accounting for $it in workout and food suggestions" }
            ?: "Delete all your saved medication precautions"
        // AGENTOS_NUTRITION_PLAN.md — scan_food's gate is the viewfinder (no sheet text shown);
        // delete_meal is the CONFIRM sheet's text.
        ToolNames.SCAN_FOOD -> "Scan a food label with the camera"
        ToolNames.DELETE_MEAL -> "Delete your last logged meal"
        ToolNames.LOG_MEAL -> "Log what you ate"
        ToolNames.NUTRITION_TODAY -> "Check today's calories"
        ToolNames.SET_BODY_PROFILE -> "Save your weight, height, age and sex"
        ToolNames.ENTER_FOOD_LABEL -> "Save the values you typed from the pack"
        ToolNames.LOG_FOOD_ITEMS -> "Find the foods you ate"
        ToolNames.CONFIRM_MEAL -> "Log this meal"
        ToolNames.CAPTURE_MEAL_PHOTO -> "Take a photo of your meal"
        ToolNames.PORTION_ADVICE -> "Suggest portions for the rest of today"
        ToolNames.OPEN_CAMERA -> "Open the camera"
        ToolNames.OPEN_GALLERY -> "Open your gallery"
        ToolNames.CONFIRM_HEALTH_PRECAUTION -> "Use ${params["displayName"] ?: "this medication"} to tailor workout suggestions"
        ToolNames.START_WORKOUT -> "Start recording a ${params["type"]?.lowercase() ?: "workout"}"
        ToolNames.STOP_WORKOUT -> "Stop and save your workout"
        ToolNames.LOG_WORKOUT -> "Log a ${params["durationMinutes"]}-minute ${params["type"]?.lowercase() ?: "workout"}"
        ToolNames.LOG_SLEEP -> "Log ${params["hours"]} hours of sleep"
        ToolNames.WORKOUT_RECOMMENDATION -> "Recommend your next workout"
        ToolNames.FITNESS_PROGRESS -> "Check your fitness progress"
        ToolNames.SET_FITNESS_GOAL -> "Set your fitness goal"
        ToolNames.CONNECT_HEART_RATE_MONITOR -> "Find and connect a Bluetooth heart-rate monitor"
        ToolNames.SYNC_FITNESS_TRACKER -> "Sync your fitness watch"
        ToolNames.HEART_RATE_QUERY -> "Check your heart rate"
        ToolNames.SLEEP_SUMMARY -> "Summarise last night's sleep"
        ToolNames.TRAFFIC_INSIGHTS -> "Check traffic to ${params["label"] ?: "your destination"}"
        ToolNames.OPEN_HEALTH -> "Open Health"
        ToolNames.OPEN_PLACES -> "Open your places"
        ToolNames.ANSWER_QUESTION -> "Answer: ${params["question"]}"
        ToolNames.UNSUPPORTED_REQUEST -> "Note a request AgentOS can't do yet"
        ToolNames.LIST_FEATURE_REQUESTS -> "List what you've asked for that AgentOS can't do yet"
        ToolNames.OPEN_WEBSITE -> params["address"]?.let { "Open $it" } ?: "Open the browser"
        ToolNames.WEB_SEARCH -> "Search the web for \"${params["query"]}\""
        ToolNames.BROWSER_CONTROL -> when (params["action"]) {
            "back" -> "Go back a page"; "forward" -> "Go forward a page"; "reload" -> "Reload the page"
            "scroll_down" -> "Scroll down"; "scroll_up" -> "Scroll up"; "new_tab" -> "Open a new tab"
            "close_tab" -> "Close this tab"; "close" -> "Close the browser"; else -> "Control the browser"
        }
        ToolNames.READ_WEB_PAGE -> if (params["action"] == "stop") "Stop reading" else "Read this page aloud"
        ToolNames.SUMMARIZE_WEB_PAGE -> "Summarize this page"
        ToolNames.SHARE_WEB_PAGE -> "Get this page's link"
        ToolNames.FIND_IN_PAGE -> "Find \"${params["text"]}\" on this page"
        ToolNames.CLEAR_BROWSING_DATA -> "Clear browsing data — signs you out of every website"
        ToolNames.OPEN_PROFILE -> "Open your profile"
        ToolNames.PLAN_WORKOUT_SLOT -> "Find a free slot in your calendar for a workout"
        ToolNames.PLAY_WORKOUT_MUSIC -> "Play music for your workout"
        ToolNames.SCAN_DOCUMENT -> "Scan a document and read its text"
        ToolNames.MUTE_SUGGESTIONS -> "Stop showing ${com.agentos.core.proactive.SuggestionCategories.describe(params["category"] ?: "")}"
        ToolNames.UNMUTE_SUGGESTIONS -> "Turn suggestions back on"
        ToolNames.LIST_MUTED_SUGGESTIONS -> "List muted suggestions"
        ToolNames.PLAN_WAKE_TIME -> "Work out a wake-up time from your sleep and tomorrow's calendar"
        ToolNames.MEMORY_SEARCH -> "Search what you've said about \"${params["query"]}\""
        ToolNames.VIEW_PHOTOS -> "Show your recently captured photos"
        ToolNames.CLEAR_NOTIFICATIONS -> "Clear all notifications"
        ToolNames.MARK_MESSAGES_READ -> "Clear your unread messages"
        ToolNames.DELETE_MESSAGE_THREAD -> "Delete your message thread with \"${params["name"] ?: "this contact"}\""
        ToolNames.CONVERSATION_QUERY -> "Show your conversation with \"${params["name"] ?: "this contact"}\""
        ToolNames.CALL_LOG_QUERY -> "Check your call history"
        ToolNames.MESSAGE_LOG_QUERY -> "Check your messages"
        ToolNames.SET_TIMER -> "Set a ${params["seconds"]}-second timer"
        ToolNames.NEXT_ALARM_QUERY -> "Check your next alarm"
        ToolNames.DEVICE_STATUS_QUERY -> "Check your phone's status"
        ToolNames.BLUETOOTH_STATUS_QUERY -> "Check Bluetooth status"
        ToolNames.BLUETOOTH_ON -> "Turn on Bluetooth"
        ToolNames.BLUETOOTH_OFF -> "Turn off Bluetooth"
        ToolNames.WIFI_STATUS_QUERY -> "Check WiFi status"
        ToolNames.WIFI_ON -> "Turn on WiFi"
        ToolNames.WIFI_OFF -> "Turn off WiFi"
        ToolNames.WIFI_CONNECT -> "Connect to WiFi network \"${params["ssid"]}\""
        ToolNames.PLAY_ARCHIVE_MEDIA -> {
            val bits = listOfNotNull(
                params["category"],
                params["language"]?.let { "in $it" },
                params["composer"]?.let { "by $it" },
                params["format"]?.let { "in ${it.uppercase()}" },
            )
            "Play ${bits.ifEmpty { listOf("something") }.joinToString(" ")} from the archive"
        }
        ToolNames.PLAY_LOCAL_MUSIC -> params["query"]?.let { "Play \"$it\" from your music" } ?: "Shuffle your music"
        ToolNames.ARCHIVE_GENRE_QUERY -> "Check what music genres are available in ${params["language"]}"
        ToolNames.PAUSE_MEDIA -> "Pause"
        ToolNames.RESUME_MEDIA -> "Resume"
        ToolNames.STOP_MEDIA -> "Stop"
        ToolNames.SKIP_MEDIA -> "Skip"
        ToolNames.SET_MEDIA_VOLUME -> "Adjust the volume"
        else -> name
    }

    override suspend fun execute(params: Map<String, String>): ToolOutcome {
        val typedParams = params.mapValues { (key, value) -> value.toParamValue(name, key) }
        val result = executor.execute(typedParams, AgentContextRepository.current())
        return if (result.success) {
            ToolOutcome.Success(
                ToolCallResult(
                    summary = successSummary(params, result.output),
                    details = result.output.mapValues { it.value.displayString() }.let { details ->
                        // Health tools put their whole answer in "summary"; an explicit (possibly
                        // empty) subtitle keeps ResultSynthesizer from echoing a raw field under it.
                        if (spec.capability is CapabilityTag.Health || spec.capability is CapabilityTag.Nutrition) mapOf("subtitle" to (details["subtitle"] ?: "")) + details else details
                    },
                ),
            )
        } else {
            // The one place PermissionGate/executeGuarded's "PERMISSION_DENIED:<perm,perm,...>"
            // convention (ToolExecutionSupport.kt) is parsed back into a typed outcome — turning
            // a missing-runtime-permission into something TaskGraphExecution can pause and retry
            // on, rather than a plain terminal Failure, is what the generic permission-recovery
            // flow (AgentOS_ClaudeCode_Plan_DistributionPath.md item 3) actually is.
            val reason = result.errorReason ?: "Unknown error"
            val missingPermissions = reason.removePrefix("PERMISSION_DENIED:").takeIf { reason.startsWith("PERMISSION_DENIED:") }
                ?.split(",")?.filter { it.isNotBlank() }
            if (!missingPermissions.isNullOrEmpty()) {
                ToolOutcome.NeedsPermission(missingPermissions)
            } else {
                ToolOutcome.Failure(reason)
            }
        }
    }

    private fun successSummary(params: Map<String, String>, output: Map<String, ParamValue>): String = when (name) {
        ToolNames.MAKE_CALL -> {
            val sim = params["sim"]
            val simNote = when {
                sim == null -> ""
                output.boolOrFalse("simResolved") -> " on SIM $sim"
                else -> " (couldn't resolve SIM $sim, used the default)"
            }
            "Calling ${params["number"]}$simNote"
        }
        ToolNames.SEND_SMS -> "Message sent to ${params["number"]}"
        ToolNames.SCHEDULE_DELAYED_CALL ->
            "I'll remind you to call ${output.stringOrEmpty("name")} in ${output.intOrZero("delayMinutes")} minute(s)"
        ToolNames.SET_ALARM -> {
            val base = "Alarm set for ${params["hour"]}:${(params["minute"] ?: "0").padStart(2, '0')}"
            // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 5 — surfaced here so the confirmation
            // card itself confirms what will be spoken, not just that an alarm exists.
            params["message"]?.takeIf { it.isNotBlank() }?.let { "$base — will say \"$it\"" } ?: base
        }
        ToolNames.CANCEL_ALARM -> {
            val agentAlarmDismissed = output.boolOrFalse("agentAlarmDismissed")
            val dismissed = output.boolOrFalse("dismissIntentResolved")
            val muted = output.boolOrFalse("mutedAlarmStream")
            when {
                // A real AgentOS-owned alarm was actually ringing and got a definitive,
                // confirmed dismiss — the other two signals don't add anything here.
                agentAlarmDismissed -> "Alarm dismissed"
                dismissed && muted -> "Alarm dismissed and silenced"
                muted -> "Couldn't confirm the alarm app dismissed it, but silenced the alarm sound"
                dismissed -> "Alarm dismissed"
                else -> "Couldn't reach the alarm to stop it"
            }
        }
        ToolNames.SET_TIMER -> {
            val totalSeconds = output.intOrZero("seconds")
            val minutes = totalSeconds / 60
            val seconds = totalSeconds % 60
            when {
                minutes > 0 && seconds > 0 -> "Timer set for ${minutes}m ${seconds}s"
                minutes > 0 -> "Timer set for $minutes minute(s)"
                else -> "Timer set for $seconds second(s)"
            }
        }
        ToolNames.NEXT_ALARM_QUERY -> {
            if (!output.boolOrFalse("hasAlarm")) {
                "No alarms set"
            } else {
                val fmt = java.text.SimpleDateFormat("h:mm a, EEE MMM d", java.util.Locale.getDefault())
                "Next alarm: ${fmt.format(java.util.Date(output.longOrZero("triggerMillis")))}"
            }
        }
        ToolNames.GET_LOCATION -> "Location retrieved"
        ToolNames.SAVE_PARKING_SPOT -> "Saved your parking spot"
        ToolNames.OPEN_NAVIGATION -> "Showing the route to ${params["label"] ?: "your destination"}"
        ToolNames.SAVE_NAMED_PLACE -> "Saved as \"${output.stringOrEmpty("label")}\""
        // Plain language, not "Found 0 event(s)" (look-and-feel pass, 2026-12-04).
        ToolNames.READ_CONTACTS -> when (val n = output.intOrZero("count")) {
            0 -> "No matching contacts"
            1 -> "Found 1 contact"
            else -> "Found $n contacts"
        }
        ToolNames.CALENDAR_READ -> when (val n = output.intOrZero("count")) {
            0 -> "Your calendar is clear"
            1 -> "1 event coming up"
            else -> "$n events coming up"
        }
        ToolNames.CALENDAR_WRITE -> "Added \"${params["title"]}\" to your calendar${calendarWhen(params["startMillis"])}"
        ToolNames.DELETE_CALENDAR_EVENT -> "Deleted \"${params["title"] ?: "the event"}\" from your calendar"
        ToolNames.DELETE_CALL_LOG_ENTRY -> "Deleted the call log entry for ${params["name"] ?: "that number"}"
        ToolNames.SAVE_CONTACT -> "Saved \"${output.stringOrEmpty("name")}\" to your contacts"
        // "name" here is resolve_contact's real output via the context-merge, same as
        // describe() above — DeleteContactExecutor/UpdateContactExecutor's own output only
        // has the id (they never looked up the display name themselves).
        ToolNames.DELETE_CONTACT -> "Deleted \"${params["name"] ?: "the contact"}\" from your contacts"
        ToolNames.UPDATE_CONTACT -> when {
            output.stringOrEmpty("newNumber").isNotBlank() -> "Updated \"${params["name"] ?: "the contact"}\"'s number"
            else -> "Renamed \"${params["name"] ?: "the contact"}\" to \"${output.stringOrEmpty("newName")}\""
        }
        ToolNames.READ_NOTIFICATIONS -> "Found ${output.intOrZero("count")} notification(s)"
        ToolNames.CLEAR_NOTIFICATIONS -> {
            val count = output.intOrZero("clearedCount")
            if (count == 0) "No notifications to clear" else "Cleared $count notification(s)"
        }
        ToolNames.MARK_MESSAGES_READ -> {
            val real = output.intOrZero("realUpdateCount")
            val local = output.intOrZero("locallyMarkedCount")
            when {
                local == 0 -> "No unread messages to clear"
                real > 0 -> "Marked $local message(s) as read"
                else -> "Cleared $local unread message(s) here (couldn't update the real Messages app — AgentOS isn't your default SMS app)"
            }
        }
        ToolNames.DELETE_MESSAGE_THREAD -> {
            val count = output.intOrZero("deletedCount")
            if (count == 0) {
                "Nothing to delete (or AgentOS isn't your default SMS app)"
            } else {
                "Deleted $count message(s) with ${output.stringOrEmpty("name")}"
            }
        }
        ToolNames.CONVERSATION_QUERY -> {
            val count = output.intOrZero("count")
            if (count == 0) "No messages with ${output.stringOrEmpty("name")}" else "${output.intOrZero("count")} message(s) with ${output.stringOrEmpty("name")}"
        }
        ToolNames.CAMERA_OCR -> "Scanned text"
        // Branches on the same real OCR-confidence gate MedicineScheduleMemory itself enforces
        // (see its own OCR_CONFIDENCE_THRESHOLD kdoc for the real-hardware finding that required
        // it) — the card text should be honest about *why* nothing showed up in Suggestions,
        // not just silently say "scanned" either way.
        ToolNames.READ_PRESCRIPTION -> if (MedicineScheduleMemory.passesOcrConfidenceGate(output.doubleOrZero("confidence").toFloat())) {
            "Scanned prescription — check \"Needs you\" on the home screen for reminders to set up"
        } else {
            "Couldn't read that clearly enough to find any medications — try a well-lit, in-focus photo"
        }
        ToolNames.SET_MEDICATION_SCHEDULE -> {
            val interval = output.intOrZero("intervalDays").coerceAtLeast(1)
            val how = com.agentos.core.health.MedicationTiming.describeInterval(interval, output.intOrZero("timesPerDay").coerceAtLeast(1))
            val first = (output["firstDose"] as? ParamValue.LongValue)?.value?.takeIf { it > 0 }?.let {
                " — first one " + java.text.SimpleDateFormat("EEE h:mm a", java.util.Locale.getDefault()).format(java.util.Date(it))
            } ?: ""
            val dose = params["dose"]?.takeIf { it != "your dose" }?.let { " $it" } ?: ""
            val defaultNote = if (params["defaultDuration"] == "true") " (say how long if it's different)" else ""
            "Reminders set for ${params["name"]}$dose $how at ${output.stringOrEmpty("doseTimes")}$first, " +
                "for ${params["durationDays"]} days$defaultNote. Delete it from the medicines list on the home screen anytime"
        }
        ToolNames.DELETE_MEDICATION_SCHEDULE -> "Deleted the reminder schedule for ${output.stringOrEmpty("name")}"
        ToolNames.VIEW_PHOTOS -> "Found ${output.intOrZero("count")} photo(s)"
        ToolNames.CALLER_ID_LOOKUP -> {
            val name = output.stringOrEmpty("contactName")
            when {
                output.boolOrFalse("isKnownSpam") -> "⚠ On your block list" + (name.takeIf { it.isNotBlank() }?.let { " (saved as $it)" } ?: "")
                name.isNotBlank() -> "Saved contact: $name"
                else -> "Not in your contacts, and not on your block list"
            }
        }
        ToolNames.BLOCK_NUMBER -> "Blocked ${output.stringOrEmpty("number")} as spam"
        ToolNames.CALL_LOG_QUERY -> {
            val count = output.intOrZero("count")
            val latest = output.stringOrEmpty("name").ifBlank { null }
            when {
                count == 0 && params["filter"] == "missed" -> "No missed calls"
                count == 0 -> "No calls in your call log"
                params["filter"] == "last" -> "Last call: ${latest ?: "unknown"} (${output.stringOrEmpty("type")})"
                params["filter"] == "missed" -> "$count missed call(s) — most recent: ${latest ?: "unknown"}"
                else -> "$count recent call(s) — most recent: ${latest ?: "unknown"}"
            }
        }
        ToolNames.MESSAGE_LOG_QUERY -> {
            val count = output.intOrZero("count")
            val name = output.stringOrEmpty("name").ifBlank { null }
            val body = output.stringOrEmpty("body").let { if (it.length > 40) it.take(40) + "…" else it }
            // A "name" already in params (not output) means an upstream node — resolve_contact
            // or call_log_query in a compound plan like read_message_and_call_back/who_called_
            // and_texted — already resolved who's being asked about; a plain single-node
            // message_log_query never has this, only "filter".
            val queriedName = params["name"]?.takeIf { it.isNotBlank() }
            when {
                count == 0 && params["filter"] == "unread" -> "No unread messages"
                count == 0 && queriedName != null -> "No messages from $queriedName"
                count == 0 -> "No messages in your inbox"
                params["filter"] == "last" -> "Last message from ${name ?: "unknown"}: \"$body\""
                params["filter"] == "unread" -> "$count unread message(s) — most recent from ${name ?: "unknown"}"
                queriedName != null -> "Last message from $queriedName: \"$body\""
                else -> "$count recent message(s) — most recent from ${name ?: "unknown"}"
            }
        }
        ToolNames.ANSWER_CALL -> "Answered the call"
        ToolNames.REJECT_CALL -> "Declined the call"
        ToolNames.MUTE_CALL -> "Muted"
        ToolNames.UNMUTE_CALL -> "Unmuted"
        ToolNames.SPEAKERPHONE_ON -> "Speakerphone on"
        ToolNames.SPEAKERPHONE_OFF -> "Speakerphone off"
        ToolNames.HOLD_CALL -> "Call on hold"
        ToolNames.RESUME_CALL -> "Call resumed"
        ToolNames.MERGE_CALLS -> "Calls merged"
        ToolNames.SEND_DTMF -> "Sent \"${output.stringOrEmpty("digits")}\""
        ToolNames.SILENCE_UNKNOWN_CALLERS -> "Now silencing calls from unknown numbers"
        ToolNames.STOP_SILENCING_UNKNOWN_CALLERS -> "No longer silencing unknown callers"
        ToolNames.MEMORY_SEARCH -> "Found ${output.intOrZero("count")} related thing(s) you said"
        ToolNames.OPEN_CAMERA, ToolNames.OPEN_GALLERY, ToolNames.SCAN_DOCUMENT,
        ToolNames.MUTE_SUGGESTIONS, ToolNames.UNMUTE_SUGGESTIONS, ToolNames.LIST_MUTED_SUGGESTIONS,
        ToolNames.START_WORKOUT, ToolNames.STOP_WORKOUT, ToolNames.LOG_WORKOUT, ToolNames.LOG_SLEEP,
        ToolNames.WORKOUT_RECOMMENDATION, ToolNames.FITNESS_PROGRESS, ToolNames.SET_FITNESS_GOAL,
        ToolNames.CONNECT_HEART_RATE_MONITOR, ToolNames.SYNC_FITNESS_TRACKER, ToolNames.HEART_RATE_QUERY, ToolNames.SLEEP_SUMMARY, ToolNames.TRAFFIC_INSIGHTS, ToolNames.OPEN_HEALTH, ToolNames.OPEN_PROFILE, ToolNames.OPEN_PLACES, ToolNames.ANSWER_QUESTION, ToolNames.UNSUPPORTED_REQUEST, ToolNames.LIST_FEATURE_REQUESTS, ToolNames.OPEN_WEBSITE, ToolNames.WEB_SEARCH, ToolNames.BROWSER_CONTROL, ToolNames.READ_WEB_PAGE, ToolNames.SUMMARIZE_WEB_PAGE, ToolNames.SHARE_WEB_PAGE, ToolNames.FIND_IN_PAGE, ToolNames.CLEAR_BROWSING_DATA, ToolNames.PLAN_WORKOUT_SLOT, ToolNames.PLAN_WAKE_TIME, ToolNames.CONFIRM_HEALTH_PRECAUTION, ToolNames.CLEAR_HEALTH_PRECAUTIONS,
        ToolNames.SET_BODY_PROFILE, ToolNames.NUTRITION_TODAY, ToolNames.SCAN_FOOD, ToolNames.LOG_MEAL, ToolNames.DELETE_MEAL, ToolNames.ENTER_FOOD_LABEL,
        ToolNames.LOG_FOOD_ITEMS, ToolNames.CONFIRM_MEAL, ToolNames.CAPTURE_MEAL_PHOTO, ToolNames.PORTION_ADVICE ->
            output.stringOrEmpty("summary")
        ToolNames.FITNESS_INSIGHTS -> {
            val activity = output.stringOrEmpty("activity").lowercase().replace('_', ' ')
            "${output.intOrZero("steps")} steps today — currently $activity"
        }
        ToolNames.DEVICE_STATUS_QUERY -> {
            val network = output.stringOrEmpty("networkState").lowercase()
            val pocket = if (output.boolOrFalse("deviceInPocket")) ", in your pocket" else ""
            "${output.intOrZero("batteryLevel")}% battery, $network$pocket"
        }
        ToolNames.BLUETOOTH_STATUS_QUERY -> {
            val state = if (output.boolOrFalse("enabled")) "on" else "off"
            val count = output.intOrZero("pairedCount")
            if (count == 0) {
                "Bluetooth is $state, nothing paired"
            } else {
                "Bluetooth is $state, paired with ${output.stringOrEmpty("pairedNames")}"
            }
        }
        ToolNames.BLUETOOTH_ON -> if (output.boolOrFalse("alreadyEnabled")) {
            "Bluetooth is already on"
        } else {
            "Requested Bluetooth on — confirm the system prompt"
        }
        ToolNames.BLUETOOTH_OFF -> when {
            output.boolOrFalse("alreadyDisabled") -> "Bluetooth is already off"
            output.boolOrFalse("disableCallSucceeded") -> "Bluetooth turned off"
            else -> "Couldn't turn off Bluetooth — try Quick Settings instead"
        }
        ToolNames.WIFI_STATUS_QUERY -> {
            val state = if (output.boolOrFalse("enabled")) "on" else "off"
            if (!output.boolOrFalse("connected")) {
                "WiFi is $state, not connected"
            } else {
                val ssid = output.stringOrEmpty("ssid").ifBlank { "an unknown network" }
                "WiFi is $state, connected to $ssid (${output.intOrZero("signalDbm")} dBm)"
            }
        }
        ToolNames.WIFI_ON -> when {
            output.boolOrFalse("alreadyEnabled") -> "WiFi is already on"
            output.boolOrFalse("toggleCallSucceeded") -> "WiFi turned on"
            else -> "Couldn't turn on WiFi — try Quick Settings instead"
        }
        ToolNames.WIFI_OFF -> when {
            output.boolOrFalse("alreadyDisabled") -> "WiFi is already off"
            output.boolOrFalse("toggleCallSucceeded") -> "WiFi turned off"
            else -> "Couldn't turn off WiFi — try Quick Settings instead"
        }
        ToolNames.WIFI_CONNECT -> if (output.boolOrFalse("enableCallSucceeded")) {
            "Connected to ${output.stringOrEmpty("ssid")}"
        } else {
            "Saved ${output.stringOrEmpty("ssid")}, but couldn't switch to it"
        }
        ToolNames.PLAY_WORKOUT_MUSIC ->
            "Playing \"${output.stringOrEmpty("title")}\" by ${output.stringOrEmpty("creator")} — ${output.stringOrEmpty("mood")} from ${output.stringOrEmpty("source")}"
        ToolNames.PLAY_LOCAL_MUSIC -> localMusicSummary(output)
        ToolNames.PLAY_ARCHIVE_MEDIA -> if (output.stringOrEmpty("source") == "your music") localMusicSummary(output) else {
            val mediaType = output.stringOrEmpty("mediaType")
            val kind = if (mediaType == "video") "video" else "track"
            val source = output.stringOrEmpty("source").ifBlank { "archive.org" }
            val base = "Playing \"${output.stringOrEmpty("title")}\" by ${output.stringOrEmpty("creator")} — $source $kind, playing here"
            if (output.boolOrFalse("formatFallback")) {
                val requested = params["format"]?.uppercase() ?: "requested format"
                "$base (couldn't find a $requested version — playing ${output.stringOrEmpty("format").uppercase()} instead)"
            } else {
                base
            }
        }
        ToolNames.ARCHIVE_GENRE_QUERY -> {
            val tags = output["tags"]
            val language = params["language"]?.replaceFirstChar(Char::uppercase) ?: "that language"
            val count = output.intOrZero("count")
            if (count == 0) {
                "Couldn't find any tagged genres for $language music on the archive"
            } else {
                val tagList = (tags as? ParamValue.ListValue)?.items?.joinToString(", ") { (it as? ParamValue.StringValue)?.value.orEmpty() }
                "$language music on the archive is commonly tagged: $tagList (based on a sample of tracks, not an exhaustive list)"
            }
        }
        ToolNames.PAUSE_MEDIA -> "Paused"
        ToolNames.RESUME_MEDIA -> "Resumed"
        ToolNames.STOP_MEDIA -> "Stopped"
        ToolNames.SKIP_MEDIA -> "Skipped"
        ToolNames.SET_MEDIA_VOLUME -> {
            val volume = output.intOrZero("volume")
            val max = output.intOrZero("maxVolume")
            if (volume == 0) "Muted" else "Volume set to $volume/$max"
        }
        ToolNames.CAMERA_CAPABILITIES -> {
            val modes = output.stringOrEmpty("modes")
            if (modes.isNotBlank()) {
                "Supports: $modes"
            } else {
                val focus = output.doubleOrZero("minFocusDistanceDiopters")
                val focusDescription = if (focus == 0.0) "fixed focus" else "min focus ${focus}D"
                "No extension modes — aperture ${output.stringOrEmpty("aperture")}, $focusDescription"
            }
        }
        else -> name
    }

    /** "Playing "Oru Kana" from your music (FLAC) — 14 more queued". */
    private fun localMusicSummary(output: Map<String, ParamValue>): String {
        val by = output.stringOrEmpty("creator").takeIf { it.isNotBlank() }?.let { " by $it" } ?: ""
        val format = output.stringOrEmpty("format").takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
        val more = output.intOrZero("queued") - 1
        val tail = when {
            output.boolOrFalse("shuffled") -> " — shuffling ${output.intOrZero("queued")} songs"
            more > 0 -> " — $more more queued"
            else -> ""
        }
        return "Playing \"${output.stringOrEmpty("title")}\"$by from your music$format$tail"
    }

    private fun Map<String, ParamValue>.intOrZero(key: String): Int = (this[key] as? ParamValue.IntValue)?.value ?: 0
    private fun Map<String, ParamValue>.longOrZero(key: String): Long = (this[key] as? ParamValue.LongValue)?.value ?: 0L
    private fun Map<String, ParamValue>.doubleOrZero(key: String): Double = (this[key] as? ParamValue.DoubleValue)?.value ?: 0.0
    private fun Map<String, ParamValue>.stringOrEmpty(key: String): String = (this[key] as? ParamValue.StringValue)?.value ?: ""
    private fun Map<String, ParamValue>.boolOrFalse(key: String): Boolean = (this[key] as? ParamValue.BooleanValue)?.value ?: false

    private fun String.toParamValue(toolName: String, key: String): ParamValue = when {
        intParams[toolName]?.contains(key) == true -> toIntOrNull()?.let(ParamValue::IntValue) ?: ParamValue.StringValue(this)
        longParams[toolName]?.contains(key) == true -> toLongOrNull()?.let(ParamValue::LongValue) ?: ParamValue.StringValue(this)
        doubleParams[toolName]?.contains(key) == true -> toDoubleOrNull()?.let(ParamValue::DoubleValue) ?: ParamValue.StringValue(this)
        else -> ParamValue.StringValue(this)
    }

    private fun ParamValue.displayString(): String = when (this) {
        is ParamValue.StringValue -> value
        is ParamValue.IntValue -> value.toString()
        is ParamValue.LongValue -> value.toString()
        is ParamValue.DoubleValue -> value.toString()
        is ParamValue.BooleanValue -> value.toString()
        is ParamValue.ListValue -> when (items.size) { 0 -> "none"; 1 -> "1 item"; else -> "${items.size} items" }
        is ParamValue.StructValue -> fields.entries.joinToString { (k, v) -> "$k=${v.displayString()}" }
    }
}

/** " for Thu 10:45 AM" when a calendar_write carries a start time (so the CONFIRM sheet shows
 *  *when*, not just what — the health compound demo's slot comes from the planner, not the user). */
private fun calendarWhen(startMillis: String?): String =
    startMillis?.toLongOrNull()?.let { " for " + java.text.SimpleDateFormat("EEE h:mm a", java.util.Locale.getDefault()).format(java.util.Date(it)) } ?: ""
