package com.agentos.app.proactive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.agentos.app.alarm.AlarmScheduler
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.PlaceVisitEntity
import com.agentos.core.model.Domain
import com.agentos.core.model.LocationContext
import com.agentos.core.model.TaskGraph
import com.agentos.core.model.ToolCall
import com.agentos.core.model.ToolNames
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * adb-triggerable verification harness for AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 0's own gate —
 * debug builds only, same shape as DeviceOwnerDebugReceiver/HardwareAuditDebugReceiver. Exists
 * because the actual "approve" tap needs a live AgentFlowController this session's Compose UI
 * owns (see ScheduledIntentScheduler.approve's own kdoc) — everything up to that point (create,
 * survive app kill/reboot, fire at the correct time, category muting) is independently
 * verifiable from here without it.
 *
 * The test payload wraps device_status_query (SILENT, read-only) — the plan's own gate text says
 * "a dummy NOTIFY-tier reminder," but no real ToolCatalog entry is statically NOTIFY (that tier
 * is reached only via RuleBasedSafetyEvaluator's live low-battery escalation, never a baseline);
 * read this as testing the ScheduledIntent plumbing itself, not a specific AuthLevel, and using a
 * safe, always-real tool rather than fabricating one just to match the tier name literally.
 *
 * Trigger via:
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.proactive.debug.SCHEDULE_TEST --ei delaySeconds 30
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.proactive.debug.LIST
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.proactive.debug.SWEEP_NOW
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.proactive.debug.MUTE --es category test_category
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.proactive.debug.UNMUTE --es category test_category
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.proactive.debug.DELETE_ALL
 * SuggestionPreferences' dismiss-streak auto-mute (2026-09-18 addition) — drives
 * SuggestionPreferences.recordDismissal directly against TEST_CATEGORY
 * AUTO_MUTE_AFTER_CONSECUTIVE_DISMISSALS times and logs whether the category ends up muted,
 * verifying the real "remember repeated dismissals" wiring without needing a live
 * NeedsYouSection tap for each one:
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.proactive.debug.TEST_AUTO_MUTE
 * Phase 1's five features, each forcing the real detection code to run right now instead of
 * waiting on a real day boundary / drive / incoming call / SMS history / alarm clock time:
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.proactive.debug.TEST_DAY_AHEAD
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.proactive.debug.TEST_PARKING_SPOT
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.proactive.debug.TEST_CONTACT_BRIEFING
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.proactive.debug.TEST_SUBSCRIPTION_WATCH
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.proactive.debug.TEST_ALARM_MESSAGE --ei delaySeconds 15
 * Phase 2 Task 1's medicine-schedule feature — TEST_READ_PRESCRIPTION bypasses the real camera
 * capture (see PrescriptionParser's own HUMAN CHECKPOINT note: this canned text is NOT a
 * substitute for real hardware review against an actual prescription photo):
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.proactive.debug.TEST_READ_PRESCRIPTION
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.proactive.debug.TEST_READ_PRESCRIPTION_LOW_CONFIDENCE
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.proactive.debug.TEST_DELETE_MEDICATION_SCHEDULE
 * Phase 2 Task 2's workout recommendation, bypassing the real Health Connect read (optional
 * --ei sleepMinutes, default 330 = 5.5h, below SLEEP_THRESHOLD_HOURS so the default run exercises
 * the "recommend rest" branch):
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.proactive.debug.TEST_WORKOUT_RECOMMENDATION --ei sleepMinutes 480
 * TEST_WORKOUT_RECOMMENDATION_REAL instead exercises the real HealthConnectSleepReader read (and
 * the real permission consent screen, if not yet granted) — see its own kdoc for why this needs
 * a dedicated action rather than just clearing the date-guard and relaunching, unlike TEST_DAY_AHEAD:
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.proactive.debug.TEST_WORKOUT_RECOMMENDATION_REAL
 * Results land in logcat under tag "ProactiveLayerDebug". See DEVICE_OWNER_SETUP.md's own note on
 * why a backgrounded app needs `-p com.agentos.app` (or an explicit `-n`), not bare `-a`.
 */
class ProactiveLayerDebugReceiver : BroadcastReceiver() {
    private companion object {
        const val TAG = "ProactiveLayerDebug"
        const val ACTION_SCHEDULE_TEST = "com.agentos.app.proactive.debug.SCHEDULE_TEST"
        const val ACTION_LIST = "com.agentos.app.proactive.debug.LIST"
        const val ACTION_SWEEP_NOW = "com.agentos.app.proactive.debug.SWEEP_NOW"
        const val ACTION_MUTE = "com.agentos.app.proactive.debug.MUTE"
        const val ACTION_UNMUTE = "com.agentos.app.proactive.debug.UNMUTE"
        const val ACTION_DELETE_ALL = "com.agentos.app.proactive.debug.DELETE_ALL"
        // Removes only the given scheduled-intent rows (--es ids <id,id,...>), e.g. suggestions a test
        // run created — unlike DELETE_ALL, keeps the rest of the history, and unlike dismissing in
        // the UI, does not count toward the category's dismiss-streak auto-mute.
        const val ACTION_DELETE_IDS = "com.agentos.app.proactive.debug.DELETE_IDS"
        const val ACTION_TEST_DAY_AHEAD = "com.agentos.app.proactive.debug.TEST_DAY_AHEAD"
        const val ACTION_TEST_PARKING_SPOT = "com.agentos.app.proactive.debug.TEST_PARKING_SPOT"
        const val ACTION_TEST_CONTACT_BRIEFING = "com.agentos.app.proactive.debug.TEST_CONTACT_BRIEFING"
        const val ACTION_TEST_SUBSCRIPTION_WATCH = "com.agentos.app.proactive.debug.TEST_SUBSCRIPTION_WATCH"
        const val ACTION_TEST_ALARM_MESSAGE = "com.agentos.app.proactive.debug.TEST_ALARM_MESSAGE"
        const val ACTION_TEST_READ_PRESCRIPTION = "com.agentos.app.proactive.debug.TEST_READ_PRESCRIPTION"
        const val ACTION_TEST_READ_PRESCRIPTION_LOW_CONFIDENCE = "com.agentos.app.proactive.debug.TEST_READ_PRESCRIPTION_LOW_CONFIDENCE"
        const val ACTION_TEST_DELETE_MEDICATION_SCHEDULE = "com.agentos.app.proactive.debug.TEST_DELETE_MEDICATION_SCHEDULE"
        const val ACTION_TEST_WORKOUT_RECOMMENDATION = "com.agentos.app.proactive.debug.TEST_WORKOUT_RECOMMENDATION"

        // Milestone 2: the real capture path on a saved photo instead of the camera —
        // ReadPrescriptionExecutor's rotated-crop OCR, then MedicineScheduleMemory.
        // proposeFromPageDetached (gate, Qwen2-VL re-read, extraction) inside
        // PrescriptionReading. --es photo <file under files/frozen_replay/in/>.
        const val ACTION_TEST_READ_PRESCRIPTION_PHOTO = "com.agentos.app.proactive.debug.TEST_READ_PRESCRIPTION_PHOTO"
        const val ACTION_TEST_WORKOUT_RECOMMENDATION_REAL = "com.agentos.app.proactive.debug.TEST_WORKOUT_RECOMMENDATION_REAL"
        // Real AlarmManager + AlarmStore check of MedicationScheduleSweep.sweepOrphanedAlarms:
        // creates a tagged orphan, a legacy-format orphan and a user-style alarm, sweeps, logs
        // what survived, then cancels whatever it created that's left.
        const val ACTION_TEST_ORPHAN_ALARM_SWEEP = "com.agentos.app.proactive.debug.TEST_ORPHAN_ALARM_SWEEP"
        // AGENTOS_FREQUENT_DESTINATION_ROUTING_PLAN.md Phase 2 — seeds synthetic PlaceVisitEntity
        // rows across 3 distinct days at a fixed test coordinate, bypassing the real weeks of
        // elapsed time actually visiting somewhere 3 separate days would need (same "skip the
        // real-world time investment, exercise the real downstream code" convention
        // TEST_WORKOUT_RECOMMENDATION/TEST_READ_PRESCRIPTION already use), then runs the real
        // detector. adb shell am broadcast -p com.agentos.app -a com.agentos.app.proactive.debug.TEST_FREQUENT_DESTINATION_DETECTOR
        const val ACTION_TEST_FREQUENT_DESTINATION_DETECTOR = "com.agentos.app.proactive.debug.TEST_FREQUENT_DESTINATION_DETECTOR"
        const val ACTION_TEST_AUTO_MUTE = "com.agentos.app.proactive.debug.TEST_AUTO_MUTE"
        const val TEST_CATEGORY = "debug_test_category"
        // Realistic OCR-shaped text — line breaks, an "Rx:" prefix, an abbreviation (BD) —
        // same synthetic-but-representative shape TEST_PARKING_SPOT's canned coordinates use.
        // NOT a substitute for the plan's own HUMAN CHECKPOINT gate (real output against an
        // actual photographed prescription) — see PrescriptionParser's own kdoc.
        const val TEST_PRESCRIPTION_OCR_TEXT = "Rx:\nAmoxicillin 500mg 3 times daily x 10 days\nParacetamol 650mg BD for 5 days"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    ACTION_SCHEDULE_TEST -> {
                        val delaySeconds = intent.getIntExtra("delaySeconds", 30)
                        val triggerAtMillis = System.currentTimeMillis() + delaySeconds * 1000L
                        val graph = TaskGraph(listOf(ToolCall(id = "status", toolName = ToolNames.DEVICE_STATUS_QUERY)))
                        val id = ScheduledIntentScheduler.schedule(
                            appContext = appContext,
                            domain = Domain.DEVICE,
                            graph = graph,
                            category = TEST_CATEGORY,
                            description = "Debug test proposal",
                            triggerAtMillis = triggerAtMillis,
                        )
                        Log.i(TAG, "SCHEDULE_TEST -> id=$id triggerAtMillis=$triggerAtMillis (+${delaySeconds}s)")
                    }
                    ACTION_LIST -> {
                        val dao = AgentDatabase.get(appContext).scheduledIntentDao()
                        val all = listOf("PENDING", "FIRED", "CANCELLED", "EXPIRED").flatMap { dao.allWithStatus(it) }
                        Log.i(TAG, "LIST -> ${all.size} row(s):")
                        all.forEach { Log.i(TAG, "  id=${it.id} status=${it.status} category=${it.category} expiresAt=${it.expiresAt}") }
                    }
                    ACTION_SWEEP_NOW -> {
                        ScheduledIntentScheduler.sweep(appContext)
                        Log.i(TAG, "SWEEP_NOW -> done")
                    }
                    ACTION_MUTE -> {
                        val category = intent.getStringExtra("category") ?: TEST_CATEGORY
                        SuggestionPreferences.mute(appContext, category)
                        Log.i(TAG, "MUTE($category) -> mutedCategories=${SuggestionPreferences.mutedCategories(appContext)}")
                    }
                    ACTION_UNMUTE -> {
                        val category = intent.getStringExtra("category") ?: TEST_CATEGORY
                        SuggestionPreferences.unmute(appContext, category)
                        Log.i(TAG, "UNMUTE($category) -> mutedCategories=${SuggestionPreferences.mutedCategories(appContext)}")
                    }
                    ACTION_TEST_AUTO_MUTE -> {
                        val category = intent.getStringExtra("category") ?: TEST_CATEGORY
                        SuggestionPreferences.unmute(appContext, category)
                        repeat(SuggestionPreferences.AUTO_MUTE_AFTER_CONSECUTIVE_DISMISSALS) { i ->
                            val streak = SuggestionPreferences.recordDismissal(appContext, category)
                            Log.i(TAG, "TEST_AUTO_MUTE: dismissal ${i + 1} -> streak=$streak")
                        }
                        Log.i(
                            TAG,
                            "TEST_AUTO_MUTE($category) -> muted=${SuggestionPreferences.isMuted(appContext, category)} " +
                                "mutedCategories=${SuggestionPreferences.mutedCategories(appContext)}",
                        )
                    }
                    ACTION_DELETE_IDS -> {
                        val ids = intent.getStringExtra("ids")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
                            ?: error("--es ids <id,id,...> is required")
                        val dao = AgentDatabase.get(appContext).scheduledIntentDao()
                        ids.forEach { dao.delete(it) }
                        Log.i(TAG, "DELETE_IDS -> removed ${ids.size} row(s)")
                    }
                    ACTION_DELETE_ALL -> {
                        val dao = AgentDatabase.get(appContext).scheduledIntentDao()
                        val all = listOf("PENDING", "FIRED", "CANCELLED", "EXPIRED").flatMap { dao.allWithStatus(it) }
                        all.forEach { dao.delete(it.id) }
                        Log.i(TAG, "DELETE_ALL -> removed ${all.size} row(s)")
                    }
                    ACTION_TEST_DAY_AHEAD -> {
                        // Clears the date-guard so runIfNewDay doesn't just no-op on a second
                        // call the same real day.
                        appContext.getSharedPreferences("day_ahead_schedule_prompt", Context.MODE_PRIVATE)
                            .edit().clear().apply()
                        DayAheadSchedulePrompt.runIfNewDay(appContext)
                        Log.i(TAG, "TEST_DAY_AHEAD -> done, check LIST for any proposals")
                    }
                    ACTION_TEST_PARKING_SPOT -> {
                        // Real coordinates (central London) — the exact fix doesn't matter, only
                        // that SaveParkingSpotExecutor gets real, parseable lat/lng on approve.
                        val location = LocationContext(lat = 51.5074, lng = -0.1278, accuracy = 5f, speedKmh = 0f)
                        ParkingSpotMemory.proposeSaveParkingSpot(appContext, location)
                        Log.i(TAG, "TEST_PARKING_SPOT -> proposed, check LIST")
                    }
                    ACTION_TEST_CONTACT_BRIEFING -> {
                        // Real memory_search call, real MiniLM embedding + cosine ranking — the
                        // one honest caveat: whether it actually produces a card depends on this
                        // device's real conversation history containing something the embedder
                        // scores >= SIMILARITY_THRESHOLD against "Debug Test Contact", which
                        // isn't guaranteed to exist. Exercises the real code path regardless.
                        ContactContextBriefing.onIncomingCall(appContext, "Debug Test Contact", "+10000000000")
                        Log.i(TAG, "TEST_CONTACT_BRIEFING -> done, check LIST (may be empty if no real memory matched)")
                    }
                    ACTION_TEST_SUBSCRIPTION_WATCH -> {
                        // Real content://sms scan — depends on this device's actual message
                        // history containing a genuine recurring-amount pattern, same honest
                        // caveat as TEST_CONTACT_BRIEFING.
                        SubscriptionWatch.scanAfterNewMessage(appContext)
                        Log.i(TAG, "TEST_SUBSCRIPTION_WATCH -> done, check LIST (may be empty if no real pattern matched)")
                    }
                    ACTION_TEST_ALARM_MESSAGE -> {
                        // AlarmScheduler.schedule() only takes hour/minute (real clock-time
                        // alarms have no second-level concept) — a naive "now + N seconds"
                        // extraction risks landing on a hour:minute whose :00 second has
                        // *already* passed by the time nextTriggerMillis compares it against a
                        // `now` that still has real seconds on it, silently rolling the test
                        // alarm to tomorrow instead of ~N seconds from now (hit for real: a
                        // requestCode=15 alarm landed a full day out this way). Always rounding
                        // up to the *next* whole minute removes the race entirely.
                        val extraMinutes = intent.getIntExtra("delaySeconds", 15) / 60 + 1
                        val target = Calendar.getInstance().apply { add(Calendar.MINUTE, extraMinutes) }
                        val hour = target.get(Calendar.HOUR_OF_DAY)
                        val minute = target.get(Calendar.MINUTE)
                        AlarmScheduler.schedule(appContext, hour, minute, "Test message alarm", "This is a test alarm message")
                        Log.i(TAG, "TEST_ALARM_MESSAGE -> scheduled for $hour:$minute (next minute boundary), should speak on ring")
                    }
                    ACTION_TEST_READ_PRESCRIPTION -> {
                        // Bypasses the real camera capture — exercises PrescriptionParser +
                        // MedicineScheduleMemory's real proposal path directly on canned
                        // OCR-shaped text, same "skip the physical action, call the real
                        // downstream code directly" convention TEST_PARKING_SPOT/
                        // TEST_CONTACT_BRIEFING already use. A high synthetic confidence
                        // (real Tesseract legible-text runs typically land well above the
                        // OCR_CONFIDENCE_THRESHOLD gate) so this exercises the extraction path,
                        // not the gate itself — see TEST_READ_PRESCRIPTION_LOW_CONFIDENCE for that.
                        // Optional --es text "<OCR text, \\n for line breaks>" replays a real capture's text
                        // (e.g. a phase_d frozen-set row) instead of the canned one.
                        val text = intent.getStringExtra("text")?.replace("\\n", "\n") ?: TEST_PRESCRIPTION_OCR_TEXT
                        MedicineScheduleMemory.proposeFromOcrText(appContext, text, ocrConfidence = 0.9f)
                        Log.i(TAG, "TEST_READ_PRESCRIPTION -> done, check LIST for proposals")
                    }
                    ACTION_TEST_READ_PRESCRIPTION_LOW_CONFIDENCE -> {
                        // The gate added after a real hardware finding (see MedicineScheduleMemory.
                        // OCR_CONFIDENCE_THRESHOLD's own kdoc): a genuinely garbled real prescription
                        // photo's OCR text got confidently fabricated into two fake medications
                        // instead of declined. This confirms the gate now actually blocks that —
                        // PrescriptionParser must never even run below the threshold.
                        MedicineScheduleMemory.proposeFromOcrText(appContext, TEST_PRESCRIPTION_OCR_TEXT, ocrConfidence = 0.2f)
                        Log.i(TAG, "TEST_READ_PRESCRIPTION_LOW_CONFIDENCE -> done, check LIST (should be unchanged — nothing proposed)")
                    }
                    ACTION_TEST_DELETE_MEDICATION_SCHEDULE -> {
                        val dao = AgentDatabase.get(appContext).medicationScheduleDao()
                        val all = dao.all()
                        if (all.isEmpty()) {
                            Log.i(TAG, "TEST_DELETE_MEDICATION_SCHEDULE -> no active medication schedules to delete")
                        } else {
                            val target = all.first()
                            target.requestCodes().forEach { requestCode -> AlarmScheduler.cancel(appContext, requestCode) }
                            dao.delete(target.id)
                            Log.i(TAG, "TEST_DELETE_MEDICATION_SCHEDULE -> deleted ${target.name} (id=${target.id})")
                        }
                    }
                    ACTION_TEST_ORPHAN_ALARM_SWEEP -> {
                        val tagged = AlarmScheduler.schedule(appContext, 4, 10, "TestDrug 5mg", "Time to take 5mg of TestDrug",
                            owner = com.agentos.app.alarm.AlarmStore.OWNER_MEDICATION).requestCode
                        val legacy = AlarmScheduler.schedule(appContext, 4, 20, "OldDrug 10mg", "Time to take 10mg of OldDrug").requestCode
                        val user = AlarmScheduler.schedule(appContext, 4, 30, "AgentOS alarm", "Time to take my pills").requestCode
                        val swept = MedicationScheduleSweep.sweepOrphanedAlarms(appContext)
                        val left = AlarmScheduler.allPending(appContext).map { it.requestCode }
                        Log.i(TAG, "TEST_ORPHAN_ALARM_SWEEP -> tagged=$tagged legacy=$legacy user=$user swept=$swept " +
                            "taggedGone=${tagged !in left} legacyGone=${legacy !in left} userKept=${user in left}")
                        listOf(tagged, legacy, user).filter { it in left }.forEach { AlarmScheduler.cancel(appContext, it) }
                        Log.i(TAG, "TEST_ORPHAN_ALARM_SWEEP -> cleaned up; pending now=${AlarmScheduler.allPending(appContext).map { it.requestCode }}")
                    }
                    ACTION_TEST_WORKOUT_RECOMMENDATION_REAL -> {
                        // AGENTOS_HEALTH_FITNESS_PLAN.md — the real path: AgentOS's own health
                        // store (no Health Connect), real recommender, real SUGGEST card.
                        val id = WorkoutRecommendation.propose(appContext)
                        Log.i(TAG, "TEST_WORKOUT_RECOMMENDATION_REAL -> proposed id=$id, check LIST")
                    }
                    ACTION_TEST_READ_PRESCRIPTION_PHOTO -> {
                        val name = intent.getStringExtra("photo") ?: error("--es photo <file> is required")
                        applyEngineDebugExtras(intent)
                        val photo = java.io.File(appContext.filesDir, "frozen_replay/in/$name")
                        val bytes = photo.readBytes()
                        val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        val page = com.agentos.app.native.executors.PaddleOcrEngine(appContext, orientedBoxes = true).recognizePage(bitmap)
                        val (text, confidence) = com.agentos.app.native.executors.summarizeLines(page.lines)
                        Log.i(TAG, "TEST_READ_PRESCRIPTION_PHOTO $name: ocrConfidence=$confidence lines=${page.lines.size}")
                        MedicineScheduleMemory.proposeFromPageDetached(appContext, page, text, confidence, photo.absolutePath)
                    }
                    ACTION_TEST_WORKOUT_RECOMMENDATION -> {
                        // Synthetic inputs now live in HealthDebugReceiver (SEED_DEMO / LOG via
                        // RUN_UTTERANCE "I slept 5 hours"); this action proposes from whatever the
                        // health store currently holds, same as _REAL.
                        val id = WorkoutRecommendation.propose(appContext)
                        Log.i(TAG, "TEST_WORKOUT_RECOMMENDATION -> proposed id=$id, check LIST")
                    }
                    ACTION_TEST_FREQUENT_DESTINATION_DETECTOR -> {
                        val dao = AgentDatabase.get(appContext).placeVisitDao()
                        val now = System.currentTimeMillis()
                        // Fixed test coordinate, 3 distinct days (36h spacing safely crosses a
                        // calendar-day boundary regardless of timezone/DST).
                        val testLat = 12.9716
                        val testLng = 77.5946
                        listOf(0L, 36L, 72L).forEach { hoursAgo ->
                            dao.insert(PlaceVisitEntity(lat = testLat, lng = testLng, timestamp = now - hoursAgo * 60 * 60 * 1000L))
                        }
                        // Clears the date-guard first, same reasoning TEST_WORKOUT_RECOMMENDATION_
                        // REAL's own action documents for itself.
                        appContext.getSharedPreferences("frequent_destination_detector", Context.MODE_PRIVATE)
                            .edit().clear().apply()
                        FrequentDestinationDetector.runIfNewDay(appContext)
                        Log.i(TAG, "TEST_FREQUENT_DESTINATION_DETECTOR -> done, check LIST")
                    }
                    else -> Log.w(TAG, "Unhandled action: ${intent.action}")
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
