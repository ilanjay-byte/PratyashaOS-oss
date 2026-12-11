# AgentOS — Nutrition & Portion Advice (extension of Health & Fitness)

**Status (2026-11-19):** Phase 0 + Phase 1 done and verified on the F34 (branch
`nutrition-phase-0-1`). `:core:test`, `:app:testDebugUnitTest` and `:app:assembleDebug` all pass.

### What Phase 0 + 1 built
- `core/nutrition`: `Nutrients` (with the energy cross-check), `BodyProfile` (sentence parsing:
  kg/lb, cm/ft-in, age/birth year, sex), `EnergyModel` + `NutritionSummary`, `Portion`
  ("whole", "half", "2 servings", "40 g"), and `NutritionLabelParser` (below).
- Room v11→v12 (`MIGRATION_11_12`, SQL copied from `12.json`; `NutritionMigrationTest` fails if
  they drift): `body_profile`, `packaged_food`, `meal_log`, `meal_item`. Verified on the F34's
  real v11 database (backed up first; workouts, watch days and conversation history intact).
  `weight_log` is deferred until Phase 5 needs weight trends.
- PP-OCR lines carry their box (`RecognizedLine.box`); `UprightBitmap` applies the camera's EXIF
  rotation before OCR (see findings). `PaddleOcrEngine` gained `detLimitSide`/`detThresh`
  knobs (defaults unchanged, used only by the debug harness).
- Tools (ToolCatalog 96 → 101, new `CapabilityTag.Nutrition`): `set_body_profile`,
  `nutrition_today` (healthAdvisory), `scan_food` (CONFIRM_ONCE, live viewfinder), `log_meal`,
  `delete_meal` (CONFIRM). Rules, planner and Qwen2-VL prompt entries for each.
- `FoodPortionCard`: whole pack / half / 1 or 2 servings (only what the label can resolve) plus
  typed grams. Voice: "I ate half the pack" logs against the food scanned in the last 6 h.
- Debug harness (`HealthDebugReceiver`): `SCAN_LABEL_FILE`, `STAGE_PHOTO`, `NUTRITION_DUMP`,
  `NUTRITION_CLEAR`.

### Label reading (what 14 real F34 captures taught)
`NutritionLabelParser` merges two readings, the table one winning:
- **Table:** every row label (tracked or not) is matched to each value column **in order**, not
  by nearest row; columns are traced top to bottom so a drifting column stays one column. Headers
  split across boxes ("Per" / "100g" / "Serve") are recognised; %RDA is never an amount.
- **Text:** paragraph panels ("ENERGY (kcal) - 285, 2%; PROTEIN (g) - 0.3; …") and
  label-with-value lines ("Protein 19.6g"): the first non-% number after each nutrient name,
  inside the nutrition section only (never the ingredient list).
- Fuzzy nutrient names for OCR slips ("Prein", "Cdores (kcal)", "Total tat", "Saturated 1at",
  "TOTALSUGARS", "Cholesterdl"), split decimals ("40" + "10"), "NMT 0.01", "TRACE", "-0.1".
- An impossible value (705 g carbs / 100 g) is repaired only when moving the decimal makes energy
  agree, and the card says so; otherwise dropped. Nothing unprinted is ever returned.

Results on the 14 captures (all permanent test fixtures, `RealLabelFixturesTest`, in-sample —
one household's products): **9 read with no wrong value** (ketchup, flax ×2, Munch, Hershey's,
cheese, Pop kombucha, jam paragraph, plus the earlier ketchup); **5 refused**, which is the
correct outcome for what the OCR saw: blurry ketchup, ketchup with glare, Master Chow (glare),
soya sauce (OCR garbage), electrolyte tablet (labels unreadable). Some rows are missing where
OCR lost them (Munch saturated fat, Pop fat/sodium); none is wrong.

Findings:
- **Camera photos were sideways to OCR.** CameraX stores portrait shots as landscape pixels with
  EXIF orientation 6 and `BitmapFactory` ignores it; OCR read the tables upside down, so the
  first three real scans all failed. Fixed for nutrition only (`UprightBitmap`).
  `read_prescription`/`camera_ocr` decode the same way; left unchanged because the prescription
  study was measured on that path (backlog item).
- **Tried and dropped:** a 1920 px detector input (3–5× slower, 10–26 s, recovered no missing
  lines, two readings worse) and a Qwen2-VL transcription fallback for lines OCR can't find
  (52–63 s per photo, and it wrote "Sodium 6.21" for the printed "Added Sugar 6.21"). The
  chilli-sauce paragraph (slanted text on a textured red background) stays "couldn't read all of
  it" rather than risk an unprinted value.

### Verified on the F34 (2026-11-19)
- Ilan scanned real packets through the live viewfinder and logged 5 meals by tapping the card
  (whole pack, typed grams) — the screen path works.
- With the final parser: `STAGE_PHOTO` (cheese-slice capture) → "scan this food label" (real
  `scan_food`, CONFIRM_ONCE) → correct per-100 g values, pack 100 g → "I ate half the pack" →
  50 g logged → "how many calories have I had today" → updated totals → "delete my last meal"
  (CONFIRM) → removed.
- Profile: "I am 34, male, 175 cm and 72 kg" → saved, target 1,814 kcal. All test meals, scanned
  foods and the test profile were removed afterwards (`NUTRITION_CLEAR`).

### Open
- HUMAN CHECKPOINT: calorie floors, the 15% / 500 kcal deficit, protein targets and disclaimer
  wording (`EnergyModel`).
- The F34's step count read 0 all day 2026-11-19 (the existing step store, also shown by
  `workout_recommendation`), so the target had no step energy to add — worth checking separately.
- Product names: every scan is "Packaged food" unless named; Phase 2's barcode lookup gives names.

## Phase 2: barcode backup (2026-11-19, branch `nutrition-phase-2-barcode`)

Label first, barcode as backup (Ilan's choice). Every scan also looks for a product barcode in the
same photo; nothing extra to do.

- `core/nutrition/BarcodeReader` — ZXing core 3.5.3 (Apache-2.0, pure Java; not ML Kit), EAN-13/
  EAN-8/UPC-A/UPC-E, image also tried a quarter turn (sideways barcodes), read at 100/60/40 % and
  accepted only when two scales agree. ~0.1–0.6 s on the F34.
- `core/nutrition/FoodSourceResolver` — the label's values win when it was read (the barcode only
  names the product, and a >15 % energy disagreement is flagged); otherwise the product found by
  barcode; otherwise manual entry. Community serving sizes are ignored (Open Food Facts lists
  Hershey's serving as 100 g; the pack says 15 g).
- Lookup order: the phone's own saved foods (offline; a typed entry beats a label reading beats an
  Open Food Facts copy), then `OpenFoodFactsConnector` (barcode only is sent; app-name
  User-Agent, no contact details; 6 s timeout; any failure → manual entry). A fresh Open Food
  Facts result is saved, so the next scan of that barcode works offline.
- Manual entry: `ManualLabelCard` (per 100 g/ml, kcal required, pack size, optional name; partial
  OCR values pre-filled and flagged) → new tool `enter_food_label` (SILENT, card-only; ToolCatalog
  101 → 102). `ManualLabel` refuses impossible values with the reason and warns on inconsistent
  ones. Saved under the scan's barcode.
- The portion card shows where the numbers came from ("Read from the label · barcode …",
  "Matched by barcode …: Hershey's Cocoa", "Typed by you").

Findings from real F34 photos:
- Barcodes read: Hershey's (printed sideways) at every scale. Not read: Pop kombucha (curved,
  blurred bottle) and the chilli jar (curved, tilted) — nothing returned, not a wrong number.
- **Known limit:** a crop of the chilli barcode tilted 4° read as 0764823946142 for the printed
  0784823948142 (check digit valid) at two scales, so voting doesn't catch a curve-induced misread.
  The guard is the card: a barcode-sourced reading always names the product and barcode.
- Open Food Facts coverage: 1 of 3 real barcodes (Hershey's Cocoa, values matching the pack);
  Pop kombucha and the chilli sauce aren't listed.

Verified on the F34 (staged photos through the real `scan_food`): barcode-only photo → Open Food
Facts → values; same barcode again → served from the phone ("saved on this phone"), same row
reused; label + barcode photo → label values, named "Hershey's Cocoa"; unreadable chilli label,
no barcode → manual entry → typed values saved → "I ate half the pack" → 100 g logged → deleted;
impossible typed energy (2430 kcal) refused. Test rows removed afterwards. **Not yet seen on
screen:** the manual-entry card's layout (the phone was locked during testing).

## Phase 3: food database and spoken meals (2026-11-20, branch `nutrition-phase-3-food-db`)

"I had 2 rotis, a katori of dal and rice for lunch" → a draft card to check → "Log meal".

**Data** (`tools/food_db/`, built into `app/src/main/assets/food/`, ~1.3 MB):
- USDA FoodData Central, public domain (CC0): **FNDDS** (5,431 foods as eaten, with portion
  weights) and **SR Legacy** (ingredients for recipes). FNDDS already has Dal, Sambar, Idli, Dosa,
  Vada, Upma, Samosa, Pakora, Biryani, curries, Palak Paneer, Papad, Chutney, Ghee, and roti/
  puri/paratha/naan with real sizes (medium roti 40 g, idli 38 g, medium dosa 80 g).
- `indian_recipes.tsv`: 16 home-style recipes for dishes FNDDS lacks (poha, rajma, chole,
  khichdi, curd rice, raita, lassi, masala chai, filter coffee, chaas, kheer, rasam, pongal, aloo
  sabzi, jeera rice, paneer butter masala) — USDA ingredients in grams + cooked yield, so every
  value traces to USDA.
- `aliases.tsv` + recipe aliases: 182 everyday names → foods ("chapathi", "phulka", "dahi",
  "daal", "avalakki", "mosaranna"…); the build fails on an alias pointing nowhere or two ways.
- `build_food_db.py` (stdlib): re-run after editing either table.

**Core:** `FoodDb` (alias — longest one in the phrase wins — then USDA names needing every word;
never a guess), `HouseholdMeasures` (each food's own USDA portions; katori 150 ml, bowl/glass
250 ml, cup 240 ml, tbsp/tsp; null when a measure doesn't apply — "2 dals" asks instead),
`MealParser` (items, amounts incl. "half a", "one and a half", sizes, meal type), `MealDrafter`,
`FoodVocabulary` (classifier words; a test fails if an alias isn't routable).

**App:** tools `log_food_items` (voice → draft, logs nothing) and `confirm_meal` (card → log;
foods re-read from the database, ToolCatalog 102 → 104). `MealDraftCard`: matched name in
everyday words ("Roti", not "Bread, chappatti or roti"), amount and kcal per row; rows without an
amount offer that food's measures (1 katori · 99 g, 1 cup · 158 g…) or grams; remove per row;
unmatched foods shown as "not found, not logged". Food DB loads in the background at start
(~2–5 s on the F34).

**Verified on the F34:** "I had 2 rotis, a katori of dal and rice for lunch" → Roti 80 g/239 kcal,
Dal 150 g/218 kcal, Rice "how much?" → tapped "1 cup · 158 g" and "Log meal" on the real screen →
"Logged lunch: roti 80 g, dal 150 g, rice 158 g — 661 kcal · 23 g protein"; nutrition_today and
delete_meal saw it; "ate three idlis with sambar and coconut chutney for breakfast" → idli 114 g,
sambar/chutney asked; "a glass of milk" → 254 g; "a bowl of quinoa salad" → honestly not found.
Test meals deleted afterwards.

**HUMAN CHECKPOINT — for Ilan's review before values are trusted beyond testing:**
- The 16 recipes (`indian_recipes.tsv`): amounts, oil/ghee, yields. Poha uses raw rice as a
  stand-in (flattened rice isn't in USDA).
- USDA's "Cheese, paneer" (FNDDS 2705740) lists 22 g carbs/100 g; Indian paneer is ~1–3 g. It
  feeds the "paneer" alias and paneer butter masala.
- Aliases that are choices, not facts: "tea"/"coffee" → Indian masala chai/filter coffee (milky,
  sugared); "rice" → white rice, no added fat; "sabzi" → USDA vegetable curry; "biryani" → veg.
- Measures: katori 150 ml, bowl 250 ml, glass 250 ml.

## Phase 4: plate photos — measured, dish recognition dropped; meal photo kept as a record (2026-12-03)

**Spike** (`PlateReader`, now debug-only; `READ_PLATE`): Qwen2-VL-2B lists the dishes on a plate
photo, each name drafted like voice. 7 real F34 meal photos (Nov 20–24), readings:

| Photo | On it | Model said | Time |
|---|---|---|---|
| Snack | black coffee, boiled egg, honey, ghee (Ilan) | coffee, egg, honey | 36–45 s |
| Mithai tray | assorted sweets | "Kaju Katli" ×13 (stuck repeating) | 119 s |
| Lunch | red rice, lobia curry, boiled egg | dal, rice | 62 s |
| Tea break | milky tea/coffee, murukku | **curd** (not there) | 57 s |
| Breakfast | thepla, roti, bondas, kadhi | roti, vada, sambar | 62 s |
| Breakfast ×2 (same table, 5 s apart) | ragi drink, rice dish | rice / **dal** | 53 s each |

About 4–5 of ~15 items right beyond the snack; invents dishes, lumps similar ones (kadhi → sambar,
bean curry → dal), answers differently for two near-identical shots; 36–119 s a photo. A wrong
pre-filled guess is worse than none (easy to log without noticing), so **dishes are not read from
photos** (Ilan agreed, 2026-12-03). Listing drink kinds in the instruction made the model copy them,
so a plain "coffee"/"tea" asks "black or with milk?" on the card instead (`AmbiguousDrinks`, #33).

**Built instead** (branch `nutrition-phase-4-meal-photo`):
- `capture_meal_photo` (CONFIRM_ONCE viewfinder; "take a photo of my lunch", "photograph my
  plate", "log my lunch with a photo"; plain "take a photo" still opens the camera): saves the
  photo to the gallery and holds it ([PendingMealPhoto], 60 min) for the meal described next.
- `log_food_items` picks it up (and its meal type); the card shows the thumbnail; `confirm_meal`
  stores it on `meal_log.photoPath` (Room v12 → v13, nullable column, `MealPhotoMigrationTest`).
- Foods the photos exposed, as recipes/aliases for review: kaju katli, milk barfi (also "mithai"),
  methi thepla, kadhi (also mor kuzhambu / majjige huli), murukku/chakli, lobia curry, ragi malt,
  aloo bonda (piece 40 g — "2 bondas" had logged as 24 g using USDA pakora pieces), red/matta rice
  → USDA brown rice. 24 recipes, 241 aliases.

**Verified on the F34** (database backed up first; v12 → v13 upgrade clean): staged the Nov 23
breakfast photo → "take a photo of my breakfast" → "I had 2 theplas, 2 bondas and a katori of kadhi"
→ card with the photo thumbnail, breakfast → tapped Log meal on the real screen → "Logged breakfast …
Photo saved with it." Test meal, test photo copies (incl. 10 left from the Nov 19–20 label/barcode
tests) removed; the originals in DCIM/AgentOS untouched.

**HUMAN CHECKPOINT (add to the recipe review):** the 8 new recipes; stand-ins: spinach for methi
leaves, millet flour for ragi, milk powder for khoa, brown rice for red rice; "mithai" → milk barfi.

## Phase 5: portion advice from medicines and activity (2026-12-03, branch `nutrition-phase-5-advice`)

**Medicines:** the food rules key off the **same user-confirmed medicines** the workout advice uses
(`health_precaution` rows, approved on the card after a prescription schedule) — no second table or
card. The card now says it covers workouts *and* food; a medicine that only matters for food
(levothyroxine, added to the drug table) gets a food-only card. `FoodPrecautions` (core) maps the
confirmed generic/class to food rules:

| Medicine | Rule |
|---|---|
| Sulfonylureas, insulin | Low-carb meal (< 30 g, < 45 g on a workout day) can drop blood sugar → add a roti/rice; "don't skip carbs at dinner" |
| Any glucose-lowering medicine | Meal with ≥ 25 g sugar → smaller sweet portion; ≥ 90 g carbs → swap part of the staple for dal/sabzi/curd |
| Warfarin, acenocoumarol (not apixaban etc.) | Leafy greens: keep the amount steady day to day (never "avoid") |
| BP medicines, diuretics | Meal ≥ 800 mg sodium (names the main source) and the day vs 2,000 mg |
| ACE inhibitors, ARBs, spironolactone | Large (≥ 150 g) banana/coconut water/potato/tomato portions |
| Statins | Day's saturated fat crossing 20 g (said once) |
| Levothyroxine | Breakfast reminder: empty stomach, milk/calcium/iron 4 h apart |

**Activity / target** (`PortionAdvisor`): weight-loss goal and > 10 % over target → lighter next
meal (never when the target is at its floor); strength day or strength goal with < 15 g protein in
a meal → add dal/curd/paneer/egg; hard workout day with a low-carb meal → a carb portion to
recover; whole-day view: kcal and protein left.

Rules everywhere: suggest only (never skip/change a dose), confirmed medicines only, and every
medicine line ends with "Not medical advice — check with your doctor before changing your diet
around your medicines."

**Where it shows:** up to 3 suggestions after logging a meal (spoken/card or scanned pack); new
tool `portion_advice` ("what should I eat for dinner", "how should I change my portions", "is this
meal ok for my diabetes", "can I have dessert"; healthAdvisory; ToolCatalog 105 → 106).

**Verified on the F34** (two test medicines confirmed, then removed): 2 boiled eggs with
Glimepiride → low-carb warning; 3 papads + 2 katoris of dal with Amlodipine → "1,398 mg of sodium,
mostly from the dal … you're at 1,527"; "what should I eat for dinner" → sodium left (~473 mg) and
"don't skip carbs at dinner"; disclaimer on each. Test medicines and meals deleted.

**HUMAN CHECKPOINT:** the medicine → food table, every threshold above and every sentence
(`core/nutrition/PortionAdvisor.kt`). Energy lines only appear once the body profile is set.

## Phase 6: compound demos and the Food tab (2026-12-03, branch `nutrition-phase-6-compound`)

Nutrition joined to the rest of AgentOS (the backlog's priority) and a place to see it.

- **"I had dal, rice and sabzi — can I have dessert?"** → `meal_then_dessert`: a 2-node graph,
  `log_food_items` (the meal card) then `portion_advice(question=dessert)` that counts the meal on
  the card as eaten (items without an amount named as not counted). The answer uses real portions
  from the food database (1 piece of kaju katli ~63 kcal, 1 piece of barfi ~114 kcal, an apple
  ~104 kcal), a low-sugar/diabetes medicine line ("keep dessert small … straight after a meal"),
  and kcal left; never a flat no. Plain "can I have dessert?" uses today so far.
- **Fitness → nutrition** (`WorkoutFuel`): `start_workout` with a low-sugar-risk medicine and no meal
  in 2 h → a small carb snack first; `stop_workout` and `log_workout` → roughly what it burned
  (with a weight), a protein portion within the hour for a real session, and carbs within the hour
  with a low-sugar-risk medicine. The leave-now + workout card adds the same snack note.
- **Food tab** in Health (Today / Trends / Workouts / **Food**): today vs target (energy, protein),
  carbs/fat/sodium, confirmed medicines, quick actions (What should I eat? · Photo my meal · Scan a
  label), the day's suggestions, a 7-day calorie chart with the target line, and today's meals with
  their photos and "check the label reading" marks. "show my food log", "open the nutrition tab",
  "what did I eat this week" open it.

**Verified on the F34** (test profile, Glimepiride and a test run added, then removed):
- Without profile/medicine: the dessert question → meal card + "no calorie target or medicine limit
  set, so it's your call — 1 piece of kaju katli is about 63 kcal".
- "I did a 40 minute run" → "burned roughly 350 kcal … protein within the hour" + "With Glimepiride,
  eat something with carbs within the hour"; today's target rose 1,814 → 2,164 kcal.
- "I had 2 rotis, a katori of dal and a katori of sabzi, can I have dessert?" → card (586 kcal) +
  "keep dessert small — 1 piece of kaju katli (~63 kcal, 4 g sugar) … about 1,578 kcal left".
- "show my food log" → the Food tab on the real screen with the bars, suggestions, chart and the
  logged lunch.

**HUMAN CHECKPOINT:** the dessert and workout-fuel wording and thresholds (`PortionAdvisor.dessert`,
`WorkoutFuel`: 2 h fed window, 20 min recovery threshold).

**Ask (Ilan, 2026-11-19):** identify the nutrition value of what the user is eating and recommend
portion changes based on prescribed medications and fitness trends:
1. Scan the food through the camera and estimate its nutrition value.
2. Packaged food → take the values from the label on the package.
3. Cooked food on a plate → identify as much as possible, ask the user for the quantity of each
   item, then compute.
4. Recommend portion changes based on medical history (prescriptions), fitness trends and the
   day's workouts.

**Decisions (Ilan, 2026-11-19):**
- Packaged: **read the label first, barcode as a backup.** Read the printed nutrition table on the
  phone with PP-OCR. Only if that fails, scan the barcode (ZXing, Apache-2.0) and look it up in
  Open Food Facts (ODbL open data, no key, generic User-Agent).
- Cooked food data: **USDA FoodData Central** (CC0 public domain) for ingredients, plus an
  **Indian dish table** we write by breaking each dish into USDA ingredients (dal, roti, rice,
  sambar, idli, dosa, poha, sabzi…). Ilan reviews the table before it ships.
- Quantities: **grams or household measures** ("2 rotis", "1 katori dal", "1 cup rice"),
  converted by a table of standard sizes.
- Calorie target: **ask once** for weight, height, age and sex, stored in AgentOS's own health
  store (no Health Connect, see AGENTOS_HEALTH_FITNESS_PLAN.md).

## What already exists and gets reused

| Need | Already built | Where |
|---|---|---|
| Camera capture | CameraX controller and screen | `app/camera/*` |
| Text from photos on the phone | PP-OCR v5 mobile (ONNX) | `PaddleOcrEngine` |
| Image understanding on the phone | Qwen2-VL-2B (llama.cpp + mmproj), `readImage()` | `ai/Qwen2VlEngine` |
| Fuzzy name matching | MiniLM embeddings | `assets/models/all-minilm-l6-v2` |
| Medications | Prescription read → `medication_schedule` (name, dose, times/day, duration) | `ReadPrescriptionExecutor`, `MedicationScheduleEntity` |
| Drug-class lookup | ~70 generics + Indian brands → class, with OCR-typo matching | `core/health/MedicationPrecautions.match()` |
| Activity | Steps (Room), workouts with RPE/HR, readiness, sleep, fitness goal | `HealthRepository`, `RecoveryModel`, `WorkoutRecommender`, `FitnessProfileStore` |
| Suggestion cards with an approve tap | SUGGEST tier, `ScheduledIntentScheduler` | `proactive/*` |

**New:** a food database, label parser, meal log, body profile, energy model, a food-medication
rules table and the advice engine.

## Flow

```
"scan my food" / camera → one frame
   ├─ barcode found, or VLM says "packaged" ──► LABEL path
   │     PP-OCR on the nutrition table → NutritionLabelParser (FSSAI format:
   │     per 100 g + per serving, energy/protein/carbs/sugar/added sugar/fat/sat/trans/sodium)
   │     ├─ parsed OK → "How much did you have? whole pack (net wt) / N servings / grams"
   │     └─ unreadable → ZXing barcode → Open Food Facts → same question
   │                     └─ not listed → ask user to type the label values in (never invent)
   └─ VLM says "plate" ──► PLATE path
         VLM lists dishes/ingredients → match to food DB (exact, alias, then MiniLM)
         → confirmation sheet: items (edit/add/remove) + quantity per item
           (grams or household measure; nothing pre-filled as fact)
         → compute from food DB
   ▼
meal_log saved → PortionAdvisor (meds + today's energy + goal + workouts) → advice card
```

Voice works without the camera too: "I had 2 rotis, a katori of dal and rice for lunch" goes
straight to the plate path's confirmation sheet.

**Camera rule check:** [camera-no-ai-photo-processing] forbids altering photos with AI. Here the
VLM only *reads* the frame and no pixels are changed, so the rule isn't broken. Capture uses the
existing hardware controls (AF on the label, flash for glossy packs).

## Accuracy, honestly

- The label path is the accurate one: the numbers are printed. The risk is OCR misreads, so
  every parsed value is checked against energy ≈ 4·protein + 4·carbs + 9·fat (±15%) and a
  mismatch makes the user confirm.
- A 2B VLM will misname some dishes, especially mixed Indian curries. That's why every item goes
  through the confirmation sheet. Its guess is a starting point, never a logged fact.
- Portions are never estimated from the photo. Quantity always comes from the user (Ilan's
  capability 3).
- Dish nutrition varies with the recipe (oil and ghee most of all). Dish entries carry a
  "typical home recipe" note, and the card shows ranges where oil dominates.

## Portion advice (capability 4)

**Energy target** (`core/nutrition/EnergyModel`):
- Resting energy: Mifflin–St Jeor from the body profile.
- Plus activity: step-based energy from today's step rows + workout energy (MET by
  `WorkoutType` × weight × minutes; HR-based when the tracker recorded HR, unless the
  heart-rate-unreliable flag is on, e.g. for beta-blockers).
- Goal adjustment: `WEIGHT_LOSS` −15% (never below 1,500 kcal men / 1,200 women, and never on
  a day with a HARD workout); `STRENGTH` +5% and protein 1.6 g/kg; `ENDURANCE` carbs scaled to
  workout minutes; `GENERAL_FITNESS` maintenance.
- Trends: 7-day average intake vs target, protein on strength days, readiness from
  `RecoveryModel` (low readiness means no deficit that day).

**Food-medication rules** (`core/nutrition/NutritionPrecautions`): a code-owned table keyed off
the drug classes `MedicationPrecautions` already resolves, never generated by the LLM. Same three
rules as the exercise precautions: **conservative only, user-confirmed, disclaimed.** First draft:

| Drug class | Portion rule |
|---|---|
| Glucose-lowering, low-sugar risk (sulfonylureas, insulin) | Never advise cutting carbs below a floor at a meal; on workout days, suggest a carb portion before/after |
| Diabetes (metformin etc.) | Flag added sugar / refined-carb-heavy plates; suggest swapping part of the rice/roti for dal or sabzi |
| Warfarin / acenocoumarol (not the newer blood thinners) | Keep vitamin-K greens (palak, methi) *consistent*, flag a sudden large portion |
| BP medicines / diuretics | Sodium from labels vs a 2,000 mg/day limit; pickle/papad/packaged-snack flags |
| ACE inhibitors / ARBs / potassium-sparing diuretics | Caution on large high-potassium portions (banana, coconut water, potato) |
| Statin | Saturated fat from labels and ghee-heavy dishes |
| Levothyroxine | Timing only: soy/calcium/coffee 4 h apart (uses `MedicationTiming`) |

What it will **never** do: tell the user to change, skip or time a medication dose, set a
target below the floors above, or advise insulin dosing. Every medication-driven line ends with
the existing disclaimer ("check with your doctor"). **HUMAN CHECKPOINT:** the table, floors and
wording need Ilan's review before shipping past the debug harness, the same gate exercise
precautions went through.

**Card example:**
> Lunch: ~720 kcal · 22 g protein · 105 g carbs · 1,450 mg sodium.
> You've had 1,380 of today's 2,250 kcal (includes this morning's 40-min run).
> • Protein is low for a strength day: add a katori of dal or curd instead of the second cup of rice.
> • Sodium is high for your BP medicine: that's mostly the papad and pickle.
> *Not medical advice: check with your doctor before changing your diet around your medicines.*

## Compound angle (the backlog's priority)

This is a cross-service chain, not a single tool: camera → OCR/VLM → food DB → medications →
fitness/recovery → suggestion. Compound commands it unlocks:
- "Scan my lunch and tell me if I can have dessert" (scan → log → remaining budget → answer).
- Workout done → post-workout card: "you burned 420 kcal, have a protein portion within the hour".
- Leave-now + workout card (2026-11-09) extended with "eat a small carb snack before the 4 PM
  run" when a glucose-lowering drug is active.
- "What should I eat for dinner?" → remaining kcal/protein + med rules → a portion suggestion
  from foods the user has logged before.

## Storage

Room v11 → v12 (real migration, same as 10→11):
- `body_profile` (weight kg, height cm, birth year, sex, updatedAt) and a `weight_log` so weight
  changes over time feed the target.
- `meal_log` (id, timestamp, mealType, source = LABEL|BARCODE|PLATE|VOICE, photo kept? no)
- `meal_item` (mealId, foodId?, name, grams, kcal, protein, carbs, sugar, fat, satFat, fibre,
  sodium, potassium, vitaminK, confidence, userEdited)
- `nutrition_precaution`: confirmed food-medication flags (mirrors `health_precaution`).

Food DB ships as a **separate read-only SQLite asset** (`food.db`), not in `agentos.db`: USDA
SR Legacy + Foundation subset (~8k rows, a few MB), the Indian dish table, aliases (Hindi/Kannada/
Tamil names: "katori", "chapati/roti/phulka") and the household-measure table. A user's typed or
scanned packaged foods are cached in `agentos.db` so the second scan is instant.

## Tools (ToolCatalog 96 → ~102)

| Tool | Tier | What |
|---|---|---|
| `scan_food` | silent → sheet | Camera → label/plate path → confirmation sheet |
| `log_meal` | silent → sheet | Voice/text items → same sheet |
| `nutrition_today` | silent | Intake vs target, macros, med flags |
| `portion_advice` | silent | Advice for the last meal, or "what should I eat" |
| `set_body_profile` | silent | Weight/height/age/sex ("I weigh 72 kg") |
| `confirm_nutrition_precaution` | SUGGEST payload | Approves a proposed food-medication flag |
| `delete_meal` | CONFIRM | Health data, explicit delete |

Health screen gets a **Nutrition** tab (today's rings: kcal/protein/carbs/fat, meal list, 7-day
trend) in the existing Material 3 colours.

## Phases

| Phase | Scope | Done when |
|---|---|---|
| 0 | Body profile + `EnergyModel` + `nutrition_today` (no food yet) | Unit tests; target on F34 matches a hand calculation from real steps/workouts |
| 1 | Label path: `NutritionLabelParser` + capture + "how much" sheet + `meal_log` | Parser passes on ≥15 real Indian packs photographed on the F34, kept as fixtures; energy cross-check catches injected misreads |
| 2 | Barcode backup: ZXing + `OpenFoodFactsConnector` + manual-entry fallback | A listed product resolves; an unlisted one ends at manual entry, never a guess |
| 3 | Food DB asset (USDA + Indian dishes + measures) + `log_meal` voice path | "2 rotis and a katori of dal" gives totals within the dish table's stated range; Ilan has reviewed the dish table |
| 4 | Plate path: Qwen2-VL item listing → DB match → confirmation sheet | On ~20 real F34 plate photos: items listed and matched are reported as a hit rate (in-sample, stated honestly), and the sheet always lets the user fix them |
| 5 | `NutritionPrecautions` + `PortionAdvisor` + advice card + proposal card after a med schedule is approved | Unit tests per rule; disclaimer on every med line; Ilan has reviewed the table |
| 6 | Compound demos + post-workout card + Nutrition tab | Each demo verified end to end on the F34 through the real screen |

Phase 0 and Phase 1 deliver value on their own: accurate packaged-food logging with a real
target. The plate path (Phase 4) is the riskiest and comes after the DB it depends on.

## Open questions / risks

- **Qwen2-VL on food is untested.** Phase 4 starts with a short spike on ~20 real plate photos
  before any UI. If it's poor, the plate path falls back to voice listing plus the sheet and
  the camera is used only to attach the photo.
- Memory: Qwen2-VL + mmproj and PP-OCR loaded at once on the F34. The label path needs only OCR;
  load the VLM only for plates (`releaseVision()` already exists).
- Open Food Facts is the only network call; it's optional, and the label and manual paths work
  offline.
- Prescriptions give drug names, not diagnoses: "medical history" means drug classes. Adding
  conditions directly ("I'm diabetic") would be a separate, explicit opt-in.
- Prescription OCR accuracy is in-sample on one writer only ([prescription-ocr-no-heldout-data]),
  so a medication-driven food rule always needs the user-confirmed flag. It never comes straight
  from OCR.
