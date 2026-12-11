package com.agentos.core

import com.agentos.core.classify.IntentClassifier
import com.agentos.core.classify.RuleBasedIntentClassifier
import com.agentos.core.context.ConversationLog
import com.agentos.core.execution.ExecutionOutcome
import com.agentos.core.execution.TaskGraphExecution
import com.agentos.core.model.AgentContext
import com.agentos.core.model.AuthLevel
import com.agentos.core.model.ClarificationOption
import com.agentos.core.model.Domain
import com.agentos.core.model.SynthesizedResult
import com.agentos.core.model.TaskGraph
import com.agentos.core.model.ToolCall
import com.agentos.core.planning.RuleBasedTaskGraphBuilder
import com.agentos.core.planning.TaskGraphBuilder
import com.agentos.core.safety.RuleBasedSafetyEvaluator
import com.agentos.core.safety.SafetyEvaluator
import com.agentos.core.synthesis.ResultSynthesizer
import com.agentos.core.tools.ToolRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Which modal sheet, if any, is covering the screen. SUGGEST (AGENTOS_PROACTIVE_LAYER_PLAN.md
 *  Phase 0) is included here for AuthLevel.SUGGEST's minimal, generic handling — the real
 *  dismissible/approvable card UI a proactive feature actually wants is Phase 1 scope; this
 *  sheet kind exists now only so a SUGGEST-gated node has *some* UI treatment rather than being
 *  an unhandled state. */
enum class SheetKind { CLARIFY, CONFIRM, SUGGEST }

data class AgentUiState(
    val listening: Boolean = false,
    val thinking: Boolean = false,
    val transcript: String = "",
    val sheet: SheetKind? = null,
    val clarifyPrompt: String = "",
    val clarifyOptions: List<ClarificationOption> = emptyList(),
    val confirmDescription: String = "",
    val confirmRequiresAuth: Boolean = false,
    // Which tool the CONFIRM sheet is gating — lets the UI swap in a tool-specific
    // confirmation surface (camera_ocr's live viewfinder, AgentOSScreen) instead of the
    // generic ConfirmSheet, without the core execution engine needing to know cameras
    // exist. Null whenever sheet != CONFIRM.
    val confirmToolName: String? = null,
    /** An everyday confirmation, not a high-risk one: the sheet drops the warning styling and
     *  says "Reversible: Yes". Follows the gated tool's [com.agentos.core.model.ToolSpec.reversibility]
     *  (see [isPlainConfirmation]). */
    val confirmPlain: Boolean = false,
    val authing: Boolean = false,
    val result: SynthesizedResult? = null,
    val error: String? = null,
    /** While [thinking]: what's happening now ("Understanding your request…", then each step). */
    val progress: String = "",
    /** With [error]: the closest things AgentOS can do instead (IntentRecovery). */
    val suggestions: List<com.agentos.core.classify.RecoverySuggestion> = emptyList(),
    val notice: String? = null,
    // Non-null exactly while ExecutionOutcome.AwaitingPermission is pending — a one-shot event
    // the UI observes to launch Android's real system permission dialog for these Android
    // permission strings, then calls onPermissionResult(). Not a SheetKind: it's the OS's own
    // dialog, not a screen this app draws, so there's nothing for `sheet` to hold here.
    val permissionRequest: List<String>? = null,
    val permissionDescription: String = "",
    // Non-empty exactly while sheet == SUGGEST — see SheetKind's own kdoc for why this is
    // deliberately minimal (a real card shape is Phase 1 scope, gated on the Phase 0 UX sign-off
    // AGENTOS_PROACTIVE_LAYER_PLAN.md's own HUMAN CHECKPOINT calls for).
    val suggestionDescription: String = "",
) {
    val idle: Boolean get() = !listening && !thinking && sheet == null && permissionRequest == null
    val statusLabel: String get() = if (thinking) "PROCESSING" else "LISTENING"
    val processingLabel: String get() = "Thinking…"
}

/**
 * Drives the real capture -> classify -> plan -> safety gate -> execute -> synthesize loop
 * (docs/ARCHITECTURE.md) across every domain with a real Layer 2 executor: telephony,
 * messaging, clock, contacts, calendar, location, notifications, camera (OCR). [registry]
 * must be supplied by the caller — [com.agentos.app.orchestration.NativeToolRegistry] builds
 * the real one, since wiring actual executors needs an Android `Context`.
 */
class AgentFlowController(
    private val scope: CoroutineScope,
    private val registry: ToolRegistry,
    private val classifier: IntentClassifier = RuleBasedIntentClassifier(),
    private val planner: TaskGraphBuilder = RuleBasedTaskGraphBuilder(),
    private val safetyEvaluator: SafetyEvaluator = RuleBasedSafetyEvaluator(),
    private val contextProvider: () -> AgentContext = { AgentContext() },
    // Context DB Tier 1 (AgentOS Context DB.dc.html) — every submitted turn is
    // logged, including unresolved ones (domain/action null), same "no-op unless
    // wired" default as contextProvider.
    private val conversationLog: ConversationLog = ConversationLog { _, _, _ -> },
    // AGENTOS_WEB_AND_ANSWERS_PLAN.md Part B — a request nothing could plan and nothing came close
    // to ("I don't have a way to do that yet"): logged as a future-feature candidate.
    private val onUnhandled: (String) -> Unit = {},
) {
    private val _state = MutableStateFlow(AgentUiState())
    val state: StateFlow<AgentUiState> = _state.asStateFlow()

    private var job: Job? = null
    private var execution: TaskGraphExecution? = null
    private var pendingNode: ToolCall? = null

    /**
     * Enters real listening state with no scripted transcript — the caller (AgentOSScreen)
     * owns actual mic capture and calls [submitText] once real speech is transcribed. See
     * [triggerDemo] for the scripted alternative the suggestion chips still use.
     */
    fun startListening() {
        job?.cancel()
        execution = null
        pendingNode = null
        _state.update { it.copy(listening = true, thinking = false, transcript = "", sheet = null, result = null, error = null, suggestions = emptyList(), notice = null, permissionRequest = null) }
    }

    /** Types [phrase] out as a simulated dictation, then submits it — used by the demo suggestion chips. */
    fun triggerDemo(phrase: String) {
        job?.cancel()
        _state.update { it.copy(listening = true, thinking = false, transcript = "", sheet = null, result = null, error = null, suggestions = emptyList(), notice = null, permissionRequest = null) }
        job = scope.launch {
            delay(300)
            for (i in 1..phrase.length) {
                _state.update { it.copy(transcript = phrase.substring(0, i)) }
                delay(18)
            }
            delay(300)
            submitText(phrase)
        }
    }

    /** Submits free text (typed or dictated) as an intent and runs it through the full pipeline. */
    fun submitText(rawText: String) {
        // Speech-recognition non-speech markers ("[BLANK_AUDIO]", "[MUSIC]", "(wind blowing)")
        // used to be sent to the slow on-device LLM as if they were requests (2026-11-06).
        val text = rawText.replace(Regex("""\[[A-Za-z_ ]+]|\([a-z ]+\)"""), " ").replace(Regex("""\s+"""), " ").trim()
        if (text.isEmpty()) {
            job?.cancel()
            _state.update { it.copy(listening = false, thinking = false, error = "I didn't catch that — try again.", suggestions = emptyList(), result = null) }
            return
        }
        job?.cancel()
        execution = null
        pendingNode = null
        _state.update { it.copy(listening = false, thinking = true, transcript = text, progress = "Understanding your request…", sheet = null, result = null, error = null, suggestions = emptyList(), notice = null, permissionRequest = null) }
        job = scope.launch {
            delay(400)
            val intent = classifier.classify(text)
            val resolvedDomain = intent.domain.takeIf { it != Domain.UNKNOWN }
            conversationLog.record(text, resolvedDomain, resolvedDomain?.let { intent.action })
            val graph = if (intent.domain == Domain.UNKNOWN) null else planner.build(intent)
            if (graph == null) {
                // Voice-robustness fallback: never a dead end — the closest real actions instead.
                val known = intent.domain != Domain.UNKNOWN && planner.knows(intent.domain, intent.action)
                val recovery = com.agentos.core.classify.IntentRecovery.recover(text, intent, known)
                _state.update { it.copy(thinking = false, error = recovery.message, suggestions = recovery.suggestions) }
                if (recovery.suggestions.isEmpty()) onUnhandled(text)
                return@launch
            }
            execution = TaskGraphExecution(graph, registry, safetyEvaluator, intent.domain, contextProvider(), onStep = ::reportStep)
            advance()
        }
    }

    /**
     * Runs a single, already-fully-specified [toolCall] straight through the same safety-gate/
     * CONFIRM/execute machinery [submitText] uses — skipping [classifier]/[planner] entirely,
     * since the caller already has the structured params (an id from a UI list, not free text
     * to parse). For the home-screen reminders/notifications summary's delete actions: the UI
     * knows exactly which calendar event or call-log row it means, and routing that through the
     * NL classifier would be both unnecessary and fragile. Gets the identical CONFIRM sheet,
     * safety evaluation, and result rendering as any other mutation — same [ExecutionOutcome]
     * handling in [advance]. Not logged to [conversationLog] — that's a record of real user
     * turns (typed/spoken text), and a direct action has no utterance to log.
     */
    fun submitDirectAction(domain: Domain, toolCall: ToolCall) = submitDirectAction(domain, TaskGraph(listOf(toolCall)))

    /**
     * [TaskGraph] overload — the same real entry point, not a second one
     * (AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 0 explicitly calls for reusing this rather than
     * building a separate execution path for scheduled/proactive proposals). A multi-node graph
     * lets a proactive suggestion chain plumbing the same way a compound utterance does (e.g. a
     * future resolve_contact -> send_sms proposal), not just the single-ToolCall case the
     * reminders-dashboard delete actions needed.
     */
    fun submitDirectAction(domain: Domain, graph: TaskGraph) {
        job?.cancel()
        execution = null
        pendingNode = null
        _state.update { it.copy(listening = false, thinking = true, transcript = "", progress = "Working on it…", sheet = null, result = null, error = null, suggestions = emptyList(), notice = null, permissionRequest = null) }
        execution = TaskGraphExecution(graph, registry, safetyEvaluator, domain, contextProvider(), onStep = ::reportStep)
        job = scope.launch { advance() }
    }

    private suspend fun advance() {
        val exec = execution ?: return
        when (val outcome = exec.run()) {
            is ExecutionOutcome.AwaitingConfirmation -> {
                pendingNode = outcome.node
                _state.update {
                    it.copy(
                        thinking = false,
                        sheet = SheetKind.CONFIRM,
                        confirmDescription = outcome.description,
                        confirmRequiresAuth = outcome.gate == AuthLevel.CONFIRM_BIOMETRIC,
                        confirmToolName = outcome.node.toolName,
                        confirmPlain = isPlainConfirmation(outcome.node),
                    )
                }
            }
            is ExecutionOutcome.AwaitingClarification -> {
                pendingNode = outcome.node
                _state.update {
                    it.copy(
                        thinking = false,
                        sheet = SheetKind.CLARIFY,
                        clarifyPrompt = outcome.prompt,
                        clarifyOptions = outcome.options,
                    )
                }
            }
            is ExecutionOutcome.AwaitingPermission -> {
                pendingNode = outcome.node
                _state.update {
                    it.copy(
                        thinking = false,
                        permissionRequest = outcome.permissions,
                        permissionDescription = outcome.description,
                    )
                }
            }
            is ExecutionOutcome.AwaitingSuggestion -> {
                pendingNode = outcome.node
                _state.update {
                    it.copy(
                        thinking = false,
                        sheet = SheetKind.SUGGEST,
                        suggestionDescription = outcome.description,
                    )
                }
            }
            is ExecutionOutcome.Completed -> {
                // A compound plan (e.g. "call X and save it as Y") has more than one
                // includeInSummary=true node — filter out internal resolution/hand-off results
                // (resolve_contact, resolve_media_provider) before synthesizing, same as always,
                // but now via an explicit flag rather than synthesize() silently only ever
                // looking at the last result. See ToolCall.includeInSummary.
                val userFacingResults = if (outcome.nodes.size == outcome.results.size) {
                    outcome.nodes.zip(outcome.results).filter { (node, _) -> node.includeInSummary }.map { it.second }
                } else {
                    outcome.results
                }
                _state.update {
                    it.copy(
                        thinking = false,
                        sheet = null,
                        result = ResultSynthesizer.synthesize(exec.domain, userFacingResults.ifEmpty { outcome.results }),
                        notice = outcome.notices.firstOrNull(),
                        // Tappable follow-ups a tool attached (e.g. "Search the web" under an answer).
                        suggestions = com.agentos.core.assistant.FollowUps.decode(
                            userFacingResults.ifEmpty { outcome.results }.lastOrNull()?.details?.get(com.agentos.core.assistant.FollowUps.KEY),
                        ),
                    )
                }
                execution = null
            }
            is ExecutionOutcome.Failed -> {
                _state.update { it.copy(thinking = false, sheet = null, error = com.agentos.core.classify.IntentRecovery.humanizeFailure(outcome.reason)) }
                execution = null
            }
        }
    }

    fun pickClarification(optionId: String) {
        val exec = execution ?: return
        val node = pendingNode ?: return
        val option = _state.value.clarifyOptions.find { it.id == optionId } ?: return
        exec.resolveClarification(node, option)
        pendingNode = null
        job?.cancel()
        job = scope.launch {
            _state.update { it.copy(sheet = null, thinking = true) }
            advance()
        }
    }

    fun approve() {
        val exec = execution ?: return
        val requiresAuth = _state.value.confirmRequiresAuth
        exec.approveCurrent()
        pendingNode = null
        job?.cancel()
        if (requiresAuth) {
            _state.update { it.copy(authing = true) }
        } else {
            _state.update { it.copy(sheet = null, thinking = true) }
        }
        job = scope.launch {
            if (requiresAuth) {
                delay(1250)
                _state.update { it.copy(authing = false, sheet = null, thinking = true) }
            }
            advance()
        }
    }

    /**
     * The UI calls this once, after actually launching the system permission dialog for
     * [AgentUiState.permissionRequest] and getting a real answer back — never speculatively,
     * and never in a loop the app drives itself (a denial ends the plan; it does not silently
     * re-prompt, which is exactly the tight-loop Android's own "don't ask again" throttling
     * would otherwise turn into an app-driven nag). [allGranted] means every requested
     * permission came back granted; anything less is treated as a clean, typed failure the
     * same way [ExecutionOutcome.Failed] already is elsewhere, not retried automatically.
     */
    fun onPermissionResult(allGranted: Boolean) {
        val exec = execution
        if (exec == null) {
            _state.update { it.copy(permissionRequest = null) }
            return
        }
        if (!allGranted) {
            pendingNode = null
            execution = null
            _state.update {
                it.copy(
                    permissionRequest = null,
                    thinking = false,
                    error = "Needs a permission it doesn't have yet — allow it in Settings and try again.",
                )
            }
            return
        }
        job?.cancel()
        _state.update { it.copy(permissionRequest = null, thinking = true) }
        job = scope.launch { advance() }
    }

    fun cancelSheet() {
        job?.cancel()
        execution = null
        pendingNode = null
        _state.update { it.copy(sheet = null, authing = false, thinking = false, permissionRequest = null) }
    }

    private fun reportStep(description: String) {
        _state.update { it.copy(progress = "$description…") }
    }

    fun stop() {
        job?.cancel()
        execution = null
        pendingNode = null
        _state.update {
            it.copy(listening = false, thinking = false, transcript = "", sheet = null, authing = false, permissionRequest = null)
        }
    }

    fun dismiss() {
        _state.update { it.copy(result = null, error = null, suggestions = emptyList(), notice = null) }
    }

    /** Inbound events (incoming call/message/media) — surfaced directly as a result, no plan needed. */
    fun receiveCall(name: String, number: String) {
        _state.update { it.copy(result = SynthesizedResult(Domain.TELEPHONY, "Incoming call: $name", number)) }
    }

    fun receiveMessage(name: String, text: String) {
        _state.update { it.copy(result = SynthesizedResult(Domain.MESSAGING, "Message from $name", text)) }
    }

    // The call never rings for this one (AgentOsCallScreeningService rejected it before the
    // system got that far) — this is the only surfaced trace that it happened.
    fun receiveBlockedCall(name: String, number: String) {
        _state.update { it.copy(result = SynthesizedResult(Domain.TELEPHONY, "Blocked spam call: $name", number)) }
    }

    // Passive counterpart to receiveBlockedCall — MissedCallAutoResponder already sent the
    // "who's calling?" text by the time this fires; this is just the surfaced trace of it.
    fun receiveMissedCallAutoText(number: String) {
        _state.update { it.copy(result = SynthesizedResult(Domain.TELEPHONY, "Missed call — texted asking who's calling", number)) }
    }

    // Same "the call never rings, this is the only trace" shape as receiveBlockedCall — the
    // reason differs (no contact match vs. flagged spam), so the two get distinct wording.
    fun receiveUnknownCallSilenced(number: String) {
        _state.update { it.copy(result = SynthesizedResult(Domain.TELEPHONY, "Silenced an unknown caller", number)) }
    }
}


/**
 * See [AgentUiState.confirmPlain]. A confirmation is plain when what it does can be undone: the
 * tool's spec says REVERSIBLE, or it's clear_health_precautions for one medicine (Your profile's
 * Remove — the medicine comes back by approving its card again; forgetting all stays high-risk).
 * A tool missing from the catalog stays high-risk.
 */
internal fun isPlainConfirmation(node: com.agentos.core.model.ToolCall): Boolean {
    if (node.toolName == com.agentos.core.model.ToolNames.CLEAR_HEALTH_PRECAUTIONS) return !node.params["generic"].isNullOrBlank()
    return com.agentos.core.model.ToolCatalog.specs[node.toolName]?.reversibility == com.agentos.core.model.Reversibility.REVERSIBLE
}
