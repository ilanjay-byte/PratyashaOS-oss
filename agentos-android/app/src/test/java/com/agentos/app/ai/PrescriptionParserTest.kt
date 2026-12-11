package com.agentos.app.ai

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Simulates what real Gemma inference would hand [parsePrescriptionMedications] — this project
 * has no way to run the actual native llama.cpp model in a plain JVM test (see that function's
 * own kdoc), so these strings stand in for real output shaped exactly like
 * `prescription.gbnf`'s grammar constrains it to, including the two literal few-shot examples
 * from [PrescriptionParser]'s own system prompt (the strongest real signal of what the model is
 * actually being taught to produce). This is NOT a substitute for AGENTOS_PROACTIVE_LAYER_PLAN.md
 * Phase 2's own HUMAN CHECKPOINT (real output against a real photographed prescription) — it
 * only proves the parsing/clamping/defaulting logic downstream of generation is correct.
 */
class PrescriptionParserTest {

    @Test
    fun `parses the multi-drug few-shot example exactly`() {
        // Kelcillin/Fendorol — SYSTEM_PROMPT's fictional placeholder names (see its own kdoc,
        // and FEWSHOT_PLACEHOLDER_NAMES', for why real drug names were replaced 2026-09-24).
        val raw = """[{"name": "Kelcillin", "dose": "500mg", "timesPerDay": 3, "durationDays": 10}, {"name": "Fendorol", "dose": "650mg", "timesPerDay": 2, "durationDays": 5}]"""
        val meds = parsePrescriptionMedications(raw)
        assertEquals(2, meds.size)
        assertEquals(ParsedMedication("Kelcillin", "500mg", 3, 10), meds[0])
        assertEquals(ParsedMedication("Fendorol", "650mg", 2, 5), meds[1])
    }

    @Test
    fun `parses the single-drug few-shot example exactly`() {
        val raw = """[{"name": "Norvaformin", "dose": "500 mg", "timesPerDay": 1, "durationDays": 7}]"""
        val meds = parsePrescriptionMedications(raw)
        assertEquals(listOf(ParsedMedication("Norvaformin", "500 mg", 1, 7)), meds)
    }

    @Test
    fun `defaults timesPerDay to 1 and durationDays to 7 when the model omits them`() {
        val raw = """[{"name": "Vitamin D", "dose": "1000 IU"}]"""
        val meds = parsePrescriptionMedications(raw)
        assertEquals(ParsedMedication("Vitamin D", "1000 IU", 1, 7), meds.single())
    }

    @Test
    fun `defaults dose to 'as prescribed' when blank`() {
        val raw = """[{"name": "Cough syrup", "dose": "", "timesPerDay": 2, "durationDays": 3}]"""
        val meds = parsePrescriptionMedications(raw)
        assertEquals("as prescribed", meds.single().dose)
    }

    @Test
    fun `clamps an out-of-range timesPerDay and durationDays defensively`() {
        // The grammar already bounds these (1-4 / 1-90) — this simulates a hypothetical
        // ungrammared/off-spec generation to prove the clamp is real, not just documented.
        val raw = """[{"name": "Ibuprofen", "dose": "400mg", "timesPerDay": 9, "durationDays": 400}]"""
        val meds = parsePrescriptionMedications(raw)
        val med = meds.single()
        assertEquals(4, med.timesPerDay)
        assertEquals(90, med.durationDays)
    }

    @Test
    fun `clamps a zero or negative timesPerDay up to 1`() {
        val raw = """[{"name": "Aspirin", "dose": "75mg", "timesPerDay": 0, "durationDays": -5}]"""
        val meds = parsePrescriptionMedications(raw)
        val med = meds.single()
        assertEquals(1, med.timesPerDay)
        assertEquals(1, med.durationDays)
    }

    @Test
    fun `skips an entry with no name rather than proposing a nameless medication`() {
        val raw = """[{"dose": "500mg", "timesPerDay": 1, "durationDays": 7}, {"name": "Metformin", "dose": "500mg", "timesPerDay": 1, "durationDays": 7}]"""
        val meds = parsePrescriptionMedications(raw)
        assertEquals(1, meds.size)
        assertEquals("Metformin", meds.single().name)
    }

    @Test
    fun `an empty array yields an empty list, not an error`() {
        assertTrue(parsePrescriptionMedications("[]").isEmpty())
    }

    @Test
    fun `malformed non-JSON output throws, letting PrescriptionParser's own catch handle it`() {
        // PrescriptionParser.parse()'s try/catch is what turns this into "propose nothing" for
        // real callers — this function itself is deliberately not defensive against non-JSON
        // input, see its own kdoc.
        assertThrows(JSONException::class.java) { parsePrescriptionMedications("Sorry, I can't read that prescription.") }
    }

    // repairTruncatedJsonArray — AGENTOS_HANDWRITTEN_PRESCRIPTION_OCR_PLAN.md Phase 3 Task 1,
    // real-hardware finding 2026-09-24 (D10_average): a degenerate generation run hit the
    // 256-token cap mid-string, producing unterminated JSON that used to mean losing every
    // medication in the whole output, even ones that had already completed cleanly.

    @Test
    fun `recovers the complete first object from the real D10_average crash (verbatim raw output)`() {
        // Pulled verbatim from phase_d/logs/D10_average.accepted.log's own "Gemma raw output"
        // line — the exact string that originally crashed the parse on real hardware, not a
        // paraphrase. The first object is completely valid; the second's "dose" string never
        // closes and the tail degenerates into a repeating "100000000}" pattern.
        val raw = """[{"name": "Tab. Cehinizine 1omg — 0-0-1 (0DX 5 days =", "dose": "500mg", "timesPerDay": 3, "durationDays": 10}, {"name": "Gre mafEmnwa0@B8 PELOIDT OU", "dose": "9. = @ =- 0 0 a @}]} 100000000} 100000000} 100000000} 100000000} 100000000} 100000000} 100000000} 100000000} 100000000} 100000000} 100000000} 100000000} 100000000} 100000000} 100000000}"""
        assertThrows(JSONException::class.java) { parsePrescriptionMedications(raw) }
        val repaired = repairTruncatedJsonArray(raw)
        assertEquals(
            listOf(ParsedMedication("Tab. Cehinizine 1omg — 0-0-1 (0DX 5 days =", "500mg", 3, 10)),
            parsePrescriptionMedications(repaired!!),
        )
    }

    @Test
    fun `recovers all complete objects when truncation happens after several real ones`() {
        val raw = """[{"name": "Amoxicillin", "dose": "500mg", "timesPerDay": 3, "durationDays": 10}, {"name": "Paracetamol", "dose": "650mg", "timesPerDay": 2, "durationDays": 5}, {"name": "Ibuprofen", "dose": "unterminated"""
        val repaired = repairTruncatedJsonArray(raw)
        assertEquals(
            listOf(
                ParsedMedication("Amoxicillin", "500mg", 3, 10),
                ParsedMedication("Paracetamol", "650mg", 2, 5),
            ),
            parsePrescriptionMedications(repaired!!),
        )
    }

    @Test
    fun `returns null when not even one object completed`() {
        assertEquals(null, repairTruncatedJsonArray("""[{"name": "Ibuprofen", "dose": "unterminated"""))
    }

    @Test
    fun `applying repair to already well-formed JSON still yields the same medications`() {
        // repairTruncatedJsonArray is only ever called after parsePrescriptionMedications already
        // threw (see PrescriptionParser.parse()'s own catch block) — this isn't a real call
        // path, just a defensive property: it doesn't misfire on brace/quote characters
        // legitimately present inside an already-valid, already-closed array, so accidentally
        // calling it on good input wouldn't silently corrupt anything.
        val raw = """[{"name": "Drug \"Brand\"", "dose": "500mg", "timesPerDay": 1, "durationDays": 7}]"""
        val repaired = repairTruncatedJsonArray(raw)
        assertEquals(parsePrescriptionMedications(raw), parsePrescriptionMedications(repaired!!))
    }

    @Test
    fun `braces inside a string literal do not confuse the object-depth count`() {
        val raw = """[{"name": "A{B}C", "dose": "1mg", "timesPerDay": 1, "durationDays": 7}, {"name": "unterminated"""
        val repaired = repairTruncatedJsonArray(raw)
        assertEquals(listOf(ParsedMedication("A{B}C", "1mg", 1, 7)), parsePrescriptionMedications(repaired!!))
    }

    @Test
    fun `PrescriptionParser's own fail-closed contract is unaffected when nothing is salvageable`() {
        // repairTruncatedJsonArray returning null means PrescriptionParser.parse()'s own
        // catch (JSONException e) block re-throws e, which its outer try/catch(Exception) still
        // turns into "propose nothing" — this locks in that repairTruncatedJsonArray itself
        // doesn't change parsePrescriptionMedications's own documented throw contract.
        assertThrows(JSONException::class.java) { parsePrescriptionMedications("Sorry, I can't read that prescription.") }
        assertEquals(null, repairTruncatedJsonArray("Sorry, I can't read that prescription."))
    }

    // dropFabricatedMedications — the real, deterministic backstop added 2026-09-22 after a real
    // photographed prescription got Gemma to fabricate two medications that don't exist anywhere
    // in the source OCR text (one from a dosage-form abbreviation misread as a second drug, one
    // from pure noise). These cases mirror that real finding, not a hypothetical one.

    @Test
    fun `drops a medication name that never appears in the OCR text (fabricated from noise)`() {
        val ocrText = "AVAS 10MG TB 10's(Atorvastatin)\nOnce in a day night (0-0-1) - Orally - After food - for 90 days"
        val meds = listOf(
            ParsedMedication("AVAS", "10mg", 1, 90),
            ParsedMedication("FHAVAGRS", "10mg", 1, 1),
        )
        val kept = dropFabricatedMedications(meds, ocrText)
        assertEquals(listOf(ParsedMedication("AVAS", "10mg", 1, 90)), kept)
    }

    @Test
    fun `a bare dosage-form abbreviation extracted as its own medication is dropped (real 2026-09-24 Phase D finding)`() {
        // Was NOT caught prior to the NON_MEDICATION_NAMES stoplist — "TB"/"Tab" genuinely
        // appears in the OCR text as part of the real drug's own line, so the name-only
        // substring check alone couldn't tell it apart from real content. Real Phase D test
        // session, 2026-09-24: Gemma extracted the bare word "Tab" as an entire second
        // medication on D12_average, surviving the substring-only backstop. An exact
        // (post-normalization) match against the stoplist catches this without risking a false
        // positive on a real drug whose full name merely contains "tab"/"cap" as a fragment.
        val ocrText = "AVAS 10MG TB 10's(Atorvastatin)\nOnce in a day night (0-0-1) - Orally - After food - for 90 days"
        val meds = listOf(
            ParsedMedication("AVAS", "10mg", 1, 90),
            ParsedMedication("TB", "10mg", 1, 1),
        )
        assertEquals(listOf(ParsedMedication("AVAS", "10mg", 1, 90)), dropFabricatedMedications(meds, ocrText))
    }

    @Test
    fun `a prescription section header extracted as a medication is dropped (real 2026-09-24 Phase D finding)`() {
        // Real Phase D test session, D13_poor: Gemma extracted the literal section header
        // "Vitals" as a fake medication — genuinely present in the OCR text (every prescription
        // has a Vitals line), so the substring check alone couldn't catch it either.
        val ocrText = "SUNRISE FAMILY CLINIC\nPatient: Ganesh Iyer\nDiagnosis: URTI\nVitals: Temp 99.8\nTab. Azithromycin 500mg"
        val meds = listOf(
            ParsedMedication("Azithromycin", "500mg", 1, 3),
            ParsedMedication("Vitals", "10mg", 1, 90),
        )
        assertEquals(listOf(ParsedMedication("Azithromycin", "500mg", 1, 3)), dropFabricatedMedications(meds, ocrText))
    }

    @Test
    fun `stoplist match is exact, not substring, so a real drug merely containing a stoplisted fragment survives`() {
        // The stoplist must not risk false-positiving on a real, unusual-looking drug name that
        // happens to contain "cap"/"reg"/etc as a fragment — only a FULL name match is rejected.
        val ocrText = "Tab. Capecitabine 500mg 1-0-1 x 14 days"
        val meds = listOf(ParsedMedication("Capecitabine", "500mg", 2, 14))
        assertEquals(meds, dropFabricatedMedications(meds, ocrText))
    }

    @Test
    fun `stoplist match ignores trailing punctuation Gemma includes in the name (real D08_average finding)`() {
        // Real finding, 2026-09-24: right after the repetition-penalty fix suppressed the old
        // few-shot-echo failure mode, a D08_average retest had Gemma extract "Tab." (with the
        // trailing period genuinely printed in "1. Tab. Shelcal 500mg...") as the medication name
        // — this reached the proposal stage because "tab." != "tab" under exact string equality,
        // even though it's obviously the same stoplisted dosage-form abbreviation.
        val ocrText = "1. Tab. Shelcal 500mg —1-0-0(0D)×60 days."
        val meds = listOf(ParsedMedication("Tab.", "500mg", 1, 60))
        assertTrue(dropFabricatedMedications(meds, ocrText).isEmpty())
    }

    @Test
    fun `keeps a real medication name that reads across an OCR line-wrap`() {
        // Whitespace (including a literal newline) is collapsed on both sides before comparing,
        // so a name split across two OCR lines by the capture's own line-wrapping still matches.
        val ocrText = "Rx: Amoxicillin\n500mg 3 times daily"
        val meds = listOf(ParsedMedication("Amoxicillin 500mg", "500mg", 3, 7))
        assertEquals(meds, dropFabricatedMedications(meds, ocrText))
    }

    @Test
    fun `is case-insensitive`() {
        val ocrText = "metformin 500 mg OD"
        val meds = listOf(ParsedMedication("Metformin", "500 mg", 1, 7))
        assertEquals(meds, dropFabricatedMedications(meds, ocrText))
    }

    @Test
    fun `keeps every real medication in a genuine multi-drug course`() {
        val ocrText = "Amoxicillin 500mg 3 times daily x 10 days\nParacetamol 650mg BD for 5 days"
        val meds = listOf(
            ParsedMedication("Amoxicillin", "500mg", 3, 10),
            ParsedMedication("Paracetamol", "650mg", 2, 5),
        )
        assertEquals(meds, dropFabricatedMedications(meds, ocrText))
    }

    @Test
    fun `an empty medication list stays empty`() {
        assertTrue(dropFabricatedMedications(emptyList(), "Amoxicillin 500mg").isEmpty())
    }

    // FEWSHOT_PLACEHOLDER_NAMES — added 2026-09-24 after two separate real-hardware Phase D test
    // runs (Tesseract and PaddleOCR) both showed verbatim few-shot regurgitation was this
    // codebase's single most-reproduced prescription-extraction failure. See SYSTEM_PROMPT's own
    // kdoc for why the prompt's drug names were made fictional, and
    // FEWSHOT_PLACEHOLDER_NAMES' own kdoc for why this check is unconditional.

    @Test
    fun `drops a fictional few-shot placeholder name even when it's not present in the OCR text`() {
        val ocrText = "SUNRISE FAMILY CLINIC\nTab. Azithromycin 500mg 1-0-0 x 3 days"
        val meds = listOf(
            ParsedMedication("Azithromycin", "500mg", 1, 3),
            ParsedMedication("ZolvaX", "10mg", 1, 90),
        )
        assertEquals(listOf(ParsedMedication("Azithromycin", "500mg", 1, 3)), dropFabricatedMedications(meds, ocrText))
    }

    @Test
    fun `drops a fictional few-shot placeholder name even when it IS coincidentally present in the OCR text`() {
        // The whole point of making these names fictional: a real drug's name could coincidentally
        // overlap with a regurgitated few-shot name (the real 2026-09-24 D02/D09 Amoxicillin
        // finding, back when the prompt used real drug names) — this proves that even a contrived
        // OCR text that happens to literally contain "Norvaformin" still gets it dropped, unlike
        // the presence-gated NON_MEDICATION_NAMES/name-substring checks.
        val ocrText = "Some clinic mentions Norvaformin in passing, but it's not actually prescribed here.\nTab. Cetirizine 10mg 0-0-1 x 5 days"
        val meds = listOf(
            ParsedMedication("Cetirizine", "10mg", 1, 5),
            ParsedMedication("Norvaformin", "500mg", 1, 7),
        )
        assertEquals(listOf(ParsedMedication("Cetirizine", "10mg", 1, 5)), dropFabricatedMedications(meds, ocrText))
    }

    @Test
    fun `drops every fictional few-shot placeholder name, case-insensitively`() {
        val meds = listOf("Kelcillin", "Fendorol", "Norvaformin", "ZolvaX", "Zolvastatin", "kelcillin", "FENDOROL")
            .map { ParsedMedication(it, "10mg", 1, 7) }
        assertTrue(dropFabricatedMedications(meds, meds.joinToString(" ") { it.name }).isEmpty())
    }

    // isGroundedInPrescriptionLineContext / groundNumericFields — Phase 2 Tasks 1, 2, 4, real
    // 2026-09-24 Phase D findings: a name can be 100% present in the OCR text without being part
    // of a real prescription line at all (a patient's own printed name, or an AI-generator's own
    // UI text), and a genuinely real drug's own timesPerDay/durationDays can be invented outright
    // even though the name itself is real. Both closed the same way: search a fixed character
    // window around the name's own match for real prescription-line evidence (a dose unit, a
    // dosing pattern, a frequency code, a dosage-form word).

    @Test
    fun `a real drug name adjacent to a dose unit is grounded`() {
        assertTrue(isGroundedInPrescriptionLineContext("tab. metformin 500mg 1-0-1 (bd) x90 days", "metformin"))
    }

    @Test
    fun `a patient's own name with no nearby dose evidence is not grounded (real D10 finding)`() {
        val ocrText = "green park clinic, bangalore dr. suresh kumar patient: anitha reddy age/sex: " +
            "24/f date:22/09/2026 diagnosis: common cold vitals: temp 99.0 f r 1. tab. cetirizine 10mg"
        assertFalse(isGroundedInPrescriptionLineContext(ocrText, "anitha reddy"))
    }

    @Test
    fun `an AI-generator UI sentence with no nearby dose evidence is not grounded (real D12 finding)`() {
        val ocrText = "advantage 11:20 am here is the generated mock prescription image: image generated " +
            "by gemini sunrise family clinic, bangalore patient: neha kaboor age/sex: 31/f " +
            "date: 24/09/2026 diagnosis: migraine vitals: bp 116/74"
        assertFalse(isGroundedInPrescriptionLineContext(ocrText, "here is the generated mock prescription image"))
    }

    @Test
    fun `dropFabricatedMedications now drops a patient-name fabrication via the grounding check`() {
        val ocrText = "green park clinic, bangalore dr. suresh kumar patient: anitha reddy age/sex: " +
            "24/f date:22/09/2026 diagnosis: common cold vitals: temp 99.0 f r 1. tab. cetirizine 10mg"
        val meds = listOf(
            ParsedMedication("Cetirizine", "10mg", 1, 5),
            ParsedMedication("Anitha Reddy", "10mg", 1, 90),
        )
        assertEquals(listOf(ParsedMedication("Cetirizine", "10mg", 1, 5)), dropFabricatedMedications(meds, ocrText))
    }

    @Test
    fun `dropFabricatedMedications now drops a chrome-noise fabrication via the grounding check`() {
        val ocrText = "advantage 11:20 am here is the generated mock prescription image sunrise family " +
            "clinic, bangalore patient: neha kaboor 1. tab. naproxen 250mg 1-0-1 x5 days"
        val meds = listOf(
            ParsedMedication("Naproxen", "250mg", 2, 5),
            ParsedMedication("Advantage 11", "20mg", 2, 10),
        )
        assertEquals(listOf(ParsedMedication("Naproxen", "250mg", 2, 5)), dropFabricatedMedications(meds, ocrText))
    }

    @Test
    fun `groundNumericFields corrects invented timesPerDay and durationDays to text-derived values (real D04 finding)`() {
        // D04's real finding: the text plainly reads "OD x 90 days" but Gemma output 3x/day for
        // 10 days — a correctly-named, genuinely real drug with fully invented numbers.
        val ocrText = "1.tab. amlodipine 5mg -0-0-1(od)x 90 days"
        val meds = listOf(ParsedMedication("Amlodipine", "5mg", 3, 10))
        assertEquals(listOf(ParsedMedication("Amlodipine", "5mg", 1, 90)), groundNumericFields(meds, ocrText))
    }

    @Test
    fun `groundNumericFields derives timesPerDay from a dosing pattern`() {
        val ocrText = "1.tab. metformin 500mg-1-0-1x90 days"
        val meds = listOf(ParsedMedication("Metformin", "500 mg", 1, 7))
        val grounded = groundNumericFields(meds, ocrText).single()
        assertEquals(2, grounded.timesPerDay)
        assertEquals(90, grounded.durationDays)
    }

    @Test
    fun `groundNumericFields derives timesPerDay from a bare frequency code when no dosing pattern is present`() {
        val ocrText = "tab. glimepiride 2mg qid x 30 days"
        val meds = listOf(ParsedMedication("Glimepiride", "2mg", 1, 7))
        val grounded = groundNumericFields(meds, ocrText).single()
        assertEquals(4, grounded.timesPerDay)
        assertEquals(30, grounded.durationDays)
    }

    @Test
    fun `groundNumericFields falls back to the safe default when no pattern exists nearby at all`() {
        val ocrText = "tab. azithromycin 500mg"
        val meds = listOf(ParsedMedication("Azithromycin", "500mg", 3, 10))
        val grounded = groundNumericFields(meds, ocrText).single()
        assertEquals(1, grounded.timesPerDay)
        assertEquals(7, grounded.durationDays)
        // Placeholders only: the card asks for both.
        assertEquals(false, grounded.timesPerDayRead)
        assertEquals(false, grounded.durationRead)
    }

    @Test
    fun `groundNumericFields keeps the numbers of a medication whose name isn't found, but marks them unread`() {
        val meds = listOf(ParsedMedication("Ibuprofen", "400mg", 2, 5))
        assertEquals(listOf(ParsedMedication("Ibuprofen", "400mg", 2, 5, timesPerDayRead = false, durationRead = false)), groundNumericFields(meds, "completely unrelated text"))
    }

    // Verbatim real-capture OCR text (unicode noise, AI-generator chrome and all) from the actual
    // Phase D real-hardware findings these checks were built from — not paraphrased fixtures —
    // pulled directly from phase_d/logs/paddleocr_full/*.accepted.log, 2026-09-24.

    @Test
    fun `real D10_average capture — patient name fabrication is dropped, real drug stays if present`() {
        val ocrText = "鸡\nPreview\nFile\nEdit\nView\nGo\nTools\nWindow\nHelp\n23m: Maverick -…\nbox\nM\nC\n0\n小\n一\n" +
            "q\n8\nTnU\n清\n营\n□\nimage_17f9dc01.jpg\nQQ\n0\na\ni\nQv Search\n口*n\n日\n=√√ Aav \n" +
            "GREEN PARK CLINIC, Bangalore\nDr. Suresh Kumar, MBBS, MD\nPatient: Anitha Reddy \n" +
            "Age/Sex: 24/F Date:22/09/2026\nDiagnosis: Common Cold\nVitals: Temp 99.0 F\nR\n" +
            "1. Tab.Ceiimg—-()×\nDr.S.Kumar\nC2OBNA\n88\n0"
        val meds = listOf(ParsedMedication("Anitha Reddy", "10mg", 1, 90))
        assertTrue(dropFabricatedMedications(meds, ocrText).isEmpty())
    }

    @Test
    fun `real D12_average capture — chrome-noise fabrication is dropped`() {
        val ocrText = "0\nAdvantage 11:20 AM\nHere is the generated mock prescription image:\n" +
            "Image Generated by Gemini ①\n回\nSUNRISE FAMILY CLINIC, Bangalere.\nDx. Arvind Rao.\n" +
            "Patient: Neha Kaboor\nAge/Sex: 31/F\nDate: 24/09/2026\nDiagnosis: Migraime\n" +
            "Vitals: BP 116/74\nVx:N\nAdie:\nDr. A. Rag:\nHere's vour fnal image!\nAska Question\nT日"
        val meds = listOf(
            ParsedMedication("Advantage 11", "20mg", 2, 10),
            ParsedMedication("Here is the generated mock prescription image: Image Generated by Gemini ①", "11mg", 1, 10),
        )
        assertTrue(dropFabricatedMedications(meds, ocrText).isEmpty())
    }

    @Test
    fun `real D04_clear capture — groundNumericFields corrects Amlodipine's invented numbers`() {
        val ocrText = "</> Mock prescriptions·MD\nCopy\nD04_clearjpg\nGREEN PARK CLINIC, Bangalore\n" +
            "Dr. Suresh Kumar, MBBS, MD (Cardiology)\nReg. No. KMC-65120\nPatient: Kavita Joshi\n" +
            "Age/Sex: 58/F\nPhone: 9871234567\nDate: 16/09/2026\nDiagnosis: Essential Hypertension\n" +
            "Vitals: BP 152/94 Pulse 80\nRX:\n1.Tab. Amlodipine 5mg -0-0-1(oD)x 90 days\n" +
            "2.Tab.Telmisartan 40mg-1-0-0(oD) x 90 days\nAdvice:Redce saltintakemnitor weeky,reve afterdays.\n" +
            "Dr. S. Kumar\nPHONE BAIT: yes\nD05_clear.jpg"
        // Real Gemma output for this exact capture: Amlodipine came out as 1x/90 days (correct,
        // unlike the earlier Tesseract-run capture of the same document which fabricated 3x/10
        // days) — this test locks in that groundNumericFields would have corrected it either way.
        val meds = listOf(ParsedMedication("Tab. Amlodipine", "5mg", 3, 10))
        val grounded = groundNumericFields(meds, ocrText).single()
        assertEquals(1, grounded.timesPerDay)
        assertEquals(90, grounded.durationDays)
    }

    // looksLikePhoneNumberOrId / the second real fabrication pattern found 2026-09-22, on the
    // retest after the fix above: the patient's own printed name and phone number, extracted as
    // a fake medication. Both genuinely appear in the OCR text, so the name-substring check alone
    // can't catch it — the dose field is what's structurally impossible for a real medication.

    @Test
    fun `drops a medication whose dose is the patient's own phone number (real 2026-09-22 finding)`() {
        val ocrText = "ILANSEZHIYAN JAYARAMAN 9876501234\nAVAS 10MG TB 10's(Atorvastatin)\nOnce in a day night (0-0-1) - Orally - After food - for 90 days"
        val meds = listOf(
            ParsedMedication("JAYARAMAN", "9876501234", 1, 5),
            ParsedMedication("AVAS", "10mg", 1, 90),
        )
        assertEquals(listOf(ParsedMedication("AVAS", "10mg", 1, 90)), dropFabricatedMedications(meds, ocrText))
    }

    @Test
    fun `looksLikePhoneNumberOrId is true for a bare 7+ digit run regardless of separators`() {
        assertTrue(looksLikePhoneNumberOrId("9876501234"))
        assertTrue(looksLikePhoneNumberOrId("98-7650-1234"))
        assertTrue(looksLikePhoneNumberOrId(" 9876501 "))
    }

    @Test
    fun `looksLikePhoneNumberOrId is false for realistic doses, including purely numeric short ones`() {
        assertEquals(false, looksLikePhoneNumberOrId("500mg"))
        assertEquals(false, looksLikePhoneNumberOrId("10mg"))
        assertEquals(false, looksLikePhoneNumberOrId("1000 IU"))
        assertEquals(false, looksLikePhoneNumberOrId("0-0-1"))
        // Short bare numbers (a real, if unusual, way a dose is sometimes written) stay under
        // the length-7 bar rather than being swept up with genuine phone numbers.
        assertEquals(false, looksLikePhoneNumberOrId("500"))
    }

    // phase_d/FROZEN_REPLAY_RESULTS.md E3 — verbatim OCR text from the 2026-10-29 frozen capture
    // set (phase_d/frozen/<doc>/<capture>.ocr.txt), not paraphrased. Each is a capture where the
    // production whole-document prompt extracted the clinic name instead of the drug.

    // D05_c1: "HORAMAVU HEALTH CENTER" 10mg proposed by Gemma, Paracetamol missed, all 3 captures.
    private val d05c1 = "HORAMAVU HEALTH CENTER, Bangalore\nDr. Meena Iyer, MBBS\nReg. No. KMC-71904\nPatient: Deepak Menon\nAge/Sex: 41/M\nDate: 17/09/2026\nDiagnosis: Viral Fever\nVitals: Temp 101.2 F Pulse 94\nRx\n1.Tab. Paracetamol 650mg-1-0-1 (BD)×5 days\nAvice\nDr. M. Iyer"

    // D04_c1: "Green Park CliniC" with dose "Dr. Suresh Kumar"; Telmisartan missed in all 3 captures.
    private val d04c1 = "GREEN PARK CLiniC, Bangalore\nDr. Suresh Kumar, MBBS, MD (Cardiology)\nReg. No. KMC-65120\nPatient: Kavita Joshi\nAge/Sex: 58/F\nPhone: 9871234567\nDate: 16/09/2026\nDiagnosis: Essential Hypertension\nVitals: BP 152/94 Pulse 80\nRx\n1. Tab.Amlodipine 5mg -0-0-1 (OD)× 90 days\n2.Tab. Telmisartan 40mg -1-0-0 (OD)× 90 days\nAdvice: Reduce salt intake, monitor BP weekly, review after 90 days.\nDr.S. Kumar"

    // D08_c3 (handwritten): OCR split each Rx line into fragments.
    private val d08c3 = "HORAMAVU HEALTH CENTER, Bangalore\nDr. Meena lyer\nPatien: LAKSHmT P∠LA1\nAgersex: 61/F\nDate:  20/09/2026\nDiagnosis: OSTEOARTHRI TIS CKNEE\nvitals: BP 124/80\nRx\n1. TAB SHELCAL 5OOmg\n-1-0-0(0D)\n×60 days\n2. TAB ACEC2OFENAC 1OOmG-1-O-1CBD)\n×10 days\nADUICE :. LIGHT EXERCISE\nM.Iyer"

    // D07_c1 / D13_c2 (handwritten): the Rx line was never detected by OCR at all.
    private val d07c1 = "GREEN PARK CLiNIC, Bangalore\nDr. Suresh Kumar\nReg. No. KMC-65120\nPatient: MOHAMMED FARHAN\nAge/sex: 46/m\nPhone: 9900556677\nDate: 19/0912026\nDiagnosis: TPE 2 DIA BETES MELLITUS\nvitals: BP 130/84\nRx\nRediew afleo 30 days\nS. Kumag"
    private val d13c2 = "SUNRISE FAMILY CLINiC, Bangalore\nDr. Arvind Rao\nPatien: Granesh Jager\nAge/sex: 331m\nPhone: 9900123456\nDate: 2510912026\nDiagnosis:\nURTI\nVitals:\nTemp 99.8\nRx\nA. Rao"

    @Test
    fun `selectRxLines on real D05 keeps the drug line and its neighbours, never the clinic header`() {
        assertEquals("Rx\n1.Tab. Paracetamol 650mg-1-0-1 (BD)×5 days\nAvice", selectRxLines(d05c1))
    }

    @Test
    fun `selectRxLines on real D04 keeps both drug lines, so the second drug is in the prompt`() {
        val selected = selectRxLines(d04c1)!!
        assertEquals(
            "Rx\n1. Tab.Amlodipine 5mg -0-0-1 (OD)× 90 days\n2.Tab. Telmisartan 40mg -1-0-0 (OD)× 90 days\n" +
                "Advice: Reduce salt intake, monitor BP weekly, review after 90 days.",
            selected,
        )
        assertFalse(selected.contains("GREEN PARK"))
        assertFalse(selected.contains("Suresh Kumar"))
    }

    @Test
    fun `selectRxLines on real D08 re-joins OCR-split handwritten fragments via the context window`() {
        assertEquals(
            "Rx\n1. TAB SHELCAL 5OOmg\n-1-0-0(0D)\n×60 days\n2. TAB ACEC2OFENAC 1OOmG-1-O-1CBD)\n×10 days",
            selectRxLines(d08c3),
        )
    }

    @Test
    fun `selectRxLines finds nothing when OCR never detected the Rx line (real D07, D13)`() {
        // Nothing to extract from: line-scoped extraction generates nothing rather than falling
        // back to the header-only text the whole-document prompt fabricates from.
        assertEquals(null, selectRxLines(d07c1))
        assertEquals(null, selectRxLines(d13c2))
    }

    @Test
    fun `selectRxLines ignores vitals, dates, phone numbers and registration numbers`() {
        assertEquals(null, selectRxLines("Vitals: BP 138/86 Pulse 78 Temp 98.4 F\nDate: 12/09/2026\nPhone: 9845112233\nReg. No. KMC-88213"))
    }

    @Test
    fun `applyBackstop levels on real D05 output - only FULL drops the clinic name`() {
        val parsed = listOf(ParsedMedication("Horamavu Health Center", "10mg", 1, 5))
        assertEquals(parsed, applyBackstop(BackstopLevel.NONE, parsed, d05c1))
        assertEquals(parsed, applyBackstop(BackstopLevel.STOPLIST_ONLY, parsed, d05c1))
        assertEquals(emptyList<ParsedMedication>(), applyBackstop(BackstopLevel.FULL, parsed, d05c1))
    }

    @Test
    fun `applyBackstop STOPLIST_ONLY drops a bare form word but keeps an ungrounded name`() {
        val parsed = listOf(ParsedMedication("Cap.", "40mg", 1, 14), ParsedMedication("ZolvaX", "10mg", 1, 90))
        assertEquals(listOf(ParsedMedication("ZolvaX", "10mg", 1, 90)), applyBackstop(BackstopLevel.STOPLIST_ONLY, parsed, d05c1))
    }

    @Test
    fun `applyBackstop FULL equals the production drop-then-ground sequence`() {
        val parsed = listOf(ParsedMedication("Metformin", "500mg", 1, 90), ParsedMedication("Medications", "500mg", 3, 10))
        val ocr = "Rx\n1. Tab. Metformin 500mg — 1-0-1 (BD) × 90 days"
        assertEquals(groundNumericFields(dropFabricatedMedications(parsed, ocr), ocr), applyBackstop(BackstopLevel.FULL, parsed, ocr))
        assertEquals(listOf(ParsedMedication("Metformin", "500mg", 2, 90)), applyBackstop(BackstopLevel.FULL, parsed, ocr))
    }

    @Test
    fun `groundNumericFields on real D08 keeps the drug's own duration, not the neighbour's`() {
        // Real 2026-10-29 E2 finding: Gemma output Aceclofenac with the correct 10 days, and the
        // old ±50-char grounding window reached back into Shelcal's split "×60 days" fragment and
        // replaced it with 60. The segment now reads forward from the name only.
        val grounded = groundNumericFields(listOf(ParsedMedication("TAB ACEC2OFENAC", "1OOmG-1-O-1CBD", 1, 10)), d08c3)
        assertEquals(10, grounded.single().durationDays)
    }

    @Test
    fun `groundNumericFields reads each drug's own line on a tightly written typed prescription`() {
        // Verbatim shape of D15 / D01 / D03 (Milestone 2 replay): the previous line's pattern sat
        // within 50 characters of the next drug's name.
        val ocr = "Rx\n3. Tab Amlodipine 5mg -0-0-1 (01) x 90 days\n2. Tab Avas 10 mg - 0-0-1 (OD) x 90 days\n" +
            "1. Tab- Metformin 500mg - 1-0-1 (BD) x 90 days\nReview aftes 90 days"
        val parsed = listOf(ParsedMedication("Avas", "10 mg", 2, 90), ParsedMedication("Metformin", "500mg", 1, 90))
        assertEquals(
            listOf(ParsedMedication("Avas", "10 mg", 1, 90), ParsedMedication("Metformin", "500mg", 2, 90)),
            groundNumericFields(parsed, ocr),
        )
        val d03 = "Rx\n1. Tab. Azithromycin 500mg — 1-0-0 (OD) x 3 days\n2. Tab. Cetirizine 10mg — 0-0-1 (OD) x 5 days"
        assertEquals(5, groundNumericFields(listOf(ParsedMedication("Cetirizine", "10mg", 1, 3)), d03).single().durationDays)
    }

    @Test
    fun `groundNumericFields reads a zero OCR'd as the letter O in a dosing pattern`() {
        val ocr = "Rx\n1. TAB AVAS 10mg - O-0-1 x 30 days"
        assertEquals(1, groundNumericFields(listOf(ParsedMedication("AVAS", "10mg", 2, 30)), ocr).single().timesPerDay)
    }

    @Test
    fun `groundNumericFields takes the agreed duration when a line states none`() {
        // D11: Losartan's line has no dosing at all; every stated duration is 90 days.
        val ocr = "Rx\n3. TAB LOSARTAN 50 mg\n2. TAB METFORMIN 500mg - 1-0-1 (BD) x 90 days\n1. TAB AVAS 10mg - 0-0-1 (OD) x 90 days"
        // Duration from the agreement; frequency unread, so the card asks (no silent once a day).
        assertEquals(ParsedMedication("LOSARTAN", "50 mg", 1, 90, timesPerDayRead = false), groundNumericFields(listOf(ParsedMedication("LOSARTAN", "50 mg", 2, 90)), ocr).single())
        // Durations that differ give no consensus: the safe default stays.
        val mixed = "Rx\n1. Tab A 5mg\n2. Tab Bee 10mg - 1-0-1 x 5 days\n3. Tab Cee 1mg - 1-0-0 x 30 days"
        assertEquals(7, groundNumericFields(listOf(ParsedMedication("A", "5mg", 1, 5)), mixed).single().durationDays)
        // A single other line's duration is not a consensus.
        val single = "Rx\n1. Tab Ay 5mg\n2. Tab Bee 10mg - 1-0-1 x 5 days"
        assertEquals(7, groundNumericFields(listOf(ParsedMedication("Ay", "5mg", 1, 5)), single).single().durationDays)
    }

    @Test
    fun `medicationSegment ends at the next numbered item but not at a dosing pattern's bracket`() {
        val text = "metformin 500mg (1-0-1) x 90 days 2. tab avas 10mg"
        assertEquals(" 500mg (1-0-1) x 90 days ", medicationSegment(text, 0, "metformin".length))
        // Verbatim D10 / D13 handwritten frequency codes in brackets.
        val d10 = "1. tab cetirizine 10mg - 0-0-1 (0.1) x 5 days s. kumar"
        assertEquals(5, groundNumericFields(listOf(ParsedMedication("CETIRIZINE", "10mg", 1, 7)), d10).single().durationDays)
        val d13 = "10 tab azithromycin 500 mg - 1-0-0(01) x 3 days a. rao"
        assertEquals(3, groundNumericFields(listOf(ParsedMedication("Azithromycin", "500 mg", 1, 7)), d13).single().durationDays)
    }

    // --- FULL_TOLERANT backstop prototype (phase_d/FROZEN_REPLAY_RESULTS.md, Fix 1 follow-up) ---
    // Verbatim rotated-crop OCR text (C7, build 099e403) and verbatim model outputs.

    private val d14RotatedOcr = "GREEn PARK CLIniC, Bangalore\nDr. Suresh Kumar\nPatient: Fat'na Sheikh\nAge/sex: 28/\n" +
        "Date:  26109/ 2026\nDiagnosis: UTT\nvitals: Temp 9902\nRx\n1. Cap Nitrofurantonin 10omg-1-0-1 (B)\u00d75day\nS. klemar"
    private val d12RotatedOcr = "SUNRISE FAMILY CLINiC, Bangalore\nDr. Arvind Rao\nPatient: NEHA KAPOOR\nAge/sex:31F\n" +
        "Date: 24109/2026\nDiagnosis:  MiGRAINE\nvitals: BP 11674\nRx\n1\u3002 TAB NAPROxEN 250 mg -1-0-1 (BD)\u00d75days\n" +
        "ADUICE: AVOID TRIGGERS, ADEQUATE SLEEP\nA. Rao"

    @Test
    fun `tolerant backstop keeps Gemma's correctly spelled drug that FULL drops on D14`() {
        val gemma = listOf(ParsedMedication("Cap Nitrofurantoin", "10mg", 1, 5))
        assertTrue(applyBackstop(BackstopLevel.FULL, gemma, d14RotatedOcr).isEmpty())
        assertEquals(
            listOf(ParsedMedication("Nitrofurantoin", "10mg", 2, 5)), // 1-0-1 and x5 day from the matched line
            applyBackstop(BackstopLevel.FULL_TOLERANT, gemma, d14RotatedOcr),
        )
    }

    @Test
    fun `tolerant backstop keeps Qwen's near-miss and fused-form names`() {
        val d12 = applyBackstop(BackstopLevel.FULL_TOLERANT, listOf(ParsedMedication("Naproxin", "250mg", 1, 5)), d12RotatedOcr)
        assertEquals(listOf(ParsedMedication("Naproxin", "250mg", 2, 5)), d12)
        val d14 = applyBackstop(BackstopLevel.FULL_TOLERANT, listOf(ParsedMedication("CapNitrofuratonin", "10mG", 1, 5)), d14RotatedOcr)
        assertEquals(listOf(ParsedMedication("Nitrofuratonin", "10mG", 2, 5)), d14)
    }

    @Test
    fun `tolerant backstop still drops names absent from the OCR text and clinic header text`() {
        val out = applyBackstop(
            BackstopLevel.FULL_TOLERANT,
            listOf(
                ParsedMedication("Korla", "500mg", 3, 10), // not in the text at all
                ParsedMedication("Sunrise Family Clinic", "10mg", 1, 5), // in the text, no Rx evidence nearby
                ParsedMedication("ZolvaX", "10mg", 1, 90), // few-shot placeholder
            ),
            d12RotatedOcr,
        )
        assertTrue(out.toString(), out.isEmpty())
    }

    @Test
    fun `tolerant backstop known gap - real words on an Rx-evidence line still pass`() {
        // Qwen's verbatim D12/D14 extras: the advice line and the doctor's signature sit within the
        // evidence window of the real Rx line. Documented, not fixed: this needs a drug lexicon.
        val out = applyBackstop(
            BackstopLevel.FULL_TOLERANT,
            listOf(ParsedMedication("Aduice", "avoid trigggers", 1, 1)),
            d12RotatedOcr,
        ) + applyBackstop(BackstopLevel.FULL_TOLERANT, listOf(ParsedMedication("klemar", "", 1, 5)), d14RotatedOcr)
        assertEquals(listOf("Aduice", "klemar"), out.map { it.name })
    }

    @Test
    fun `short names must match exactly under the tolerant backstop`() {
        val ocr = "Rx\n1. TAB AVAZ 10mg 0-0-1 (OD) x90 days"
        assertTrue(applyBackstop(BackstopLevel.FULL_TOLERANT, listOf(ParsedMedication("Avas", "10mg", 1, 90)), ocr).isEmpty())
        assertEquals(0, nameEditTolerance(4))
        assertEquals(1, nameEditTolerance(7))
        assertEquals(2, nameEditTolerance(8))
    }

    @Test
    fun `stripLeadingDosageForm removes a form word but never cuts a real drug name`() {
        assertEquals("Metformin", stripLeadingDosageForm("Tab Metformin"))
        assertEquals("Amoxicillin", stripLeadingDosageForm("CAP. Amoxicillin"))
        assertEquals("Nitrofuratonin", stripLeadingDosageForm("CapNitrofuratonin"))
        assertEquals("Captopril", stripLeadingDosageForm("Captopril"))
        assertEquals("CAPTOPRIL", stripLeadingDosageForm("CAPTOPRIL"))
        assertEquals("Tab", stripLeadingDosageForm("Tab"))
        assertEquals("Tab D3", stripLeadingDosageForm("Tab D3")) // under 4 letters would remain
    }

    @Test
    fun `levenshtein distances`() {
        assertEquals(0, levenshtein("naproxen", "naproxen"))
        assertEquals(1, levenshtein("naproxin", "naproxen"))
        assertEquals(1, levenshtein("nitrofurantoin", "nitrofurantonin"))
        assertEquals(3, levenshtein("", "abc"))
    }

    // 2026-12-04 dosing work — verbatim grounding text from the Milestone 2 replay
    // (phase_d/logs/qwen2vl_integration/M2_hybrid_full_v2_segment_grounding.jsonl).

    private val d09c2 = "GREEN PARK CLINiC, Bangalore\nDr. Suresh Kumar\nPatient: RAJESH GUPTA\nAge/sex: 39/m\nDate:9845998877\n" +
        "Diagnosis: ACID REFLUX, SKIN INFECTION\nvitals: TEmp 9906 F\nRx\n1. CAP PANTOPRAZOLE 40mg\n2. CAP AMOXICILLIN 500 MG\n" +
        "-1-0-0 × 14 days\n1 - 1 - 1 x 7 days\nAdvice: Elevate leg, Review in 5 days\nA.Rao"

    @Test
    fun `names first, doses after - the card asks for each drug instead of guessing (D09)`() {
        val meds = listOf(ParsedMedication("Pantoprazole", "40mg", 1, 14), ParsedMedication("Amoxicillin", "500mg", 1, 7))
        // M2 c2 (written order), M2 c3 (name lines swapped), M1 c1 (both swapped), M1 c2 (dose
        // lines swapped): the line order can't tell these apart, so no pairing is trusted.
        val c3 = "vitals: temp 99.6 f\n2. CAP AMOXICILLIN 500 mg\n1. CAP PANTOPRAZOLE 40MG\nrx\n" +
            "-1-0-0 × 14 days\n<|box_start|>(1,13),(996,995)<|box_end|>\n1 - 1 - 1 x 7 days\nADVICE: ELEVATE LEG"
        val m1c1 = "Vitals:\n2. CAP AMOXICILLIN 500 MG\n1. CAP PANTOPRAZOLE 40 mg\nRx\n-1-1-1 × 7 days\n-1-0-0 x 14 days\nAdvice: Elevate leg"
        val m1c2 = "vitals:\n1.  CAP PANTOPRAZOLE 40 mg\n2. CAP AMOXICILLIN 500 mg\nRx\n-1 -1 -1 x 7 days\n-1-0-0 × 14 days\nAdvice: Elevate leg"
        for (text in listOf(d09c2, c3, m1c1, m1c2)) {
            val grounded = groundNumericFields(meds, text)
            assertTrue(text, grounded.none { it.timesPerDayRead || it.durationRead })
        }
    }

    @Test
    fun `drugs with their own dosing, or a single drug without, are never held back`() {
        val d15 = "Rx\n3. Tab Amlodipine 5mg -0-0-1 (01) x 90 days\n2. Tab Avas 10 mg - 0-0-1 (OD) x 90 days\n1. Tab- Metformin 500mg - 1-0-1 (BD) x 90 days"
        assertTrue(unpairedDoseLines(listOf(ParsedMedication("Amlodipine", "5mg", 1, 90), ParsedMedication("Metformin", "500mg", 2, 90)), d15).isEmpty())
        val d08 = "Rx\nshelcal 500mg\n- 1 - 0 - 0 ( 0 D )\nx 60 days\n2. TAB ACECLOFENAC 100 mg - 1-0-1 (CBD)\n×10 days"
        assertTrue(unpairedDoseLines(listOf(ParsedMedication("shelcal", "500mg", 1, 60), ParsedMedication("ACECLOFENAC", "100mg", 2, 10)), d08).isEmpty())
        assertEquals(ParsedMedication("shelcal", "500mg", 1, 60), groundNumericFields(listOf(ParsedMedication("shelcal", "500mg", 1, 60)), d08).single())
    }

    @Test
    fun `a dosing pattern and frequency code that disagree make the card ask (D11)`() {
        // OCR read Metformin's 1-0-1 as 0-0-1 but kept (BD); the truth is twice a day.
        val ocr = "Vitals:\n2. TAB METFORMIN 500mg - 0-0-1 (BD) x 90 days\n1. TAB AVAS 10 mg - O-0-1 (OD) x 90 days\nRx\n3. TAB LOSARTAN 50 mg - 1-O- O (OD) x 90 days"
        val (met, avas, los) = groundNumericFields(
            listOf(ParsedMedication("METFORMIN", "500mg", 1, 90), ParsedMedication("AVAS", "10 mg", 1, 90), ParsedMedication("LOSARTAN", "50 mg", 1, 90)), ocr,
        )
        assertEquals(false, met.timesPerDayRead)
        assertTrue(avas.timesPerDayRead && los.timesPerDayRead)
        assertEquals(1, avas.timesPerDay); assertEquals(1, los.timesPerDay)
    }

    @Test
    fun `an unstated duration is asked for, not assumed (D08 c3)`() {
        val ocr = "Rx\n1. TAB SHELCAL 500mg\n-1-0-0(0D)\n8 x 60\n2. TAB ACECLOFENAC 100 mg - 1-0-1 (BD)\nx 10 days"
        val shelcal = groundNumericFields(listOf(ParsedMedication("SHELCAL", "500mg", 1, 7)), ocr).single()
        assertEquals(1, shelcal.timesPerDay); assertTrue(shelcal.timesPerDayRead)
        assertEquals(false, shelcal.durationRead)
    }
}
