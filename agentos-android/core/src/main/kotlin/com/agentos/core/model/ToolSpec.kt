package com.agentos.core.model

// Reversibility × blast radius × auth scope — see AgentOS Tool Registry.dc.html
enum class Reversibility { REVERSIBLE, IRREVERSIBLE }
enum class BlastRadius { SELF_ONLY, THIRD_PARTY, FINANCIAL }

// Ordered least->most intrusive so `<` comparisons (see RuleBasedSafetyEvaluator's
// sensor-triggered escalation rules) work via Kotlin's ordinal Comparable. NOTIFY and
// BLOCKED were added for AgentContext-aware gating (see AgentOS Sensor Layer.dc.html's
// sensor-triggered safety rules) — the mockup's own SafetyGate (agentos-web/CLAUDE.md)
// already has both; only CONFIRM_ONCE is Android-specific (Phase 2 payments biometric).
// SUGGEST (AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 0) is a different axis from the rest of
// this ordinal chain, not a stricter/looser CONFIRM: every other level gates a tool the
// user already asked for *this turn*; SUGGEST gates a tool AgentOS itself proposed with no
// current utterance behind it (a scheduled/background trigger — see ScheduledIntentEntity),
// so it always requires an explicit approve even where the same tool's own baseline would
// otherwise be SILENT. Placed after CONFIRM_BIOMETRIC, before BLOCKED — nothing in
// RuleBasedSafetyEvaluator compares against it today (only named constants are referenced,
// never a range), so its exact ordinal position doesn't change any existing `<` result.
enum class AuthLevel { SILENT, NOTIFY, CONFIRM, CONFIRM_ONCE, CONFIRM_BIOMETRIC, SUGGEST, BLOCKED }

/** Sealed capability taxonomy — O(1) lookup by domain, per the design doc. */
sealed class CapabilityTag {
    sealed class Communication : CapabilityTag() {
        data object Call : Communication()
        data object Sms : Communication()
        data object ContactsRead : Communication()
        data object ResolveContact : Communication()
        data object SaveContact : Communication()
        data object DeleteContact : Communication()
        data object UpdateContact : Communication()
        data object CallerIdLookup : Communication()
        data object BlockNumber : Communication()
        data object AnswerCall : Communication()
        data object RejectCall : Communication()
        data object ResolveRingingNumber : Communication()
        data object CallLogQuery : Communication()
        data object ResolveLastCaller : Communication()
        data object MessageLogQuery : Communication()
        data object ResolveLastMessageSender : Communication()
        data object DeleteCallLogEntry : Communication()
        data object MarkMessagesRead : Communication()
        // AGENTOS_FEATURE_BACKLOG.md Messaging Tier 2 — see ToolNames.DELETE_MESSAGE_THREAD/
        // CONVERSATION_QUERY.
        data object DeleteMessageThread : Communication()
        data object ConversationQuery : Communication()
        data object MuteCall : Communication()
        data object UnmuteCall : Communication()
        data object SpeakerphoneOn : Communication()
        data object SpeakerphoneOff : Communication()
        // AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2, Phase 3 — see ToolNames.HOLD_CALL etc.
        data object HoldCall : Communication()
        data object ResumeCall : Communication()
        data object MergeCalls : Communication()
        data object SendDtmf : Communication()
        data object SilenceUnknownCallers : Communication()
        data object StopSilencingUnknownCallers : Communication()
        // AGENTOS_FEATURE_BACKLOG.md's deferred "text + call later" compound — see
        // ToolNames.SCHEDULE_DELAYED_CALL.
        data object ScheduleDelayedCall : Communication()
    }

    sealed class Calendar : CapabilityTag() {
        data object Read : Calendar()
        data object Write : Calendar()
        data object Delete : Calendar()
    }

    sealed class Alarm : CapabilityTag() {
        data object Set : Alarm()
        data object Cancel : Alarm()
        data object SetTimer : Alarm()
        data object Query : Alarm()
    }

    sealed class Device : CapabilityTag() {
        data object NotificationsRead : Device()
        data object NotificationsClear : Device()
        data object Location : Device()
        // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 Task 2 — see ToolNames.SAVE_PARKING_SPOT.
        data object SaveParkingSpot : Device()
        // AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md Phase 1 — see ToolNames.OPEN_NAVIGATION.
        data object OpenNavigation : Device()
        data object OpenPlaces : Device()
        data object OpenProfile : Device()
        // See ToolNames.RESOLVE_PLACE.
        data object ResolvePlace : Device()
        // See ToolNames.TRAFFIC_INSIGHTS.
        data object TrafficInsights : Device()
        // AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md Phase 1 — see ToolNames.SAVE_NAMED_PLACE.
        data object SaveNamedPlace : Device()
        data object CameraOcr : Device()
        data object CameraCapabilities : Device()
        data object ViewPhotos : Device()
        // AGENTOS_CAMERA_PLAN.md — see ToolNames.OPEN_CAMERA/OPEN_GALLERY.
        data object OpenCamera : Device()
        data object OpenGallery : Device()
        data object MemorySearch : Device()
        data object FitnessInsights : Device()
        data object StatusQuery : Device()
        // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 1 — see ToolNames.READ_PRESCRIPTION et al.
        data object ReadPrescription : Device()
        data object ScanDocument : Device()
        data object SetMedicationSchedule : Device()
        data object DeleteMedicationSchedule : Device()

        // Reserved — no executor yet, depends on further Layer 3 (AI Runtime) work.
        data object Summarize : Device()
    }

    sealed class Connectivity : CapabilityTag() {
        data object BluetoothStatus : Connectivity()
        data object BluetoothOn : Connectivity()
        data object BluetoothOff : Connectivity()
        data object WifiStatus : Connectivity()
        data object WifiOn : Connectivity()
        data object WifiOff : Connectivity()
        data object WifiConnect : Connectivity()
    }

    /** AGENTOS_WEB_AND_ANSWERS_PLAN.md Part A — AgentOS's browser. */
    sealed class Web : CapabilityTag() {
        data object OpenWebsite : Web()
        data object Search : Web()
        data object Control : Web()
        data object ReadPage : Web()
        data object FindInPage : Web()
        data object ClearData : Web()
        data object SummarizePage : Web()
        data object SharePage : Web()
    }

    /** AGENTOS_WEB_AND_ANSWERS_PLAN.md Part B — open answers. */
    sealed class Assistant : CapabilityTag() {
        data object Answer : Assistant()
        data object Unsupported : Assistant()
        data object ListFeatureRequests : Assistant()
    }

    sealed class Media : CapabilityTag() {
        // ResolveProvider/Play/PlayVideo (Spotify/Jamendo picker, direct Pixabay video) removed
        // 2026-08-24 — PlayArchive is the only reachable playback option now, see
        // AGENTOS_FEATURE_BACKLOG.md.
        data object PlayArchive : Media()
        data object PlayLocal : Media()
        data object ChooseMusic : Media()
        data object PlayIptv : Media()
        data object Pause : Media()
        data object Resume : Media()
        data object Stop : Media()
        data object Skip : Media()
        data object SetVolume : Media()
        data object GenreQuery : Media()
    }

    /** AGENTOS_HEALTH_FITNESS_PLAN.md — see ToolNames.START_WORKOUT et al. */
    /** AGENTOS_PROACTIVE_BACKLOG.md item 12 — managing proactive suggestion categories. */
    sealed class Proactive : CapabilityTag() {
        data object MuteSuggestions : Proactive()
        data object UnmuteSuggestions : Proactive()
        data object ListMutedSuggestions : Proactive()
    }

    sealed class Health : CapabilityTag() {
        data object StartWorkout : Health()
        data object StopWorkout : Health()
        data object LogWorkout : Health()
        data object LogSleep : Health()
        data object Recommendation : Health()
        data object Progress : Health()
        data object SetGoal : Health()
        data object ConnectHeartRateMonitor : Health()
        data object SyncTracker : Health()
        data object HeartRateQuery : Health()
        data object SleepSummary : Health()
        data object OpenHealth : Health()
        data object PlanWorkoutSlot : Health()
        data object PlanWakeTime : Health()
        data object PlayWorkoutMusic : Health()
        data object ConfirmPrecaution : Health()
        data object ClearPrecautions : Health()
    }

    /** AGENTOS_NUTRITION_PLAN.md — food logging and energy targets. */
    sealed class Nutrition : CapabilityTag() {
        data object SetBodyProfile : Nutrition()
        data object Today : Nutrition()
        data object ScanFood : Nutrition()
        data object LogMeal : Nutrition()
        data object DeleteMeal : Nutrition()
        data object EnterFoodLabel : Nutrition()
        data object LogFoodItems : Nutrition()
        data object ConfirmMeal : Nutrition()
        data object CaptureMealPhoto : Nutrition()
        data object PortionAdvice : Nutrition()
    }
}

/**
 * Pure metadata, zero Android imports — this is the testability boundary.
 * SafetyEvaluator (Layer 4, not yet built) reads only this, never the
 * executor, so it's unit-testable on the JVM with no instrumentation.
 */
data class ToolSpec(
    val toolName: String,
    val capability: CapabilityTag,
    val reversibility: Reversibility,
    val blastRadius: BlastRadius,
    val authLevel: AuthLevel,
    val expectedConfidence: Float = 1.0f,
    val requiresNetwork: Boolean = false,
    val healthAdvisory: Boolean = false,
)

/**
 * Typed failure, not an exception — ToolResult(success = false) is an
 * expected, handled outcome the orchestrator's degradation path depends on.
 */
data class ToolResult(
    val toolName: String,
    val success: Boolean,
    val output: Map<String, ParamValue> = emptyMap(),
    val errorReason: String? = null,
    val latencyMs: Long,
)
