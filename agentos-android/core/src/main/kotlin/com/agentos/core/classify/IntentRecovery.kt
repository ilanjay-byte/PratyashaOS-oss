package com.agentos.core.classify

import com.agentos.core.model.ClassifiedIntent
import com.agentos.core.model.Domain

/**
 * Voice-robustness fallback. When a request can't be planned — the on-device model named an
 * action AgentOS doesn't have ("check_fitness_tracker" for "check my heart rate", 2026-11-05),
 * picked a real action but missed a needed detail, or nothing matched at all — answer with the
 * closest things AgentOS *can* do instead of a dead end.
 *
 * Suggestions come from [CATALOG], whose example phrases are unit-tested to route through the
 * rule classifier to their own action, so tapping one always works. An example that needs the
 * user's own details (a contact, a message) is a spoken hint only — never a tappable chip, which
 * would act on placeholder data.
 */
data class RecoverySuggestion(
    val label: String,
    /** What to say. Tappable (submitted as-is) only when [runnable]. */
    val phrase: String,
    val runnable: Boolean,
)

data class Recovery(val message: String, val suggestions: List<RecoverySuggestion>)

object IntentRecovery {
    data class Entry(
        val domain: Domain,
        val action: String,
        val label: String,
        val example: String,
        /** Words a request about this would use (beyond the label/action words). */
        val keywords: String,
        /** The example contains placeholder details (a name, a number, a message). */
        val needsDetail: Boolean = false,
    )

    val CATALOG: List<Entry> = listOf(
        // Health / fitness
        Entry(Domain.FITNESS, "open_health", "Open Health", "Open health", "health fitness dashboard overview today trends"),
        Entry(Domain.LOCATION, "traffic_insights", "Traffic and best time to leave", "How's the traffic to the office", "traffic jam route fastest leave drive commute time", needsDetail = true),
        Entry(Domain.DEVICE, "open_profile", "Open your profile", "Open my profile", "profile name weight height age sex goal details medicines"),
        // Open answers (AGENTOS_WEB_AND_ANSWERS_PLAN.md Part B)
        Entry(Domain.ASSISTANT, "list_feature_requests", "Things I can't do yet", "What have I asked for that you can't do yet", "can't cannot unable missing features requests asked wish"),
        // The browser (AGENTOS_WEB_AND_ANSWERS_PLAN.md Part A)
        Entry(Domain.WEB, "open_website", "Open a website", "Open wikipedia.org", "website site web browser internet url link page browse open visit"),
        Entry(Domain.WEB, "web_search", "Search the web", "Search the web for the monsoon forecast", "search web internet google online look up find out", needsDetail = true),
        Entry(Domain.WEB, "read_web_page", "Read this page aloud", "Read this page aloud", "read aloud article page website out loud"),
        Entry(Domain.WEB, "summarize_web_page", "Summarize this page", "Summarize this page", "summarize summary gist short page article website tldr"),
        Entry(Domain.LOCATION, "open_places", "Open the map", "Show my places", "map maps places saved parking home gym"),
        Entry(Domain.FITNESS, "sleep_summary", "How you slept", "How did I sleep last night", "sleep slept night rest tired deep light score"),
        Entry(Domain.FITNESS, "heart_rate_query", "Check your heart rate", "Check my heart rate", "heart rate pulse bpm beat"),
        Entry(Domain.FITNESS, "sync_fitness_tracker", "Sync your watch", "Sync my watch", "watch tracker band sync data fitness noise"),
        Entry(Domain.FITNESS, "connect_heart_rate_monitor", "Connect a watch or strap", "Connect my watch", "connect pair watch strap tracker band monitor"),
        Entry(Domain.FITNESS, "fitness_insights", "Steps today", "How many steps have I taken today", "steps walked walking count active"),
        Entry(Domain.FITNESS, "workout_recommendation", "Workout suggestion", "What workout should I do today", "workout exercise recommend suggest recovered readiness train"),
        Entry(Domain.FITNESS, "fitness_progress", "Fitness progress", "How's my fitness this week", "progress week goal track trend trends fitness summary sleep night average"),
        Entry(Domain.FITNESS, "start_workout", "Record a workout", "Start a walk", "start record track workout run walk exercise"),
        Entry(Domain.FITNESS, "stop_workout", "Stop the workout", "Stop my workout", "stop end finish workout"),
        Entry(Domain.FITNESS, "log_sleep", "Log sleep", "I slept 7 hours", "slept sleep hours night log", needsDetail = true),
        Entry(Domain.FITNESS, "log_workout", "Log a workout", "I did 30 minutes of yoga", "did log workout minutes yoga run", needsDetail = true),
        Entry(Domain.FITNESS, "sleep_alarm", "Sleep-aware alarm", "Set my alarm based on my sleep", "sleep wake alarm morning smart"),
        Entry(Domain.FITNESS, "schedule_workout", "Plan a workout slot", "Find time for a walk today", "schedule plan time calendar slot workout"),
        Entry(Domain.FITNESS, "workout_with_music", "Workout with music", "Start a run with music", "music songs playlist workout run"),
        Entry(Domain.DEVICE, "set_medication_schedule", "Medicine reminder", "Remind me to take Montec LC every 3 days at 5 pm", "medicine medication tablet pill dose remind reminder take", needsDetail = true),
        // Clock
        Entry(Domain.CLOCK, "set_alarm", "Set an alarm", "Set an alarm for 7 AM", "alarm wake time morning", needsDetail = true),
        Entry(Domain.CLOCK, "next_alarm_query", "Your alarms", "What alarms do I have", "alarms next set"),
        Entry(Domain.CLOCK, "set_timer", "Set a timer", "Set a timer for 10 minutes", "timer countdown minutes", needsDetail = true),
        // Calendar
        Entry(Domain.CALENDAR, "calendar_read", "Today's calendar", "What's on my calendar", "calendar schedule events meetings today agenda"),
        Entry(Domain.CALENDAR, "calendar_write", "Add an event", "Add Design review to my calendar tomorrow at 3 pm", "add event meeting calendar appointment", needsDetail = true),
        // Communication
        Entry(Domain.TELEPHONY, "make_call", "Call someone", "Call Priya", "call phone ring dial", needsDetail = true),
        Entry(Domain.MESSAGING, "send_sms", "Send a text", "Text Priya saying I'm on my way", "text message sms send", needsDetail = true),
        Entry(Domain.MESSAGING, "message_log_query", "Read messages", "Read my messages", "messages texts inbox sms read new"),
        Entry(Domain.TELEPHONY, "call_log_query", "Recent calls", "Who called me", "called calls missed log recent"),
        Entry(Domain.CONTACTS, "read_contacts", "Your contacts", "List my contacts", "contacts people numbers list"),
        Entry(Domain.NOTIFICATIONS, "read_notifications", "Notifications", "Read my notifications", "notifications alerts read"),
        Entry(Domain.NOTIFICATIONS, "list_muted_suggestions", "Muted suggestions", "What suggestions have I muted", "muted suggestions cards turned off"),
        // Media
        Entry(Domain.MEDIA, "play_archive_media", "Play music", "Play jazz music from the archive", "play music songs song listen jazz rock classical"),
        Entry(Domain.MEDIA, "stop_media", "Stop the music", "Stop the music", "stop pause music song playing"),
        // Camera / location / device
        Entry(Domain.CAMERA, "open_camera", "Open the camera", "Open the camera", "camera photo picture take selfie"),
        Entry(Domain.CAMERA, "open_gallery", "Open the gallery", "Open my gallery", "gallery photos pictures images"),
        Entry(Domain.CAMERA, "scan_document", "Scan a document", "Scan this document", "scan document page letter read paper"),
        Entry(Domain.CAMERA, "read_prescription", "Read a prescription", "Scan this prescription", "prescription medicine doctor scan"),
        Entry(Domain.LOCATION, "get_location", "Where am I", "Where am I", "location where place address"),
        Entry(Domain.DEVICE, "device_status_query", "Battery & status", "What's my battery level", "battery charge device status phone"),
        Entry(Domain.CONNECTIVITY, "bluetooth_status_query", "Bluetooth status", "Is Bluetooth on", "bluetooth"),
        Entry(Domain.CONNECTIVITY, "wifi_status_query", "Wi-Fi status", "Is WiFi on", "wifi wi-fi internet network connected"),
        Entry(Domain.MEMORY, "memory_search", "Recall something", "What did I say about the design review", "remember recall said told memory", needsDetail = true),
    )

    private val stop = setOf(
        "a", "an", "the", "my", "me", "i", "is", "are", "am", "to", "of", "for", "on", "in", "at", "and", "or", "can", "you",
        "please", "what", "whats", "how", "do", "does", "it", "this", "that", "some", "with", "from", "be", "get", "query", "now",
    )

    private fun stem(w: String) = when {
        w.length > 5 && w.endsWith("ing") -> w.dropLast(3)
        w.length > 4 && w.endsWith("ed") -> w.dropLast(2)
        w.length > 3 && w.endsWith("s") && !w.endsWith("ss") -> w.dropLast(1)
        else -> w
    }

    internal fun tokens(text: String): Set<String> =
        text.lowercase().replace("'", "").split(Regex("""[^a-z0-9]+""")).filter { it.isNotBlank() && it !in stop }.map(::stem).toSet()

    private val entryTokens: Map<Entry, Set<String>> = CATALOG.associateWith { e -> tokens("${e.label} ${e.keywords} ${e.action.replace('_', ' ')}") }

    /** Closest catalog entries to [text] (+ the model's own guessed action words), best first. */
    fun closest(text: String, guessedDomain: Domain?, guessedAction: String?, limit: Int = 3): List<Entry> {
        val want = tokens(text) + tokens(guessedAction?.replace('_', ' ').orEmpty())
        if (want.isEmpty()) return emptyList()
        return CATALOG.map { e ->
            val overlap = (entryTokens.getValue(e) intersect want).size.toDouble()
            e to (overlap + if (overlap > 0 && guessedDomain == e.domain) 0.5 else 0.0)
        }.filter { it.second >= MIN_SCORE }.sortedByDescending { it.second }.take(limit).map { it.first }
    }

    private const val MIN_SCORE = 1.0

    fun Entry.toSuggestion() = RecoverySuggestion(label, example, runnable = !needsDetail)

    private fun hintLine(entries: List<Entry>): String =
        entries.joinToString(" or ") { "“${it.example}”" }

    /**
     * [intent] is what the classifier produced; [known] says whether AgentOS has that
     * domain/action at all (as opposed to an invented one). Called only when no plan could be built.
     */
    fun recover(text: String, intent: ClassifiedIntent, known: Boolean): Recovery {
        val guessedDomain = intent.domain.takeIf { it != Domain.UNKNOWN }
        val guessedAction = intent.action.takeIf { guessedDomain != null && it.isNotBlank() && it != "unknown" }
        // A real action with a missing detail: say what to add, with that action's own example first.
        if (known && guessedDomain != null) {
            val own = CATALOG.firstOrNull { it.domain == guessedDomain && it.action == guessedAction }
            if (own != null) {
                return Recovery(
                    "I need a bit more detail for that — for example, “${own.example}”.",
                    // Plus the closest *other* things it could have meant — "how did I sleep" was
                    // read as log_sleep, but a question usually wants an answer, not a log entry.
                    (listOf(own.toSuggestion()) + closest(text, guessedDomain, null, limit = 4).filter { it != own }.map { it.toSuggestion() })
                        .filter { it.runnable }.take(3),
                )
            }
        }
        val near = closest(text, guessedDomain, guessedAction)
        if (near.isEmpty()) return Recovery("I don't have a way to do that yet.", emptyList())
        val message = if (guessedAction != null && !known) "I'm not sure how to do that exactly. Did you mean ${hintLine(near.take(2))}?"
        else "I didn't quite catch that. Did you mean ${hintLine(near.take(2))}?"
        return Recovery(message, near.map { it.toSuggestion() })
    }

    /** "EXCEPTION:IllegalStateException:No free slot…" → "No free slot…" for the user. */
    fun humanizeFailure(reason: String): String {
        if (!reason.startsWith("EXCEPTION:")) return reason
        val rest = reason.removePrefix("EXCEPTION:")
        val cls = rest.substringBefore(':')
        val msg = rest.substringAfter(':', "").trim()
        return when {
            msg.isNotBlank() && msg != "null" && (cls == "IllegalStateException" || cls == "IllegalArgumentException") ->
                msg.replaceFirstChar { it.uppercase() }
            else -> "Something went wrong there — please try again"
        }
    }
}
