package com.agentos.app

import android.Manifest
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.UiDevice
import com.agentos.app.ai.MiniLmEmbedder
import com.agentos.app.ai.Qwen2VlIntentClassifier
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.RoomConversationLog
import com.agentos.app.deviceowner.DeviceOwnerManager
import com.agentos.app.native.sensor.AgentContextRepository
import com.agentos.app.orchestration.NativeToolRegistry
import com.agentos.core.AgentFlowController
import com.agentos.core.AgentUiState
import com.agentos.core.SheetKind
import com.agentos.core.classify.FallbackIntentClassifier
import com.agentos.core.classify.RuleBasedIntentClassifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * AGENTOS_F34_DEVICE_PLAN.md Phase 4 — End-to-End Validation Suite.
 *
 * make_call/send_sms are SKIPPED BY DEFAULT — they're the only two scenarios with a real
 * outward side effect (a real call/SMS to [realNumber]), and this suite is meant to run
 * routinely (Phase 5: "the standard test pass going forward"), not place a real call every
 * time someone runs `connectedDebugAndroidTest`. Pass
 * `-Pandroid.testInstrumentationRunnerArguments.real_side_effects=true` to include them, and
 * only do so with fresh authorization for that specific run — a prior run's authorization
 * doesn't carry over (found this out the hard way: an earlier Phase 5 gate-verification run of
 * the full unfiltered suite re-triggered both with no new ask, on the mistaken assumption that
 * Phase 4's standing authorization still applied).
 *
 * Drives the REAL production pipeline — [AgentFlowController.submitText], the exact method
 * `IntentBar`'s `onSubmit` calls in [com.agentos.app.ui.screen.AgentOSScreen] — with the same
 * classifier/registry/conversation-log wiring `AgentOSScreen` builds, on real F34 hardware, real
 * executors, no mocks. This is a second, independently-constructed [AgentFlowController] instance
 * (a plain Kotlin class, not tied to the Activity/Compose tree `AgentOSScreen` already built for
 * its own on-screen instance) rather than literally the on-screen one, since nothing exposes that
 * instance to a test hook — but it is wired identically and runs in the same app process against
 * the same real hardware/services/Room DB, so it exercises the true classify -> route -> execute ->
 * synthesize loop end to end, not a stub.
 *
 * camera_ocr's CONFIRM sheet is driven here by calling [AgentFlowController.approve] directly
 * (no [com.agentos.app.ui.screen.CameraViewfinderScreen] is ever composed in this test), which
 * exercises [com.agentos.app.native.executors.CameraOcrExecutor]'s headless
 * `CameraXStillCapture` fallback path — the same path Phase 2's original programmatic audit
 * exhaustively verified. The interactive viewfinder-shutter UI itself was separately verified
 * through the real on-screen app in Phase 2 and isn't re-driven here.
 */
@RunWith(AndroidJUnit4::class)
class Phase4EndToEndValidationTest {

    // Deliberately NOT ActivityScenarioRule: this test presses the real Home key against an app
    // that is ALSO the registered default Home app (Phase 1's launcher takeover), which — by
    // correct, already-verified design — spins up a *second*, separate MainActivity instance to
    // fulfill the Home role rather than resuming the one under test. ActivityScenarioRule's
    // automatic teardown tracks the original instance and fails ("never becomes ... DESTROYED")
    // once that happens — confirmed on real F34 hardware (AGENTOS_F34_DEVICE_PLAN.md Phase 4).
    // Launching/closing manually lets teardown failures be logged as the known harness quirk
    // they are instead of masking this test's own (already-evaluated) assertions.
    private lateinit var scenario: ActivityScenario<MainActivity>

    @get:Rule
    val permissionRule: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.CAMERA,
        Manifest.permission.SEND_SMS,
        Manifest.permission.CALL_PHONE,
        Manifest.permission.READ_CALENDAR,
        Manifest.permission.WRITE_CALENDAR,
        Manifest.permission.READ_CONTACTS,
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACTIVITY_RECOGNITION,
        Manifest.permission.POST_NOTIFICATIONS,
    )

    private data class ScenarioSpec(
        val name: String,
        val utterance: String,
        val expectedToPass: Boolean,
        val knownLimitation: String? = null,
        val clarifyPick: String? = null, // ClarificationOption.id to pick if a CLARIFY sheet appears
        // True only for make_call/send_sms — a REAL call/SMS to realNumber, not a simulated
        // side effect. Skipped unless the instrumentation argument below explicitly opts in, so
        // this suite is safe to run routinely (Phase 5's "standard test pass going forward")
        // without placing a real call/text every single time. Found the hard way: running the
        // unfiltered `connectedDebugAndroidTest` suite to verify Phase 5's gate re-triggered
        // both with no fresh ask, on standing Phase 4 authorization that didn't actually cover
        // this later run — not something to let happen silently again.
        val requiresRealSideEffectOptIn: Boolean = false,
    )

    private data class ScenarioResult(
        val spec: ScenarioSpec,
        val latencyToActionableMs: Long,
        val postConfirmLatencyMs: Long?,
        val finalState: AgentUiState,
        val regressed: Boolean,
    )

    companion object {
        private const val TAG = "Phase4E2E"
        private const val ACTIONABLE_TIMEOUT_MS = 45_000L
        private const val POST_CONFIRM_TIMEOUT_MS = 20_000L
    }

    /** Real, same-real-number scenarios — only ever run with fresh, explicit authorization for
     *  that specific run (see requiresRealSideEffectOptIn); Ilan authorized this number
     *  (2026-08-19/2026-08-20) — don't reuse it for anything else without asking again. */
    private val realNumber = com.agentos.app.BuildConfig.AUDIT_TEST_PHONE_NUMBER // local.properties

    /** Opt-in flag for the two real-side-effect scenarios — off by default. Enable explicitly,
     *  with fresh authorization each time, via:
     *  `-Pandroid.testInstrumentationRunnerArguments.real_side_effects=true` */
    private val realSideEffectsEnabled =
        InstrumentationRegistry.getArguments().getString("real_side_effects") == "true"

    private val scenarios = listOf(
        ScenarioSpec("make_call", "call $realNumber", expectedToPass = true, requiresRealSideEffectOptIn = true),
        ScenarioSpec(
            "send_sms", "text $realNumber saying AgentOS Phase 4 validation test", expectedToPass = true,
            requiresRealSideEffectOptIn = true,
        ),
        ScenarioSpec("read_contacts", "find test in my contacts", expectedToPass = true),
        ScenarioSpec("calendar_read", "what's on my calendar", expectedToPass = true),
        ScenarioSpec("calendar_write", "add Phase 4 validation test to my calendar", expectedToPass = true),
        ScenarioSpec("set_alarm", "set an alarm for 7:30am", expectedToPass = true),
        // Was expectedToPass=false (Phase 3: no installed clock app implements
        // ACTION_DISMISS_ALARM) until 2026-08-21, when a real ringing alarm on this device
        // couldn't be stopped through it at all — CancelAlarmExecutor now always falls back to
        // muting the ALARM audio stream directly (the one thing achievable without the
        // FORCE_STOP_PACKAGES privilege a non-system app doesn't hold), so the tool no longer
        // hard-fails just because this device's clock app doesn't implement the dismiss intent.
        ScenarioSpec("cancel_alarm", "cancel my alarm", expectedToPass = true),
        ScenarioSpec("read_notifications", "read my notifications", expectedToPass = true), // re-enabled via adb this session
        ScenarioSpec(
            "get_location", "where am i", expectedToPass = false,
            knownLimitation = "Phase 3: no Google account -> no network location provider; GPS alone doesn't fix indoors",
        ),
        ScenarioSpec("camera_ocr", "scan this text", expectedToPass = true),
        ScenarioSpec("camera_capabilities", "check my camera", expectedToPass = true),
        ScenarioSpec("memory_search", "what did i say about test", expectedToPass = true),
        ScenarioSpec(
            "play_video", "play the video of ocean waves", expectedToPass = false,
            knownLimitation = "Phase 3: no PIXABAY_API_KEY configured (missing dev credential)",
        ),
        ScenarioSpec(
            "play_media", "play some jazz", expectedToPass = false, clarifyPick = "jamendo",
            knownLimitation = "Phase 3: Jamendo/Spotify dev credentials also absent",
        ),
        ScenarioSpec("fitness_insights", "how many steps have I taken", expectedToPass = true),
        // LLM-tier latency probes (Task 2) — not top-level tools, deliberately miss every
        // RuleBasedIntentClassifier regex so the pipeline falls through to the LLM tier
        // (Qwen2-VL-2B, which replaced the Gemma 3 270M -> Qwen3-0.6B pair).
        // expectedToPass=false here is about the *tool result*, not classifier correctness: this
        // bring-up unit's only real contacts are 9 carrier/emergency entries (Phase 3), so a
        // correctly-classified TELEPHONY/make_call(target=Sarah) is still expected to end in
        // ResolveContactTool's real, correct "No contact found for 'Sarah'" — a well-formed typed
        // failure, not a crash or a silently wrong answer. The thing actually being measured is
        // LLM-tier latency and that the classifier still generalizes per Phase 2.
        ScenarioSpec(
            "llm_tier_generalizes", "phone Sarah please", expectedToPass = false,
            knownLimitation = "no contact named Sarah exists on this device — correct \"no contact found\" is the expected outcome, not a classifier miss; measures LLM-tier latency",
        ),
        ScenarioSpec(
            "llm_tier_out_of_scope", "tell me a joke", expectedToPass = false,
            knownLimitation = "out-of-scope UNKNOWN detection is still imperfect on the LLM tier (1/10 on phase_d/vlm_eval's set); measures LLM-tier latency",
        ),
    )

    private fun buildController(appContext: android.content.Context): AgentFlowController {
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        return AgentFlowController(
            scope = scope,
            registry = NativeToolRegistry.build(appContext),
            classifier = FallbackIntentClassifier(
                RuleBasedIntentClassifier(),
                Qwen2VlIntentClassifier(appContext),
            ),
            contextProvider = { AgentContextRepository.current() },
            conversationLog = RoomConversationLog(AgentDatabase.get(appContext), MiniLmEmbedder.get(appContext)),
        )
    }

    /** True if AgentOS is still the foreground package — the kiosk-containment assertion. */
    private fun checkKioskContainment(device: UiDevice, label: String): Boolean {
        device.pressHome()
        Thread.sleep(700) // let the (blocked, if lock-task holds) transition settle
        val pkg = device.currentPackageName
        Log.i(TAG, "kiosk containment check [$label]: currentPackageName=$pkg")
        return pkg == "com.agentos.app"
    }

    @Test
    fun runFullPhase4Sweep() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            runSweep()
        } finally {
            try {
                scenario.close()
            } catch (e: Throwable) {
                // Expected harness quirk — see the field kdoc above. This test's own
                // assertions (in runSweep) have already run by this point regardless.
                Log.w(TAG, "ActivityScenario.close() failed (expected: Home press spawned a " +
                    "second MainActivity instance as the registered Home app) — ignoring", e)
            }
        }
    }

    private fun runSweep() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val appContext = instrumentation.targetContext
        val device = UiDevice.getInstance(instrumentation)
        val controller = buildController(appContext)

        // --- Task 3 setup: engage kiosk lock-task before the sweep, matching Phase 1's
        // verified capability, so the whole scenario set genuinely runs under containment. ---
        DeviceOwnerManager.setLockTaskWhitelisted(appContext)
        val lockTaskEntered = MainActivity.startLockTaskOnCurrentInstance()
        Log.i(TAG, "startLockTask before sweep -> $lockTaskEntered")

        val preContainment = checkKioskContainment(device, "pre-sweep")

        val results = mutableListOf<ScenarioResult>()
        var midSweepContainment: Boolean? = null

        for (spec in scenarios) {
            if (spec.requiresRealSideEffectOptIn && !realSideEffectsEnabled) {
                Log.i(TAG, "=== scenario ${spec.name} SKIPPED — real call/SMS side effect, " +
                    "requires -Pandroid.testInstrumentationRunnerArguments.real_side_effects=true " +
                    "and fresh authorization each time it's actually enabled ===")
                continue
            }
            Log.i(TAG, "=== scenario ${spec.name}: \"${spec.utterance}\" ===")
            val t0 = android.os.SystemClock.elapsedRealtime()
            controller.submitText(spec.utterance)

            // Task 3, mid-sweep: attempt the Home-key escape during the slowest known step
            // (the LLM-tier probe), i.e. while thinking=true for many seconds — the
            // strongest test of "no scenario can escape lock-task", not just a bracket check.
            if (spec.name == "llm_tier_out_of_scope") {
                midSweepContainment = checkKioskContainment(device, "mid-sweep (during the LLM tier)")
            }

            val actionable = runBlocking {
                withTimeoutOrNull(ACTIONABLE_TIMEOUT_MS) {
                    controller.state.first { !it.thinking && (it.result != null || it.error != null || it.sheet != null) }
                }
            }
            val latencyToActionable = android.os.SystemClock.elapsedRealtime() - t0

            var postConfirmLatency: Long? = null
            var finalState = actionable

            if (actionable != null && actionable.sheet == SheetKind.CONFIRM) {
                val t1 = android.os.SystemClock.elapsedRealtime()
                controller.approve()
                finalState = runBlocking {
                    withTimeoutOrNull(POST_CONFIRM_TIMEOUT_MS) {
                        controller.state.first { !it.thinking && it.sheet != SheetKind.CONFIRM }
                    }
                }
                postConfirmLatency = android.os.SystemClock.elapsedRealtime() - t1
            } else if (actionable != null && actionable.sheet == SheetKind.CLARIFY && spec.clarifyPick != null) {
                val t1 = android.os.SystemClock.elapsedRealtime()
                controller.pickClarification(spec.clarifyPick)
                finalState = runBlocking {
                    withTimeoutOrNull(POST_CONFIRM_TIMEOUT_MS) {
                        controller.state.first { !it.thinking && it.sheet != SheetKind.CLARIFY }
                    }
                }
                postConfirmLatency = android.os.SystemClock.elapsedRealtime() - t1
            }

            val stateForResult = finalState ?: controller.state.value
            val passed = stateForResult.result != null
            // Only scenarios marked expectedToPass=true can "regress" (an expected-good path
            // broke). Known-limitation scenarios (expectedToPass=false) are logged either way —
            // if one unexpectedly passes now, that's good news, not a failure to assert on.
            val regressed = spec.expectedToPass && !passed

            results += ScenarioResult(spec, latencyToActionable, postConfirmLatency, stateForResult, regressed)
            Log.i(
                TAG,
                "scenario ${spec.name}: passed=$passed latencyToActionableMs=$latencyToActionable " +
                    "postConfirmLatencyMs=$postConfirmLatency result=${stateForResult.result} error=${stateForResult.error}",
            )
            controller.dismiss()
        }

        val postContainment = checkKioskContainment(device, "post-sweep")

        // Cleanup: release lock task (matches the precedent from Phases 1-3's own sessions —
        // dedicated bring-up unit, testing convenience over leaving it hard-locked). The real
        // alarm the set_alarm scenario just scheduled is cleared separately after this test run
        // via `adb shell pm clear org.fossify.clock` — not something in-process code can do to
        // another app's alarms.
        MainActivity.stopLockTaskOnCurrentInstance()

        // --- Report ---
        Log.i(TAG, "===== Phase 4 sweep summary =====")
        for (r in results) {
            Log.i(
                TAG,
                "${r.spec.name}: expectedToPass=${r.spec.expectedToPass} actualPass=${r.finalState.result != null} " +
                    "latencyToActionableMs=${r.latencyToActionableMs} postConfirmLatencyMs=${r.postConfirmLatencyMs} " +
                    "regressed=${r.regressed}" +
                    (r.spec.knownLimitation?.let { " note=$it" } ?: ""),
            )
        }
        Log.i(TAG, "kiosk containment: pre=$preContainment mid=$midSweepContainment post=$postContainment")

        // --- Assertions ---
        val regressions = results.filter { it.regressed }
        assertTrue(
            "Unexpected regressions vs Phase 2/3 known state: ${regressions.map { it.spec.name }}",
            regressions.isEmpty(),
        )
        assertTrue("kiosk containment failed pre-sweep (Home press escaped AgentOS)", preContainment)
        assertTrue("kiosk containment failed post-sweep (Home press escaped AgentOS)", postContainment)
        assertEquals(
            "kiosk containment failed mid-sweep during a long-running LLM escalation call",
            true,
            midSweepContainment,
        )
    }
}
