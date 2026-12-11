package com.agentos.app.ui.screen

import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.distinctUntilChanged
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.agentos.app.ai.MiniLmEmbedder
import com.agentos.app.ai.Qwen2VlIntentClassifier
import com.agentos.app.ai.WhisperTranscriber
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.RoomConversationLog
import com.agentos.app.home.DismissedReminders
import com.agentos.app.home.HomeSummaryLoader
import com.agentos.app.home.HomeSummaryState
import com.agentos.app.proactive.MedicineScheduleMemory
import com.agentos.app.proactive.PrescriptionReading
import com.agentos.app.proactive.ScheduledIntentScheduler
import com.agentos.app.media.NowPlayingRegistry
import com.agentos.app.media.PixabayConnector
import com.agentos.app.native.sensor.AgentContextRepository
import com.agentos.app.native.voice.AudioCapture
import com.agentos.app.orchestration.NativeToolRegistry
import com.agentos.app.telephony.IncomingEvent
import com.agentos.app.telephony.IncomingEventBus
import com.agentos.app.ui.theme.AgentColors
import com.agentos.core.AgentFlowController
import com.agentos.core.SheetKind
import com.agentos.core.classify.FallbackIntentClassifier
import com.agentos.core.classify.RuleBasedIntentClassifier
import com.agentos.core.model.Domain
import com.agentos.core.model.TaskGraph
import com.agentos.core.model.ToolCall
import com.agentos.core.model.ToolNames
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// Tools whose CONFIRM_ONCE gate gets a live CameraViewfinderScreen instead of the generic
// ConfirmSheet — see that composable's own kdoc. read_prescription added
// (AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 1) alongside camera_ocr: same real capture, a
// phone user still needs to see what they're pointing at before the shutter tap.
private val CAMERA_VIEWFINDER_TOOLS = setOf(ToolNames.CAMERA_OCR, ToolNames.READ_PRESCRIPTION, ToolNames.SCAN_FOOD, ToolNames.CAPTURE_MEAL_PHOTO)

// See dialPad's own kdoc — wraps DialPadScreen's optional pre-filled number so "opened blank"
// is distinguishable from "closed" (a bare String? would conflate the two).
private data class DialPadRequest(val number: String?)

/** The AgentOS main screen: idle output surface -> listen -> (clarify -> confirm) -> live result. */
@Composable
fun AgentOSScreen() {
    val scope = rememberCoroutineScope()
    val activity = LocalContext.current as android.app.Activity
    val appContext = activity.applicationContext
    val llmClassifier = remember { com.agentos.app.ai.Qwen2VlIntentClassifier(appContext) }
    // Warm the on-device model shortly after start-up, off the main thread, so the first request
    // that needs it isn't a two-minute cold start.
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(3_000)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { llmClassifier.warmUp() }
        // AGENTOS_NUTRITION_PLAN.md Phase 3: the food database takes ~5 s to load on the F34; load it
        // now so the first "I had 2 rotis…" doesn't wait for it.
        runCatching { com.agentos.app.nutrition.FoodDbAsset.get(appContext) }
    }
    val controller = remember {
        AgentFlowController(
            scope = scope,
            registry = NativeToolRegistry.build(appContext),
            // Layer 3, 2 tiers: rule-based resolves ~65% instantly (FallbackIntentClassifier);
            // Qwen2-VL-2B, the app's only on-device LLM (Qwen2VlEngine), runs only when that
            // returns UNKNOWN. It replaces the Gemma 3 270M -> Qwen3-0.6B pair: Gemma always
            // reported confidence 0.9, so the escalation never fired and Gemma's 7/50 answers
            // stood (phase_d/vlm_eval/MODEL_CONSOLIDATION.md).
            // BrowserAwareClassifier: "read this page" means the web page while the browser is open.
            // OpenAnswerClassifier: a question nothing else understood is answered by the model.
            classifier = com.agentos.core.web.BrowserAwareClassifier(
                com.agentos.core.assistant.OpenAnswerClassifier(
                    FallbackIntentClassifier(
                        RuleBasedIntentClassifier(),
                        llmClassifier,
                    ),
                ),
            ) { com.agentos.app.camera.SurfaceRequests.isBrowserOpen },
            // Sensor layer -> Orchestration hand-off: read the latest sensor snapshot
            // once per intent, so SafetyEvaluator can apply context-aware gates
            // (IN_VEHICLE, deviceInPocket, low battery — see AgentOS Sensor Layer.dc.html).
            contextProvider = { AgentContextRepository.current() },
            // AGENTOS_WEB_AND_ANSWERS_PLAN.md Part B — dead-end requests become feature candidates.
            onUnhandled = { text -> scope.launch { runCatching { com.agentos.app.data.FeatureRequestLog.record(appContext, text, null) } } },
            // Context DB Tier 1 + Tier 3 — every turn logged and embedded for
            // memory_search (see AgentOS Context DB.dc.html).
            conversationLog = RoomConversationLog(AgentDatabase.get(appContext), MiniLmEmbedder.get(appContext)),
        )
    }
    val uiState by controller.state.collectAsState()

    // Home-screen reminders/notifications dashboard — real, passive reads (HomeSummaryLoader,
    // not the agent pipeline), refreshed whenever the user returns to idle so a just-completed
    // action (e.g. sending a text) updates the unread count. dismissedKeys mirrors
    // DismissedReminders' SharedPreferences-backed store in memory so a "suspend" tap hides
    // its row immediately, not just after the next reload.
    var homeSummary by remember { mutableStateOf(HomeSummaryState()) }
    var dismissedKeys by remember { mutableStateOf(DismissedReminders.all(appContext)) }
    LaunchedEffect(uiState.idle) {
        if (uiState.idle) homeSummary = HomeSummaryLoader.load(appContext)
    }
    // A card proposed by a background sweep (e.g. leave-now) or re-planned while the screen sits
    // idle used to appear only after the next interaction. Reload when the shown cards change;
    // the first emission is the state the idle load above already read.
    val idleNow by androidx.compose.runtime.rememberUpdatedState(uiState.idle)
    LaunchedEffect(Unit) {
        AgentDatabase.get(appContext).scheduledIntentDao()
            .observeWithStatus(com.agentos.app.data.ScheduledIntentEntity.Status.FIRED.name)
            .distinctUntilChanged()
            .drop(1)
            .collect { if (idleNow) homeSummary = HomeSummaryLoader.load(appContext) }
    }
    // A prescription being read on the phone shows its progress; when it finishes, reload so its
    // medication suggestions appear without waiting for the next idle transition.
    val prescriptionReading by PrescriptionReading.status.collectAsState()
    val foodPortion by com.agentos.app.nutrition.PendingFoodPortion.pending.collectAsState()
    val manualLabel by com.agentos.app.nutrition.PendingManualLabel.pending.collectAsState()
    val mealDraft by com.agentos.app.nutrition.PendingMealDraft.pending.collectAsState()
    // A reading the app was killed in the middle of picks up again when AgentOS is opened.
    LaunchedEffect(Unit) { MedicineScheduleMemory.resumePendingReadings(appContext) }
    LaunchedEffect(Unit) { com.agentos.app.camera.SurfaceRequests.typed.collect { controller.submitText(it) } }
    var wasReading by remember { mutableStateOf(false) }
    LaunchedEffect(prescriptionReading == null) {
        if (prescriptionReading == null && wasReading) homeSummary = HomeSummaryLoader.load(appContext)
        wasReading = prescriptionReading != null
    }
    fun suspendReminder(key: String) {
        DismissedReminders.dismiss(appContext, key)
        dismissedKeys = dismissedKeys + key
    }

    // Native Pixabay video playback (no other app opened) — see PixabayConnector.kt.
    // Separate from uiState/SheetKind since it's not part of the classify->plan->
    // execute lifecycle's confirm/clarify flow, just a "something is playing" signal.
    val pixabay = remember { PixabayConnector.get(appContext) }
    val nowPlayingVideo by pixabay.nowPlaying.collectAsState()

    // Mini player (NowPlayingBar) — the real, on-screen control surface
    // NowPlayingRegistry existed without until now; see its kdoc. Music only — video keeps
    // using nowPlayingVideo/VideoPlayerOverlay above, its own already-existing surface.
    val nowPlaying by NowPlayingRegistry.nowPlaying.collectAsState()

    val listState = rememberLazyListState()
    LaunchedEffect(uiState.result) {
        if (uiState.result != null) listState.animateScrollToItem(0)
    }
    // The reading row is inserted above whatever was first; LazyColumn keeps its scroll anchored on
    // that item, which would leave the new row just off screen.
    LaunchedEffect(prescriptionReading != null) {
        if (prescriptionReading != null) listState.animateScrollToItem(0)
    }

    // view_photos' thumbnail row (GenericResultCard, via OutputSurface's onOpenPhoto) opens
    // this full-screen viewer — same "own full-screen surface, not a modal sheet" pattern as
    // CameraViewfinderScreen/VideoPlayerOverlay below. Null when closed.
    var photoViewer by remember { mutableStateOf<Pair<List<String>, Int>?>(null) }

    // AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2 — DialPadScreen's own full-screen overlay,
    // same "own full-screen surface, not a modal sheet" pattern as photoViewer above. Sentinel
    // wrapper (not a bare String?) so "opened blank" (Some(null)) is distinguishable from
    // "closed" (None) — a bare String? would conflate the two.
    var dialPad by remember { mutableStateOf<DialPadRequest?>(null) }

    // AGENTOS_CAMERA_PLAN.md — full-screen Camera and Gallery, opened by open_camera/open_gallery
    // (or the camera's own gallery button) through SurfaceRequests. Gallery draws above Camera,
    // so closing it returns to the viewfinder.
    val cameraRequest by com.agentos.app.camera.SurfaceRequests.camera.collectAsState()
    val galleryRequest by com.agentos.app.camera.SurfaceRequests.gallery.collectAsState()
    // Bring the processing card into view the moment a request starts.
    LaunchedEffect(uiState.thinking) { if (uiState.thinking) runCatching { listState.animateScrollToItem(0) } }
    // A suggestion chip's sentence start waiting to go into the input box.
    var draft by remember { mutableStateOf<String?>(null) }
    val healthRequest by com.agentos.app.camera.SurfaceRequests.health.collectAsState()
    val placesRequest by com.agentos.app.camera.SurfaceRequests.places.collectAsState()
    val profileRequest by com.agentos.app.camera.SurfaceRequests.profile.collectAsState()
    val tripRequest by com.agentos.app.camera.SurfaceRequests.trip.collectAsState()
    val browserRequest by com.agentos.app.camera.SurfaceRequests.browser.collectAsState()

    // Base capability: real inbound SMS/call awareness. IncomingSmsReceiver/
    // IncomingCallListener have no Activity or controller reference to call directly, so they
    // publish to IncomingEventBus instead; this is the one place that forwards into
    // `receiveCall`/`receiveMessage` — both existed already (surface as a result, speak it via
    // the LaunchedEffect(uiState.result)/uiState.error TTS below) but had nothing calling them
    // until now.
    LaunchedEffect(Unit) {
        IncomingEventBus.events.collect { event ->
            when (event) {
                is IncomingEvent.Call -> controller.receiveCall(event.name, event.number)
                is IncomingEvent.Message -> controller.receiveMessage(event.name, event.text)
                is IncomingEvent.CallBlocked -> controller.receiveBlockedCall(event.name, event.number)
                is IncomingEvent.MissedCallAutoTexted -> controller.receiveMissedCallAutoText(event.number)
                is IncomingEvent.UnknownCallSilenced -> controller.receiveUnknownCallSilenced(event.number)
                // AGENTOS_FEATURE_BACKLOG.md Messaging Tier 2 — MainActivity.handleComposeIntent's
                // own real ACTION_SENDTO entry point. A body is genuinely optional (an external
                // "message this contact" tap often carries none) — with one, this sends through
                // the exact same resolve_contact -> send_sms graph/CONFIRM gate any other send
                // uses; without one, there's nothing to send yet (a real "pre-fill the intent
                // bar" UX is a deliberate, undone follow-up, not silently dropped).
                is IncomingEvent.ComposeMessageRequested -> event.body?.let { body ->
                    controller.submitDirectAction(
                        Domain.MESSAGING,
                        TaskGraph(
                            listOf(
                                ToolCall(
                                    id = "resolve_contact", toolName = ToolNames.RESOLVE_CONTACT,
                                    params = mapOf("target" to event.target), includeInSummary = false,
                                ),
                                ToolCall(
                                    id = "send", toolName = ToolNames.SEND_SMS,
                                    params = mapOf("message" to body), dependsOn = listOf("resolve_contact"),
                                ),
                            ),
                        ),
                    )
                }
                // AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2 — CallActivity's own ringing-mode
                // decline-with-message button, routed through the exact same task graph
                // TaskGraphBuilder's own decline_call_with_message case builds from a classified
                // "decline the call and text them saying X" utterance — CallActivity has no
                // AgentFlowController reference of its own, see DeclineCallWithMessageRequested's
                // kdoc.
                // AGENTOS_FEATURE_BACKLOG.md Telephony Tier 2 — MainActivity.handleDialIntent's
                // own real ACTION_DIAL/ACTION_VIEW(tel:) entry point, same "own full-screen
                // surface" shape photoViewer/nowPlayingVideo already use.
                is IncomingEvent.DialRequested -> dialPad = DialPadRequest(event.number)
                is IncomingEvent.DeclineCallWithMessageRequested -> controller.submitDirectAction(
                    Domain.TELEPHONY,
                    TaskGraph(
                        listOf(
                            ToolCall(id = "resolve_ringing", toolName = ToolNames.RESOLVE_RINGING_NUMBER, includeInSummary = false),
                            ToolCall(id = "reject", toolName = ToolNames.REJECT_CALL, dependsOn = listOf("resolve_ringing")),
                            ToolCall(
                                id = "text", toolName = ToolNames.SEND_SMS,
                                params = mapOf("message" to event.message), dependsOn = listOf("resolve_ringing"),
                            ),
                        ),
                    ),
                )
            }
        }
    }

    // Layer 3: real mic capture + on-device Whisper Tiny STT, replacing the typed-out
    // demo animation as the actual way `listening` produces a transcript.
    val audioCapture = remember { AudioCapture() }
    val transcriber = remember { WhisperTranscriber(appContext) }
    var listeningJob by remember { mutableStateOf<Job?>(null) }

    fun beginRealListening() {
        controller.startListening()
        audioCapture.start()
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> if (granted) beginRealListening() }

    fun onMicTap() {
        val granted = ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) beginRealListening() else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    // Generic permission-recovery flow (AgentOS_ClaudeCode_Plan_DistributionPath.md item 3):
    // unlike onMicTap above (a proactive, single-permission check before the pipeline even
    // starts), this reacts to ExecutionOutcome.AwaitingPermission — any tool, discovered mid-plan
    // via the real PermissionGate/executeGuarded check at dispatch time, not assumed pre-granted
    // by Device-Owner provisioning. One system dialog per AwaitingPermission event; the result
    // (granted or not) always reports back to the controller exactly once, which either retries
    // the same node or ends the plan as a normal typed failure — never an app-driven re-prompt loop.
    val toolPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results -> controller.onPermissionResult(results.values.all { it }) }

    LaunchedEffect(uiState.permissionRequest) {
        uiState.permissionRequest?.let { permissions -> toolPermissionLauncher.launch(permissions.toTypedArray()) }
    }

    // Layer 3: real spoken output — on-device Piper TTS via sherpa-onnx, speaking
    // every new result/error unless the Sensor layer reports deviceInPocket (see
    // AgentOS Sensor Layer.dc.html's "suppresses TTS output when true" rule).
    LaunchedEffect(uiState.result) {
        val result = uiState.result
        if (result != null && !AgentContextRepository.current().deviceInPocket) {
            // An answer was already spoken sentence by sentence while it was written (Part B2): say
            // only the rest, and never the "AI model — it can be wrong" line (it's on the card).
            val utterance = if (result.domain == com.agentos.core.model.Domain.ASSISTANT || com.agentos.app.ai.LiveAnswer.streamedSpeech) com.agentos.app.ai.LiveAnswer.remainder(result.title)
                else if (result.subtitle.isBlank()) result.title else "${result.title}. ${result.subtitle}"
            com.agentos.app.ai.SharedSpeech.speak(appContext, utterance)
        }
    }
    LaunchedEffect(uiState.error) {
        val error = uiState.error
        if (error != null && !AgentContextRepository.current().deviceInPocket) {
            com.agentos.app.ai.SharedSpeech.speak(appContext, error)
        }
    }

    Surface(color = AgentColors.Background, modifier = Modifier.fillMaxSize()) {
        // The user's home background (plain, a standard photo or their own), drawn edge to edge
        // so a photo continues behind the system bars rather than stopping above them.
        com.agentos.app.ui.background.HomeBackground()
        // MainActivity calls enableEdgeToEdge(), so content draws behind the system nav bar by
        // default — IntentBar (bottom-aligned) was getting partially covered by the gesture pill/
        // back button as a result. windowInsetsPadding here shifts every bottom/side-aligned child
        // (IntentBar, SuggestionChips, both sheets, the camera shutter) up above the nav bar in one
        // place, preserving their existing relative offsets (e.g. SuggestionChips' 88dp gap above
        // IntentBar) rather than patching each composable individually. The background treatment
        // below is top-aligned with its own negative offset and is unaffected by a bottom/side inset.
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars)) {

            OutputSurface(
                uiState = uiState,
                listState = listState,
                onDismissResult = { controller.dismiss() },
                onSuggestion = { phrase -> controller.submitText(phrase) },
                onCancelRequest = { controller.stop() },
                // Tap-to-answer on a card that asks (e.g. a medicine's unread dosing). The tap is
                // the user's answer, so a complete sentence is sent; "Other…" and partial answers
                // go to the input bar to finish.
                onAnswerSuggestion = { suggestion, answer ->
                    scope.launch {
                        ScheduledIntentScheduler.approve(appContext, suggestion.id, controller)
                        if (answer.submit) controller.submitText(answer.completion) else draft = answer.completion
                        homeSummary = HomeSummaryLoader.load(appContext)
                    }
                },
                onAskExample = { phrase -> controller.submitText(phrase) },
                onFillExample = { start -> draft = start },
                onOpenPhoto = { paths, index -> photoViewer = paths to index },
                homeSummary = homeSummary,
                prescriptionReading = prescriptionReading,
                foodPortion = foodPortion,
                onLogFood = { foodId, portion, amount ->
                    controller.submitDirectAction(
                        Domain.FITNESS,
                        ToolCall(
                            id = "meal", toolName = ToolNames.LOG_MEAL,
                            params = buildMap {
                                put("foodId", foodId)
                                portion?.let { put("portion", it) }
                                amount?.let { put("amount", it.toString()) }
                            },
                        ),
                    )
                },
                onDismissFood = { com.agentos.app.nutrition.PendingFoodPortion.clear() },
                manualLabel = manualLabel,
                onSaveManualLabel = { values ->
                    controller.submitDirectAction(Domain.FITNESS, ToolCall(id = "label", toolName = ToolNames.ENTER_FOOD_LABEL, params = values))
                },
                onDismissManualLabel = { com.agentos.app.nutrition.PendingManualLabel.clear() },
                mealDraft = mealDraft,
                onLogMealDraft = { items, names, mealType, photoPath ->
                    controller.submitDirectAction(
                        Domain.FITNESS,
                        ToolCall(id = "meal", toolName = ToolNames.CONFIRM_MEAL, params = buildMap { put("items", items); put("names", names); mealType?.let { put("mealType", it) }; photoPath?.let { put("photoPath", it) } }),
                    )
                },
                onDismissMealDraft = { com.agentos.app.nutrition.PendingMealDraft.clear() },
                isReminderDismissed = { key -> key in dismissedKeys },
                // The real Clock app's own edit screen for this alarm — see ReminderAlarm's
                // kdoc for why there's no in-app suspend/delete for a specific alarm.
                onOpenAlarm = { alarm -> runCatching { alarm.showIntent?.send() } },
                onSuspendAlarm = { alarm -> suspendReminder("alarm:${alarm.triggerMillis}") },
                onSuspendEvent = { event -> suspendReminder("event:${event.eventId}") },
                // "title" is display-only, read by ToolExecutorAdapter's CONFIRM/summary text —
                // DeleteCalendarEventExecutor itself only reads "eventId".
                onDeleteEvent = { event ->
                    controller.submitDirectAction(
                        Domain.CALENDAR,
                        ToolCall(
                            id = "delete_event", toolName = ToolNames.DELETE_CALENDAR_EVENT,
                            params = mapOf("eventId" to event.eventId.toString(), "title" to event.title),
                        ),
                    )
                },
                // Reuses the real classify->plan->execute pipeline for the equivalent voice
                // command — a normal result card with the full detail list, not a bespoke
                // detail view. See NotificationsSummary's kdoc.
                onExpandMissedCalls = { controller.submitText("Any missed calls") },
                onExpandUnreadMessages = { controller.submitText("Any new texts") },
                onDismissMissedCalls = { suspendReminder("missed_calls") },
                onDismissUnreadMessages = { suspendReminder("unread_messages") },
                onClearNotifications = {
                    controller.submitDirectAction(
                        Domain.NOTIFICATIONS,
                        ToolCall(id = "clear_notifications", toolName = ToolNames.CLEAR_NOTIFICATIONS),
                    )
                },
                onClearMessages = {
                    controller.submitDirectAction(
                        Domain.MESSAGING,
                        ToolCall(id = "mark_read", toolName = ToolNames.MARK_MESSAGES_READ),
                    )
                },
                // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 1 — the real "none of them execute
                // without a tap" moment: approve is the one place a SUGGEST-tier proposal's
                // stored TaskGraph actually reaches controller.submitDirectAction. Both reload
                // homeSummary immediately rather than waiting for the next uiState.idle-driven
                // refresh, so the row disappears the moment it's acted on.
                onApproveSuggestion = { suggestion ->
                    scope.launch {
                        // A card asking for details (e.g. a medicine's unread dosing) pre-fills
                        // the input for the user to finish, instead of running anything.
                        ScheduledIntentScheduler.approve(appContext, suggestion.id, controller)?.let { draft = it }
                        homeSummary = HomeSummaryLoader.load(appContext)
                    }
                },
                onDismissSuggestion = { suggestion ->
                    scope.launch {
                        val autoMuted = ScheduledIntentScheduler.dismiss(appContext, suggestion.id)
                        homeSummary = HomeSummaryLoader.load(appContext)
                        // Item 12: an auto-mute is never silent — say what stopped and how to undo it.
                        autoMuted?.let { category ->
                            val name = com.agentos.core.proactive.SuggestionCategories.describe(category)
                            android.widget.Toast.makeText(
                                appContext,
                                "You've dismissed these a few times, so I'll stop showing $name. Say \"turn $name back on\" to undo.",
                                android.widget.Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                },
                // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 1 — the plan's required explicit
                // on-device delete control. CONFIRM-gated (see ToolCatalog), same real ConfirmSheet
                // path onDeleteEvent already uses — "name" is display-only for describe()'s sheet
                // text, DeleteMedicationScheduleExecutor itself only reads "id".
                onDeleteMedicationSchedule = { medication ->
                    controller.submitDirectAction(
                        Domain.DEVICE,
                        ToolCall(
                            id = "delete_medication_schedule", toolName = ToolNames.DELETE_MEDICATION_SCHEDULE,
                            params = mapOf("id" to medication.id, "name" to medication.name),
                        ),
                    )
                },
            )

            // A fade behind the chips and input bar, so cards scrolling underneath don't show
            // through them (F34, 2026-12-04). Not clickable: taps still reach the list above it.
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(200.dp)
                    .background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            0f to androidx.compose.ui.graphics.Color.Transparent,
                            0.35f to AgentColors.Background.copy(alpha = 0.85f),
                            1f to AgentColors.Background,
                        ),
                    ),
            )

            // Music actually playing is higher-priority screen real estate than idle
            // suggestion chips, and — unlike chips — stays reachable across every app state
            // (listening/results/sheets), not just idle: playback continues in the
            // background regardless. Video is excluded; VideoPlayerOverlay already owns
            // that surface below.
            if (nowPlaying != null && nowPlaying?.mediaType != "video") {
                val playing = nowPlaying!!
                NowPlayingBar(
                    state = playing,
                    onPlayPause = {
                        scope.launch { if (playing.isPlaying) NowPlayingRegistry.pause() else NowPlayingRegistry.resume() }
                    },
                    onSkip = { scope.launch { NowPlayingRegistry.skip() } },
                    onStop = { scope.launch { NowPlayingRegistry.stop() } },
                    modifier = Modifier.align(Alignment.BottomStart),
                )
            } else if (uiState.idle) {
                SuggestionChips(
                    onTrigger = { phrase -> controller.triggerDemo(phrase) },
                    onFill = { start -> draft = start },
                    modifier = Modifier.align(Alignment.BottomStart),
                )
            }

            IntentBar(
                onSubmit = { text -> controller.submitText(text) },
                onMicTap = { onMicTap() },
                busy = uiState.thinking,
                prefill = draft,
                onPrefillConsumed = { draft = null },
                modifier = Modifier.align(Alignment.BottomStart),
            )

            // Drawn here for the home screen, and again above the browser (further down) so its
            // mic works there too — the browser is a full-screen surface drawn after this point.
            val listeningOverlay: @Composable () -> Unit = {
                ListeningOverlay(
                    uiState = uiState,
                    onCancel = {
                        listeningJob?.cancel()
                        scope.launch { audioCapture.stop() }
                        controller.stop()
                    },
                    onFinishListening = {
                        listeningJob = scope.launch {
                            val samples = audioCapture.stop()
                            val text = transcriber.transcribe(samples)
                            if (text.isBlank()) controller.stop() else controller.submitText(text)
                        }
                    },
                )
            }
            AnimatedVisibility(
                visible = uiState.listening && browserRequest == null,
                enter = fadeIn(),
                exit = fadeOut(),
            ) { listeningOverlay() }

            AnimatedVisibility(
                visible = uiState.sheet != null,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color(0x9E03050C))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { controller.cancelSheet() }
                )
            }

            // Health section, Places map and trip preview (Material 3). Drawn *below* the
            // clarify/confirm/permission sheets, so an action started from these screens still
            // shows its confirmation on top.
            AnimatedVisibility(
                visible = healthRequest != null,
                enter = androidx.compose.animation.slideInHorizontally { it } + fadeIn(),
                exit = androidx.compose.animation.slideOutHorizontally { it } + fadeOut(),
            ) {
                healthRequest?.let { request ->
                    androidx.compose.runtime.key(request.id) {
                        com.agentos.app.ui.health.HealthScreen(
                            initialTab = request.tab,
                            lastOutcome = uiState.result?.let { r -> listOf(r.title, r.subtitle).filter { it.isNotBlank() }.joinToString(" — ") } ?: uiState.error,
                            busy = uiState.thinking,
                            onCommand = { text -> controller.submitText(text) },
                            onClose = { com.agentos.app.camera.SurfaceRequests.closeHealth() },
                        )
                    }
                }
            }
            AnimatedVisibility(
                visible = placesRequest != null,
                enter = androidx.compose.animation.slideInHorizontally { it } + fadeIn(),
                exit = androidx.compose.animation.slideOutHorizontally { it } + fadeOut(),
            ) {
                placesRequest?.let { request ->
                    androidx.compose.runtime.key(request.id) {
                        com.agentos.app.ui.map.PlacesScreen(onClose = { com.agentos.app.camera.SurfaceRequests.closePlaces() })
                    }
                }
            }
            // Your profile (user level): saves through set_body_profile, removes a medicine through
            // clear_health_precautions (CONFIRM) — the same tools voice uses.
            AnimatedVisibility(
                visible = profileRequest != null,
                enter = androidx.compose.animation.slideInHorizontally { it } + fadeIn(),
                exit = androidx.compose.animation.slideOutHorizontally { it } + fadeOut(),
            ) {
                profileRequest?.let { request ->
                    androidx.compose.runtime.key(request.id) {
                        com.agentos.app.ui.profile.ProfileScreen(
                            lastOutcome = uiState.result?.let { r -> listOf(r.title, r.subtitle).filter { it.isNotBlank() }.joinToString(" — ") } ?: uiState.error,
                            busy = uiState.thinking,
                            onSave = { values ->
                                controller.submitDirectAction(Domain.FITNESS, ToolCall(id = "profile", toolName = ToolNames.SET_BODY_PROFILE, params = values))
                            },
                            onRemoveMedicine = { generic, name ->
                                controller.submitDirectAction(
                                    Domain.FITNESS,
                                    ToolCall(id = "medicine", toolName = ToolNames.CLEAR_HEALTH_PRECAUTIONS, params = mapOf("generic" to generic, "displayName" to name)),
                                )
                            },
                            onClose = { com.agentos.app.camera.SurfaceRequests.closeProfile() },
                        )
                    }
                }
            }
            AnimatedVisibility(
                visible = tripRequest != null,
                enter = androidx.compose.animation.slideInVertically { it / 3 } + fadeIn(),
                exit = androidx.compose.animation.slideOutVertically { it / 3 } + fadeOut(),
            ) {
                tripRequest?.let { request ->
                    androidx.compose.runtime.key(request.id) {
                        com.agentos.app.ui.map.TripPreviewScreen(request, onClose = { com.agentos.app.camera.SurfaceRequests.closeTrip() })
                    }
                }
            }

            // AGENTOS_WEB_AND_ANSWERS_PLAN.md Part A — the browser. Below the sheets, so a call from
            // a tel: link or "clear browsing data" still shows its confirmation on top.
            AnimatedVisibility(
                visible = browserRequest != null,
                enter = androidx.compose.animation.slideInVertically { it / 3 } + fadeIn(),
                exit = androidx.compose.animation.slideOutVertically { it / 3 } + fadeOut(),
            ) {
                browserRequest?.let { request ->
                    com.agentos.app.web.BrowserScreen(
                        request = request,
                        lastOutcome = uiState.result?.let { r -> listOf(r.title, r.subtitle).filter { it.isNotBlank() }.joinToString(" — ") } ?: uiState.error,
                        onMicTap = { onMicTap() },
                        onCommand = { text -> controller.submitText(text) },
                        onClose = { com.agentos.app.camera.SurfaceRequests.closeBrowser() },
                    )
                }
            }
            AnimatedVisibility(
                visible = uiState.listening && browserRequest != null,
                enter = fadeIn(),
                exit = fadeOut(),
            ) { listeningOverlay() }

            AnimatedVisibility(
                visible = uiState.sheet == SheetKind.CLARIFY,
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                ClarifySheet(
                    prompt = uiState.clarifyPrompt,
                    options = uiState.clarifyOptions,
                    // Used to also launch Spotify's real Web API login here when a
                    // "spotify_*" clarification option was picked (resolve_media_provider) —
                    // removed 2026-08-24 along with play_media/play_video, see
                    // AGENTOS_FEATURE_BACKLOG.md: no clarification option can produce that id
                    // any more, only resolve_contact uses this sheet now.
                    onPick = { optionId -> controller.pickClarification(optionId) },
                    onCancel = { controller.cancelSheet() },
                )
            }

            AnimatedVisibility(
                visible = uiState.sheet == SheetKind.CONFIRM && uiState.confirmToolName !in CAMERA_VIEWFINDER_TOOLS,
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                // Back cancels the sheet (before, it went to whatever was underneath).
                androidx.activity.compose.BackHandler { controller.cancelSheet() }
                ConfirmSheet(
                    description = uiState.confirmDescription,
                    requiresAuth = uiState.confirmRequiresAuth,
                    authing = uiState.authing,
                    plain = uiState.confirmPlain,
                    onAllow = { controller.approve() },
                    onCancel = { controller.cancelSheet() },
                )
            }

            // camera_ocr/read_prescription (AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 1) get
            // a live viewfinder instead of the generic ConfirmSheet — a phone user has no way to
            // know what a headless capture is pointed at, so the shutter tap itself (not a
            // separate "Allow?" prompt) is either action's confirmation. See
            // CameraViewfinderScreen's kdoc.
            AnimatedVisibility(
                visible = uiState.sheet == SheetKind.CONFIRM && uiState.confirmToolName in CAMERA_VIEWFINDER_TOOLS,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                CameraViewfinderScreen(
                    onCaptured = { controller.approve() },
                    onCancel = { controller.cancelSheet() },
                )
            }

            AnimatedVisibility(
                visible = nowPlayingVideo != null,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                nowPlayingVideo?.let { video ->
                    VideoPlayerOverlay(video = video, onClose = { scope.launch { pixabay.stop() } })
                }
            }

            AnimatedVisibility(
                visible = photoViewer != null,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                photoViewer?.let { (paths, index) ->
                    PhotoViewerScreen(filePaths = paths, initialIndex = index, onClose = { photoViewer = null })
                }
            }

            AnimatedVisibility(visible = cameraRequest != null, enter = fadeIn(), exit = fadeOut()) {
                cameraRequest?.let { request ->
                    androidx.compose.runtime.key(request.id) {
                        com.agentos.app.camera.CameraScreen(
                            request = request,
                            onClose = { com.agentos.app.camera.SurfaceRequests.closeCamera() },
                            onOpenGallery = { com.agentos.app.camera.SurfaceRequests.openGallery(com.agentos.app.gallery.Album.AGENTOS) },
                            onScanDocument = {
                                com.agentos.app.camera.SurfaceRequests.closeCamera()
                                controller.submitDirectAction(Domain.CAMERA, ToolCall(id = "scan", toolName = ToolNames.SCAN_DOCUMENT))
                            },
                        )
                    }
                }
            }

            AnimatedVisibility(visible = galleryRequest != null, enter = fadeIn(), exit = fadeOut()) {
                galleryRequest?.let { request ->
                    androidx.compose.runtime.key(request.id) {
                        com.agentos.app.gallery.GalleryScreen(
                            initialAlbum = request.album,
                            onClose = { com.agentos.app.camera.SurfaceRequests.closeGallery() },
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = dialPad != null,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                dialPad?.let { request ->
                    DialPadScreen(
                        initialNumber = request.number.orEmpty(),
                        onCall = { number ->
                            dialPad = null
                            controller.submitDirectAction(
                                Domain.TELEPHONY,
                                TaskGraph(
                                    listOf(
                                        ToolCall(
                                            id = "resolve_contact", toolName = ToolNames.RESOLVE_CONTACT,
                                            params = mapOf("target" to number), includeInSummary = false,
                                        ),
                                        ToolCall(id = "call", toolName = ToolNames.MAKE_CALL, dependsOn = listOf("resolve_contact")),
                                    ),
                                ),
                            )
                        },
                        onClose = { dialPad = null },
                    )
                }
            }
        }
    }
}
