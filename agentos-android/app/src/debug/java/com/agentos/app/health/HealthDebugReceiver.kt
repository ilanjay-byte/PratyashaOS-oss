package com.agentos.app.health

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.SleepLogEntity
import com.agentos.app.data.WorkoutEntity
import com.agentos.app.native.sensor.AgentContextRepository
import com.agentos.app.orchestration.NativeToolRegistry
import com.agentos.app.proactive.WorkoutRecommendation
import com.agentos.core.classify.RuleBasedIntentClassifier
import com.agentos.core.execution.ExecutionOutcome
import com.agentos.core.execution.TaskGraphExecution
import com.agentos.core.health.Intensity
import com.agentos.core.health.WorkoutRecommender
import com.agentos.core.health.WorkoutSource
import com.agentos.core.health.WorkoutType
import com.agentos.core.planning.RuleBasedTaskGraphBuilder
import com.agentos.core.safety.RuleBasedSafetyEvaluator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * AGENTOS_HEALTH_FITNESS_PLAN.md debug harness. Every action logs under tag HealthDebug.
 *
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.health.debug.RUN_UTTERANCE --es text "start a run"
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.health.debug.DUMP
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.health.debug.SEED_DEMO
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.health.debug.CLEAR_DEMO [--el sinceMillis T] [--ez resetProfile true]
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.health.debug.PROPOSE_CARD
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.health.debug.PROPOSE_PRECAUTION --es name Metformin --ei days 90
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.health.debug.SCAN_LABEL_FILE --es path /sdcard/Download/label.jpg
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.health.debug.NUTRITION_DUMP
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.health.debug.STAGE_PHOTO --es path <jpeg on the phone>
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.health.debug.READ_PLATE --es path <jpeg> [--ei side 448]
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.health.debug.RUN_TOOL --es tool enter_food_label --es params "kcal=243;protein=3.11"
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.health.debug.FEATURE_REQUESTS
 *   adb shell am broadcast -p com.agentos.app -a com.agentos.app.health.debug.NUTRITION_CLEAR --el sinceMillis T [--ez resetBodyProfile true]
 *
 * SCAN_LABEL_FILE runs the real PP-OCR + NutritionLabelParser on a photo already on the phone and
 * logs every box and the parse, saving nothing (AGENTOS_NUTRITION_PLAN.md Phase 1 fixtures).
 * NUTRITION_CLEAR removes meals and scanned foods created since T (test cleanup).
 *
 * RUN_UTTERANCE goes through the real classifier → planner → TaskGraphExecution → executors, and
 * auto-approves CONFIRM gates (debug only). Demo rows are tagged (workout ids "debug-", sleep
 * source "DEBUG") so CLEAR_DEMO removes exactly them and never real data.
 */
class HealthDebugReceiver : BroadcastReceiver() {
    companion object {
        private const val TAG = "HealthDebug"
        private const val P = "com.agentos.app.health.debug."
        const val DEMO_PREFIX = "debug-"
        const val DEMO_SLEEP_SOURCE = "DEBUG"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        if (intent.action == P + "READ_PLATE") {
            // Phase 4 spike: Qwen2-VL lists a plate photo's dishes (~1 min), so detached like SCAN_LABEL_FILE.
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val path = intent.getStringExtra("path") ?: error("--es path required")
                    val bitmap = com.agentos.app.nutrition.UprightBitmap.decode(java.io.File(path).readBytes()) ?: error("can't decode $path")
                    val db = com.agentos.app.nutrition.FoodDbAsset.get(app)
                    val side = intent.getIntExtra("side", com.agentos.app.nutrition.PlateReader.DEFAULT_SIDE)
                    val r = com.agentos.app.nutrition.PlateReader(app).read(bitmap, db, side)
                    Log.i(TAG, "READ_PLATE $path ${r.width}x${r.height} ${r.ms} ms raw=${r.raw.replace("\n", " | ")}")
                    // The same drafting the meal card uses (plain "coffee"/"tea" → black or with milk?).
                    val draft = com.agentos.core.nutrition.MealDrafter.draft(db, com.agentos.core.nutrition.SpokenMeal(
                        r.dishes.map { com.agentos.core.nutrition.SpokenItem(null, null, null, it, it) }, null))
                    draft.items.forEach { d ->
                        val what = when {
                            d.options.isNotEmpty() -> "ASK ${d.amountNote}: " + d.options.joinToString(" / ") { "${it.label}=${it.food.id}" }
                            d.food != null -> "${d.food!!.id} ${d.displayName}"
                            else -> "NOT FOUND"
                        }
                        Log.i(TAG, "  dish \"${d.said}\" -> $what")
                    }
                    Log.i(TAG, "READ_PLATE done")
                } catch (e: Exception) {
                    Log.e(TAG, "READ_PLATE failed", e)
                }
            }
            return
        }
        if (intent.action == P + "SCAN_LABEL_FILE") {
            // A cold OCR load plus a large photo can pass a broadcast's time limit, which ANR-kills
            // the app. Run it detached (the app is in the foreground while testing).
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    scanLabelFile(app, intent.getStringExtra("path") ?: error("--es path required"),
                        intent.getIntExtra("detLimit", 0), intent.getFloatExtra("detThresh", 0f))
                } catch (e: Exception) {
                    Log.e(TAG, "SCAN_LABEL_FILE failed", e)
                }
            }
            return
        }
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    P + "RUN_UTTERANCE" -> runUtterance(app, intent.getStringExtra("text") ?: error("--es text required"))
                    P + "DUMP" -> dump(app)
                    P + "SEED_DEMO" -> seed(app)
                    P + "CLEAR_DEMO" -> {
                        val db = AgentDatabase.get(app)
                        val w = db.workoutDao().deleteByIdPrefix(DEMO_PREFIX)
                        val s = db.sleepLogDao().deleteBySource(DEMO_SLEEP_SOURCE)
                        Log.i(TAG, "CLEAR_DEMO -> removed $w workout(s), $s sleep log(s)")
                        // --el sinceMillis T: also remove rows a test session created via the real
                        // voice path (manual logs/recordings), e.g. after RUN_UTTERANCE testing.
                        val since = intent.getLongExtra("sinceMillis", 0L)
                        if (since > 0) {
                            Log.i(TAG, "CLEAR_DEMO since=$since -> removed ${db.workoutDao().deleteCreatedSince(since)} workout(s), " +
                                "${db.sleepLogDao().deleteCreatedSince(since)} sleep log(s)")
                        }
                        if (intent.getBooleanExtra("resetProfile", false)) {
                            app.getSharedPreferences("fitness_profile", Context.MODE_PRIVATE).edit().clear().apply()
                            Log.i(TAG, "CLEAR_DEMO -> fitness profile reset")
                        }
                    }
                    P + "SCAN_LABEL_FILE" -> scanLabelFile(app, intent.getStringExtra("path") ?: error("--es path required"), intent.getIntExtra("detLimit", 0), intent.getFloatExtra("detThresh", 0f))
                    P + "NUTRITION_DUMP" -> nutritionDump(app)
                    // One tool call as a card button would make it: --es tool enter_food_label --es params "kcal=243;protein=3.11"
                    P + "RUN_TOOL" -> {
                        val tool = intent.getStringExtra("tool") ?: error("--es tool required")
                        val params = (intent.getStringExtra("params") ?: "").split(';').filter { '=' in it }
                            .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
                        val graph = com.agentos.core.model.TaskGraph(listOf(com.agentos.core.model.ToolCall(id = "t", toolName = tool, params = params)))
                        val execution = TaskGraphExecution(graph, NativeToolRegistry.build(app), RuleBasedSafetyEvaluator(), com.agentos.core.model.Domain.FITNESS, AgentContextRepository.current())
                        var outcome = execution.run()
                        while (outcome is ExecutionOutcome.AwaitingConfirmation) { execution.approveCurrent(); outcome = execution.run() }
                        Log.i(TAG, "RUN_TOOL $tool $params -> $outcome")
                    }
                    // Test-photo cleanup: list captures in a window, then delete chosen ids (row + file).
                    //   PHOTO_LIST --el from T --el to T     PHOTO_DELETE --es ids "12,13"
                    P + "PHOTO_LIST" -> AgentDatabase.get(app).capturedPhotoDao()
                        .between(intent.getLongExtra("from", 0L), intent.getLongExtra("to", Long.MAX_VALUE))
                        .forEach { Log.i(TAG, "PHOTO ${it.id} ${java.util.Date(it.capturedAt)} ${it.filePath} ocr=${it.ocrPreview.take(40).replace("\n", " ")}") }
                    P + "PHOTO_DELETE" -> {
                        val dao = AgentDatabase.get(app).capturedPhotoDao()
                        val ids = (intent.getStringExtra("ids") ?: "").split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()
                        dao.between(0L, Long.MAX_VALUE).filter { it.id in ids }.forEach { p ->
                            val gone = java.io.File(p.filePath).delete()
                            dao.delete(p.id)
                            Log.i(TAG, "PHOTO_DELETE ${p.id} file deleted=$gone")
                        }
                    }
                    // Puts a saved photo where the viewfinder's shutter tap would, so RUN_UTTERANCE
                    // "scan this food label" runs the real scan_food path on a known label.
                    P + "STAGE_PHOTO" -> {
                        val bytes = java.io.File(intent.getStringExtra("path") ?: error("--es path required")).readBytes()
                        com.agentos.app.native.executors.PendingCameraCapture.stage(bytes)
                        Log.i(TAG, "STAGE_PHOTO -> ${bytes.size} bytes staged")
                    }
                    // AGENTOS_WEB_AND_ANSWERS_PLAN.md Part B — the feature-request log as JSON, for the backlog.
                    // Classify only, nothing executed: the home screen's chain (rules, then Qwen2-VL,
                    // then the question fallback). For classifier evals of the open-answers routing.
                    // As if typed on the home screen (confirm sheets shown, never auto-approved).
                    P + "TYPE" -> {
                        val text = intent.getStringExtra("text") ?: error("--es text required")
                        com.agentos.app.camera.SurfaceRequests.typed.emit(text)
                        Log.i(TAG, "TYPE \"$text\"")
                    }
                    P + "CLASSIFY" -> {
                        val text = intent.getStringExtra("text") ?: error("--es text required")
                        // --ez modelOnly true: Qwen2-VL alone, no rules or question fallback.
                        val chain: com.agentos.core.classify.IntentClassifier = if (intent.getBooleanExtra("modelOnly", false)) qwenClassifier(app)
                            else com.agentos.core.assistant.OpenAnswerClassifier(
                                com.agentos.core.classify.FallbackIntentClassifier(RuleBasedIntentClassifier(), qwenClassifier(app)),
                            )
                        val t0 = android.os.SystemClock.elapsedRealtime()
                        val r = chain.classify(text)
                        Log.i(TAG, "CLASSIFY \"$text\" -> ${r.domain}/${r.action} ${r.slots} in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
                    }
                    P + "FEATURE_REQUESTS" -> {
                        val rows = com.agentos.app.data.FeatureRequestLog.all(app)
                        val json = org.json.JSONArray(rows.map { r ->
                            org.json.JSONObject().put("what", r.what).put("lastRequest", r.lastRequest).put("count", r.count)
                                .put("firstAskedAt", r.firstAskedAt).put("lastAskedAt", r.lastAskedAt)
                        })
                        Log.i(TAG, "FEATURE_REQUESTS ${rows.size}: $json")
                    }
                    P + "NUTRITION_CLEAR" -> {
                        val since = intent.getLongExtra("sinceMillis", 0L).takeIf { it > 0 } ?: error("--el sinceMillis required")
                        val db = AgentDatabase.get(app)
                        val items = db.mealLogDao().deleteItemsCreatedSince(since)
                        val meals = db.mealLogDao().deleteMealsCreatedSince(since)
                        val foods = db.packagedFoodDao().deleteCreatedSince(since)
                        com.agentos.app.nutrition.PendingFoodPortion.clear()
                        Log.i(TAG, "NUTRITION_CLEAR since=$since -> $meals meal(s), $items item(s), $foods scanned food(s)")
                        if (intent.getBooleanExtra("resetBodyProfile", false)) Log.i(TAG, "NUTRITION_CLEAR -> body profile rows removed: ${db.bodyProfileDao().clear()}")
                    }
                    P + "PROPOSE_CARD" -> Log.i(TAG, "PROPOSE_CARD -> id=${WorkoutRecommendation.propose(app)}")
                    P + "PROPOSE_PRECAUTION" -> {
                        val n = HealthPrecautionProposer.proposeFor(app, intent.getStringExtra("name") ?: error("--es name required"), intent.getIntExtra("days", 30))
                        Log.i(TAG, "PROPOSE_PRECAUTION -> $n card(s)")
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "${intent.action} failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun runUtterance(app: Context, text: String) {
        val intent = com.agentos.core.web.BrowserAwareClassifier(com.agentos.core.assistant.OpenAnswerClassifier(RuleBasedIntentClassifier())) { com.agentos.app.camera.SurfaceRequests.isBrowserOpen }.classify(text)
        Log.i(TAG, "RUN \"$text\" -> ${intent.domain}/${intent.action} ${intent.slots}")
        val graph = RuleBasedTaskGraphBuilder().build(intent) ?: run { Log.e(TAG, "planner returned null"); return }
        val execution = TaskGraphExecution(graph, NativeToolRegistry.build(app), RuleBasedSafetyEvaluator(), intent.domain, AgentContextRepository.current())
        var outcome = execution.run()
        while (outcome is ExecutionOutcome.AwaitingConfirmation) {
            Log.i(TAG, "  confirm gate: ${outcome.description} (auto-approved)")
            execution.approveCurrent()
            outcome = execution.run()
        }
        when (outcome) {
            is ExecutionOutcome.Completed -> outcome.results.forEach { Log.i(TAG, "  RESULT: $it") }
            is ExecutionOutcome.Failed -> Log.e(TAG, "  FAILED: ${outcome.reason}")
            else -> Log.e(TAG, "  outcome: $outcome")
        }
    }

    private suspend fun dump(app: Context) {
        val now = System.currentTimeMillis()
        val repo = HealthRepository(app)
        val db = AgentDatabase.get(app)
        Log.i(TAG, "goal=${FitnessProfileStore.goal(app)} (set=${FitnessProfileStore.isGoalSet(app)}) hrm=${FitnessProfileStore.heartRateMonitor(app)}")
        Log.i(TAG, "active session=${WorkoutSession.active(app)} screenEvents=${db.screenEventDao().count()} stepsToday=${repo.stepsToday(now)}")
        repo.workouts(now - 28 * HealthRepository.DAY_MS).forEach { Log.i(TAG, "  workout $it") }
        repo.sleepNights(now).forEach { Log.i(TAG, "  sleep ${java.util.Date(it.startMillis)} -> ${java.util.Date(it.endMillis)} ${"%.2f".format(it.hours)}h ${it.source} interruptions=${it.interruptions}") }
        repo.activePrecautions(now).forEach { Log.i(TAG, "  precaution $it") }
        val plan = repo.recommend(now)
        Log.i(TAG, "readiness=${plan.readiness.score} ${plan.readiness.level} acwr=${plan.readiness.acuteChronicRatio}")
        Log.i(TAG, "PLAN: ${WorkoutRecommender.describe(plan)}")
    }

    /** Three weeks of plausible history ending two days ago. Sleep is logged through the real
     *  path instead: RUN_UTTERANCE --es text "I slept 5 hours". */
    private suspend fun seed(app: Context) {
        val db = AgentDatabase.get(app)
        val now = System.currentTimeMillis()
        val day = HealthRepository.DAY_MS
        val plan = listOf(
            20 to Triple(WorkoutType.RUN, Intensity.MODERATE, 30), 18 to Triple(WorkoutType.STRENGTH, Intensity.MODERATE, 35),
            16 to Triple(WorkoutType.RUN, Intensity.MODERATE, 30), 13 to Triple(WorkoutType.RUN, Intensity.HARD, 25),
            11 to Triple(WorkoutType.STRENGTH, Intensity.MODERATE, 35), 9 to Triple(WorkoutType.WALK, Intensity.EASY, 40),
            6 to Triple(WorkoutType.RUN, Intensity.MODERATE, 35), 4 to Triple(WorkoutType.STRENGTH, Intensity.MODERATE, 40),
            2 to Triple(WorkoutType.RUN, Intensity.MODERATE, 30),
        )
        for ((daysAgo, spec) in plan) {
            val (type, intensity, minutes) = spec
            val end = now - daysAgo * day
            db.workoutDao().insert(
                WorkoutEntity("$DEMO_PREFIX$daysAgo", type.name, intensity.name, end - minutes * 60_000L, end, null, null, null, null,
                    WorkoutSource.MANUAL.name, false, now),
            )
        }
        Log.i(TAG, "SEED_DEMO -> ${plan.size} demo workouts")
    }

    /** The production reader ([com.agentos.app.nutrition.LabelReader]) on a saved photo.
     *  --ei detLimit / --ef detThresh run raw OCR at other detector settings instead (experiments). */
    private suspend fun scanLabelFile(app: Context, path: String, detLimit: Int, detThresh: Float) {
        val bitmap = com.agentos.app.nutrition.UprightBitmap.decode(java.io.File(path).readBytes()) ?: error("can't decode $path")
        Log.i(TAG, "SCAN_LABEL_FILE $path ${bitmap.width}x${bitmap.height}")
        if (detLimit > 0 || detThresh > 0f) {
            val engine = com.agentos.app.native.executors.PaddleOcrEngine(
                app, orientedBoxes = true,
                detLimitSide = detLimit.takeIf { it > 0 } ?: 960,
                detThresh = detThresh.takeIf { it > 0f } ?: 0.3f,
            )
            val t0 = System.currentTimeMillis()
            val lines = engine.recognizeLines(bitmap)
            val tokens = lines.mapNotNull { l -> l.box?.let { com.agentos.core.nutrition.OcrToken(l.text, it.left, it.top, it.right, it.bottom, l.confidence) } }
            Log.i(TAG, "  ocr ${System.currentTimeMillis() - t0} ms detLimit=$detLimit detThresh=$detThresh boxes=${tokens.size}")
            tokens.forEach { Log.i(TAG, "  box ${it.left},${it.top},${it.right},${it.bottom} conf=${"%.3f".format(java.util.Locale.ROOT, it.confidence)} text=${it.text}") }
            logParse(com.agentos.core.nutrition.NutritionLabelParser.parse(tokens))
            return
        }
        val r = com.agentos.app.nutrition.LabelReader(app).read(bitmap)
        r.tokens.forEach { Log.i(TAG, "  box ${it.left},${it.top},${it.right},${it.bottom} conf=${"%.3f".format(java.util.Locale.ROOT, it.confidence)} text=${it.text}") }
        Log.i(TAG, "  boxes=${r.tokens.size} ocr=${r.ocrMs} ms")
        logParse(r.parse)
    }

    private fun logParse(r: com.agentos.core.nutrition.LabelParseResult) = when (r) {
        is com.agentos.core.nutrition.LabelParseResult.Parsed -> Log.i(TAG, "  PARSED per100=${r.label.per100} basis=${r.label.basis} serving=${r.label.servingSize} net=${r.label.netQuantity} warnings=${r.label.warnings}")
        is com.agentos.core.nutrition.LabelParseResult.Unreadable -> Log.i(TAG, "  UNREADABLE ${r.reason} partial=${r.partial}")
    }

    private suspend fun nutritionDump(app: Context) {
        val repo = com.agentos.app.nutrition.NutritionRepository(app)
        Log.i(TAG, "profile=${repo.profile()} goal=${FitnessProfileStore.goal(app)}")
        val t = repo.target()
        Log.i(TAG, "target=${t?.targetKcal} (${t?.breakdown()}; ${t?.adjustmentNote}) protein=${t?.proteinTargetG}")
        repo.mealsToday().forEach { m -> m.items.forEach { Log.i(TAG, "  meal ${java.util.Date(m.meal.eatenAt)} ${m.meal.mealType} ${it.name} ${it.amount}${it.unit} ${it.nutrients.toCore().headline()} check=${it.needsCheck}") } }
        val (eaten, n) = repo.eatenToday()
        Log.i(TAG, "eaten today: ${eaten.headline()} in $n meal(s)")
    }

    private var qwen: com.agentos.app.ai.Qwen2VlIntentClassifier? = null
    private fun qwenClassifier(app: Context) = qwen ?: com.agentos.app.ai.Qwen2VlIntentClassifier(app).also { qwen = it }
}
