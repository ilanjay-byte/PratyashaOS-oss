package com.agentos.core.classify

import com.agentos.core.model.ClassifiedIntent
import com.agentos.core.model.Domain

/**
 * Keyword/regex classifier — the "65% resolve instantly, no LLM" fast path from the design
 * deck. Unmatched text classifies as [Domain.UNKNOWN] so the controller can refuse cleanly
 * rather than guess (see docs/ARCHITECTURE.md / the deck's "no hallucinated answer" principle).
 *
 * Rules route only to tools with a real Layer 2 executor. `text`/`send message` and `call`
 * both capture their recipient into a "target" slot — a contact name or a phone number either
 * way; see ResolveContactTool for the real resolution/disambiguation step both the make_call
 * and send_sms task graphs chain it into.
 */
class RuleBasedIntentClassifier : IntentClassifier {

    private class Rule(val domain: Domain, val action: String, val regex: Regex, val slots: (MatchResult) -> Map<String, String>)

    private val rules = listOf(
        // AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md Phase 1 — "save this place as X" /
        // "name this place X" / "call this place X". Placed first, before every other rule in
        // this list, because two of its own verbs ("save"/"call") are also generic catch-alls
        // elsewhere in this file: the plain "call|dial|ring X" make_call rule and the generic
        // "save|add X as Y" contact-save rule would otherwise swallow this phrase first (the
        // classifier returns the first rule in list order that matches anywhere in the text,
        // not the rule whose match starts earliest — same real ordering hazard this file's own
        // send_sms_and_schedule_call/make_call_and_save_contact rules already document for
        // themselves). Requiring the literal word "place"/"location"/"spot" is what makes this
        // rule specific enough to be safely tried first without misfiring on an unrelated
        // "call Priya"/"save this number as Priya".
        Rule(
            Domain.LOCATION,
            "save_named_place",
            Regex("""(?i)\b(?:save|name|call)\s+this\s+(?:place|location|spot)\s+(?:as\s+)?"?([^"?.!]+?)"?\s*[?.!]*$"""),
        ) { m -> mapOf("label" to m.groupValues[1].trim()) },
        // AGENTOS_WEB_AND_ANSWERS_PLAN.md Part A — the browser. Near the top because "search for…",
        // "find…", "read this…", "go back" and "refresh" are also words other rules use loosely;
        // every rule here needs a web word (web/internet/online/google/page/website/browser/tab),
        // a dotted domain, or is an exact short command anchored at both ends.
        Rule(
            Domain.WEB,
            "web_search",
            Regex("""(?i)^(?:please\s+)?(?:(?:search|look\s+up|find|check)\s+(?:the\s+)?(?:web|internet|online|google|duckduckgo)\s+(?:for|about)\s+(.+?)|(?:google|duckduckgo|bing)\s+(.+?)|(?:search\s+for|look\s+up|search|find)\s+(.+?)\s+(?:on\s+the\s+(?:web|internet)|online|on\s+google|on\s+duckduckgo))\s*[.!?]*$"""),
        ) { m -> mapOf("query" to m.groupValues.drop(1).first { it.isNotBlank() }.trim()) },
        Rule(
            Domain.WEB,
            "find_in_page",
            Regex("""(?i)^(?:please\s+)?(?:find|search\s+for|look\s+for|highlight)\s+(?:the\s+word\s+)?(.+?)\s+(?:on|in)\s+(?:this|the)\s+(?:web\s*)?(?:page|site|website|article)\s*[.!?]*$"""),
        ) { m -> mapOf("text" to m.groupValues[1].trim().trim('"', '“', '”')) },
        // Phase A3: "summarize this page", optionally "… and text it to Priya"; "send this page to
        // Priya". Both need a page word, so they can't take "send Priya a message" from send_sms.
        Rule(
            Domain.WEB,
            "summarize_web_page",
            Regex("""(?i)^(?:please\s+|can\s+you\s+|could\s+you\s+)?(?:summari[sz]e|sum\s+up|give\s+me\s+(?:a\s+|the\s+)?(?:summary|gist|short\s+version)\s+of|what'?s\s+the\s+gist\s+of|tl;?dr)\s+(?:this|the)\s+(?:web\s*)?(?:page|article|site|website|story|post)(?:\s+(?:and|then)\s+(?:text|send|message|sms|share|forward)\s+(?:it|that|the\s+summary)\s+to\s+(.+?))?\s*[.!?]*$|^what(?:'s|\s+is)\s+(?:this|the)\s+(?:web\s*)?(?:page|article)\s+about\s*[?.!]*$"""),
        ) { m -> m.groupValues[1].trim().takeIf { it.isNotEmpty() }?.let { mapOf("target" to it) } ?: emptyMap() },
        Rule(
            Domain.WEB,
            "share_web_page",
            Regex("""(?i)^(?:please\s+)?(?:send|share|text|message|forward|sms)\s+(?:this|the)\s+(?:web\s*)?(?:page|link|article|site|website|url|story)(?:'?s\s+link)?\s+(?:to|with)\s+(.+?)\s*[.!?]*$|^(?:please\s+)?(?:send|text|forward)\s+(.+?)\s+(?:this|the)\s+(?:web\s*)?(?:page|link|article|url)\s*[.!?]*$"""),
        ) { m -> mapOf("target" to m.groupValues.drop(1).first { it.isNotBlank() }.trim()) },
        Rule(
            Domain.WEB,
            "read_web_page",
            Regex("""(?i)^(?:please\s+)?(?:stop|pause)\s+reading(?:\s+(?:the|this)\s+(?:web\s*)?(?:page|article))?\s*[.!?]*$"""),
        ) { mapOf("action" to "stop") },
        Rule(
            Domain.WEB,
            "read_web_page",
            Regex("""(?i)^(?:please\s+)?(?:read|speak)\s+(?:out\s+)?(?:this|the)\s+(?:web\s*page|website|article|site|page\s+aloud|page\s+out\s+loud|page\s+to\s+me)(?:\s+(?:aloud|out\s+loud|to\s+me))?\s*[.!?]*$"""),
        ) { emptyMap() },
        Rule(
            Domain.WEB,
            "clear_browsing_data",
            Regex("""(?i)\b(?:clear|delete|wipe|erase|remove)\s+(?:all\s+)?(?:of\s+)?(?:my\s+|the\s+)?(?:browsing|browser|web|internet)\s+(?:data|history|cookies|cache)\b|\b(?:clear|delete)\s+(?:all\s+)?(?:my\s+|the\s+)?(?:browser\s+)?cookies\b"""),
        ) { emptyMap() },
        Rule(
            Domain.WEB,
            "open_website",
            Regex("""(?i)^(?:please\s+)?(?:open|go\s+to|visit|browse\s+to|take\s+me\s+to|load|navigate\s+to|show\s+me)\s+(?:the\s+)?(?:website\s+|site\s+|web\s*page\s+)?((?:https?\s*(?::|\s+colon)\s*(?://|\s*slash\s+slash)\s*)?[a-z0-9-]+(?:\s*(?:\.|\s+dot\s+)\s*[a-z0-9-]+)+(?:/\S*)?)\s*[.!?]*$"""),
        ) { m -> mapOf("address" to m.groupValues[1].trim().trimEnd('.', '!', '?', ',')) },
        Rule(
            Domain.WEB,
            "open_website",
            Regex("""(?i)^(?:please\s+)?(?:open|go\s+to|visit|load|show\s+me)\s+(?:the\s+)?(.+?)\s+(?:official\s+)?(?:web\s*site|site|web\s*page|home\s*page)\s*[.!?]*$"""),
        ) { m -> m.groupValues[1].trim().let { if (it.lowercase() in setOf("the", "a", "my", "this")) emptyMap() else mapOf("address" to it) } },
        Rule(
            Domain.WEB,
            "open_website",
            Regex("""(?i)^(?:please\s+)?(?:open|show|launch|start|go\s+to)\s+(?:the\s+|my\s+|a\s+)?(?:web\s+)?(?:browser|internet)\s*[.!?]*$"""),
        ) { emptyMap() },
        browserControl("back", """(?:go|navigate|take\s+me)\s+back(?:\s+(?:a|one)\s+page)?|back|previous\s+page"""),
        browserControl("forward", """(?:go\s+|navigate\s+)?forward(?:\s+(?:a|one)\s+page)?"""),
        browserControl("reload", """(?:reload|refresh)(?:\s+(?:the|this))?(?:\s+(?:web\s*)?(?:page|tab|site|website))?"""),
        browserControl("scroll_down", """scroll\s+down(?:\s+(?:a\s+bit|more|the\s+page))?|page\s+down"""),
        browserControl("scroll_up", """scroll\s+up(?:\s+(?:a\s+bit|more|the\s+page))?|page\s+up|(?:go\s+)?(?:back\s+)?to\s+the\s+top(?:\s+of\s+the\s+page)?"""),
        browserControl("new_tab", """(?:open\s+)?(?:a\s+)?new\s+(?:browser\s+)?tab"""),
        browserControl("close_tab", """close\s+(?:this\s+|the\s+|current\s+)?tab"""),
        browserControl("close", """(?:close|exit|quit|leave)\s+(?:the\s+)?(?:web\s+)?(?:browser|website)"""),
        // AGENTOS_NUTRITION_PLAN.md Phase 0/1 — nutrition. Early in the list: "scan this…" must
        // reach scan_food before scan_document/camera_ocr, and "I'm 72 kg" / "I had half the
        // pack" before any generic "I'm…"/"I had…" rule. Each needs a food/label/body word, so
        // none of them fire on unrelated sentences.
        Rule(
            Domain.FITNESS,
            "scan_food",
            Regex("""(?i)\b(?:scan|read|check|photograph)\s+(?:the\s+|this\s+|my\s+|a\s+)?(?:food\s+|nutrition(?:al)?\s+)?(?:nutrition(?:al)?\s+(?:label|info(?:rmation)?|facts|panel|table|values?)|food\s+(?:label|packet|pack)|(?:label|packet|pack)\s+(?:of|on)\s+(?:this|my|the)\s+\w+)\b|\bscan\s+(?:this|my|the)\s+(?:food|snack|packet|biscuits?|chips|chocolate|namkeen)\b|\b(?:how\s+many\s+calories|what(?:'s|\s+is)\s+the\s+nutrition(?:al)?\s+value)\s+(?:are\s+|is\s+)?in\s+this\b"""),
        ) { emptyMap() },
        Rule(
            Domain.FITNESS,
            "delete_meal",
            Regex("""(?i)\b(?:delete|remove|undo)\s+(?:my\s+|the\s+)?(?:last|latest|that)\s+(?:meal|food(?:\s+(?:log|entry))?|snack)(?:\s+(?:log|entry))?\b"""),
        ) { emptyMap() },
        // Phase 6 compound: "I had dal, rice and sabzi — can I have dessert?" → the meal card, then a
        // dessert answer that counts that meal. Before the spoken-meal and portion-advice rules.
        Rule(
            Domain.FITNESS,
            "meal_then_dessert",
            Regex("""(?i)^(.*?\b(?:had|ate|eaten)\b.+?)[\s,.;:!?—–-]+(?:so\s+|now\s+|then\s+)?(?:can|should|may|could)\s+i\s+(?:still\s+|also\s+)?(?:have|eat)\s+(?:a\s+|some\s+|any\s+)?(?:dessert|sweets?|something\s+sweet|mithai|ice\s*cream|kheer|payasam|halwa|barfi|burfi|kaju\s+katli|jalebi|gulab\s+jamun|ladd?oo?|cake|chocolate)\b.*$"""),
        ) { m -> mapOf("meal" to m.groupValues[1].trim()) },
        // Phase 4: the meal's photo. Before the spoken-meal rule and the generic open_camera
        // "take a photo" rule; needs a meal word so "take a photo" alone still opens the camera.
        Rule(
            Domain.FITNESS,
            "capture_meal_photo",
            Regex("""(?i)\b(?:take|click|snap|capture)\s+(?:a\s+)?(?:photo|picture|pic|snap)\s+of\s+(?:my|the|this|our)\s+(breakfast|lunch|dinner|snacks?|tiffin|meal|plate|food|thali)\b|\b(?:photograph|snap)\s+(?:my|the|this|our)\s+(breakfast|lunch|dinner|snacks?|tiffin|meal|plate|food|thali)\b|\b(?:log|add)\s+(?:my\s+)?(breakfast|lunch|dinner|snacks?|meal)\s+with\s+a\s+(?:photo|picture|pic)\b"""),
        ) { m ->
            val meal = m.groupValues.drop(1).firstOrNull { it.isNotBlank() }?.lowercase()
            buildMap { meal?.takeIf { it in setOf("breakfast", "lunch", "dinner") || it.startsWith("snack") || it == "tiffin" }
                ?.let { put("mealType", if (it == "tiffin" || it.startsWith("snack")) "snack" else it) } }
        },
        // Phase 3: a spoken meal ("I had 2 rotis, a katori of dal and rice for lunch"). Before the
        // packaged-food portion rule; needs a food word (FoodVocabulary) so "I had a call", "I had
        // a 30 minute run" or "I had to leave" never become meals.
        Rule(
            Domain.FITNESS,
            "log_food_items",
            Regex("""(?i)^\s*(?:(?:for|at)\s+(?:breakfast|lunch|dinner|snacks?|tiffin)\s*,?\s*)?(?:(?:i|we)\s+)?(?:just\s+|also\s+)?(?:had|ate|have\s+had|have\s+eaten|drank)\s+(?!to\b)(?=.*\b(?:${com.agentos.core.nutrition.FoodVocabulary.ALTERNATION})(?:e?s)?\b)|^\s*(?:breakfast|lunch|dinner)\s*:\s*(?=.*\b(?:${com.agentos.core.nutrition.FoodVocabulary.ALTERNATION})(?:e?s)?\b)|\b(?:log|add)\s+(?=.*\b(?:${com.agentos.core.nutrition.FoodVocabulary.ALTERNATION})(?:e?s)?\b).*\b(?:for|to)\s+(?:my\s+)?(?:breakfast|lunch|dinner|snacks?)\b"""),
        ) { emptyMap() }, // the planner passes the whole sentence (rawText) as "text"
        Rule(
            Domain.FITNESS,
            "log_meal",
            Regex("""(?i)\bi\s+(?:just\s+)?(?:ate|had|finished|eaten)\s+(?:only\s+)?(?:the\s+whole\s+(?:pack|packet|bag|box|thing)|the\s+entire\s+(?:pack|packet|bag|box)|all\s+of\s+it|(?:a\s+)?(?:half|quarter|third)(?:\s+(?:of\s+)?(?:the|a|it|that)\s*(?:pack|packet|bag|box)?)?|(?:\d+(?:\.\d+)?|one\s+and\s+a\s+half|one|two|three|four|five|a)\s+(?:servings?|serves?|portions?)|\d+(?:\.\d+)?\s*(?:g|gm|grams?|ml)\b(?:\s+of\s+(?:it|that|the\s+\w+))?)"""),
        ) { m -> mapOf("portion" to m.value) },
        // Phase 5: portion advice. Before nutrition_today ("calories left" stays a number).
        Rule(
            Domain.FITNESS,
            "portion_advice",
            // "can I have dessert" alone is a dessert question about today so far.
            Regex("""(?i)\bwhat\s+(?:should|can)\s+i\s+(?:eat|have)\b|\bhow\s+(?:much|many)\s+(?:rotis?|rice|chapatis?)\s+(?:should|can)\s+i\b|\b(?:portion|diet|food|meal|eating)\s+(?:advice|suggestions?|tips?|plan)\b|\bhow\s+should\s+i\s+(?:change|adjust)\s+my\s+(?:portions?|diet|meals?|food)\b|\bis\s+(?:this|my)\s+(?:meal|food|diet|lunch|dinner|breakfast)\s+(?:ok|okay|fine|good|alright)\b|\b(?:can|should)\s+i\s+(?:have|eat)\s+(?:a\s+|some\s+)?(?:dessert|sweets?|mithai)\b"""),
        ) { m -> if (Regex("""(?i)\b(?:dessert|sweets?|mithai)\b""").containsMatchIn(m.value)) mapOf("question" to "dessert") else emptyMap() },
        Rule(
            Domain.FITNESS,
            "nutrition_today",
            Regex("""(?i)\bhow\s+many\s+calories\s+(?:have\s+i\s+(?:had|eaten|consumed)|(?:do\s+i\s+have\s+)?left|today|can\s+i\s+(?:still\s+)?(?:have|eat))\b|\bcalories?\s+(?:today|left|remaining)\b|\b(?:my\s+)?(?:daily\s+)?calorie\s+(?:target|goal|budget|intake|count)\b|\b(?:nutrition|diet|food)\s+(?:today|summary|so\s+far)\b|\bwhat\s+(?:have\s+i|did\s+i)\s+(?:eaten|eat)\s+today\b|\bhow\s+much\s+protein\s+(?:have\s+i\s+had|today|do\s+i\s+need)\b"""),
        ) { emptyMap() },
        // "Your profile" (user level). Before set_body_profile so "update my profile" opens it.
        Rule(
            Domain.DEVICE,
            "open_profile",
            Regex("""(?i)^.*?\b(?:open|show|edit|update|change|go\s+to|view)\s+(?:me\s+)?(?:my|the)\s+(?:user\s+|personal\s+|body\s+)?(?:profile|details|personal\s+details|personal\s+info)\s*[.!?]*$|^\s*(?:my\s+)?profile\s*[.!?]*$|\bwhat(?:'s|\s+is)\s+in\s+my\s+profile\b"""),
        ) { emptyMap() },
        Rule(
            Domain.FITNESS,
            "set_body_profile",
            Regex("""(?i)\bi\s+weigh\s+\d|\bmy\s+(?:weight|height)\s+is\s+\d|\bi(?:'m|\s+am)\s+(?:a\s+)?\d{2,3}(?:\.\d)?\s*(?:kg|kgs|kilos?|kilograms?|cm|lbs?|pounds?|years?\s+old|yrs?\s+old|year[\s-]old)\b|\bi(?:'m|\s+am)\s+[4-7]\s*(?:ft|feet|foot|')\s*\d{0,2}|\bi(?:'m|\s+am)\b.{0,40}?\b\d{2,3}(?:\.\d)?\s*(?:kg|kgs|kilos?|kilograms?|cm)\b|\b(?:set|update)\s+my\s+(?:weight|height)\b|\bmy\s+name\s+is\s+[a-z]"""),
        ) { emptyMap() }, // the planner passes the whole sentence (rawText) as "text"
        // Open the Health section / Places map. Before fitness_progress, open_navigation etc.
        Rule(
            Domain.FITNESS,
            "sleep_summary",
            Regex("""(?i)\bhow\s+(?:did|have)\s+i\s+(?:sleep|slept|been\s+sleeping)\b|\bhow\s+(?:was|is)\s+my\s+sleep\b|\bsleep\s+(?:summary|report|score|details|quality)\b|\bmy\s+sleep\s+(?:last\s+night|today)\b|\bhow\s+(?:much|long)\s+did\s+i\s+sleep\b|\bdid\s+i\s+sleep\s+well\b"""),
        ) { emptyMap() },
        Rule(
            Domain.FITNESS,
            "open_health",
            Regex("""(?i)\b(?:fitness|health|step|steps|sleep|heart[\s-]*rate)\s+(?:tracker\s+)?trends?\b|^.*?\b(?:open|show|launch|go\s+to)\s+(?:me\s+)?(?:my\s+|the\s+)?(?:health|fitness)(?:\s+(?:and|&)\s+fitness)?(?:\s+(?:app|dashboard|page|screen|section|tab))?\s*[.!?]*$"""),
        ) { m -> if (Regex("""(?i)\btrends?\b""").containsMatchIn(m.value)) mapOf("tab" to "trends") else emptyMap() },
        // Phase 6: the Food tab.
        Rule(
            Domain.FITNESS,
            "open_health",
            Regex("""(?i)\b(?:open|show)\s+(?:me\s+)?(?:my\s+|the\s+)?(?:food|nutrition|meals?|diet)\s+(?:log|diary|tab|history|tracker|page|section)\b|\bwhat\s+did\s+i\s+eat\s+(?:this\s+week|yesterday|today)\b"""),
        ) { mapOf("tab" to "food") },
        Rule(
            Domain.LOCATION,
            "open_places",
            Regex("""(?i)\b(?:open|show|launch)\s+(?:me\s+)?(?:my\s+|the\s+)?(?:map|maps|places|saved\s+places|places\s+map)\s*[.!?]*$|\b(?:show|where(?:'s|\s+is))\s+(?:me\s+)?(?:on\s+)?(?:the\s+)?map\b"""),
        ) { emptyMap() },
        // A spoken medicine schedule ("I take Montec LC every 3 days … set an alarm at 5 pm") —
        // before set_alarm / calendar_write, which used to take it (the on-device model filed the
        // real 2026-11-05 sentence as a calendar event). MedicationTiming.parse needs a "take X"
        // phrase plus a frequency or time, so a plain alarm never lands here.
        Rule(
            Domain.DEVICE,
            "set_medication_schedule",
            Regex("""(?i)^(?=.*\b(?:i\s+(?:have\s+to\s+|need\s+to\s+|must\s+)?take|remind\s+me\s+to\s+take|i'?m\s+(?:taking|on))\b)(?=.*\b(?:alarms?|remind\w*|medicines?|medications?|meds|tablets?|tabs?|pills?|capsules?|doses?|mg|mcg|ml|injections?|syrup|drops|inhaler|vitamins?|supplements?|for\s+my\s+[a-z]+)\b)(?=.*\b(?:every|daily|once|twice|thrice|times\s+a\s+day|weekly|alternate|at\s+\d)).*$"""),
        ) { m -> medicationSlots(m.value) },
        // Heart-rate questions — before fitness_insights / sync; the on-device model invented a
        // non-existent "check_fitness_tracker" action for "check my heart rate" (2026-11-05).
        Rule(
            Domain.FITNESS,
            "heart_rate_query",
            Regex("""(?i)^(?!.*\bheart[\s-]*rate\s+(?:monitor|strap|sensor|band|zones?)\b)(?:.*?)(?:\b(?:check|what'?s|what\s+is|tell\s+me|show\s+(?:me\s+)?|read|get|measure)\s+(?:me\s+)?(?:my\s+)?(?:current\s+|latest\s+|resting\s+|today'?s\s+)?(?:heart[\s-]*rate|pulse|bpm)\b|\bhow\s+(?:fast|high)\s+is\s+my\s+(?:heart[\s-]*rate|pulse)\b|\bhow(?:'s|\s+is)\s+my\s+(?:heart(?:[\s-]*rate)?|pulse)(?:\s+(?:doing|looking|today))?\b|\bmy\s+(?:resting\s+)?heart[\s-]*rate\b)"""),
        ) { emptyMap() },
        // AGENTOS_PROACTIVE_BACKLOG.md item 12 — suggestion mute/unmute/list. Early, because
        // "stop suggesting workouts" would otherwise hit stop_workout, "turn ... back on" the
        // bluetooth/wifi toggles. Each needs "suggest(ion)s/cards/alerts/reminders/briefings" or
        // "muted", so a plain "stop the music" or "turn on wifi" never lands here.
        Rule(
            Domain.NOTIFICATIONS,
            "list_muted_suggestions",
            Regex("""(?i)\b(?:what|which)\s+(?:suggestions?|cards?|alerts?)?\s*(?:have\s+i|did\s+i|are|is)\s+(?:i\s+)?(?:muted|turned\s+off|silenced|switched\s+off)\b|\b(?:list|show)\s+(?:my\s+)?muted\s+(?:suggestions?|cards?|alerts?)\b|\bwhat\s+(?:suggestions?|cards?)\s+(?:are|is)\s+(?:off|muted)\b"""),
        ) { emptyMap() },
        Rule(
            Domain.NOTIFICATIONS,
            "unmute_suggestions",
            Regex("""(?i)^(?=.*\b(?:suggest\w*|cards?|alerts?|reminders?|briefings?|nudges?)\b)(?:.*\b(?:unmute|un-mute)\b|.*\b(?:turn|switch)\s+(?:.+\s+)?back\s+on\b|.*\bback\s+on\b|.*\b(?:start|resume)\s+(?:suggesting|showing|sending)\b.*\bagain\b|.*\blet\s+me\s+(?:hear|see|get)\b.*\bagain\b).*$"""),
        ) { m -> unmuteSlots(m.value) },
        Rule(
            Domain.NOTIFICATIONS,
            "mute_suggestions",
            Regex("""(?i)^(?=.*\b(?:suggest\w*|cards?|alerts?|reminders?|briefings?|nudges?)\b)(?:.*\b(?:stop|don'?t|do\s+not|no\s+more)\s+(?:suggesting|showing|sending|suggest|show|send|giving)\b|.*\b(?:mute|silence)\b|.*\b(?:turn|switch)\s+off\b|.*\bno\s+more\b).*$"""),
        ) { m -> buildMap { com.agentos.core.proactive.SuggestionCategories.match(m.value)?.let { put("category", it.key) } } },
        // Health compound demos (AGENTOS_HEALTH_FITNESS_PLAN.md) — tried this early because
        // their phrases contain plain set_alarm / play_* / start_workout / calendar_write
        // shapes that would otherwise win. Each requires a health-specific word (a workout
        // type, "workout", "sleep") so none fires on an ordinary alarm, song or meeting.
        Rule(
            Domain.FITNESS,
            "workout_with_music",
            Regex("""(?i)\b(?:start|begin|record|track)\s+(?:a\s+|an\s+|my\s+|the\s+)?(?:(walk(?:ing)?|run(?:ning)?|jog(?:ging)?|cycl(?:e|ing)|bike\s+ride|bik(?:e|ing)|ride|swim(?:ming)?|hiit|intervals?|strength(?:\s+training)?|weight\s*(?:lifting|training)|weights|gym|yoga|stretch(?:ing)?|pilates|hike|hiking)(?:\s+(?:workout|session))?|workout|exercise(?:\s+session)?|training\s+session)\s+(?:with|and\s+(?:play|put\s+on|start))\s+(?:some\s+|a\s+|the\s+|my\s+)?(?:music|songs|tunes|playlist)\b|\bplay\s+(?:some\s+)?(?:music|songs|tunes|a\s+playlist)\s+(?:for|during)\s+(?:my\s+|a\s+|the\s+)?(?:(walk(?:ing)?|run(?:ning)?|jog(?:ging)?|cycl(?:e|ing)|bike\s+ride|bik(?:e|ing)|ride|swim(?:ming)?|hiit|intervals?|strength(?:\s+training)?|weight\s*(?:lifting|training)|weights|gym|yoga|stretch(?:ing)?|pilates|hike|hiking)|workout|exercise)\b"""),
        ) { m -> buildMap { WorkoutTypeWords.normalize(m.groupValues[1].ifBlank { m.groupValues[2] })?.let { put("type", it) } } },
        Rule(
            Domain.FITNESS,
            "schedule_workout",
            Regex("""(?i)^(?!.*\bat\s+\d)(?:.*?\b)?(?:(?:find|make|block(?:\s+out)?|schedule|plan|book)\s+(?:some\s+)?(?:time\s+(?:for|to\s+do)\s+)?|add\s+)(?:a\s+|an\s+|my\s+|the\s+)?(?:next\s+)?(?:(walk(?:ing)?|run(?:ning)?|jog(?:ging)?|cycl(?:e|ing)|bike\s+ride|bik(?:e|ing)|ride|swim(?:ming)?|hiit|intervals?|strength(?:\s+training)?|weight\s*(?:lifting|training)|weights|gym|yoga|stretch(?:ing)?|pilates|hike|hiking)|workout|exercise|training\s+session)\b(?:\s+(?:to|in|on)\s+my\s+calendar)?(?:.*\b(tomorrow)\b)?.*$"""),
        ) { m -> buildMap { WorkoutTypeWords.normalize(m.groupValues[1])?.let { put("type", it) }; if (m.groupValues[2].isNotBlank()) put("day", "tomorrow") } },
        Rule(
            Domain.FITNESS,
            "sleep_alarm",
            Regex("""(?i)\b(?:set|plan|make)\s+(?:a\s+|an\s+|my\s+)?(?:(?:wake[\s-]*up|morning)\s+)?alarm\s+(?:based\s+on|around|from|using|for)\s+(?:my\s+)?sleep\b|\bset\s+(?:a\s+|my\s+)?(?:smart|sleep(?:[\s-]*aware)?)\s+alarm\b|\bwake\s+me\s+(?:up\s+)?(?:after|once\s+i'?ve\s+had)\s+(?:enough|a\s+full\s+night'?s?|a\s+good\s+night'?s?)\s+(?:of\s+)?sleep\b|\bwhen\s+should\s+i\s+wake\s+up\b|\bwake\s+me\s+(?:up\s+)?in\s+time\s+for\s+my\s+first\s+(?:meeting|event|appointment)\b"""),
        ) { emptyMap() },
        // Decline-with-a-text-message — the standard "can't talk now" quick reply. Must come
        // before every rule below, not just plain reject_call: "text them saying ..." on its
        // own is exactly send_sms's first rule's shape, which would otherwise swallow this
        // whole phrase as a message-to-"them" before reject_call is even reached (found via a
        // real test failure, not assumed). "the call" here never names a number —
        // RuleBasedTaskGraphBuilder resolves it from whatever's actually ringing at execution
        // time, see ResolveRingingNumberExecutor. Message capture group may be blank (bare
        // "decline the call and text them" with no content); the builder supplies a default.
        Rule(
            Domain.TELEPHONY,
            "decline_call_with_message",
            Regex("""(?i)\b(?:decline|reject)\s+(?:the\s+)?call\s+and\s+(?:text|message)\s+(?:them|him|her)?\s*(?:saying|that says)?\s*(.*)$"""),
        ) { m ->
            mapOf("message" to m.groupValues[1].trim())
        },
        // Compound: "text Priya saying I'm on my way and call her in 10 minutes" —
        // AGENTOS_FEATURE_BACKLOG.md's own named example, unblocked once ScheduledIntent
        // existed (see ToolNames.SCHEDULE_DELAYED_CALL). Must come before the two plain
        // send_sms "saying" rules right below — their own message capture is greedy enough
        // to swallow the whole "...and call her in 10 minutes" tail as message text
        // otherwise, same "specific compound before its own generic catch-all" ordering
        // every compound rule in this file already follows. The "send...to..." variant is
        // listed FIRST between these two, unlike the plain send_sms pair below it — the
        // classifier picks the first *rule* in list order that matches anywhere in the
        // text, not the rule whose match starts earliest, so without this ordering
        // "Send a message to Priya saying..." would incorrectly match the bare
        // "message|text|sms ... saying" variant first, capturing "to Priya" as the target
        // (found via a real failing test, not assumed — the same latent ambiguity exists
        // between the two plain send_sms rules below, untested there, not fixed here since
        // that's pre-existing behavior this change doesn't otherwise touch).
        Rule(
            Domain.MESSAGING,
            "send_sms_and_schedule_call",
            Regex("""(?i)\bsend\s+(?:a\s+)?(?:message|text)\s+to\s+(.+?)\s+saying\s+(.+?)\s+and\s+call\s+(?:them|him|her)\s+(?:back\s+)?in\s+(\d+)\s*(minutes?|mins?|hours?|hrs?)\b"""),
        ) { m -> scheduledCallSlots(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4]) },
        Rule(
            Domain.MESSAGING,
            "send_sms_and_schedule_call",
            Regex("""(?i)\b(?:message|text|sms)\s+(.+?)\s+saying\s+(.+?)\s+and\s+call\s+(?:them|him|her)\s+(?:back\s+)?in\s+(\d+)\s*(minutes?|mins?|hours?|hrs?)\b"""),
        ) { m -> scheduledCallSlots(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4]) },
        // A number then the message, no "saying": "text 9876501234 I will be late" (2026-11-06
        // went to the slow LLM). Numbers only — "text Priya I'm late" stays ambiguous.
        Rule(Domain.MESSAGING, "send_sms", Regex("""(?i)^\s*(?:send\s+(?:a\s+)?)?(?:message|text|sms)\s+(?:to\s+)?(\+?\d[\d\s-]{8,}\d)\s+(?:to\s+say\s+|that\s+|saying\s+)?(.+?)\s*$""")) { m ->
            mapOf("target" to m.groupValues[1].filter { it.isDigit() || it == '+' }, "message" to m.groupValues[2].trim().trimEnd('.'))
        },
        Rule(Domain.MESSAGING, "send_sms", Regex("""(?i)\b(?:message|text|sms)\s+(.+?)\s+(?:saying|that says|and say)\s+(.+)""")) { m ->
            mapOf("target" to m.groupValues[1].trim(), "message" to m.groupValues[2].trim())
        },
        Rule(Domain.MESSAGING, "send_sms", Regex("""(?i)\bsend\s+(?:a\s+)?(?:message|text)\s+to\s+(.+?)\s+(?:saying|that says)\s+(.+)""")) { m ->
            mapOf("target" to m.groupValues[1].trim(), "message" to m.groupValues[2].trim())
        },
        // Cross-service compound: "text Priya my location" — LOCATION read -> MESSAGING write.
        // Neither variant captures a message body — RuleBasedTaskGraphBuilder's send_location
        // graph gets the SMS text entirely from get_location's own "message" output (a Maps-link
        // string, see GetLocationExecutor), not from the utterance. "X" is a contact name or a
        // raw number either way, same resolve_contact node send_sms/make_call already chain
        // into. Neither regex requires "saying"/"that says", so ordering relative to the two
        // plain send_sms rules above doesn't matter (found no overlap either direction).
        Rule(
            Domain.MESSAGING,
            "send_location",
            Regex("""(?i)\b(?:text|message|sms|send)\s+(.+?)\s+my\s+location\b"""),
        ) { m ->
            mapOf("target" to m.groupValues[1].trim())
        },
        Rule(
            Domain.MESSAGING,
            "send_location",
            Regex("""(?i)\b(?:share|send|text|message)\s+(?:my\s+)?location\s+(?:with|to)\s+(.+?)\s*$"""),
        ) { m ->
            mapOf("target" to m.groupValues[1].trim())
        },
        // Cross-service compound: "read my last message from X and call them back" — messaging
        // read -> telephony write, one sentence. Must come before the message_log_query rules
        // below — "read my last message" alone is exactly that block's "last" rule, which would
        // otherwise swallow this whole phrase before the "from X and call ... back" tail is
        // even considered (same list-order-priority reasoning as every compound rule above).
        // "X" here is a contact name or number, resolved (and its "back" call number reused
        // from) the same resolve_contact node send_sms/make_call already chain into — see
        // RuleBasedTaskGraphBuilder's read_message_and_call_back graph.
        Rule(
            Domain.MESSAGING,
            "read_message_and_call_back",
            Regex("""(?i)\bread\s+(?:my\s+)?last\s+(?:text|message)\s+from\s+(.+?)\s+and\s+call\s+(?:them|him|her)\s+back\b"""),
        ) { m ->
            mapOf("target" to m.groupValues[1].trim())
        },
        // Full conversation with one resolved contact — AGENTOS_FEATURE_BACKLOG.md Messaging
        // Tier 2, distinct from message_log_query's own filter="last"/"unread"/"all" (inbox-
        // only, most-recent-first): this shows the whole back-and-forth, both directions,
        // chronological. Must precede the generic message_log_query rules below — "with X" is
        // specific enough that ordering wouldn't strictly matter here, but kept consistent with
        // every other compound-before-catch-all rule in this file.
        Rule(
            Domain.MESSAGING,
            "conversation_query",
            Regex("""(?i)\b(?:show|read)\s+(?:me\s+)?my\s+(?:whole\s+|full\s+)?conversation\s+with\s+(.+?)[?.!]*$"""),
        ) { m ->
            mapOf("target" to m.groupValues[1].trim())
        },
        // Standalone delete-thread — AGENTOS_FEATURE_BACKLOG.md Messaging Tier 2, real
        // ContentResolver.delete, only reachable once AgentOS holds the default-SMS-app role
        // (see ToolNames.DELETE_MESSAGE_THREAD). The compound "block X and delete our message
        // thread" rule above matches first when both verbs are present in one sentence; this
        // covers the delete-only phrasing.
        Rule(
            Domain.MESSAGING,
            "delete_message_thread",
            Regex("""(?i)\bdelete\s+(?:my\s+|our\s+)?(?:message\s+)?(?:thread|texts?|messages?)\s+with\s+(.+?)[?.!]*$"""),
        ) { m ->
            mapOf("target" to m.groupValues[1].trim())
        },
        // Message-log query — "any new texts", "who texted me", "read my messages"/"message
        // log". Mirrors call_log_query's 3-rule shape exactly (unread/last/all), reading the
        // SMS provider's `read` column instead of CallLog's MISSED_TYPE for the first one.
        Rule(
            Domain.MESSAGING,
            "message_log_query",
            Regex("""(?i)\b(?:any\s+)?(?:new|unread)\s+(?:texts?|messages?)\b|\bdid\s+i\s+get\s+(?:a|any)\s+(?:new\s+)?(?:texts?|messages?)\b"""),
        ) { mapOf("filter" to "unread") },
        Rule(
            Domain.MESSAGING,
            "message_log_query",
            Regex("""(?i)\bwho\s+text(?:ed)?\s+me\b|\bread\s+my\s+last\s+(?:text|message)\b|\bwhat'?s\s+my\s+last\s+(?:text|message)\b"""),
        ) { mapOf("filter" to "last") },
        Rule(
            Domain.MESSAGING,
            "message_log_query",
            Regex("""(?i)\bread\s+my\s+(?:texts?|messages?)\b|\bshow\s+(?:me\s+)?my\s+(?:texts?|messages?)\b|\bmessage\s+log\b|\btext\s+(?:log|history)\b|\brecent\s+(?:texts?|messages?)\b"""),
        ) { mapOf("filter" to "all") },
        // Reply — "reply saying ...", "reply to that/it/the last text saying ...", "reply with
        // ...". "that"/"it"/"the last text" here never names a sender — RuleBasedTaskGraphBuilder
        // resolves it from the most recent inbound SMS at execution time, see
        // ResolveLastMessageSenderExecutor. Verbs distinct enough from send_sms's "message|text|
        // sms|send" that ordering relative to those rules doesn't matter.
        Rule(
            Domain.MESSAGING,
            "reply_to_last_message",
            Regex("""(?i)\breply(?:\s+to\s+(?:that|it|the\s+last\s+(?:text|message)))?\s+(?:saying|that says|with)\s+(.+)$"""),
        ) { m ->
            mapOf("message" to m.groupValues[1].trim())
        },
        // First multi-instruction (compound) rule: "call X and add/save it to contacts as Y".
        // Must come before the plain make_call rule below — that one's `(.+)` is greedy enough
        // to swallow the whole compound utterance as `target` otherwise (rules are matched in
        // list order, first match wins). See RuleBasedTaskGraphBuilder's
        // make_call_and_save_contact for the resulting 3-node plan.
        Rule(
            Domain.TELEPHONY,
            "make_call_and_save_contact",
            Regex("""(?i)\bcall\s+(?:the\s+number\s+)?(.+?)\s+and\s+(?:add|save)\s+(?:it\s+|this\s+|them\s+)?(?:to\s+(?:my\s+)?contacts?\s+)?as\s+"?([^"]+?)"?\s*$"""),
        ) { m ->
            mapOf("target" to m.groupValues[1].trim(), "contactName" to m.groupValues[2].trim())
        },
        // Caller ID lookup + block — both require a specific keyword ("caller id" / "calling
        // from" / "block") that doesn't collide with plain make_call's "call|dial|ring", but
        // still placed before it for the same ordering-safety reason as the compound rule above.
        Rule(
            Domain.TELEPHONY,
            "caller_id_lookup",
            Regex("""(?i)\b(?:who(?:'s|\s+is)\s+calling\s+from|check\s+caller\s*id\s+for|caller\s*id\s+for)\s+(\+?[\d][\d\s\-()]{2,}?)\s*\??\s*$"""),
        ) { m ->
            mapOf("number" to m.groupValues[1].trim())
        },
        Rule(
            Domain.TELEPHONY,
            "block_number",
            Regex("""(?i)\bblock\s+(?:the\s+number\s+)?(\+?[\d][\d\s\-()]{2,}?)(?:\s+as\s+spam)?\s*$"""),
        ) { m ->
            mapOf("number" to m.groupValues[1].trim())
        },
        // Compound: "block Priya and delete our message thread" — AGENTOS_FEATURE_BACKLOG.md's
        // own named compound demo, unblocked once AgentOS holds the default-SMS-app role (see
        // ToolNames.DELETE_MESSAGE_THREAD). "target" here is a contact name or a raw number —
        // unlike the plain block_number rule above (digits only), this one resolves through
        // resolve_contact, same as make_call/send_sms. Placed before block_number for the usual
        // "specific compound before its own generic sibling" ordering, though the two regexes
        // don't actually collide (block_number's own capture group requires digits, which a
        // contact name never matches).
        Rule(
            Domain.TELEPHONY,
            "block_and_delete_thread",
            Regex("""(?i)\bblock\s+(.+?)\s+and\s+delete\s+(?:our|the|my)\s+(?:message\s+)?thread\b"""),
        ) { m ->
            mapOf("target" to m.groupValues[1].trim())
        },
        // AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2, Phase 3 (hold/merge/DTMF) — same
        // "live moment, no CONFIRM" SILENT tier as mute_call/speakerphone_* below (see
        // ToolCatalog). Must precede answer_call's own rule right below: "take the call off
        // hold" contains "take...call", which answer_call's own `\btake\s+(?:the\s+)?call\b`
        // would otherwise swallow first — a real collision found and fixed via a failing unit
        // test, not assumed. "call" is required explicitly on hold/resume (not a bare "hold"/
        // "resume") so these don't collide with an unrelated bare "resume" (RESUME_MEDIA's own
        // rule, further down this file, has no such qualifier) — same "qualified vs bare"
        // reasoning mute_call's own rule documents for itself relative to set_media_volume's
        // bare "mute".
        Rule(
            Domain.TELEPHONY,
            "hold_call",
            Regex("""(?i)\b(?:put|place)\s+(?:the\s+)?call\s+on\s+hold\b|\bhold\s+(?:the\s+)?call\b"""),
        ) { emptyMap() },
        Rule(
            Domain.TELEPHONY,
            "resume_call",
            Regex("""(?i)\b(?:take|bring)\s+(?:the\s+)?call\s+off\s+hold\b|\bresume\s+(?:the\s+)?call\b|\bunhold\s+(?:the\s+)?call\b"""),
        ) { emptyMap() },
        Rule(
            Domain.TELEPHONY,
            "merge_calls",
            Regex("""(?i)\bmerge\s+(?:the\s+)?calls?\b|\bconference\s+(?:the\s+)?calls?\s+in\b|\bcombine\s+(?:the\s+)?calls?\b"""),
        ) { emptyMap() },
        // "digits" slot captures the literal spoken/typed sequence — digits, '#', '*' only, same
        // intentional narrowness as other literal-payload slots elsewhere in this file; anything
        // else is left in the raw utterance and stripped by SendDtmfExecutor's own validation,
        // not here. No trailing `\b` after the `[\d#*]+` capture — a real bug found via a failing
        // unit test: `#`/`*` are non-word characters, so `\b` immediately after one (at the end
        // of the phrase) doesn't match, silently forcing the engine to backtrack and drop the
        // trailing symbol from the capture (e.g. "1234#" -> "1234"). "dial N on the call" is
        // deliberately distinct enough from make_call's own "dial <number>" rule (which has no
        // "on the call" trailer) that no reordering relative to it is needed — confirmed no
        // collision, not assumed (and this rule is earlier in list order regardless).
        Rule(
            Domain.TELEPHONY,
            "send_dtmf",
            Regex("""(?i)\bsend\s+(?:the\s+)?(?:tone|dtmf)s?\s+([\d#*]+)|\bpress\s+([\d#*]+)|\bdial\s+([\d#*]+)\s+on\s+the\s+call\b"""),
        ) { m ->
            val digits = m.groupValues.drop(1).firstOrNull { it.isNotBlank() } ?: ""
            mapOf("digits" to digits)
        },
        // Call answer/reject (#5 of the call-capability ask) — verbs distinct enough from
        // make_call's "call|dial|ring" that ordering relative to it doesn't matter. Deliberately
        // requires "call"/"phone" (not bare "answer"/"pick up") to avoid misclassifying an
        // unrelated sentence that happens to contain either word — see AnswerCallExecutor.
        Rule(
            Domain.TELEPHONY,
            "answer_call",
            Regex("""(?i)\b(?:answer|pick\s+up|take)\s+(?:the\s+)?(?:call|phone)\b"""),
        ) { emptyMap() },
        // "hang up" alone is unambiguous phone terminology in this app's vocabulary (nothing
        // else uses it), so it doesn't need the same call/phone qualifier the other verbs do.
        Rule(
            Domain.TELEPHONY,
            "reject_call",
            Regex("""(?i)\b(?:reject|decline|end)\s+(?:the\s+)?call\b|\bhang\s*up\b"""),
        ) { emptyMap() },
        // In-call audio controls (Telephony Tier 1, 2026-09-01) — "mute"/"unmute" qualified with
        // "the call"/"myself"/"mic"/"microphone" so this doesn't swallow a bare "mute" (that
        // stays set_media_volume's own rule, level=0, further down). Must therefore come before
        // that MEDIA rule in list order — same "specific compound before generic catch-all"
        // reasoning every compound rule in this file already documents for itself.
        Rule(
            Domain.TELEPHONY,
            "mute_call",
            Regex("""(?i)\bmute\s+(?:the\s+call|myself|my\s+(?:mic|microphone))\b"""),
        ) { emptyMap() },
        Rule(
            Domain.TELEPHONY,
            "unmute_call",
            Regex("""(?i)\bunmute\s+(?:the\s+call|myself|my\s+(?:mic|microphone))\b"""),
        ) { emptyMap() },
        // "speaker"/"speakerphone" has no existing collision elsewhere in this file (unlike
        // "mute"), so these don't need the same qualifier-required narrowing.
        Rule(
            Domain.TELEPHONY,
            "speakerphone_on",
            Regex("""(?i)\b(?:turn\s+on|enable)\s+(?:the\s+)?speaker(?:phone)?\b|\bput\s+(?:it|the\s+call)\s+on\s+speaker(?:phone)?\b|\bspeaker(?:phone)?\s+on\b"""),
        ) { emptyMap() },
        Rule(
            Domain.TELEPHONY,
            "speakerphone_off",
            Regex("""(?i)\b(?:turn\s+off|disable)\s+(?:the\s+)?speaker(?:phone)?\b|\btake\s+(?:it|the\s+call)\s+off\s+speaker(?:phone)?\b|\bspeaker(?:phone)?\s+off\b"""),
        ) { emptyMap() },
        // Silence unknown callers (Telephony Tier 1, 2026-09-01) — a persisted policy toggle
        // read by AgentOsCallScreeningService, not a live-moment action, so unlike the 4 rules
        // above this one keeps its normal CONFIRM gate (see ToolCatalog) — turning it on is a
        // real, ongoing change to which calls actually ring. "stop_silencing" must come first:
        // its own phrasing ("stop silencing...") never collides with "silence..." (different
        // word — "silencing" vs "silence" — see the classifier rule's own comment for why), but
        // placed first anyway for the same "specific/negating case before its own positive
        // counterpart" ordering-safety habit every compound rule in this file already follows.
        Rule(
            Domain.TELEPHONY,
            "stop_silencing_unknown_callers",
            Regex("""(?i)\bstop\s+silencing\s+unknown\s+(?:callers?|numbers?)\b|\bturn\s+off\s+unknown\s+caller\s+silencing\b|\blet\s+unknown\s+callers?\s+through\b"""),
        ) { emptyMap() },
        Rule(
            Domain.TELEPHONY,
            "silence_unknown_callers",
            Regex("""(?i)\bsilence\s+(?:calls?\s+from\s+)?unknown\s+(?:callers?|numbers?)\b|\bturn\s+on\s+unknown\s+caller\s+silencing\b"""),
        ) { emptyMap() },
        // Cross-service compound: "who called me and did they text too?" — telephony read ->
        // messaging read, correlated on the same resolved number. Must come before the
        // call_log_query rules below — "who called me" alone is exactly that block's "last"
        // rule, which would otherwise swallow this whole phrase before the "and did they text"
        // tail is even considered. Both halves are read-only (no CONFIRM gate on either), so
        // this needs no per-node confirmation the way a write-side compound would — see
        // RuleBasedTaskGraphBuilder's who_called_and_texted graph.
        Rule(
            Domain.TELEPHONY,
            "who_called_and_texted",
            Regex("""(?i)\bwho\s+called\s+me\s+and\s+did\s+(?:they|he|she)\s+text\s*(?:too|as\s+well)?\??\s*$"""),
        ) { emptyMap() },
        // Call-log query — "who called me", "any missed calls", "call log"/"call history"/
        // "recent calls". Must come before the plain make_call rule below, same reason as the
        // rules above it: "call log"/"call history" contain "call " followed by a word, which
        // make_call's `(.+)` would otherwise swallow as its target.
        Rule(
            Domain.TELEPHONY,
            "call_log_query",
            Regex("""(?i)\b(?:any\s+)?missed\s+calls?\b|\bdid\s+i\s+miss\s+(?:a|any)\s+calls?\b"""),
        ) { mapOf("filter" to "missed") },
        Rule(
            Domain.TELEPHONY,
            "call_log_query",
            Regex("""(?i)\bwho\s+call(?:ed)?(?:\s+me)?(?:\s+last)?\b"""),
        ) { mapOf("filter" to "last") },
        Rule(
            Domain.TELEPHONY,
            "call_log_query",
            Regex("""(?i)\bcall\s+(?:log|history)\b|\brecent\s+calls\b|\bshow\s+(?:me\s+)?my\s+calls\b"""),
        ) { mapOf("filter" to "all") },
        // Callback — "call them/him/her back", "return the/that call", bare "call back". "the
        // call" here never names a number — RuleBasedTaskGraphBuilder resolves it from the most
        // recent call-log entry at execution time, see ResolveLastCallerExecutor. Also must
        // come before plain make_call for the same swallowing reason.
        Rule(
            Domain.TELEPHONY,
            "callback_last_call",
            Regex("""(?i)\bcall\s+(?:them|him|her)\s+back\b|\breturn\s+(?:the|that)\s+call\b|\bcall\s+back\b"""),
        ) { emptyMap() },
        // "on/using/via/from (my) SIM 1/2" (digit or word form) is an optional trailing clause,
        // stripped from the captured target so it never gets passed to resolve_contact as part
        // of a contact name — Telephony Tier 1 (2026-09-01, the F34 is dual-SIM). See
        // RuleBasedTaskGraphBuilder's make_call case / MakeCallExecutor's real
        // PhoneAccountHandle resolution. Normalized to "1"/"2" here so the task graph/executor
        // never has to deal with the word forms.
        Rule(
            Domain.TELEPHONY,
            "make_call",
            // "call" as a command only. Not the noun ("I had a call with Priya", "my call went
            // long", "the missed call from Rahul") — it used to dial "with Priya" (2026-11-20) —
            // so no article/possessive before it and no preposition starting the target.
            Regex("""(?i)(?<!\b(?:a|an|the|my|your|our|his|their|that|this|missed|video|phone|conference|zoom|work)\s)\b(?:call|dial|ring)\s+(?!(?:with|from|about|for|at|in|on|was|is|went|got|dropped|ended|took|lasted)\b)(.+?)(?:\s+(?:on|using|via|from)\s+(?:my\s+)?sim\s*#?\s*(1|2|one|two))?[.!?]*$"""),
        ) { m ->
            val (target, simInTarget) = callTarget(m.groupValues[1])
            val rawSim = m.groupValues[2].ifBlank { null } ?: simInTarget
            val sim = when (rawSim?.lowercase()) {
                "one" -> "1"
                "two" -> "2"
                else -> rawSim
            }
            buildMap {
                put("target", target)
                sim?.let { put("sim", it) }
            }
        },
        // Trailing "saying .../with (the) message ..." clause is optional and lazy-then-rest,
        // same shape make_call's own trailing SIM clause already uses — AGENTOS_PROACTIVE_LAYER_
        // PLAN.md Phase 1 Task 5's context-aware alarm message, deliberately scoped to this one
        // phrasing rather than general NLU (same narrowness DateTimePhraseParser documents for
        // itself).
        Rule(
            Domain.CLOCK,
            "set_alarm",
            Regex("""(?i)\bset\s+(?:an\s+)?alarm\s+for\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm)?(?:\s+(?:saying|with\s+(?:the\s+)?message)\s+(.+))?"""),
        ) { m ->
            var hour = m.groupValues[1].toInt()
            val minute = m.groupValues[2].ifBlank { "0" }
            val meridiem = m.groupValues[3].lowercase()
            if (meridiem == "pm" && hour < 12) hour += 12
            if (meridiem == "am" && hour == 12) hour = 0
            val message = m.groupValues[4].trim().takeIf { it.isNotBlank() }
            buildMap {
                put("hour", hour.toString())
                put("minute", minute)
                message?.let { put("message", it) }
            }
        },
        Rule(Domain.CLOCK, "cancel_alarm", Regex("""(?i)\b(?:cancel|dismiss|turn off)\s+(?:the\s+|my\s+)?alarm""")) { emptyMap() },
        // Timer — distinct from alarm (a countdown, not a clock time), "timer" keyword doesn't
        // collide with set_alarm's own "alarm" keyword so ordering doesn't matter. 3 separate
        // unit rules (hours/minutes/seconds) rather than one combined-duration regex — same
        // deliberately-narrow scope DateTimePhraseParser documents for itself, covers the
        // overwhelmingly common "set a timer for N <unit>" phrasing without attempting general
        // duration parsing ("5 minutes and 30 seconds" isn't supported).
        Rule(Domain.CLOCK, "set_timer", Regex("""(?i)\bset\s+(?:a\s+)?timer\s+for\s+(\d+)\s*(?:hours?|hrs?)\b""")) { m ->
            mapOf("seconds" to (m.groupValues[1].toInt() * 3600).toString())
        },
        Rule(Domain.CLOCK, "set_timer", Regex("""(?i)\bset\s+(?:a\s+)?timer\s+for\s+(\d+)\s*(?:minutes?|mins?)\b""")) { m ->
            mapOf("seconds" to (m.groupValues[1].toInt() * 60).toString())
        },
        Rule(Domain.CLOCK, "set_timer", Regex("""(?i)\bset\s+(?:a\s+)?timer\s+for\s+(\d+)\s*(?:seconds?|secs?)\b""")) { m ->
            mapOf("seconds" to m.groupValues[1])
        },
        // Next-alarm query — deliberately phrased around what's actually answerable: Android
        // has no public API to list *all* alarms (see ToolNames.NEXT_ALARM_QUERY's kdoc), only
        // the next one. "What alarms do I have" still routes here rather than to UNKNOWN — the
        // answer just describes the next alarm, not a full list.
        Rule(
            Domain.CLOCK,
            "next_alarm_query",
            Regex("""(?i)\bwhat\s+alarms?\s+do\s+i\s+have\b|\bdo\s+i\s+have\s+(?:any\s+)?alarms?\b|\bwhen'?s\s+my\s+next\s+alarm\b|\bwhat'?s\s+my\s+next\s+alarm\b"""),
        ) { emptyMap() },
        Rule(Domain.CONTACTS, "read_contacts", Regex("""(?i)\b(?:find|look up|search for)\s+(.+?)\s+in\s+(?:my\s+)?contacts""")) { m ->
            mapOf("query" to m.groupValues[1].trim())
        },
        // Bare "list/show my contacts" — same action as read_contacts, blank "query". Not a
        // special case in ReadContactsExecutor: ContactsLookup.query already returns every
        // contact, unfiltered, when its own query string is blank.
        Rule(
            Domain.CONTACTS,
            "read_contacts",
            Regex("""(?i)\b(?:list|show)\s+(?:me\s+)?my\s+contacts\b|\bwho'?s\s+in\s+my\s+contacts\b"""),
        ) { mapOf("query" to "") },
        // "delete X from (my) contacts" — X is always a name here (unlike make_call/send_sms,
        // there's no sensible raw-number phrasing: "delete 9876543210 from my contacts" is
        // unusual enough not to special-case). Resolved via the same resolve_contact node
        // make_call/send_sms already chain into — see RuleBasedTaskGraphBuilder's
        // delete_contact graph and ResolveContactTool's "contactId" output.
        Rule(
            Domain.CONTACTS,
            "delete_contact",
            Regex("""(?i)\b(?:delete|remove)\s+(.+?)\s+from\s+(?:my\s+)?contacts\b"""),
        ) { m ->
            mapOf("target" to m.groupValues[1].trim())
        },
        // "update/change X's number to Y" — the far more common real request than a rename
        // ("someone changed their number"), so it's the primary update_contact rule; "rename X
        // to Y" below covers the name-change case UpdateContactExecutor also supports.
        Rule(
            Domain.CONTACTS,
            "update_contact",
            Regex("""(?i)\b(?:update|change)\s+(.+?)'s\s+number\s+to\s+(\+?[\d][\d\s\-()]{2,})\s*$"""),
        ) { m ->
            mapOf("target" to m.groupValues[1].trim(), "newNumber" to m.groupValues[2].trim())
        },
        Rule(
            Domain.CONTACTS,
            "update_contact",
            Regex("""(?i)\brename\s+(.+?)\s+to\s+(.+?)(?:\s+in\s+(?:my\s+)?contacts)?\s*$"""),
        ) { m ->
            mapOf("target" to m.groupValues[1].trim(), "newName" to m.groupValues[2].trim())
        },
        // Standalone "save/add <number> [to (my) contacts] as <name>" — no "call" prefix, so no
        // overlap with make_call_and_save_contact above; requires the literal "as" so it doesn't
        // collide with calendar_write's "add X to (my) calendar" either.
        Rule(
            Domain.CONTACTS,
            "save_contact",
            // "in/into/to (my) contacts" before "as" — "save 9876501234 in contact as Ilan
            // Jayaraman" saved the number "9876501234 in contact" (2026-11-06).
            Regex("""(?i)\b(?:save|add)\s+(.+?)\s+(?:(?:to|in|into|on)\s+(?:my\s+|the\s+)?(?:contacts?|phone\s*book|address\s+book)\s+)?as\s+"?([^"]+?)"?\s*[.!]*$"""),
        ) { m ->
            mapOf("number" to m.groupValues[1].trim(), "name" to m.groupValues[2].trim())
        },
        Rule(Domain.CALENDAR, "calendar_read", Regex("""(?i)\bwhat'?s\s+on\s+(?:my\s+)?calendar\b|\bcheck\s+(?:my\s+)?calendar\b""")) { emptyMap() },
        // "when" captures anything after "calendar" ("...to my calendar tomorrow at 3pm") —
        // may be blank (no trailing clause at all, or the date/time is embedded in "title"
        // instead: "add dentist tomorrow at 3pm to my calendar"). RuleBasedTaskGraphBuilder's
        // calendar_write case runs DateTimePhraseParser over both "when" and "title" to handle
        // either phrasing; previously calendar_write ignored any date/time entirely and always
        // scheduled for right now — see AGENTOS_FEATURE_BACKLOG.md.
        Rule(Domain.CALENDAR, "calendar_write", Regex("""(?i)\badd\s+(.+?)\s+to\s+(?:my\s+)?calendar\b(.*)$""")) { m ->
            mapOf("title" to m.groupValues[1].trim(), "when" to m.groupValues[2].trim())
        },
        // "add a meeting tomorrow at 5 pm", "schedule a call with Ravi at 4 pm today" — no
        // "calendar" word, so the rule above missed it and the on-device model kept "add a
        // meeting" as the title (2026-12-03). Needs an event word and a day/time; the date/time
        // stays in "title" and the planner splits it out (same as "add dentist tomorrow at 3pm
        // to my calendar").
        Rule(
            Domain.CALENDAR,
            "calendar_write",
            Regex("""(?i)^\s*(?:please\s+)?(?:add|schedule|set\s+up|book|create|put\s+in|plan)\s+((?:an?\s+|the\s+|my\s+)?(?:[\w'-]+\s+){0,3}?(?:meeting|appointment|call|event|catch[\s-]?up|interview|review|session|class|standup|stand-up|sync|demo|visit|check[\s-]?up|party)\b.*?\b(?:today|tonight|tomorrow|day\s+after\s+tomorrow|on\s+\w+|at\s+\d|next\s+\w+|this\s+(?:morning|afternoon|evening|\w+day)|\d{1,2}(?::\d{2})?\s*(?:am|pm))\b.*?)\s*[.!]*$"""),
        ) { m -> mapOf("title" to m.groupValues[1].trim(), "when" to "") },
        Rule(Domain.LOCATION, "get_location", Regex("""(?i)\bwhere\s+am\s+i\b""")) { emptyMap() },
        // AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md Phase 1 — "target" is a place name/
        // address, resolved via ResolvePlaceExecutor (Nominatim) before open_navigation acts,
        // same "raw slot, resolved by a later node" shape make_call/send_sms already use for a
        // spoken contact name.
        // Traffic insights (2026-11-09): traffic questions, best time to leave, faster route.
        // Before open_navigation, which used to take "traffic to X". "… to reach by 6 pm" → by.
        Rule(
            Domain.LOCATION,
            "traffic_insights",
            Regex("""(?i)\btraffic\s+(?:like\s+|now\s+|right\s+now\s+)?(?:to|towards|on\s+the\s+way\s+to|for|till|until)\s+(.+?)[?.!]*$|\b(?:best|right|good)\s+time\s+to\s+(?:leave|go|start|drive|head\s+out|set\s+off)\s+(?:for|to|towards)\s+(.+?)[?.!]*$|\bwhen\s+should\s+i\s+(?:leave|go|start|head\s+out|set\s+off)\s+(?:for|to|towards)\s+(.+?)[?.!]*$|\b(?:fast(?:er|est)|quick(?:er|est)|best|shortest)\s+(?:route|way)\s+(?:to|for|towards)\s+(.+?)[?.!]*$|\bhow\s+long\s+(?:will\s+it|does\s+it|would\s+it)\s+take\s+(?:me\s+)?to\s+(?:get|reach|drive)\s+(?:to\s+)?(.+?)[?.!]*$"""),
        ) { m -> trafficSlots(m.groupValues.drop(1).firstOrNull { it.isNotBlank() }.orEmpty()) },
        Rule(
            Domain.LOCATION,
            "open_navigation",
            // + "I want to ride/go/drive to X", "take me to X" (2026-11-06: these reached the LLM
            // and came back unknown). Traffic questions go to traffic_insights (above).
            Regex("""(?i)\b(?:navigate|directions?)\s+to\s+(.+?)[?.!]*$|\bhow\s+do\s+i\s+get\s+to\s+(.+?)[?.!]*$|\b(?:i\s+(?:want|need|have)\s+to|let'?s|i'?m\s+(?:going|heading)\s+to)\s+(?:go|ride|drive|travel|head|get|commute)\s+(?:to|towards)\s+(.+?)[?.!]*$|\btake\s+me\s+to\s+(.+?)[?.!]*$"""),
        ) { m ->
            val target = m.groupValues.drop(1).firstOrNull { it.isNotBlank() } ?: ""
            mapOf("target" to target.trim())
        },
        Rule(Domain.NOTIFICATIONS, "read_notifications", Regex("""(?i)\bread\s+(?:my\s+)?notifications\b|\bwhat\s+notifications\b""")) { emptyMap() },
        // "Clear all" also reaches this tool via submitDirectAction (see AgentOSScreen) — this
        // rule is just the voice-command path to the same real tray-clearing tool. See
        // ClearNotificationsExecutor.
        Rule(
            Domain.NOTIFICATIONS,
            "clear_notifications",
            Regex("""(?i)\b(?:clear|dismiss)\s+(?:all\s+)?(?:my\s+)?notifications\b"""),
        ) { emptyMap() },
        // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 1 — must precede the bare camera_ocr rule
        // below: distinct enough wording ("prescription" vs "text") that ordering wouldn't
        // actually matter today, but placed first anyway for the same "specific case before its
        // own generic sibling" habit every compound rule in this file follows.
        Rule(
            Domain.CAMERA,
            "read_prescription",
            Regex("""(?i)\b(?:scan|read|photograph|capture|take\s+a\s+(?:photo|picture)\s+of)\s+(?:this\s+|my\s+|a\s+|an\s+|another\s+|the\s+|new\s+)?(?:new\s+)?prescription\b"""),
        ) { emptyMap() },
        Rule(
            Domain.CAMERA,
            "scan_document",
            Regex("""(?i)\b(?:scan|read)\s+(?:this\s+|a\s+|my\s+|the\s+)?(?:document|page|letter|notice|invitation|invite|receipt|bill|appointment(?:\s+(?:slip|card|letter))?|flyer|poster)\b"""),
        ) { emptyMap() },
        Rule(Domain.CAMERA, "camera_ocr", Regex("""(?i)\bscan\s+(?:this\s+)?text\b""")) { emptyMap() },
        Rule(
            Domain.CAMERA,
            "camera_capabilities",
            Regex("""(?i)\b(?:camera (?:modes|capabilities|settings)|what camera modes|check (?:the |my )?camera)\b"""),
        ) { emptyMap() },
        // AGENTOS_CAMERA_PLAN.md — the real Gallery replaces view_photos' OCR-scan-only result card
        // as the target of "show my photos" (OCR scans are the gallery's "Scans" album now).
        Rule(
            Domain.CAMERA,
            "open_gallery",
            Regex("""(?i)\b(?:open|show|view|see|browse)\s+(?:me\s+)?(?:my\s+|the\s+|all\s+(?:my\s+)?)?(?:(screenshots|videos|scans|agentos\s+photos)|gallery|photos|pictures|pics|camera\s+roll|albums?)\b|\bphotos (?:i(?:'ve| have)? )?(?:taken|captured)\b"""),
        ) { m -> buildMap { albumFor(m.groupValues[1])?.let { put("album", it) } } },
        Rule(
            Domain.CAMERA,
            "open_camera",
            Regex("""(?i)\b(?:open|launch|start)\s+(?:the\s+|my\s+)?(?:(front|selfie|ultra[\s-]?wide|wide[\s-]?angle)\s+)?camera(?:\s+(?:in|on)\s+([a-z-]+(?:\s+up)?)\s+mode)?\b|\btake\s+(?:a\s+)?(photo|picture|pic|selfie)\b|\b(record|shoot)\s+(?:a\s+)?video\b|\btake\s+(?:a\s+)?(portrait|panorama|pano)(?:\s+(?:photo|picture|shot))?\b|\b(?:open|use|switch\s+to)\s+(macro|close[\s-]?up|video|portrait|panorama|pano|night|selfie)\s+mode\b"""),
        ) { m -> cameraSlots(m.groupValues.drop(1)) },
        // The user's own songs on the phone (2026-12-04): "play my songs/music", "play local
        // music", "play songs on my phone", "play X from my songs/phone/library". Before every
        // archive rule, since the bare "play X" catch-all below would otherwise take these. A
        // bare "play Oru Kana" still goes to play_archive_media, whose executor checks the
        // local library first.
        Rule(
            Domain.MEDIA,
            "play_local_music",
            Regex("""(?i)\b(?:play|shuffle)\s+(?:all\s+)?(?:of\s+)?(?:my|local|downloaded|offline)\s+(?:own\s+|downloaded\s+|local\s+|offline\s+)?(?:songs|music|tracks|flacs?|library)\b(?:\s+(?:on|from)\s+(?:my\s+|the\s+)?phone)?\s*[.!]*$|\b(?:play|shuffle)\s+(?:the\s+)?(?:songs|music|tracks)\s+(?:on|from|stored\s+on)\s+(?:my\s+|the\s+)?phone\b"""),
        ) { _ -> emptyMap() },
        Rule(
            Domain.MEDIA,
            "play_local_music",
            Regex("""(?i)\bplay\s+(.+?)\s+(?:from|on|in)\s+my\s+(?:own\s+)?(?:songs|music|tracks|phone|library|downloads)\b"""),
        ) { m -> mapOf("query" to m.groupValues[1].trim()) },
        // archive.org video — "watch X from the archive/archive.org" or "play X video from
        // ...". Must come before the bare (no "archive" wording) rules below — same
        // "specific case before its own greedy catch-all" reasoning play_video used to
        // document for itself before it was removed. Naming "archive"/"archive.org"
        // explicitly is still accepted (redundant with the bare rules below, which also
        // match it — harmless, first match in list order wins), just no longer required.
        // See RuleBasedTaskGraphBuilder's play_archive_media graph / ArchiveOrgConnector's
        // category map for what "category" has to be one of.
        Rule(
            Domain.MEDIA,
            "play_archive_media",
            Regex("""(?i)\bwatch\s+(?:a\s+)?(.+?)\s+from\s+(?:the\s+)?archive(?:\.org)?\b|\bplay\s+(?:a\s+)?(.+?)\s+video\s+from\s+(?:the\s+)?archive(?:\.org)?\b"""),
        ) { m -> archiveFacetSlots((m.groupValues[1].ifBlank { m.groupValues[2] }).trim(), "video") },
        // archive.org music — bare "play X (music)? from the archive/archive.org" (no
        // "video"/"watch" — that's the video rule above, checked first) defaults to music,
        // archive.org's other, more iconic free-media association. The raw captured phrase
        // may carry language/composer/format facets too (e.g. "tamil music composed by
        // Ilaiyaraaja in FLAC format") — see ArchiveFacetParser.
        Rule(
            Domain.MEDIA,
            "play_archive_media",
            Regex("""(?i)\bplay\s+(?:some\s+)?(.+?)\s+(?:music\s+)?from\s+(?:the\s+)?archive(?:\.org)?\b"""),
        ) { m -> archiveFacetSlots(m.groupValues[1].trim(), "music") },
        // "What genre(s) [of music] is/are available in/for <language>" — a real, live
        // scrape-sampled tag listing (ArchiveOrgConnector#queryGenres), not a fabricated
        // taxonomy. Scoped to archive.org only (no Spotify/Jamendo equivalent to route to),
        // so unlike play_archive_media this doesn't need to name "archive" explicitly.
        Rule(
            Domain.MEDIA,
            "archive_genre_query",
            Regex("""(?i)\b(?:what|which)\s+(?:music\s+)?genres?\s+(?:of\s+(?:the\s+)?music\s+)?(?:is|are)\s+available\s+(?:in|for)\s+(.+?)[?.]*$"""),
        ) { m -> mapOf("language" to m.groupValues[1].trim().lowercase()) },
        // IPTV live TV/radio (github.com/iptv-org/iptv) — a second real playback source
        // alongside archive.org. Explicitly names "iptv"/"live tv", so it never becomes the
        // bare play/watch default (that stays archive.org, see the 2026-08-24 backlog entry)
        // — must therefore be checked BEFORE the bare catch-alls below, or e.g. "watch news
        // on iptv" would already have matched the bare "watch X" rule first, with "news on
        // iptv" as an unrecognized archive.org category. mediaType default is "video" here
        // (watch/play); the third rule below ("listen to ... iptv") is the only thing that
        // makes it "music" — unlike archive.org, an IPTV category doesn't imply which one,
        // since it's the SAME stream URL either way (see IptvConnector's kdoc): mediaType is
        // a rendering choice, not a search facet, for this provider.
        Rule(
            Domain.MEDIA,
            "play_iptv_media",
            Regex("""(?i)\b(?:watch|play)\s+(?:a\s+|some\s+)?(.+?)\s+(?:on|via)\s+(?:iptv|live\s*tv)\b"""),
        ) { m -> iptvFacetSlots(m.groupValues[1].trim(), "video") },
        Rule(
            Domain.MEDIA,
            "play_iptv_media",
            Regex("""(?i)\b(?:watch|play)\s+(?:iptv|live\s*tv)\s+(.+)$"""),
        ) { m -> iptvFacetSlots(m.groupValues[1].trim(), "video") },
        // Audio-only playback of the exact same stream — e.g. a news channel the user just
        // wants to hear, not watch. Routes to JamendoPlaybackService instead of the video
        // overlay; see IptvConnector.play.
        Rule(
            Domain.MEDIA,
            "play_iptv_media",
            Regex("""(?i)\blisten\s+to\s+(?:a\s+|some\s+)?(.+?)\s+(?:on|via)\s+(?:iptv|live\s*tv)\b"""),
        ) { m -> iptvFacetSlots(m.groupValues[1].trim(), "music") },
        // Bare "watch X"/"play X video" (no "archive"/"archive.org" mentioned) — real
        // hardware gap found 2026-08-24 verifying intent classification: archive.org is now
        // the ONLY playback provider (play_media/play_video and their Spotify/Jamendo/
        // Pixabay-direct routing were removed the same day, see AGENTOS_FEATURE_BACKLOG.md),
        // so requiring the word "archive" to disambiguate between providers no longer serves
        // any purpose — it was just silently dropping every bare "play X"/"watch X" through
        // to the small on-device LLM fallback classifier, which real testing showed
        // hallucinating CAMERA/camera_ocr for phrasing this size of model can't reliably
        // generalize on ("play ilayaraja songs" opened the camera). Routing these
        // deterministically here instead closes that whole category, not just the one
        // phrase found. Must come before the bare "play X" music catch-all below (same
        // "video's own trigger word first" ordering the archive-specific rules already use).
        Rule(
            Domain.MEDIA,
            "play_archive_media",
            Regex("""(?i)\bwatch\s+(?:a\s+|some\s+)?(.+)$"""),
        ) { m -> archiveFacetSlots(m.groupValues[1].trim(), "video") },
        Rule(
            Domain.MEDIA,
            "play_archive_media",
            Regex("""(?i)\bplay\s+(?:a\s+|some\s+)?(.+?)\s+video\b"""),
        ) { m -> archiveFacetSlots(m.groupValues[1].trim(), "video") },
        // Bare "play X" (no "archive"/"archive.org", no "video") — music, the default, same
        // reasoning as the archive-specific music rule above. Must come last among every
        // MEDIA play/watch rule — it's the most generic possible catch-all (matches any
        // "play ...").
        Rule(
            Domain.MEDIA,
            "play_archive_media",
            Regex("""(?i)\bplay\s+(?:some\s+)?(.+)$"""),
        ) { m -> archiveFacetSlots(m.groupValues[1].trim(), "music") },
        // Media transport controls — real, callable control surfaces via NowPlayingRegistry
        // (see ToolNames.kt), not just logged intent. Bare "pause"/"skip" etc. are
        // deliberately permissive, same "unambiguous in this app's vocabulary" reasoning
        // reject_call's bare "hang up" already documents — no other domain uses any of
        // these words. "skip"/"next" is narrower than the others: bare "next" alone is a
        // common enough word elsewhere (e.g. next_alarm_query's own "next alarm") that only
        // "skip" is allowed bare; "next" requires a media noun right after it.
        // stop_workout must precede stop_media's bare "\bstop\b" (AGENTOS_HEALTH_FITNESS_PLAN.md):
        // it requires a workout noun, so plain "stop" still reaches stop_media below.
        // Real 2026-11-06 phrasings that fell through to the slow LLM: Whisper heard "end workout"
        // as "end work up"; "I am going for a walk" is how people start one.
        Rule(Domain.FITNESS, "stop_workout", Regex("""(?i)\b(?:stop|end|finish)\s+(?:my\s+|the\s+)?work\s*-?\s*(?:up|out)\b.*""")) { m -> intensitySlot(m.value) },
        Rule(
            Domain.FITNESS,
            "start_workout",
            Regex("""(?i)\bi(?:'m|\s+am)\s+(?:going|heading|off)\s+(?:out\s+)?(?:for|on)\s+a\s+(walk|run|jog|ride|bike\s+ride|swim|hike|cycle)\b(?!.*\b(?:with|and)\s+(?:music|songs))"""),
        ) { m -> buildMap { WorkoutTypeWords.normalize(m.groupValues[1])?.let { put("type", it) } } },
        Rule(
            Domain.FITNESS,
            "stop_workout",
            Regex("""(?i)(?:\b(?:stop|end|finish)\s+(?:my\s+|the\s+|this\s+)?(?:(?:walk(?:ing)?|run(?:ning)?|jog(?:ging)?|cycl(?:e|ing)|bike\s+ride|bik(?:e|ing)|ride|swim(?:ming)?|hiit|intervals?|strength(?:\s+training)?|weight\s*(?:lifting|training)|weights|gym|yoga|stretch(?:ing)?|pilates|hike|hiking)\s+)?(?:workout|session|exercise|training)\b|\b(?:stop|end|finish)\s+(?:my\s+|the\s+|this\s+)(?:walk(?:ing)?|run(?:ning)?|jog(?:ging)?|cycl(?:e|ing)|bike\s+ride|bik(?:e|ing)|ride|swim(?:ming)?|hiit|intervals?|strength(?:\s+training)?|weight\s*(?:lifting|training)|weights|gym|yoga|stretch(?:ing)?|pilates|hike|hiking)\b|\bi(?:'m|\s+am)\s+done\s+with\s+(?:my\s+|the\s+)?(?:workout|run|walk|ride|session)\b).*"""),
        ) { m -> intensitySlot(m.value) },
        Rule(Domain.MEDIA, "pause_media", Regex("""(?i)\bpause\b""")) { emptyMap() },
        Rule(Domain.MEDIA, "resume_media", Regex("""(?i)\b(?:resume|unpause|continue)\b""")) { emptyMap() },
        Rule(Domain.MEDIA, "stop_media", Regex("""(?i)\bstop\b""")) { emptyMap() },
        Rule(Domain.MEDIA, "skip_media", Regex("""(?i)\bskip\b|\bnext\s+(?:song|track|video)\b""")) { emptyMap() },
        Rule(Domain.MEDIA, "set_media_volume", Regex("""(?i)\bset\s+(?:the\s+)?volume\s+to\s+(\d{1,2})\b""")) { m ->
            mapOf("level" to m.groupValues[1])
        },
        Rule(Domain.MEDIA, "set_media_volume", Regex("""(?i)\bmute\b""")) { mapOf("level" to "0") },
        Rule(
            Domain.MEDIA,
            "set_media_volume",
            Regex("""(?i)\b(?:turn\s+(?:the\s+)?volume\s+up|volume\s+up|increase\s+(?:the\s+)?volume|turn\s+it\s+up)\b"""),
        ) { mapOf("direction" to "up") },
        Rule(
            Domain.MEDIA,
            "set_media_volume",
            Regex("""(?i)\b(?:turn\s+(?:the\s+)?volume\s+down|volume\s+down|decrease\s+(?:the\s+)?volume|turn\s+it\s+down|lower\s+(?:the\s+)?volume)\b"""),
        ) { mapOf("direction" to "down") },
        // Generic play_video/play_media rules (Pixabay direct / Spotify+Jamendo picker)
        // removed 2026-08-24 — only play_archive_media (above, requires naming "archive"/
        // "archive.org") is a reachable playback option now. See AGENTOS_FEATURE_BACKLOG.md.
        Rule(Domain.MEMORY, "memory_search", Regex("""(?i)\bwhat\s+did\s+i\s+say\s+about\s+(.+)""")) { m ->
            mapOf("query" to m.groupValues[1].trim().trimEnd('?', '.', '!'))
        },
        // AGENTOS_HEALTH_FITNESS_PLAN.md — AgentOS's own health capability. Listed after every
        // messaging/telephony rule on purpose: "text Priya saying let's start a run" must stay
        // send_sms, so these never get first pick of an utterance that merely mentions a workout.
        // Order inside this block: log (has a duration) before start (bare type), clear before
        // anything matching "health".
        Rule(
            Domain.FITNESS,
            "clear_health_precautions",
            Regex("""(?i)\b(?:forget|clear|delete|remove|erase)\s+(?:all\s+)?(?:of\s+)?(?:my\s+)?(?:health|medication|medical)\s+(?:precautions?|profile|info(?:rmation)?|history|data)\b"""),
        ) { emptyMap() },
        Rule(
            Domain.FITNESS,
            "log_sleep",
            Regex("""(?i)\bi\s+(?:only\s+|just\s+)?slept\s+(?:for\s+)?(?:about\s+|around\s+|roughly\s+)?(\d+(?:\.\d+)?)\s*(?:hours?|hrs?|h)\b(?:\s+and\s+(?:a\s+)?(\d+)\s*(?:minutes?|mins?))?"""),
        ) { m -> sleepSlots(m.groupValues[1], m.groupValues[2]) },
        Rule(
            Domain.FITNESS,
            "log_sleep",
            Regex("""(?i)\b(?:log|record|add)\s+(\d+(?:\.\d+)?)\s*(?:hours?|hrs?|h)\s+(?:of\s+)?sleep\b"""),
        ) { m -> sleepSlots(m.groupValues[1], "") },
        Rule(
            Domain.FITNESS,
            "log_workout",
            Regex("""(?i)\b(?:log|add|record|save)\s+(?:a\s+|an\s+|my\s+)?(\d+)\s*-?\s*(minutes?|mins?|min|hours?|hrs?|hour)\s+(?:of\s+)?(walk(?:ing)?|run(?:ning)?|jog(?:ging)?|cycl(?:e|ing)|bike\s+ride|bik(?:e|ing)|ride|swim(?:ming)?|hiit|intervals?|strength(?:\s+training)?|weight\s*(?:lifting|training)|weights|gym|yoga|stretch(?:ing)?|pilates|hike|hiking)\b.*"""),
        ) { m -> workoutLogSlots(m.groupValues[3], m.groupValues[1], m.groupValues[2], m.value) },
        Rule(
            Domain.FITNESS,
            "log_workout",
            Regex("""(?i)\bi\s+(?:just\s+)?(?:did|had|went\s+for|finished|completed)\s+(?:a\s+|an\s+)?(\d+)\s*-?\s*(minutes?|mins?|min|hours?|hrs?|hour)\s+(?:of\s+)?(walk(?:ing)?|run(?:ning)?|jog(?:ging)?|cycl(?:e|ing)|bike\s+ride|bik(?:e|ing)|ride|swim(?:ming)?|hiit|intervals?|strength(?:\s+training)?|weight\s*(?:lifting|training)|weights|gym|yoga|stretch(?:ing)?|pilates|hike|hiking)\b.*"""),
        ) { m -> workoutLogSlots(m.groupValues[3], m.groupValues[1], m.groupValues[2], m.value) },
        Rule(
            Domain.FITNESS,
            "log_workout",
            Regex("""(?i)\bi\s+(?:just\s+)?(walked|ran|jogged|cycled|biked|swam|hiked)\s+for\s+(\d+)\s*(minutes?|mins?|min|hours?|hrs?|hour)\b.*"""),
        ) { m -> workoutLogSlots(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.value) },
        Rule(
            Domain.FITNESS,
            "start_workout",
            Regex("""(?i)\b(?:start|begin|track|record)\s+(?:a\s+|an\s+|my\s+|the\s+)?(?:(walk(?:ing)?|run(?:ning)?|jog(?:ging)?|cycl(?:e|ing)|bike\s+ride|bik(?:e|ing)|ride|swim(?:ming)?|hiit|intervals?|strength(?:\s+training)?|weight\s*(?:lifting|training)|weights|gym|yoga|stretch(?:ing)?|pilates|hike|hiking)(?:\s+(?:workout|session))?|workout|exercise(?:\s+session)?|training\s+session)\b"""),
        ) { m -> buildMap { WorkoutTypeWords.normalize(m.groupValues[1])?.let { put("type", it) } } },
        Rule(
            Domain.FITNESS,
            "workout_recommendation",
            Regex("""(?i)\b(?:what|which)\s+(?:workout|exercise|training)\s+should\s+i\s+do\b|\bwhat\s+should\s+(?:my\s+next\s+workout|i\s+do\s+for\s+(?:a\s+)?(?:workout|exercise))\b|\bshould\s+i\s+(?:work\s*out|exercise|train|rest|go\s+for\s+a\s+(?:run|walk))\b|\b(?:am|have)\s+i\s+(?:fully\s+)?recovered\b|\b(?:recovery|readiness)\s*(?:status|score|check)?\b|\b(?:recommend|suggest)\s+(?:me\s+)?(?:a\s+)?workout\b|\bnext\s+workout\b|\bworkout\s+(?:recommendation|suggestion)\b"""),
        ) { emptyMap() },
        Rule(
            Domain.FITNESS,
            "fitness_progress",
            Regex("""(?i)\b(?:fitness|workout|training|exercise)\s+progress\b|\bam\s+i\s+on\s+track\b|\bhow(?:'s|\s+is|\s+am\s+i\s+doing\s+with)\s+my\s+(?:fitness|training|workouts?|exercise)\b|\bweekly\s+(?:fitness|workout|training)\s+(?:summary|progress|report)\b|\bhow\s+much\s+have\s+i\s+(?:exercised|worked\s+out|trained)\b"""),
        ) { emptyMap() },
        Rule(
            Domain.FITNESS,
            "set_fitness_goal",
            Regex("""(?i)\b(?:set|change|update)\s+my\s+(?:fitness\s+)?goal\s+to\s+(.+)|\bmy\s+(?:fitness\s+)?goal\s+is\s+(?:to\s+)?(.+)|\bi\s+want\s+to\s+(lose\s+weight|build\s+(?:strength|muscle)|get\s+(?:stronger|fitter|fit|in\s+shape)|improve\s+(?:my\s+)?(?:endurance|stamina|fitness)|run\s+a\s+(?:5|10|21)\s*k|train\s+for\s+a\s+(?:5k|10k|marathon|half\s+marathon))\b"""),
        ) { m -> mapOf("goal" to (m.groupValues.drop(1).firstOrNull { it.isNotBlank() } ?: "").trim().trimEnd('?', '.', '!')) },
        Rule(
            Domain.FITNESS,
            "sync_fitness_tracker",
            Regex("""(?i)\b(?:sync|refresh|update|pull|get|fetch|download)\s+(?:the\s+)?(?:data\s+|stats\s+)?(?:from\s+|with\s+)?(?:my\s+|the\s+)?(?:(?:smart\s*)?watch|fitness\s+(?:tracker|band|watch)|tracker|band)(?:'s)?(?:\s+data)?\b|\bsync\s+my\s+(?:fitness|health)\s+data\b"""),
        ) { emptyMap() },
        Rule(
            Domain.FITNESS,
            "connect_heart_rate_monitor",
            Regex("""(?i)\b(?:connect|pair|link|set\s+up)\s+(?:to\s+)?(?:my\s+|a\s+|the\s+)?(?:heart[\s-]*rate\s+(?:monitor|strap|sensor|band)|hr\s+(?:monitor|strap|sensor)|chest\s+strap|fitness\s+(?:tracker|band|watch)|(?:smart\s*)?watch|tracker)\b"""),
        ) { emptyMap() },
        Rule(
            Domain.FITNESS,
            "fitness_insights",
            Regex("""(?i)\b(?:how many steps|my steps|step count|fitness insights|how active)\b"""),
        ) { emptyMap() },
        // Bluetooth/WiFi on/off/status must all precede device_status_query below: that rule's
        // own "am i online|connected" alternative is a real, confirmed collision risk against
        // any "am i connected to wifi"-shaped phrase (word order varies — "wifi" can land
        // before or after "connected", which a lookahead on "connected" alone can't cover both
        // directions of) — putting the wifi/bluetooth-specific rules first sidesteps it
        // entirely, since a bare "am i connected" (no wifi/bluetooth word) never matches any of
        // these more specific patterns and falls through to device_status_query correctly.
        // On/off must precede their own status-query sibling too: the on/off verbs ("turn
        // on/off", "enable"/"disable") are matched first and require that specific verb — "is
        // bluetooth on"/"is wifi on" (a status question, not a command) never matches either.
        Rule(
            Domain.CONNECTIVITY,
            "bluetooth_on",
            Regex("""(?i)\b(?:(?:turn|switch) on (?:the |my )?bluetooth|(?:turn|switch) (?:the |my )?bluetooth on|enable (?:the |my )?bluetooth)\b"""),
        ) { emptyMap() },
        Rule(
            Domain.CONNECTIVITY,
            "bluetooth_off",
            Regex("""(?i)\b(?:(?:turn|switch) off (?:the |my )?bluetooth|(?:turn|switch) (?:the |my )?bluetooth off|disable (?:the |my )?bluetooth)\b"""),
        ) { emptyMap() },
        Rule(
            Domain.CONNECTIVITY,
            "bluetooth_status_query",
            Regex(
                """(?i)\b(?:is bluetooth on|bluetooth status|bluetooth devices|""" +
                    """what'?s paired(?:\s+(?:to|with)\s+(?:my\s+)?bluetooth)?|""" +
                    """what'?s connected (?:to|via) bluetooth|paired bluetooth devices)\b""",
            ),
        ) { emptyMap() },
        // "connect to wifi <ssid>" with an optional "with/using password <password>" trailing
        // clause — same lazy-group-then-optional-clause shape make_call's SIM clause uses.
        // Must precede wifi_on/wifi_off: "connect to wifi" never collides with either ("turn
        // on/off"/"enable"/"disable" wifi), but keeping connect first mirrors the natural
        // reading order (connect, then on/off, then status) rather than relying on the
        // no-collision fact alone.
        Rule(
            Domain.CONNECTIVITY,
            "wifi_connect",
            Regex(
                """(?i)\bconnect\s+to\s+(?:the\s+)?wifi\s+(?:network\s+)?(.+?)""" +
                    """(?:\s+(?:with|using)\s+password\s+(.+))?[.!?]*$""",
            ),
        ) { m ->
            buildMap {
                put("ssid", m.groupValues[1].trim().trimEnd('.', '!', '?'))
                m.groupValues[2].trim().trimEnd('.', '!', '?').ifBlank { null }?.let { put("password", it) }
            }
        },
        Rule(
            Domain.CONNECTIVITY,
            "wifi_on",
            Regex("""(?i)\b(?:(?:turn|switch) on (?:the |my )?(?:wi-?fi)|(?:turn|switch) (?:the |my )?(?:wi-?fi) on|enable (?:the |my )?(?:wi-?fi))\b"""),
        ) { emptyMap() },
        Rule(
            Domain.CONNECTIVITY,
            "wifi_off",
            Regex("""(?i)\b(?:(?:turn|switch) off (?:the |my )?(?:wi-?fi)|(?:turn|switch) (?:the |my )?(?:wi-?fi) off|disable (?:the |my )?(?:wi-?fi))\b"""),
        ) { emptyMap() },
        Rule(
            Domain.CONNECTIVITY,
            "wifi_status_query",
            Regex(
                """(?i)\b(?:is wifi on|wifi status|wifi signal|""" +
                    """am i (?:on|connected to) wifi|what wifi am i (?:on|connected to)|""" +
                    """what network am i (?:on|connected to))\b""",
            ),
        ) { emptyMap() },
        // Battery/network/proximity — the other passively-collected AgentContext fields,
        // distinct from fitness_insights' steps/activity. "in my pocket" phrasing must stay
        // specific (not a bare "pocket") to avoid ever colliding with an unrelated sentence.
        Rule(
            Domain.DEVICE,
            "device_status_query",
            Regex(
                """(?i)\b(?:battery level|how much battery|my battery|battery status|""" +
                    """is my phone (?:in my pocket|online|connected)|device status|phone status|""" +
                    """am i (?:online|connected)|network status)\b""",
            ),
        ) { emptyMap() },
        // AGENTOS_WEB_AND_ANSWERS_PLAN.md Part A — "open youtube", "visit irctc": last in the list so
        // every built "open …" (camera, health, places, profile, gallery…) has already had its
        // turn. Words naming phone features AgentOS has (or not yet) are left to the model.
        Rule(
            Domain.WEB,
            "open_website",
            Regex("""(?i)^(?:please\s+)?(?:open|visit)\s+(?!(?:my|your|our|me|it|that|this|the\s+door|settings|setting|app|apps|wifi|wi-fi|bluetooth|notifications?|camera|gallery|photos?|calendar|contacts?|messages?|sms|phone|dialer|dial\s*pad|keypad|clock|alarms?|timer|music|player|map|maps|places|health|fitness|profile|food|scans?|files?|downloads?|a|an)\b)(?:the\s+)?([a-z0-9][a-z0-9 &'.-]{1,40}?)\s*[.!?]*$"""),
        ) { m -> mapOf("address" to m.groupValues[1].trim()) },
        // AGENTOS_WEB_AND_ANSWERS_PLAN.md Part B — after every built feature. The feature-request
        // log first ("what can't you do"), then things to *do* that nothing here can do yet, then
        // requests that can only want an answer. Anything else question-shaped still reaches the
        // on-device model first, and OpenAnswerClassifier answers it if the model finds no action.
        Rule(
            Domain.ASSISTANT,
            "list_feature_requests",
            Regex("""(?i)\bwhat\s+(?:have|did)\s+i\s+ask(?:ed)?\s+(?:you\s+)?(?:for\s+)?(?:that\s+|which\s+)?you\s+(?:can'?t|cannot|couldn'?t)\b|\b(?:show|list|read)\s+(?:me\s+)?(?:my\s+|the\s+)?(?:feature\s+requests|missing\s+features|things\s+you\s+can'?t\s+do)\b|^what\s+can'?t\s+you\s+do(?:\s+yet)?\s*[?.!]*$"""),
        ) { emptyMap() },
        Rule(
            Domain.ASSISTANT,
            "unsupported_request",
            Regex("""(?i)^(?:please\s+|can\s+you\s+|could\s+you\s+)?((?:get|call)\s+(?:me\s+)?(?:a\s+|an\s+)(?:cab|taxi|uber|ola|ride|auto)|(?:order|get\s+me)\s+(?:a\s+|some\s+|me\s+)?(?:food|pizza|biryani|dinner|lunch|breakfast|groceries|meal|takeaway|a\s+cake)|book\s+(?:a\s+|an\s+|me\s+a\s+|my\s+)?(?:cab|taxi|uber|ola|ride|auto|flight|train|bus|tickets?|hotel|room|table|movie|doctor'?s?\s+appointment)|pay\s+(?:my\s+|the\s+)?(?:\w+\s+)?(?:bill|rent|emi|fees?)|(?:transfer|send)\s+(?:\d+\s+)?(?:rupees|rs\.?|money|cash)|recharge\s+(?:my\s+)?(?:phone|mobile|number|dth|fastag)|buy\s+(?:me\s+)?(?:a|an|some|the)\s+\w+)\b.*$"""),
        ) { m -> mapOf("what" to unsupportedWhat(m.groupValues[1])) },
        Rule(
            Domain.ASSISTANT,
            "answer_question",
            Regex("""(?i)^(?:please\s+|can\s+you\s+|could\s+you\s+)?(?:explain|describe|define)\s+(?!my\b)\S|^(?:please\s+)?(?:tell|teach)\s+me\s+(?:about|how|why|what)\s+(?!my\b)\S|^(?:give\s+me\s+(?:some\s+)?|any\s+)?(?:tips|advice|ideas)\s+(?:for|on|to|about)\s+\S|^what\s+(?:does|do)\s+.+\s+mean\b|^what(?:\s+is|'s)\s+the\s+(?:(?:meaning|history|origin)\s+of|difference\s+between)\b|^why\s+(?:is|are|do|does|did|was|were|can'?t|don'?t|doesn'?t|should|would)\s+(?!my\b)|^should\s+(?:i|we|one|you)\s+(?!leave\b|go\s+(?:now|home|to\s+work)\b)\S|^is\s+it\s+(?:ok|okay|safe|good|bad|healthy|harmful|normal|true)\s+(?:to|that|if|for)\b"""),
        ) { emptyMap() },
    )

    /**
     * Who to call, from what follows "call": up to the first linking word, so "call Priya and tell
     * her I'm late" dials Priya, not "Priya and tell her I'm late" (2026-11-20). A SIM choice
     * before that word ("call Priya on SIM 2 and …") is returned separately; filler endings
     * ("now", "please") are dropped.
     */
    private fun callTarget(raw: String): Pair<String, String?> {
        var t = raw.trim().split(Regex("""(?i)\s*,\s*|\s+(?:and|to|so\s+that|so|because|about|then|but|saying|tell)\s+"""), limit = 2)[0]
        var sim: String? = null
        Regex("""(?i)\s+(?:on|using|via|from)\s+(?:my\s+)?sim\s*#?\s*(1|2|one|two)$""").find(t)?.let { s ->
            sim = s.groupValues[1]
            t = t.substring(0, s.range.first)
        }
        t = t.replace(Regex("""(?i)\s+(?:right\s+now|now|please|quickly|asap|immediately|right\s+away)$"""), "")
        return t.trim().trimEnd('.', '!', '?') to sim
    }

    /** "order a pizza" → "order food", "book me a cab" → "book a cab": short and tidy for the log. */
    private fun unsupportedWhat(raw: String): String {
        val t = raw.trim().lowercase().replace(Regex("""\s+"""), " ")
        return when {
            // On the F34 the model made "get me an uber" a phone call to "uber" (2026-12-10).
            Regex("""^(?:get|call)\b.*\b(?:cab|taxi|uber|ola|ride|auto)\b""").containsMatchIn(t) -> "book a cab"
            Regex("""^(?:order|get me)\b""").containsMatchIn(t) -> if ("groceries" in t) "order groceries" else "order food"
            t.startsWith("book") -> "book " + t.removePrefix("book").trim().removePrefix("me ").removePrefix("my ").trim().let { if (it.startsWith("a ") || it.startsWith("an ")) it else "a $it" }
            t.startsWith("pay") -> "pay bills"
            t.startsWith("transfer") || t.startsWith("send") -> "send money"
            t.startsWith("recharge") -> "recharge your phone"
            t.startsWith("buy") -> "buy things"
            else -> t
        }
    }

    /** One exact browser command ("go back", "reload the page"), anchored at both ends. */
    private fun browserControl(action: String, phrases: String) = Rule(
        Domain.WEB,
        "browser_control",
        Regex("""(?i)^(?:please\s+)?(?:$phrases)\s*[.!?]*$"""),
    ) { mapOf("action" to action) }

    override suspend fun classify(text: String): ClassifiedIntent {
        for (rule in rules) {
            val match = rule.regex.find(text) ?: continue
            return ClassifiedIntent(rule.domain, rule.action, rule.slots(match), text)
        }
        return ClassifiedIntent(Domain.UNKNOWN, "unknown", emptyMap(), text)
    }

    private fun albumFor(word: String): String? = when (word.trim().lowercase()) {
        "screenshots" -> "SCREENSHOTS"
        "videos" -> "VIDEOS"
        "scans" -> "SCANS"
        "" -> null
        else -> if (word.lowercase().startsWith("agentos")) "AGENTOS" else null
    }

    /** open_camera — maps whichever alternative matched to mode/lens slots. A mode that isn't
     *  built (night) is passed through as "requestedMode" so the executor can say so honestly
     *  instead of silently opening Photo. */
    private fun cameraSlots(groups: List<String>): Map<String, String> {
        val words = groups.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        return buildMap {
            for (w in words) {
                when {
                    w == "selfie" || w == "front" -> put("lens", "FRONT")
                    w.startsWith("ultra") || w.startsWith("wide") -> put("lens", "ULTRAWIDE")
                    w == "record" || w == "shoot" || w == "video" -> put("mode", "VIDEO")
                    w == "macro" || w.startsWith("close") -> put("mode", "MACRO")
                    w == "photo" || w == "picture" || w == "pic" -> put("mode", "PHOTO")
                    w == "portrait" -> put("mode", "PORTRAIT")
                    // Panorama is parked (see CameraMode); say so honestly, like night.
                    w == "panorama" || w == "pano" -> put("requestedMode", "panorama")
                    w == "night" -> put("requestedMode", w)
                }
            }
        }
    }

    /** log_sleep — hours (+ optional extra minutes) normalized to one decimal-hours slot. */
    /** Empty when the sentence isn't really a schedule — the builder then returns no plan. */
    private fun medicationSlots(text: String): Map<String, String> {
        val m = com.agentos.core.health.MedicationTiming.parse(text) ?: return emptyMap()
        return buildMap {
            put("name", m.name)
            put("dose", m.dose ?: "your dose")
            put("intervalDays", m.intervalDays.toString())
            put("timesPerDay", m.timesPerDay.toString())
            put("durationDays", m.durationDays.toString())
            m.hour?.let { put("hour", it.toString()) }
            m.minute?.let { put("minute", it.toString()) }
            if (m.startTomorrow) put("startTomorrow", "true")
            if (m.defaultDuration) put("defaultDuration", "true")
        }
    }

    /** "unmute all suggestions" → all; otherwise the named category, if any. */
    private fun unmuteSlots(text: String): Map<String, String> = when {
        Regex("""(?i)\b(?:all|every(?:thing)?)\b""").containsMatchIn(text) -> mapOf("category" to "all")
        else -> buildMap { com.agentos.core.proactive.SuggestionCategories.match(text)?.let { put("category", it.key) } }
    }

    /** "the office to reach by 6 pm" → target "the office", by "6 pm". Drops "now"/"today". */
    private fun trafficSlots(raw: String): Map<String, String> {
        var target = raw.trim()
        var by = ""
        Regex("""(?i)\s+(?:(?:so\s+(?:that\s+)?i\s+)?(?:to\s+)?(?:reach|arrive|get\s+there|be\s+there)\s+)?(?:by|before)\s+(\d{1,2}(?:[:.]\d{2})?\s*(?:a\.?m\.?|p\.?m\.?)?)\s*$""").find(target)?.let {
            by = it.groupValues[1].trim(); target = target.substring(0, it.range.first)
        }
        target = target.replace(Regex("""(?i)\s+(?:right\s+now|now|today|this\s+(?:morning|evening|afternoon)|tonight)$"""), "").trim()
        return if (by.isEmpty()) mapOf("target" to target) else mapOf("target" to target, "by" to by)
    }

    private fun sleepSlots(hours: String, minutes: String): Map<String, String> {
        val total = (hours.toDoubleOrNull() ?: 0.0) + (minutes.toIntOrNull() ?: 0) / 60.0
        return mapOf("hours" to "%.2f".format(java.util.Locale.US, total))
    }

    /** log_workout — duration normalized to minutes, workout word to a WorkoutType name. */
    private fun workoutLogSlots(typeWord: String, amount: String, unit: String, wholeText: String): Map<String, String> {
        val n = amount.toIntOrNull() ?: 0
        val minutes = if (unit.lowercase().startsWith("h")) n * 60 else n
        return buildMap {
            WorkoutTypeWords.normalize(typeWord)?.let { put("type", it) }
            put("durationMinutes", minutes.toString())
            putAll(intensitySlot(wholeText))
        }
    }

    /** Optional "it was hard/easy" style intensity anywhere in the utterance. */
    private fun intensitySlot(text: String): Map<String, String> {
        val word = Regex("""(?i)\b(easy|light|gentle|moderate|steady|hard|tough|intense|brutal)\b""").find(text)?.value?.lowercase()
            ?: return emptyMap()
        val level = when (word) {
            "easy", "light", "gentle" -> "EASY"
            "moderate", "steady" -> "MODERATE"
            else -> "HARD"
        }
        return mapOf("intensity" to level)
    }

    /** Shared by both send_sms_and_schedule_call rules — normalizes the captured amount/unit
     *  to a single "delayMinutes" slot so RuleBasedTaskGraphBuilder never has to deal with the
     *  hours/minutes distinction itself. */
    private fun scheduledCallSlots(target: String, message: String, amount: String, unit: String): Map<String, String> {
        val minutes = if (unit.lowercase().startsWith("hour") || unit.lowercase().startsWith("hr")) {
            amount.toInt() * 60
        } else {
            amount.toInt()
        }
        return mapOf("target" to target.trim(), "message" to message.trim(), "delayMinutes" to minutes.toString())
    }

    /** Shared by both play_archive_media rules — [parseArchiveFacets] peels language/composer/
     *  format off the raw captured phrase; only non-null facets become slots (never an empty
     *  string), so RuleBasedTaskGraphBuilder can tell "not mentioned" apart from "mentioned but
     *  blank" with a plain `?.let`. */
    private fun archiveFacetSlots(rawText: String, mediaType: String): Map<String, String> {
        val facets = parseArchiveFacets(rawText)
        return buildMap {
            facets.category?.let { put("category", it) }
            facets.language?.let { put("language", it) }
            facets.composer?.let { put("composer", it) }
            facets.format?.let { put("format", it) }
            put("mediaType", mediaType)
        }
    }

    /** Shared by all 3 play_iptv_media rules — [parseIptvFacets] peels country/language/
     *  category off the raw captured phrase; only non-null facets become slots, same
     *  "?.let, never an empty string" convention [archiveFacetSlots] uses. */
    private fun iptvFacetSlots(rawText: String, mediaType: String): Map<String, String> {
        val facets = parseIptvFacets(rawText)
        return buildMap {
            facets.category?.let { put("category", it) }
            facets.country?.let { put("country", it) }
            facets.language?.let { put("language", it) }
            facets.channelName?.let { put("channelName", it) }
            put("mediaType", mediaType)
        }
    }
}
