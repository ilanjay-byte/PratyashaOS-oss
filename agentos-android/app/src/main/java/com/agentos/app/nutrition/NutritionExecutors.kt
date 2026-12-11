package com.agentos.app.nutrition

import android.Manifest
import android.content.Context
import android.util.Log
import com.agentos.app.native.ToolExecutor
import com.agentos.app.native.executeGuarded
import com.agentos.app.native.executors.CameraXStillCapture
import com.agentos.app.native.executors.PendingCameraCapture
import com.agentos.app.photos.PhotoStore
import com.agentos.core.model.AgentContext
import com.agentos.core.model.ParamValue
import com.agentos.core.model.ToolNames
import com.agentos.core.model.ToolResult
import com.agentos.core.model.asParam
import com.agentos.core.health.FitnessGoal
import com.agentos.core.nutrition.BodyProfile
import com.agentos.core.nutrition.ManualLabel
import com.agentos.core.nutrition.PortionAdvisor
import com.agentos.core.nutrition.FoodDb
import com.agentos.core.nutrition.EatenMeal
import com.agentos.core.nutrition.EatenItem
import com.agentos.core.nutrition.MealParser
import com.agentos.core.nutrition.MealDrafter
import com.agentos.core.nutrition.HouseholdMeasures
import com.agentos.core.nutrition.FoodPortion
import com.agentos.core.nutrition.LabelBasis
import com.agentos.core.nutrition.FoodSourceResolver
import com.agentos.core.nutrition.FoodResolution
import com.agentos.core.nutrition.Nutrients
import com.agentos.core.nutrition.NutritionLabel
import com.agentos.core.nutrition.NutritionSummary
import com.agentos.core.nutrition.Portion
import java.text.SimpleDateFormat
import java.time.Year
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * AGENTOS_NUTRITION_PLAN.md Phase 0/1 — the nutrition tools' Layer 2 executors. Every number comes
 * from com.agentos.core.nutrition or a printed label; nothing here is model-generated. Each returns
 * a ready-to-show "summary", like the health tools.
 */

private const val TAG = "Nutrition"

private fun Map<String, ParamValue>.str(key: String): String? = when (val v = this[key]) {
    is ParamValue.StringValue -> v.value
    is ParamValue.DoubleValue -> v.value.toString()
    is ParamValue.IntValue -> v.value.toString()
    else -> null
}

/** Fixed, code-owned disclaimer on anything that states a calorie target. */
object NutritionText {
    const val DISCLAIMER = "General guidance from your own profile and activity, not medical advice — " +
        "check with a doctor or dietitian about your individual needs."

    const val PROFILE_EXAMPLE = "\"I'm 34, male, 175 cm and 72 kg\""

    fun askProfile(missing: List<String>): String =
        "To set a daily calorie target I need your ${joinWords(missing)} — say something like $PROFILE_EXAMPLE, or fill in Your profile (tap the greeting on the home screen)."

    fun joinWords(words: List<String>): String = when (words.size) {
        0 -> ""
        1 -> words[0]
        else -> words.dropLast(1).joinToString(", ") + " and " + words.last()
    }

    fun profileLine(p: BodyProfile, year: Int): String = buildList {
        p.weightKg?.let { add("${Nutrients.fmt(it)} kg") }
        p.heightCm?.let { add("${it.roundToInt()} cm") }
        p.ageIn(year)?.let { add("$it years") }
        p.sex?.let { add(it.name.lowercase()) }
    }.joinToString(", ")

    /** "sugar 25 g (24 g added) · sat fat 9.8 g · sodium 358 mg" — the secondary rows, when read. */
    fun detailLine(n: Nutrients): String = buildList {
        n.sugarG?.let { s -> add("sugar ${Nutrients.fmt(s)} g" + (n.addedSugarG?.let { " (${Nutrients.fmt(it)} g added)" } ?: "")) }
        n.satFatG?.let { add("sat fat ${Nutrients.fmt(it)} g") }
        n.transFatG?.takeIf { it > 0 }?.let { add("trans fat ${Nutrients.fmt(it)} g") }
        n.fibreG?.let { add("fibre ${Nutrients.fmt(it)} g") }
        n.sodiumMg?.let { add("sodium ${it.roundToInt()} mg") }
    }.joinToString(" · ")
}

/**
 * "I'm 34, male, 175 cm and 72 kg" (param "text", parsed), or the Your profile screen's fields
 * (params "name", "weightKg", "heightCm", "age", "sex", "goal" — each optional; blank clears the
 * name only). One save path for voice and screen. Body details go to the health store, the goal to
 * FitnessProfileStore, the name to UserProfileStore.
 */
class SetBodyProfileExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.SET_BODY_PROFILE, appContext) {
            val year = Year.now().value
            val text = parameters.str("text").orEmpty()
            fun d(k: String) = parameters.str(k)?.trim()?.replace(',', '.')?.toDoubleOrNull()
            val fromFields = BodyProfile(
                weightKg = d("weightKg")?.takeIf { it in BodyProfile.WEIGHT_RANGE },
                heightCm = d("heightCm")?.takeIf { it in BodyProfile.HEIGHT_RANGE },
                birthYear = d("age")?.toInt()?.takeIf { it in BodyProfile.AGE_RANGE }?.let { year - it },
                sex = parameters.str("sex")?.let { s -> com.agentos.core.nutrition.Sex.entries.firstOrNull { it.name.equals(s, true) } },
            )
            val update = BodyProfile.parse(text, year).mergedWith(fromFields)
            // "my name is Ilan" by voice, or the screen's name field.
            val spokenName = Regex("""(?i)\bmy\s+name\s+is\s+([A-Za-z][A-Za-z.' -]{0,38}?)(?:[,.!]|\s+and\b|$)""").find(text)?.groupValues?.get(1)?.trim()
            val name = parameters.str("name") ?: spokenName
            val goal = parameters.str("goal")?.let { g -> FitnessGoal.entries.firstOrNull { it.name.equals(g, true) } ?: FitnessGoal.parse(g) }
            if (update == BodyProfile() && name == null && goal == null) {
                return@executeGuarded mapOf(
                    "summary" to "I didn't catch a name, weight, height, age or sex there — try ${NutritionText.PROFILE_EXAMPLE}.".asParam(),
                    "saved" to false.asParam(),
                )
            }
            // Out-of-range numbers typed on the screen are refused, not silently dropped.
            val rejected = buildList {
                if (d("weightKg") != null && fromFields.weightKg == null) add("weight (25–250 kg)")
                if (d("heightCm") != null && fromFields.heightCm == null) add("height (120–230 cm)")
                if (d("age") != null && fromFields.birthYear == null) add("age (13–100)")
            }
            val repo = NutritionRepository(appContext)
            val merged = repo.profile().mergedWith(update)
            if (update != BodyProfile()) repo.saveProfile(merged)
            name?.let { com.agentos.app.profile.UserProfileStore.setName(appContext, it) }
            goal?.let { com.agentos.app.health.FitnessProfileStore.setGoal(appContext, it) }
            val summary = buildString {
                val parts = buildList {
                    name?.takeIf { it.isNotBlank() }?.let { add(it.trim()) }
                    NutritionText.profileLine(merged, year).takeIf { it.isNotBlank() && update != BodyProfile() }?.let { add(it) }
                    goal?.let { add("goal: ${it.label}") }
                }
                append(if (parts.isEmpty()) "Saved." else "Saved: ${parts.joinToString(", ")}.")
                if (rejected.isNotEmpty()) append(" Not saved — out of range: ${rejected.joinToString(", ")}.")
                if (merged.complete) {
                    repo.target()?.let { t ->
                        append(" Today's target is %,d kcal (%s".format(t.targetKcal.roundToInt(), t.breakdown()))
                        t.adjustmentNote?.let { append("; $it") }
                        append(") and ${t.proteinTargetG.roundToInt()} g protein. ")
                        append(NutritionText.DISCLAIMER)
                    }
                } else {
                    append(" Still need your ${NutritionText.joinWords(merged.missing())} for a daily target.")
                }
            }
            mapOf("summary" to summary.asParam(), "saved" to true.asParam(), "complete" to merged.complete.asParam())
        }
}

class NutritionTodayExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.NUTRITION_TODAY, appContext) {
            val repo = NutritionRepository(appContext)
            val (eaten, meals) = repo.eatenToday()
            val target = repo.target()
            val summary = if (target != null) {
                NutritionSummary.today(target, eaten, meals) + " " + NutritionText.DISCLAIMER
            } else {
                val had = if (meals == 0) "Nothing logged yet today." else "Today so far: ${eaten.headline()} across $meals meal${if (meals == 1) "" else "s"}."
                "$had ${NutritionText.askProfile(repo.profile().missing())}"
            }
            buildMap {
                put("summary", summary.asParam())
                put("mealCount", meals.asParam())
                put("kcalEaten", (eaten.kcal ?: 0.0).asParam())
                target?.let { put("kcalTarget", it.targetKcal.asParam()) }
            }
        }
}

/**
 * Phase 1/2: the packaged-food path. Shutter tap (CameraViewfinderScreen) → [LabelReader] (label
 * OCR + barcode, both on the phone) → [FoodSourceResolver]: the label's values when it was read;
 * otherwise the product found by barcode (this phone's saved foods first, then Open Food Facts);
 * otherwise the manual-entry card ([PendingManualLabel]). A usable reading becomes a saved
 * packaged_food row and the "how much did you have?" card ([PendingFoodPortion]). Nothing is
 * logged as eaten here; that's log_meal, after the user says how much. Never a guessed value.
 */
class ScanFoodExecutor(private val appContext: Context) : ToolExecutor {
    private val camera = CameraXStillCapture(appContext)
    private val reader = LabelReader(appContext)
    private val openFoodFacts = OpenFoodFactsConnector(appContext)

    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.SCAN_FOOD, appContext, listOf(Manifest.permission.CAMERA)) {
            val jpeg = PendingCameraCapture.take() ?: camera.captureJpeg()
            val bitmap = UprightBitmap.decode(jpeg) ?: error("failed to decode captured image")
            val read = withContext(Dispatchers.Default) { reader.read(bitmap) }
            val photo = PhotoStore.save(appContext, jpeg, read.tokens.joinToString("\n") { it.text })
            val repo = NutritionRepository(appContext)
            val barcode = read.barcode?.digits
            // The phone's own saved foods first (offline, and the user's typed values win), then
            // Open Food Facts — only the barcode is sent.
            val product = barcode?.let { repo.savedProduct(it) ?: openFoodFacts.lookup(it) }
            Log.i(TAG, "scan_food: ocr ${read.ocrMs} ms, barcode ${barcode ?: "none"} (${read.barcodeMs} ms), product ${product?.source}")
            PendingManualLabel.clear()
            PendingFoodPortion.clear()

            when (val r = FoodSourceResolver.resolve(read.parse, barcode, product)) {
                is FoodResolution.NeedsManualEntry -> {
                    Log.i(TAG, "scan_food needs manual entry: ${r.reason}")
                    PendingManualLabel.set(PendingManualLabel.Pending(r.reason, r.barcode, r.partial, photo.filePath))
                    mapOf(
                        "summary" to ("${r.reason}, so nothing was logged. You can type the values from the pack below, or try " +
                            "again with the nutrition information filling the frame, in focus and without glare" +
                            (if (r.barcode == null) " — or photograph the barcode" else "") + ".").asParam(),
                        "read" to false.asParam(),
                    )
                }
                is FoodResolution.FromLabel -> {
                    val name = parameters.str("name")?.takeIf { it.isNotBlank() } ?: r.name ?: NutritionRepository.DEFAULT_FOOD_NAME
                    val food = repo.saveLabel(r.label, name, photo.filePath, NutritionRepository.SOURCE_LABEL, r.barcode)
                    Log.i(TAG, "scan_food label id=${food.id} per100=${r.label.per100} serving=${r.label.servingSize} net=${r.label.netQuantity} warnings=${r.label.warnings}")
                    val note = "Read from the label" + (r.barcode?.let { b -> r.name?.let { " · barcode $b: $it" } ?: " · barcode $b" } ?: "")
                    offerPortions(food.id, name, r.label, note)
                    mapOf("summary" to describe(name, r.label, "Read the label").asParam(), "read" to true.asParam(), "foodId" to food.id.asParam())
                }
                is FoodResolution.FromProduct -> {
                    val p = r.product
                    val name = p.displayName ?: NutritionRepository.DEFAULT_FOOD_NAME
                    // Already on the phone: reuse that row. A fresh Open Food Facts result is saved
                    // so the next scan of this barcode works offline.
                    val foodId = p.savedId ?: repo.saveLabel(r.label, name, photo.filePath, NutritionRepository.SOURCE_OPEN_FOOD_FACTS, p.barcode).id
                    Log.i(TAG, "scan_food product id=$foodId source=${p.source} saved=${p.savedId != null} per100=${r.label.per100} warnings=${r.label.warnings}")
                    val how = when {
                        p.savedId != null -> "Couldn't read the label, so used what this phone saved for barcode ${p.barcode}"
                        else -> "Couldn't read the label, so looked up barcode ${p.barcode} on Open Food Facts"
                    }
                    offerPortions(foodId, name, r.label, "Matched by barcode ${p.barcode}: $name")
                    mapOf("summary" to describe(name, r.label, how).asParam(), "read" to true.asParam(), "foodId" to foodId.asParam())
                }
            }
        }

    private fun offerPortions(foodId: String, name: String, label: NutritionLabel, sourceNote: String) = PendingFoodPortion.set(
        PendingFoodPortion.Pending(
            foodId = foodId, name = name, unit = label.unit, servingSize = label.servingSize, netQuantity = label.netQuantity,
            per100Headline = label.per100.headline(), warnings = label.warnings, sourceNote = sourceNote,
        ),
    )
}

/** The scan result text: what was found, per 100 g/ml, pack sizes, anything to check, and the next step. */
internal fun describe(name: String, label: NutritionLabel, how: String): String = buildString {
    append("$how — ")
    if (name != NutritionRepository.DEFAULT_FOOD_NAME) append("$name, ")
    append("per 100 ${label.unit}: ${label.per100.headline()}")
    NutritionText.detailLine(label.per100).takeIf { it.isNotBlank() }?.let { append("; $it") }
    append(".")
    val sizes = buildList {
        label.netQuantity?.let { add("pack ${Nutrients.fmt(it)} ${label.unit}") }
        label.servingSize?.let { add("serving ${Nutrients.fmt(it)} ${label.unit}") }
    }
    if (sizes.isNotEmpty()) append(" ${sizes.joinToString(", ").replaceFirstChar { it.uppercase() }}.")
    if (label.warnings.isNotEmpty()) append(" Check: ${label.warnings.joinToString("; ")}.")
    append(" How much did you have? Tap below or say \"I ate half the pack\".")
}

/**
 * The manual-entry card's Save (Phase 2): values the user typed from the pack, per 100 g/ml.
 * Checked by [ManualLabel] (impossible numbers refused with the reason); saved as a MANUAL
 * packaged_food under the scan's barcode, so the same product is recognised offline next time;
 * then the usual portion card. Params: kcal (required), protein, carbs, fat, sugar, sodium (mg),
 * netQuantity, servingSize, unit ("g"/"ml"), name, barcode.
 */
class EnterFoodLabelExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.ENTER_FOOD_LABEL, appContext) {
            fun d(key: String) = parameters.str(key)?.trim()?.replace(',', '.')?.toDoubleOrNull()
            val basis = if (parameters.str("unit") == "ml") LabelBasis.PER_100ML else LabelBasis.PER_100G
            val per100 = Nutrients(kcal = d("kcal"), proteinG = d("protein"), carbsG = d("carbs"), sugarG = d("sugar"), fatG = d("fat"), sodiumMg = d("sodium"))
            when (val r = ManualLabel.build(per100, basis, d("netQuantity"), d("servingSize"))) {
                is ManualLabel.Result.Rejected -> mapOf("summary" to "${r.reason} — nothing saved. Fix it on the card and save again.".asParam(), "saved" to false.asParam())
                is ManualLabel.Result.Ok -> {
                    val barcode = parameters.str("barcode")?.takeIf { it.isNotBlank() }
                    val name = parameters.str("name")?.trim()?.takeIf { it.isNotBlank() } ?: NutritionRepository.DEFAULT_FOOD_NAME
                    val photo = PendingManualLabel.pending.value?.photoPath
                    val food = NutritionRepository(appContext).saveLabel(r.label, name, photo, NutritionRepository.SOURCE_MANUAL, barcode)
                    PendingManualLabel.clear()
                    PendingFoodPortion.set(
                        PendingFoodPortion.Pending(
                            foodId = food.id, name = name, unit = r.label.unit, servingSize = r.label.servingSize, netQuantity = r.label.netQuantity,
                            per100Headline = r.label.per100.headline(), warnings = r.label.warnings,
                            sourceNote = "Typed by you" + (barcode?.let { " · saved for barcode $it" } ?: ""),
                        ),
                    )
                    val saved = if (barcode != null) " Saved for barcode $barcode, so it's recognised next time." else ""
                    mapOf("summary" to describe(name, r.label, "Saved what you typed$saved").asParam(), "saved" to true.asParam(), "foodId" to food.id.asParam())
                }
            }
        }
}

/**
 * Logs an amount of a scanned food. Params: "foodId" (from the card; voice falls back to the food
 * scanned in the last 6 h), and "amount" (g/ml) or "portion" ("whole", "half", "2 servings",
 * "40 g"). A portion the label can't resolve (no serving size printed) asks for grams instead.
 */
class LogMealExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.LOG_MEAL, appContext) {
            val repo = NutritionRepository(appContext)
            val food = parameters.str("foodId")?.let { repo.food(it) } ?: repo.recentFood()
                ?: return@executeGuarded notLogged("I don't have a recent label to log against — say \"scan this food label\" first.")
            val portion = parameters.str("amount")?.toDoubleOrNull()?.let { Portion.Amount(it) }
                ?: parameters.str("portion")?.let(Portion::parse)
                ?: return@executeGuarded notLogged("How much did you have? Say grams, servings, or \"half the pack\".")
            val amount = portion.resolve(food.servingSize, food.netQuantity)
                ?: return@executeGuarded notLogged(
                    if (portion is Portion.Servings) "The label didn't show a serving size — tell me the grams instead, e.g. \"I ate 40 g\"."
                    else "I couldn't read the pack size — tell me the grams instead, e.g. \"I ate 40 g\".",
                )
            if (amount <= 0 || amount > MAX_AMOUNT) return@executeGuarded notLogged("${Nutrients.fmt(amount)} ${food.unit} doesn't look right — tell me the grams again.")

            val (meal, nutrients) = repo.logPackaged(food, amount)
            PendingFoodPortion.clearIf(food.id)
            val (eaten, _) = repo.eatenToday()
            val target = repo.target()
            val summary = buildString {
                append("Logged ${portion.describe(amount, food.unit)} of ${food.name.replaceFirstChar { it.lowercase() }}: ${nutrients.headline()}")
                NutritionText.detailLine(nutrients).takeIf { it.isNotBlank() }?.let { append("; $it") }
                append(".")
                if (food.warnings.isNotBlank()) append(" Marked to check — the label had a possible misread.")
                if (target != null) {
                    append(" Today: %,d of %,d kcal, ${(eaten.proteinG ?: 0.0).roundToInt()} of ${target.proteinTargetG.roundToInt()} g protein.".format(
                        (eaten.kcal ?: 0.0).roundToInt(), target.targetKcal.roundToInt(),
                    ))
                } else {
                    append(" ${NutritionText.askProfile(repo.profile().missing())}")
                }
                // Phase 5: portion suggestions from confirmed medicines and today's activity.
                repo.advice(meal.id).render(limit = ADVICE_LINES).takeIf { it.isNotBlank() }?.let { append(" ").append(it) }
            }
            mapOf(
                "summary" to summary.asParam(), "logged" to true.asParam(), "mealId" to meal.id.asParam(),
                "amount" to amount.asParam(), "kcal" to (nutrients.kcal ?: 0.0).asParam(),
            )
        }

    private fun notLogged(message: String): Map<String, ParamValue> = mapOf("summary" to message.asParam(), "logged" to false.asParam())

    private companion object {
        const val MAX_AMOUNT = 5_000.0
    }
}

class DeleteMealExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.DELETE_MEAL, appContext) {
            val repo = NutritionRepository(appContext)
            val latest = repo.latestMeal() ?: return@executeGuarded mapOf("summary" to "There's no logged meal to delete.".asParam(), "deleted" to false.asParam())
            repo.deleteMeal(latest.meal.id)
            val what = latest.items.joinToString(", ") { it.name.replaceFirstChar { c -> c.lowercase() } }.ifBlank { "meal" }
            val kcal = latest.items.sumOf { it.nutrients.kcal ?: 0.0 }.roundToInt()
            val at = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(latest.meal.eatenAt))
            mapOf("summary" to "Deleted the $what logged at $at ($kcal kcal).".asParam(), "deleted" to true.asParam())
        }
}

/**
 * Phase 3: a spoken meal → foods matched in the on-device database (aliases first, then USDA
 * names; never a guess) → amounts from the user's own words and each food's USDA portion weights
 * → the draft card ([PendingMealDraft]). Logs nothing: the card's "Log meal" does, after the user
 * has checked the matches and filled any missing amount. Param "text": the whole sentence.
 */
class LogFoodItemsExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.LOG_FOOD_ITEMS, appContext) {
            val text = parameters.str("text").orEmpty()
            val db = FoodDbAsset.get(appContext)
            val spoken = MealParser.parse(text)
            val draft = MealDrafter.draft(db, spoken)
            Log.i(TAG, "log_food_items \"$text\" -> ${draft.items.map { "${it.said}=${it.food?.id}@${it.grams}" }} meal=${draft.mealType}")
            if (draft.items.isEmpty() || draft.items.none { it.food != null || it.options.isNotEmpty() }) {
                return@executeGuarded mapOf(
                    "summary" to "I couldn't match any food in \"$text\". Try naming each dish with an amount, like \"2 rotis and a katori of dal\".".asParam(),
                    "found" to false.asParam(),
                )
            }
            val rows = draft.items.map { item ->
                val food = item.food
                PendingMealDraft.Row(
                    said = item.said, foodId = food?.id, name = item.displayName, per100 = food?.per100, grams = item.grams,
                    note = item.amountNote,
                    choices = if (food != null && item.grams == null) amountChoices(db.portionsOf(food.id)) else emptyList(),
                    options = item.options.map { o ->
                        PendingMealDraft.Option(o.label, o.food.id, o.food.per100, o.grams, if (o.grams == null) amountChoices(db.portionsOf(o.food.id)) else emptyList())
                    },
                )
            }
            // A meal photo taken just before ("take a photo of my lunch") belongs to this meal.
            val photo = PendingMealPhoto.current()
            val mealType = draft.mealType ?: photo?.mealType
            PendingMealDraft.set(PendingMealDraft.Draft(System.currentTimeMillis(), rows, mealType, photo?.path))
            val summary = buildString {
                append("Here's what I found")
                mealType?.let { append(" for $it") }
                if (photo != null) append(" (with your photo)")
                append(": ")
                append(
                    rows.joinToString("; ") { r ->
                        when {
                            r.options.isNotEmpty() -> "${r.name} — black or with milk?"
                            r.foodId == null -> "\"${r.said}\" — not found, left out"
                            r.grams == null -> "${r.name} — how much?"
                            else -> "${r.name}, ${r.note}, ${(r.per100!!.scaled(r.grams / 100.0).kcal ?: 0.0).roundToInt()} kcal"
                        }
                    },
                )
                append(". Check it and tap Log meal.")
            }
            mapOf("summary" to summary.asParam(), "found" to true.asParam(), "complete" to draft.complete.asParam())
        }

    /** Amounts this food can be measured in, for a row the user didn't give one for. */
    private fun amountChoices(portions: List<FoodPortion>): List<Pair<String, Double>> = buildList {
        HouseholdMeasures.piece(null, portions)?.let { g -> add("1 piece · ${Nutrients.fmt(g)} g" to g); add("2 pieces · ${Nutrients.fmt(2 * g)} g" to 2 * g) }
        HouseholdMeasures.grams(1.0, "katori", null, portions)?.let { add("1 katori · ${Nutrients.fmt(it)} g" to it) }
        HouseholdMeasures.grams(1.0, "cup", null, portions)?.let { add("1 cup · ${Nutrients.fmt(it)} g" to it) }
        HouseholdMeasures.grams(2.0, "katori", null, portions)?.let { add("2 katoris · ${Nutrients.fmt(it)} g" to it) }
    }.distinctBy { it.second }.take(4)
}

/**
 * Phase 3: the draft card's "Log meal". Params: "items" = "foodId@grams|foodId@grams…" (what the
 * card shows after the user's edits), optional "names" (same order) and "mealType". Each food is looked up again in the
 * database, so the card can't log values that aren't there.
 */
class ConfirmMealExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.CONFIRM_MEAL, appContext) {
            val db = FoodDbAsset.get(appContext)
            // "names" (optional) lines up with "items": the everyday names the card showed ("Roti").
            val names = parameters.str("names")?.split('|').orEmpty()
            val items = parameters.str("items").orEmpty().split('|').mapIndexedNotNull { i, part ->
                val id = part.substringBeforeLast('@')
                val grams = part.substringAfterLast('@').toDoubleOrNull()?.takeIf { it > 0 && it <= 5_000 } ?: return@mapIndexedNotNull null
                val food = db.food(id) ?: return@mapIndexedNotNull null
                val name = names.getOrNull(i)?.trim()?.takeIf { it.isNotEmpty() && it.length <= 60 } ?: food.label
                NutritionRepository.LoggedItem(food.id, name, grams, food.per100.scaled(grams / 100.0))
            }
            if (items.isEmpty()) return@executeGuarded mapOf("summary" to "Nothing to log — every item needs an amount.".asParam(), "logged" to false.asParam())
            val repo = NutritionRepository(appContext)
            val photoPath = parameters.str("photoPath")?.takeIf { it.isNotBlank() && java.io.File(it).exists() }
            val meal = repo.logItems(items, parameters.str("mealType"), photoPath = photoPath)
            PendingMealDraft.clear()
            if (photoPath != null && PendingMealPhoto.pending.value?.path == photoPath) PendingMealPhoto.clear()
            val total = items.fold(Nutrients()) { a, b -> a + b.nutrients }
            val (eaten, _) = repo.eatenToday()
            val target = repo.target()
            val summary = buildString {
                append("Logged ${meal.mealType.lowercase()}: ")
                append(items.joinToString(", ") { "${it.name.replaceFirstChar { c -> c.lowercase() }} ${Nutrients.fmt(it.grams)} g" })
                append(" — ${total.headline()}.")
                if (photoPath != null) append(" Photo saved with it.")
                if (target != null) {
                    append(" Today: %,d of %,d kcal, ${(eaten.proteinG ?: 0.0).roundToInt()} of ${target.proteinTargetG.roundToInt()} g protein.".format(
                        (eaten.kcal ?: 0.0).roundToInt(), target.targetKcal.roundToInt(),
                    ))
                } else {
                    append(" ${NutritionText.askProfile(repo.profile().missing())}")
                }
                // Phase 5: portion suggestions from confirmed medicines and today's activity.
                repo.advice(meal.id).render(limit = ADVICE_LINES).takeIf { it.isNotBlank() }?.let { append(" ").append(it) }
            }
            mapOf("summary" to summary.asParam(), "logged" to true.asParam(), "mealId" to meal.id.asParam(), "kcal" to (total.kcal ?: 0.0).asParam())
        }
}

/**
 * Phase 4: the meal's photo. Shutter tap (CameraViewfinderScreen) → saved to the phone's gallery
 * (PhotoStore, as every capture is) → [PendingMealPhoto], so the meal the user describes next is
 * logged with it. The photo is only a record: on 6 real F34 meal photos the on-device vision model
 * named ~4 of ~15 items, invented dishes ("curd" for a cup of tea) and took ~1 min a photo, so
 * dishes come from the user's words (AGENTOS_NUTRITION_PLAN.md Phase 4). Optional "mealType".
 */
class CaptureMealPhotoExecutor(private val appContext: Context) : ToolExecutor {
    private val camera = CameraXStillCapture(appContext)

    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.CAPTURE_MEAL_PHOTO, appContext, listOf(Manifest.permission.CAMERA)) {
            val jpeg = PendingCameraCapture.take() ?: camera.captureJpeg()
            val photo = PhotoStore.save(appContext, jpeg, "")
            val mealType = parameters.str("mealType")?.takeIf { it.isNotBlank() }
            PendingMealPhoto.set(PendingMealPhoto.Photo(photo.filePath, System.currentTimeMillis(), mealType))
            Log.i(TAG, "capture_meal_photo -> ${photo.filePath} meal=$mealType")
            val what = mealType ?: "meal"
            mapOf(
                "summary" to ("Got the photo of your $what. What's on the plate? Say it like \"2 rotis, a katori of dal and rice\" " +
                    "and I'll log it with the photo.").asParam(),
                "photoPath" to photo.filePath.asParam(),
            )
        }
}

/** At most this many suggestions after logging a meal; the full list is one "portion advice" away. */
internal const val ADVICE_LINES = 3

/**
 * Phase 5: "what should I eat for dinner?", "how should I change my portions?" — today so far
 * against the energy target, plus what each confirmed medicine means for the rest of the day.
 */
class PortionAdviceExecutor(private val appContext: Context) : ToolExecutor {
    override suspend fun execute(parameters: Map<String, ParamValue>, context: AgentContext): ToolResult =
        executeGuarded(ToolNames.PORTION_ADVICE, appContext) {
            val repo = NutritionRepository(appContext)
            if (parameters.str("question") == "dessert") return@executeGuarded dessert(repo, parameters.str("includeDraft") == "true")
            val advice = repo.advice(null)
            val (eaten, meals) = repo.eatenToday()
            val summary = buildString {
                append(if (meals == 0) "Nothing logged yet today." else "Today so far: ${eaten.headline()} across $meals meal${if (meals == 1) "" else "s"}.")
                val text = advice.render()
                if (text.isNotBlank()) append(" ").append(text)
                if (repo.target() == null) append(" ${NutritionText.askProfile(repo.profile().missing())}")
                if (repo.foodPrecautions().isEmpty()) append(" (No confirmed medicines, so nothing medicine-specific — approve a medicine's card after scanning a prescription to add it.)")
            }
            mapOf("summary" to summary.asParam(), "lines" to advice.lines.size.asParam(), "medicine" to advice.mentionsMedicine.asParam())
        }

    /**
     * Phase 6: "can I have dessert?" — today so far, plus (when [includeDraft]) the meal on the card
     * the user just described, with any item still missing an amount named as not counted.
     */
    private suspend fun dessert(repo: NutritionRepository, includeDraft: Boolean): Map<String, ParamValue> {
        val now = System.currentTimeMillis()
        val db = FoodDbAsset.get(appContext)
        val draft = if (includeDraft) PendingMealDraft.pending.value else null
        val counted = draft?.rows?.filter { it.foodId != null && it.grams != null && it.per100 != null }.orEmpty()
        val planned = counted.takeIf { it.isNotEmpty() }?.let { rows ->
            EatenMeal(draft?.mealType ?: "MEAL", now, rows.map { EatenItem(it.name ?: it.said, it.grams!!, it.per100!!.scaled(it.grams / 100.0)) })
        }
        val uncounted = draft?.rows?.filter { it.grams == null && (it.foodId != null || it.options.isNotEmpty()) }?.map { (it.name ?: it.said).lowercase() }.orEmpty()
        val (today, _) = repo.mealsForAdvice(now)
        val result = PortionAdvisor.dessert(today, planned, uncounted, repo.foodPrecautions(now), repo.target(now), treats(db))
        val summary = buildString {
            append(result.render())
            if (repo.target(now) == null && repo.foodPrecautions(now).isEmpty()) append(" ${NutritionText.askProfile(repo.profile().missing())}")
        }
        return mapOf("summary" to summary.asParam(), "lines" to result.lines.size.asParam(), "medicine" to result.mentionsMedicine.asParam())
    }

    /** Real portions from the food database: a kaju katli piece, a barfi piece, a medium apple. */
    private fun treats(db: FoodDb): List<PortionAdvisor.Treat> = listOfNotNull(
        treat(db, "recipe:kaju_katli", "1 piece of kaju katli"),
        treat(db, "recipe:barfi", "1 piece of barfi"),
        treat(db, "fndds:2709215", "an apple", fruit = true),
    )

    private fun treat(db: FoodDb, id: String, label: String, fruit: Boolean = false): PortionAdvisor.Treat? {
        val food = db.food(id) ?: return null
        val grams = HouseholdMeasures.piece(null, db.portionsOf(id)) ?: return null
        val n = food.per100.scaled(grams / 100.0)
        return PortionAdvisor.Treat(label, n.kcal ?: return null, n.sugarG, fruit)
    }
}

