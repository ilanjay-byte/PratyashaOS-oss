package com.agentos.core.assistant

import com.agentos.core.classify.RecoverySuggestion

/**
 * AGENTOS_WEB_AND_ANSWERS_PLAN.md Part B — the rules around the on-device model's open answers.
 * The model writes the answer; everything that must be dependable is decided here, in plain code:
 *
 * - [looksLikeQuestion]: a request nothing else understood, shaped like a question or a request
 *   for advice, gets an answer instead of "I didn't catch that".
 * - [liveTopic]: news, weather, prices, scores… — the model has no internet and a fixed training
 *   date, so these get an honest "I can't check that" and a web search, never a guess.
 * - [guard]: tidies the model's text, removes any sentence giving a medicine amount, and adds
 *   "check with a doctor / lawyer / adviser" to health, legal and money answers.
 */
object OpenAnswers {
    private val QUESTION_START = Regex(
        """(?i)^(?:hey\s+|ok\s+|so\s+|and\s+|please\s+)?(?:what|what's|whats|why|how|how's|who|who's|whom|whose|when|where|which|""" +
            """should|shall|can|could|would|will|is|are|was|were|do|does|did|has|have|am|""" +
            """explain|describe|define|tell\s+me|teach\s+me|give\s+me\s+(?:some\s+)?(?:tips|advice|ideas|suggestions|an?\s+(?:idea|example|tip))|""" +
            """any\s+(?:tips|advice|ideas)|suggest|recommend|i\s+need\s+(?:some\s+)?(?:advice|tips|ideas)|""" +
            """i\s+want\s+to\s+(?:know|learn|understand)|i\s+wonder|meaning\s+of|difference\s+between)\b""",
    )

    /** True for "why is the sky blue", "tips to sleep better?", "explain inflation", "is ghee healthy". */
    fun looksLikeQuestion(text: String): Boolean {
        val t = text.trim()
        if (t.length < 4) return false
        return t.endsWith("?") || QUESTION_START.containsMatchIn(t) ||
            Regex("""(?i)^(?:tips|ideas|advice)\s+(?:for|on|to|about)\b""").containsMatchIn(t)
    }

    private val LIVE_TOPICS: List<Pair<Regex, String>> = listOf(
        Regex("""(?i)\b(?:weather|forecast|temperature|rain(?:ing)?\s+(?:today|tomorrow|now)|humidity|aqi|air\s+quality)\b""") to "the weather",
        Regex("""(?i)\b(?:news|headlines?|happening\s+(?:today|now|in\s+the\s+world)|latest\s+on|breaking)\b""") to "the news",
        Regex("""(?i)\b(?:score|scores|who\s+won|match\s+result|playing\s+(?:today|tonight)|live\s+match)\b""") to "live scores",
        Regex("""(?i)\b(?:stock|share\s+price|sensex|nifty|bitcoin|crypto|exchange\s+rate|dollar\s+rate|rupee\s+rate|gold\s+rate|petrol\s+price|price\s+of)\b""") to "current prices",
        Regex("""(?i)\b(?:open\s+now|opening\s+hours|is\s+\w+\s+open|showtimes?|tickets?\s+available|train\s+status|flight\s+status|pnr)\b""") to "live timings",
        Regex("""(?i)\b(?:today'?s|this\s+week'?s|latest|current\s+(?:affairs|events|status|situation|prices?|rates?|news|president|prime\s+minister|ceo|leader|champion)|right\s+now|currently|this\s+year'?s|election\s+results?)\b""") to "anything current",
    )

    /** What live information [question] needs ("the weather"), or null when the model can answer it. */
    fun liveTopic(question: String): String? = LIVE_TOPICS.firstOrNull { (re, _) -> re.containsMatchIn(question) }?.second

    /** The reply for a live-information question. */
    fun liveReply(topic: String): String =
        "I can't check $topic — I don't use the internet for answers. Tap “Search the web” to look it up."

    enum class Sensitive(val caveat: String) {
        HEALTH("This is general information, not medical advice — please check with a doctor or pharmacist."),
        LEGAL("This is general information, not legal advice — please check with a lawyer."),
        MONEY("This is general information, not financial advice — please check with a qualified adviser."),
    }

    private val HEALTH_WORDS = Regex("""(?i)\b(?:medicines?|medications?|tablets?|pills?|doses?|dosage|drugs?|mg|syrups?|antibiotics?|paracetamol|ibuprofen|aspirin|insulin|symptom|pain|fever|cough|cold|headache|diabetes|sugar\s+level|blood\s+pressure|bp|cholesterol|pregnan\w*|infection|rash|allerg\w*|disease|doctor|injury|vomit\w*|diarrh\w*|sick|illness|treatment|cure|heart|kidney|liver|thyroid|asthma|covid|vaccine|food\s+poisoning|(?:safe|ok|okay)\s+to\s+(?:eat|drink))\b""")
    private val LEGAL_WORDS = Regex("""(?i)\b(?:legal|law|lawyer|court|sue|lawsuit|contract|tenant|landlord|divorce|custody|police|fir|bail|will\s+and\s+testament|inheritance|visa|immigration|rights)\b""")
    private val MONEY_WORDS = Regex("""(?i)\b(?:invest\w*|stock|shares|mutual\s+funds?|sip|loan|emi|mortgage|tax|taxes|itr|insurance|retire\w*|savings?|crypto|bitcoin|interest\s+rate|credit\s+card|debt|portfolio)\b""")

    fun sensitivity(question: String): Sensitive? = when {
        HEALTH_WORDS.containsMatchIn(question) -> Sensitive.HEALTH
        LEGAL_WORDS.containsMatchIn(question) -> Sensitive.LEGAL
        MONEY_WORDS.containsMatchIn(question) -> Sensitive.MONEY
        else -> null
    }

    // An amount of a medicine: "500 mg", "2 tablets", "10 ml", "1-2 pills", "twice a day".
    private val DOSE = Regex("""(?i)\b\d+(?:\.\d+)?\s*(?:-|to|–)?\s*\d*\s*(?:mg|mcg|µg|g|ml|iu|units?|tablets?|tabs?|pills?|capsules?|drops?|puffs?|teaspoons?|tsp|spoons?)\b|\b(?:once|twice|thrice|\d+\s+times)\s+(?:a|per|every)\s+(?:day|daily|night|hours?)\b|\bevery\s+\d+\s*(?:-\s*\d+\s*)?hours?\b""")

    /** The model's [raw] text made safe and tidy to show and speak; null when nothing usable is left. */
    fun guard(raw: String, question: String, maxChars: Int = 700): String? {
        val sensitive = sensitivity(question)
        val sentences = safeSentences(clean(raw), sensitive)
        // Keep whole sentences up to the limit; drop a last sentence the token cap cut off.
        val kept = mutableListOf<String>()
        var length = 0
        for (s in sentences) {
            if (length + s.length > maxChars && kept.isNotEmpty()) break
            kept += s
            length += s.length + 1
        }
        if (kept.size > 1 && !endsSentence(kept.last())) kept.removeAt(kept.lastIndex)
        var t = kept.joinToString(" ").trim()
        if (t.isEmpty()) {
            return if (sensitive == Sensitive.HEALTH && raw.isNotBlank()) "I can't give medicine amounts. " + Sensitive.HEALTH.caveat else null
        }
        if (sensitive != null && !t.contains(sensitive.caveat)) t = "$t ${sensitive.caveat}"
        return t
    }

    /**
     * Streaming (Part B2): the finished sentences of an answer still being written, through the same
     * clean-up and medicine-dose filter as [guard] — the sentence still being written is held back,
     * so nothing unchecked is ever shown or spoken. Empty until the first sentence is complete.
     */
    fun preview(partial: String, question: String): String {
        val sentences = safeSentences(clean(partial), sensitivity(question))
        val done = if (partial.trimEnd() != partial && sentences.lastOrNull()?.let(::endsSentence) == true) sentences else sentences.dropLast(1)
        return done.joinToString(" ").trim()
    }

    private fun endsSentence(s: String): Boolean = s.trimEnd().let { it.endsWith('.') || it.endsWith('!') || it.endsWith('?') || it.endsWith(')') }

    /** Markdown, "Answer:" prefixes, quotes and list markers off; each list item its own sentence. */
    private fun clean(raw: String): String {
        val t = raw.trim()
            .removePrefix("assistant").trim()
            .replace(Regex("""(?i)^(?:answer|a)\s*:\s*"""), "")
            .replace(Regex("""\*\*|__|^#+\s*""", RegexOption.MULTILINE), "")
            .trim().trim('"', '“', '”').trim()
        // The model writes numbered or bulleted lists despite being asked not to: each item becomes
        // a sentence of its own ("1. Hot water" → "Hot water."), so it reads and speaks as prose.
        return t.lines().joinToString("\n") { line ->
            val item = Regex("""^\s*(?:[-*•]|\d{1,2}[.)])\s+(.+)$""").find(line)?.groupValues?.get(1)?.trim()
            when {
                item == null -> line
                endsSentence(item) || item.endsWith(':') -> item
                else -> "$item."
            }
        }
    }

    private fun safeSentences(cleaned: String, sensitive: Sensitive?): List<String> {
        val sentences = splitSentences(cleaned)
        return if (sensitive == Sensitive.HEALTH) sentences.filterNot { DOSE.containsMatchIn(it) } else sentences
    }

    private val META_OPENER = Regex("""(?i)^\s*(?:the|this)\s+(?:web\s*)?(?:page|article|text|post|site|website)\s+(?:is\s+(?:about|on)|discusses|describes|explains|covers|talks\s+about)\b[^.!?]*[.!?]\s*""")
    private val META_LEADIN = Regex("""(?i)^(?:it|the\s+(?:page|article))\s+(?:explains|says|states|notes|mentions|describes)\s+(?:that\s+)?""")

    /**
     * Phase A3: a page summary without the model's "The page is about monsoons." opener (it ignores
     * the instruction not to write one) or "It explains that" lead-ins, so it states the points.
     * Applied to the streamed text too, so the opener never shows. Leaves anything else alone.
     */
    fun tidySummary(raw: String): String {
        var t = raw.trimStart()
        val opener = META_OPENER.find(t)
        if (opener != null) t = t.substring(opener.range.last + 1)
        val lead = META_LEADIN.find(t)
        if (lead != null) t = t.substring(lead.range.last + 1).replaceFirstChar { it.uppercase() }
        return if (t.isBlank() && opener != null) "" else t
    }

    internal fun splitSentences(text: String): List<String> =
        text.replace(Regex("""\s*\n+\s*"""), " ").split(Regex("""(?<=[.!?])\s+(?=[A-Z0-9“"(])""")).map { it.trim() }.filter { it.isNotEmpty() }

    /** The chip under every answer. */
    fun searchFollowUp(question: String): RecoverySuggestion =
        RecoverySuggestion("Search the web", "search the web for ${question.trim().trimEnd('?', '.', '!')}", runnable = true)

    /** "I can't order food yet — I've noted it as a feature to add." */
    fun unsupportedReply(what: String?): String {
        val doing = what?.trim()?.trimEnd('.', '!', '?')?.takeIf { it.isNotEmpty() }
        return if (doing != null) "I can't $doing yet — I've noted it as a feature to add."
        else "I can't do that yet — I've noted it as a feature to add."
    }
}

/**
 * Tappable follow-ups a tool can attach to its result (e.g. "Search the web" under an answer),
 * carried in the result details under [KEY] because details are plain strings.
 */
object FollowUps {
    const val KEY = "followUps"
    private const val FIELD = '\u001F'
    private const val ITEM = '\u001E'

    fun encode(items: List<RecoverySuggestion>): String =
        items.filter { it.runnable }.joinToString(ITEM.toString()) { "${it.label}$FIELD${it.phrase}" }

    fun decode(encoded: String?): List<RecoverySuggestion> =
        encoded.orEmpty().split(ITEM).mapNotNull { item ->
            val parts = item.split(FIELD)
            if (parts.size == 2 && parts.all { it.isNotBlank() }) RecoverySuggestion(parts[0], parts[1], runnable = true) else null
        }
}
