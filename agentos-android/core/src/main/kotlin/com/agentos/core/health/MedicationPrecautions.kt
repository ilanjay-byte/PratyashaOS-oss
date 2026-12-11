package com.agentos.core.health

/**
 * Goal 6 — exercise precautions derived from medications AgentOS has read off a prescription.
 *
 * The prescription pipeline only extracts drug name/dose/frequency/duration (no diagnosis), so a
 * precaution comes from the drug's *class*, via the code-owned table below — never from the LLM.
 * Three rules hold everywhere this is used:
 *  1. **Conservative only.** A flag can lower the intensity cap, exclude a workout type, or add a
 *     caution line. Nothing here can make a plan harder, longer or more frequent.
 *  2. **User-confirmed.** A match is only a proposal; the user must approve it (SUGGEST card)
 *     before [WorkoutRecommender] sees it, because OCR can misread a drug name.
 *  3. **Disclaimed.** Every card that uses a flag carries [DISCLAIMER].
 *
 * HUMAN CHECKPOINT: the class → flag mapping and every caution string are a first draft and need
 * Ilan's review before this ships past the debug harness — same gate WorkoutRecommendation's
 * sleep threshold went through.
 */
enum class PrecautionFlag(
    val label: String,
    val caution: String,
    val intensityCap: Intensity = Intensity.HARD,
    val excludedTypes: Set<WorkoutType> = emptySet(),
    /** Heart-rate-based signals (zones, resting-HR deviation) are not trustworthy on this drug. */
    val heartRateUnreliable: Boolean = false,
) {
    BETA_BLOCKER(
        label = "beta-blocker",
        caution = "Beta-blockers keep your heart rate lower than usual — judge effort by how hard it " +
            "feels (you should still be able to talk), not by heart-rate numbers.",
        intensityCap = Intensity.MODERATE,
        heartRateUnreliable = true,
    ),
    BLOOD_PRESSURE(
        label = "blood-pressure medicine",
        caution = "With blood-pressure medicine, warm up and cool down gradually, stand up slowly " +
            "afterwards, and avoid straining or holding your breath when lifting.",
        intensityCap = Intensity.MODERATE,
        excludedTypes = setOf(WorkoutType.HIIT),
    ),
    HYPOGLYCEMIA_RISK(
        label = "glucose-lowering medicine (low-sugar risk)",
        caution = "This medicine can cause low blood sugar during exercise — don't train on an " +
            "empty stomach, carry a quick sugar snack, and stop if you feel shaky or dizzy.",
        intensityCap = Intensity.MODERATE,
        excludedTypes = setOf(WorkoutType.SWIM, WorkoutType.HIIT),
    ),
    DIABETES_MANAGEMENT(
        label = "diabetes medicine",
        caution = "Regular activity helps blood-sugar control; keep water handy and check your " +
            "feet after longer walks or runs.",
    ),
    STATIN(
        label = "statin",
        caution = "Statins occasionally cause muscle pain — if you get unexplained muscle aches " +
            "or weakness, stop and tell your doctor.",
    ),
    ANTICOAGULANT(
        label = "blood thinner",
        caution = "Blood thinners raise bleeding risk from falls or knocks — prefer steady, " +
            "low-fall-risk activities and avoid contact sports.",
        excludedTypes = setOf(WorkoutType.HIIT),
    ),
    DIURETIC(
        label = "diuretic (water pill)",
        caution = "Diuretics increase fluid loss — drink water before and during exercise and " +
            "avoid exercising in strong heat.",
        intensityCap = Intensity.MODERATE,
    ),
    RESPIRATORY(
        label = "asthma/allergy medicine",
        caution = "Warm up for at least 10 minutes and keep your reliever inhaler with you if you " +
            "have one; stop if you get wheezy or tight-chested.",
    ),
    PAIN_RELIEF(
        label = "anti-inflammatory painkiller",
        caution = "Painkillers can mask an injury — keep impact low and stop if pain gets sharper " +
            "rather than easing.",
        intensityCap = Intensity.MODERATE,
        excludedTypes = setOf(WorkoutType.HIIT),
    ),
    ACUTE_INFECTION(
        label = "antibiotic course",
        caution = "You're on an antibiotic course, so you may be recovering from an infection — " +
            "keep it light until you feel fully well, and rest if you have a fever.",
        intensityCap = Intensity.EASY,
        excludedTypes = setOf(WorkoutType.HIIT, WorkoutType.SWIM),
    ),
    TENDON_RISK(
        label = "fluoroquinolone antibiotic",
        caution = "This antibiotic class carries a tendon-injury warning — avoid running, jumping " +
            "and heavy lifting until the course is over and for a few weeks after.",
        intensityCap = Intensity.EASY,
        excludedTypes = setOf(WorkoutType.RUN, WorkoutType.HIIT, WorkoutType.STRENGTH),
    ),
    SEDATION(
        label = "medicine that can cause drowsiness",
        caution = "This medicine can cause drowsiness — avoid swimming alone or balance-heavy " +
            "activity if you feel drowsy.",
        excludedTypes = setOf(WorkoutType.SWIM),
    ),
    FEVER_RELIEF(
        label = "fever/pain reliever",
        caution = "If you're taking this for a fever, rest until the fever has been gone for a day.",
        intensityCap = Intensity.MODERATE,
    ),
}

/** One table row: a drug (generic or common Indian brand name) and the flags its class carries. */
data class DrugClassEntry(val generic: String, val drugClass: String, val flags: Set<PrecautionFlag>)

/** A confirmed precaution, as [WorkoutRecommender] consumes it. */
data class ActivePrecaution(val drugName: String, val flags: Set<PrecautionFlag>)

/** A proposed match for one extracted medication name, before user confirmation. */
data class PrecautionMatch(val extractedName: String, val entry: DrugClassEntry, val exact: Boolean)

object MedicationPrecautions {
    const val DISCLAIMER = "This is general wellness guidance based on your medication's class, " +
        "not medical advice — check with your doctor before starting or changing an exercise plan."

    private val BETA = setOf(PrecautionFlag.BETA_BLOCKER)
    private val BP = setOf(PrecautionFlag.BLOOD_PRESSURE)
    private val HYPO = setOf(PrecautionFlag.HYPOGLYCEMIA_RISK)
    private val DM = setOf(PrecautionFlag.DIABETES_MANAGEMENT)
    private val STATIN = setOf(PrecautionFlag.STATIN)
    private val ANTICOAG = setOf(PrecautionFlag.ANTICOAGULANT)
    private val DIURETIC = setOf(PrecautionFlag.DIURETIC, PrecautionFlag.BLOOD_PRESSURE)
    private val RESP = setOf(PrecautionFlag.RESPIRATORY)
    private val NSAID = setOf(PrecautionFlag.PAIN_RELIEF)
    private val ABX = setOf(PrecautionFlag.ACUTE_INFECTION)
    private val FQ = setOf(PrecautionFlag.ACUTE_INFECTION, PrecautionFlag.TENDON_RISK)
    private val SED = setOf(PrecautionFlag.SEDATION)
    private val FEVER = setOf(PrecautionFlag.FEVER_RELIEF)

    /** Keyed by normalized name (lowercase letters only). Brands map to their generic. */
    private val TABLE: Map<String, DrugClassEntry> = buildMap {
        fun add(flags: Set<PrecautionFlag>, drugClass: String, generic: String, vararg aliases: String) {
            val entry = DrugClassEntry(generic, drugClass, flags)
            put(normalize(generic), entry)
            aliases.forEach { put(normalize(it), entry) }
        }
        // Beta-blockers
        add(BETA + BP, "beta-blocker", "metoprolol", "metolar", "met xl", "betaloc", "seloken")
        add(BETA + BP, "beta-blocker", "atenolol", "tenormin", "aten")
        add(BETA + BP, "beta-blocker", "bisoprolol", "concor")
        add(BETA + BP, "beta-blocker", "propranolol", "ciplar", "inderal")
        add(BETA + BP, "beta-blocker", "carvedilol", "carloc")
        add(BETA + BP, "beta-blocker", "nebivolol", "nebicard")
        // Other antihypertensives
        add(BP, "calcium-channel blocker", "amlodipine", "amlong", "amlokind", "stamlo", "amlopres")
        add(BP, "calcium-channel blocker", "cilnidipine", "cilacar")
        add(BP, "angiotensin receptor blocker", "telmisartan", "telma", "telmikind")
        add(BP, "angiotensin receptor blocker", "losartan", "losar", "repace")
        add(BP, "angiotensin receptor blocker", "olmesartan", "olmy")
        add(BP, "ACE inhibitor", "ramipril", "cardace")
        add(BP, "ACE inhibitor", "enalapril", "envas")
        add(DIURETIC, "diuretic", "hydrochlorothiazide", "hctz")
        add(DIURETIC, "diuretic", "chlorthalidone")
        add(DIURETIC, "diuretic", "furosemide", "lasix")
        add(DIURETIC, "diuretic", "torsemide", "dytor")
        add(DIURETIC, "diuretic", "spironolactone", "aldactone")
        // Glucose-lowering: hypoglycaemia risk (sulfonylureas, insulin)
        add(HYPO + DM, "sulfonylurea", "glimepiride", "amaryl", "glimisave")
        add(HYPO + DM, "sulfonylurea", "gliclazide", "diamicron")
        add(HYPO + DM, "sulfonylurea", "glibenclamide", "glyburide", "daonil")
        add(HYPO + DM, "sulfonylurea", "glipizide", "glynase")
        add(HYPO + DM, "insulin", "insulin", "lantus", "mixtard", "huminsulin", "novorapid", "humalog", "glargine", "basalog")
        // Glucose-lowering: low hypoglycaemia risk on its own
        add(DM, "biguanide", "metformin", "glycomet", "glyciphage", "obimet")
        add(DM, "DPP-4 inhibitor", "sitagliptin", "januvia", "istavel")
        add(DM, "DPP-4 inhibitor", "vildagliptin", "galvus")
        add(DM, "SGLT2 inhibitor", "dapagliflozin", "forxiga")
        add(DM, "SGLT2 inhibitor", "empagliflozin", "jardiance")
        // Statins
        add(STATIN, "statin", "atorvastatin", "atorva", "lipitor", "avas", "storvas", "atocor")
        add(STATIN, "statin", "rosuvastatin", "rosuvas", "rozavel", "crestor")
        add(STATIN, "statin", "simvastatin")
        // Anticoagulants / antiplatelets
        add(ANTICOAG, "anticoagulant", "warfarin", "warf")
        add(ANTICOAG, "anticoagulant", "acenocoumarol", "acitrom")
        add(ANTICOAG, "anticoagulant", "apixaban", "eliquis")
        add(ANTICOAG, "anticoagulant", "rivaroxaban", "xarelto")
        add(ANTICOAG, "anticoagulant", "dabigatran", "pradaxa")
        add(ANTICOAG, "antiplatelet", "clopidogrel", "clopilet", "plavix")
        add(ANTICOAG, "antiplatelet", "ticagrelor", "brilinta")
        // Respiratory
        add(RESP, "bronchodilator", "salbutamol", "albuterol", "asthalin", "levosalbutamol", "levolin")
        add(RESP, "inhaled steroid", "budesonide", "budecort")
        add(RESP, "bronchodilator", "formoterol", "foracort")
        add(RESP, "bronchodilator", "tiotropium", "tiova")
        add(RESP, "leukotriene antagonist", "montelukast", "montair", "montek")
        // NSAIDs
        add(NSAID, "NSAID", "aceclofenac", "zerodol", "hifenac")
        add(NSAID, "NSAID", "naproxen", "naprosyn")
        add(NSAID, "NSAID", "diclofenac", "voveran")
        add(NSAID, "NSAID", "ibuprofen", "brufen", "combiflam")
        add(NSAID, "NSAID", "etoricoxib", "etoshine", "nucoxia")
        // Antibiotics
        add(ABX, "antibiotic", "amoxicillin", "mox", "novamox", "augmentin")
        add(ABX, "antibiotic", "azithromycin", "azithral", "azee")
        add(ABX, "antibiotic", "nitrofurantoin", "niftran")
        add(ABX, "antibiotic", "cefixime", "taxim")
        add(ABX, "antibiotic", "doxycycline", "doxy")
        add(ABX, "antibiotic", "cefuroxime", "ceftum")
        add(FQ, "fluoroquinolone antibiotic", "ciprofloxacin", "ciplox", "cifran")
        add(FQ, "fluoroquinolone antibiotic", "levofloxacin", "levoflox", "glevo")
        add(FQ, "fluoroquinolone antibiotic", "ofloxacin", "zanocin", "oflox")
        // Sedating
        add(SED, "antihistamine", "cetirizine", "cetzine", "okacet")
        add(SED, "antihistamine", "levocetirizine", "levocet", "xyzal")
        add(SED, "antihistamine", "chlorpheniramine")
        add(SED, "antihistamine", "hydroxyzine", "atarax")
        add(SED, "benzodiazepine", "alprazolam", "alprax")
        add(SED, "benzodiazepine", "clonazepam", "clonotril", "rivotril")
        add(SED, "benzodiazepine", "lorazepam", "ativan")
        add(SED, "sleep medicine", "zolpidem", "zolfresh")
        add(SED, "nerve-pain medicine", "pregabalin", "pregeb", "lyrica")
        add(SED, "nerve-pain medicine", "gabapentin", "gabapin")
        add(SED, "opioid painkiller", "tramadol", "ultracet")
        // Fever
        add(FEVER, "analgesic/antipyretic", "paracetamol", "acetaminophen", "dolo", "crocin", "calpol")
        // Thyroid: no exercise precaution; food timing only (core/nutrition/FoodPrecautions, Phase 5).
        add(emptySet(), "thyroid hormone", "levothyroxine", "thyronorm", "eltroxin", "thyrox", "lethyrox")
    }

    /** Lowercase letters only — strips dose digits, punctuation and spacing OCR tends to vary. */
    fun normalize(name: String): String = name.lowercase().filter { it in 'a'..'z' }

    /**
     * Matches one extracted medication name. A name like "Montelukast/Levocetirizine" or
     * "Tab. Metformin SR" is split into words and each word is tried, so combination drugs can
     * match several entries. Exact matches first; otherwise one edit of tolerance for words of
     * 6+ letters (OCR noise like "Atorvastatm") — still only a proposal the user must confirm.
     */
    fun match(extractedName: String): List<PrecautionMatch> {
        val whole = normalize(extractedName)
        TABLE[whole]?.let { return listOf(PrecautionMatch(extractedName, it, exact = true)) }
        val words = extractedName.split(Regex("""[^A-Za-z]+""")).map(::normalize).filter { it.length >= 3 }
        val matches = linkedMapOf<String, PrecautionMatch>()
        for (word in words) {
            if (word in FORM_WORDS) continue
            val exact = TABLE[word]
            if (exact != null) {
                matches.putIfAbsent(exact.generic, PrecautionMatch(extractedName, exact, exact = true))
                continue
            }
            if (word.length < 6) continue
            val fuzzy = TABLE.entries.firstOrNull { (key, _) -> key.length >= 6 && withinOneEdit(word, key) }
            fuzzy?.let { matches.putIfAbsent(it.value.generic, PrecautionMatch(extractedName, it.value, exact = false)) }
        }
        return matches.values.toList()
    }

    private val FORM_WORDS = setOf("tab", "tabs", "tablet", "cap", "caps", "capsule", "syp", "syrup", "inj", "sr", "xl", "er", "mg", "ml")

    internal fun withinOneEdit(a: String, b: String): Boolean {
        if (a == b) return true
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        var i = 0
        var j = 0
        var edits = 0
        while (i < a.length && j < b.length) {
            if (a[i] == b[j]) { i++; j++; continue }
            if (++edits > 1) return false
            when {
                a.length > b.length -> i++
                a.length < b.length -> j++
                else -> { i++; j++ }
            }
        }
        return edits + (a.length - i) + (b.length - j) <= 1
    }

    /** The combined, most-conservative effect of every confirmed precaution. */
    data class Combined(
        val intensityCap: Intensity,
        val excludedTypes: Set<WorkoutType>,
        val heartRateUnreliable: Boolean,
        val cautions: List<String>,
    )

    fun combine(precautions: List<ActivePrecaution>): Combined {
        val flags = precautions.flatMap { it.flags }.toSet()
        return Combined(
            intensityCap = flags.map { it.intensityCap }.minByOrNull { it.ordinal } ?: Intensity.HARD,
            excludedTypes = flags.flatMap { it.excludedTypes }.toSet(),
            heartRateUnreliable = flags.any { it.heartRateUnreliable },
            cautions = flags.sortedBy { it.ordinal }.map { it.caution },
        )
    }
}
