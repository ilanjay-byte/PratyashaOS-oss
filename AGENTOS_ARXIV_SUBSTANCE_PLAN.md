# AgentOS — Plan to Clear arXiv's "Substantive Scholarly Content" Bar

**Trigger:** arXiv rejected submit/8057003 — "does not have sufficient original or substantive
scholarly research content." This plan is the constructive response: what to change, test, and
build before any resubmission. **No paper is being drafted under this plan yet** — every phase
below produces evidence or framing decisions first; drafting is the last step, not the first.

**Inputs this plan reconciles:**
- The chat-session diagnostic of the rejection (three likely drivers: N=1/no generalization,
  heuristic-not-theoretical grounding for τ, no controlled comparison experiment).
- The prior-art/competitive-landscape research report (2026-09-23): confirms the "Wix" paper
  (arXiv:2608.01050) as closest prior art to fail-closed registration, ranks AgentOS's three
  claimed contributions by defensibility, and recommends a filing/framing strategy.
- `AGENTOS_PROACTIVE_LAYER_PLAN.md` / `AGENTOS_PROACTIVE_BACKLOG.md`: the new proactive-layer work
  assessed separately in chat — verdict was that it does *not* by itself clear the bar, except for
  one thread (structured-extraction fabrication in the prescription feature) worth developing
  further. That thread is Phase D below.

---

## Phase A — Reframe Related Work and the novelty claim (low effort, do first)

No new engineering or testing required — this is a rewrite, and it directly addresses the
weakest-documented part of the original submission.

1. **Restructure Related Work into the three tiers the prior-art report recommends:**
   (i) GUI-automation agents (AutoDroid/-V2, AppAgent, Mobile-Agent, UI-TARS) — AgentOS bypasses
   app UI entirely; (ii) on-device intent/function-calling (DroidCall, Octopus v2, TinyAgent) —
   AgentOS generalizes single-function calling into a full OS orchestration layer; (iii) on-device
   agentic systems (PowerLens, XPerT, Personal LLM Agents survey) — AgentOS adds the six-layer
   architecture + classify-then-route + confidence-gated registration none of them combine.
2. **Add an explicit, honest distinguishing paragraph against arXiv:2608.01050 (Wix).** State
   plainly that it is the closest prior art to fail-closed capability registration, then name the
   two real differences: (a) Wix gates on deterministic boolean account-state predicates; AgentOS
   gates on a tunable numeric confidence threshold τ over backing data-source quality — a
   probabilistic signal, not a business rule; (b) Wix is server-side for one cloud product; AgentOS
   is an on-device Android OS layer registering heterogeneous native capabilities. This is the
   single most important honesty fix — the original paper's Related Work gap is very likely part
   of why "original content" was judged insufficient.
3. **Cite the other near-neighbors precisely, not just the closest one:** ScopeGate / "Capability
   Gates Are Not Authorization" (arXiv:2606.28679, per-call authorization, not pre-inference
   exclusion) and OpenAI/Anthropic deferred tool-loading (context-size motivated, not
   confidence-motivated). Naming *why each one doesn't cover AgentOS's specific claim* is what
   "substantive" Related Work looks like — a list of citations with no differentiation reads as
   padding, which may itself have contributed to the rejection.
4. **Reposition the paper's own novelty claim as the integrated system, not any single mechanism**
   (the report's recommendation #5). Each individual mechanism (confidence-gated registration,
   device_profile.json, sensor-escalation tiers) has close prior art on its own; say so, and make
   the combination — classify→route→gate→execute on-device across six named layers — the actual
   claimed contribution.

**Output of this phase:** a revised Related Work section and a one-paragraph "what AgentOS
actually claims" framing, ready to slot into the existing `main.tex`. Still not submission-ready
on its own — Phases B-D are what supply the "substantive" evidence Related Work alone can't.

---

## Phase B — Generalization evidence (closes the N=1 gap)

This is the most likely single cause of the rejection on its own: every claim in the original
paper and in the proactive-layer work is validated on one Samsung F34 unit.

1. **Get at least one more physically distinct Android device** (different SoC tier, different
   RAM ceiling — doesn't need to be expensive; a second used/borrowed device in a different price
   class is enough to turn "N=1" into "N=2, different hardware profiles") and replicate:
   - Fail-closed capability registration behaving correctly under that device's own
     `device_profile.json`.
   - At minimum the core executor pass rate (the F34's 13/17 baseline), so the paper can report a
     range/comparison instead of one number.
2. **If a second device is not obtainable in a reasonable timeframe**, the fallback is not to skip
   this phase but to substitute *breadth within the one device*: replace every "one real photo /
   one real run" claim with a small repeated trial across varied real-world conditions (see Phase D
   for the prescription case specifically) and report it as a distribution (mean/range), not a
   single anecdote. This weakens the fix versus a real second device but is strictly better than
   what's in the paper today.
3. **Decision point:** if a second device is secured, Phase B becomes a real multi-device
   generalization section (the single strongest addition available). If not, note the limitation
   explicitly in the paper rather than implying broader validation than actually happened — an
   honest, stated limitation reads as far more "substantive" to a reviewer than a silent gap.

---

## Phase C — Formal grounding for the τ threshold (closes the "heuristic, not theory" gap)

Every confidence threshold in the codebase today (the fail-closed registration τ, and the
proactive layer's own `OCR_CONFIDENCE_THRESHOLD = 0.55`) is described in its own source/plan docs
as "a reasoned first draft, not yet empirically calibrated." That admission is honest engineering
practice but is exactly the kind of thing an arXiv reviewer reads as "not substantive."

1. **Reframe τ as a selective-classification / conformal-prediction problem**, not an arbitrary
   cutoff: the system is choosing to abstain from offering a tool (or from trusting an extraction)
   when confidence is below a threshold, trading coverage (how often the tool is offered/trusted)
   against risk (how often a wrong offer/trust happens). This is a well-established framing with
   real literature to cite — it turns "we picked 0.55" into "we calibrated τ against a
   coverage-risk curve," which is a legitimate methodological contribution on its own, however
   small.
2. **Produce an actual calibration curve**, not a single number: sweep τ across a range against
   the labeled test set from Phase D and plot/report false-inclusion rate vs. coverage. Pick the
   deployed value off that curve and say so in the paper, instead of stating a fixed constant with
   no derivation.
3. Apply the same treatment to the original paper's registration-gate τ if a comparable calibration
   set can be constructed for it (may require more data-source-confidence scenarios than currently
   logged — flag as open if infeasible in this pass, don't fabricate a curve).

**Status (2026-10-23): items 1-2 DONE for the OCR gate; item 3 still open.** Full record in
`phase_d/calibration/RESULTS.md` (curve: `risk_coverage.svg`; regenerate with
`phase_d/calibrate_threshold.py`). Each of the 92 logged captures (40 Tesseract, 52 PaddleOCR) is
labelled at the OCR level — are all ground-truth medication names recoverable from the OCR text —
and τ is swept per engine for coverage vs selective risk:

- **Tesseract: 0.55 is validated as the knee** (AUROC 0.91; risk 0.60 → 0.22, 12% of good
  captures rejected). Now a measured choice, not a guess.
- **PaddleOCR: the inherited 0.55 is a no-op** (accepts 98%). Its confidence still ranks captures
  (AUROC 0.84) but is compressed into 0.77-0.96; **τ 0.87** matches Tesseract-at-0.55's risk (0.22)
  at half the false-reject rate (6%). **Applied 2026-10-23** (`MedicineScheduleMemory.
  OCR_CONFIDENCE_THRESHOLD = 0.87f`); not yet re-verified on device.
- **A document-level τ has a residual-risk floor (≈0.2)** because PaddleOCR's confidence is a
  character-weighted mean (`PaddleOcrEngine.kt:244-247`) that one garbled drug line barely moves.
  The structural fix — gate on the minimum confidence over Rx lines — needs per-line logging and a
  fresh capture pass to evaluate. This is itself a paper-worthy point: the gate's *granularity*,
  not just its threshold, determines achievable risk.

Original status (2026-09-24): still open. Phase D below produced two OCR-engine confidence
distributions (Tesseract's, wide and gate-sensitive; PaddleOCR's, tight and consistently
0.83-0.96) but neither has been swept into an actual coverage-risk curve yet — the 0.55 constant
is unchanged and still undocumented as anything more than a reasoned guess in both engines' case.
This is now the single most tractable item left in this phase, since the real data to calibrate
against already exists in `phase_d/logs/`.

---

## Phase D — Controlled evaluation of the prescription-extraction fabrication finding

**Status (2026-10-23): final rerun scored — see the 2026-10-23 update below. Original status
(2026-09-24): substantially done, ahead of how this phase was originally scoped — see
`AGENTOS_HANDWRITTEN_PRESCRIPTION_OCR_PLAN.md` for the full record.** What actually happened over
one real-hardware session went further than the plan below asked for: instead of one ablation
across mitigation layers on a single OCR engine, two independent variables were varied (OCR engine:
Tesseract vs. PaddleOCR PP-OCRv5; extraction safety layer: six successive backstop versions across
Phases 0-5 of that plan) against the 15-document mock set (D01-D15; D16-D18 dropped from scope by
explicit user decision). The original three/four-condition ablation below is now superseded by
that richer, real result — this section is kept for its still-open items, not as the current task
list.

**The headline finding is stronger and more novel than what this plan originally asked for:**
swapping Tesseract for PaddleOCR fixed OCR outright (15/15 documents passed the 0.55 confidence
gate at 0.83-0.96, vs. Tesseract's frequent gate failures and 0.18-0.55 range on real handwriting —
matching independent published benchmarks, e.g. Tesseract's well-documented <40% accuracy on
cursive text) — but **correctly-extracted-medication rate went down, not up: 11/24 (46%) under
Tesseract vs. 6/24 (25%) under PaddleOCR**, on the identical ground truth. The reconciliation,
confirmed rather than assumed: removing the OCR bottleneck didn't introduce a new problem, it
removed the thing that had been *partially masking* Gemma's own extraction unreliability (several
Tesseract documents never reached extraction at all due to gate failures/crashes, so they never had
a chance to be scored as fabrication failures). A follow-up root-cause pass quantified this
precisely: **83% of all missed medications traced to one dominant, reproducible cause** — verbatim
few-shot-example regurgitation (the model echoing its own system-prompt's example drug instead of
the real one). This is a genuinely citable systems-research result in its own right — fixing an
upstream pipeline stage can fully expose, not solve, a downstream reliability ceiling — independent
of and arguably stronger than the originally-planned "three-condition ablation" framing.

**Also closed, real and unit-tested against verbatim real OCR text (not paraphrased fixtures):**
two previously-unknown, dangerous fabrication classes (patient-name-as-medication, AI-generator/UI
"chrome" text fabricated into a fake drug) unified under one new grounding check
(`isGroundedInPrescriptionLineContext` — requires real prescription-line evidence, a dose unit or
frequency code, near any candidate name/number before trusting it); a numeric-field grounding fix
for correct-drug-wrong-dose fabrication; and a native-level fix (a repetition-penalty sampler,
requiring an undocumented explicit prompt-priming step found via direct llama.cpp source reading)
that confirmed-suppresses the dominant regurgitation pattern on retest, honestly reported as
narrowing rather than solving the deeper recall problem.

**Update 2026-10-23: items 1 and 2 below are DONE** — full record in
`phase_d/logs/final_run/SUMMARY.md`. Final D01-D15 rerun against the fully-fixed build (HEAD
`6c12757`, real F34), scored with `phase_d/score_prescriptions.py`:

| Run | Matched (recall) | Fabricated in output | Precision | F1 |
|---|---|---|---|---|
| Tesseract, Phase 0 (9/24) | 11/24 (46%) | 5 | 69% | 0.55 |
| PaddleOCR, Phase 0-1 (9/24) | 6/24 (25%) | 4 | 60% | 0.35 |
| **PaddleOCR, Phase 0-5 (10/23)** | **5/24 (21%)** | **1** | **83%** | **0.33** |

The fully-fixed build's one "fabrication" is D06's benign combo-tablet split; otherwise **zero
non-real medications reached the proposal stage** — every unsafe class seen before (patient names,
AI-chrome, few-shot regurgitation, form abbreviations) was caught by the backstop. **But recall did
not recover: 10/15 documents yielded no real medication.** The dominant failure is now Gemma
extracting the clinic or doctor name as the drug (9 of 14 dropped outputs), often paired with the
real drug's correctly-copied dose — a name-to-value binding failure, not OCR: every document passed
the gate at 0.87-0.96, and D07's drug name was clean in the OCR text yet still missed. `ZolvaX`
regurgitation fell from 7/11 documents to 2/15 — suppressed, not eliminated. This *strengthens*
the bottleneck-shift finding below: with OCR effectively solved and fabrication fully contained,
small-model extraction recall is the sole remaining ceiling.

Caveats that must travel with these numbers (detail in `SUMMARY.md`): input was the typed
markdown test set photographed off a laptop screen — neither paper nor the generated images the
`paddleocr_full` run used, so not a strictly like-for-like rerun; test-set labels (`PHONE BAIT`,
filenames) were in every frame, unobserved in any scored output but once extracted as a "drug" on
out-of-scope D18; one capture per document, with a D15 retake showing run-to-run variance. A scorer
bug (trailing-punctuation names not matching the dropped list) was found and fixed during scoring;
both earlier runs re-score identically after the fix.

**What's still open before this is paper-ready evidence:**
1. ~~**A final, full D01-D15 rerun against the fully-fixed build**~~ — **DONE 2026-10-23**, above.
2. ~~**Formal precision/recall/F1/fabrication-rate numbers**~~ — **DONE 2026-10-23**, above. (The
   earlier hand-estimate for `paddleocr_full` of ≈67% precision was off; the scored figure is 60%.)
3. **The capture-method confound, already honestly flagged but not yet resolved:** D01-D10 were
   photographed off a screen (AI-image-generator UI chrome bled into OCR text on several
   documents, and was itself once fabricated into a fake medication) rather than genuine
   handwritten/printed paper as this plan's protocol specified. A clean, fully-paper-captured
   D01-D15 re-run would remove this as a reviewer-visible weakness; short of that, it needs to
   stay an explicit stated limitation in any writeup, not smoothed over. The 2026-10-23 final run
   did not resolve this — it used a third capture method (typed markdown on screen), so each of
   the three runs now differs in input as well as build.
4. ~~**Phase C's calibration curve**~~ — **DONE 2026-10-23**, see Phase C's status above.
5. A short related-work paragraph is now easier to write than when this plan was first drafted —
   the OCR-engine research spike already surfaced real citations (PP-OCRv5 technical report, an
   independent Tesseract-vs-handwriting benchmark) that belong in Related Work regardless of which
   paper this material ends up in (see Phase E).

---

## Phase E — Scope decision: fold in, or spin off as its own paper

Once Phase D produces real numbers, decide how to publish it:

- **Option 1 — fold into the AgentOS resubmission** as a new evaluation section. Risk: repeats the
  original submission's "kitchen sink, no single sharp contribution" shape that may have
  contributed to rejection.
- **Option 2 — spin off as a short, focused paper.** Given what Phase D actually produced, the
  sharper framing is no longer just "hallucination-resistant structured extraction" — it's the
  bottleneck-shift finding itself: *fixing OCR on-device exposes, rather than resolves, small-LLM
  extraction unreliability, and partial upstream failures can silently mask a downstream
  reliability problem's true scope.* That is a cleaner, more general, more citable single
  contribution than the original fabrication-filter framing, with AgentOS's prescription feature
  as the deployment context, not the subject.

**Recommendation: Option 2, now more strongly than before Phase D's real results came in** — but
this is still Ilan's call, flagged here rather than decided unilaterally, since it affects effort
allocation and timeline. The final rerun (Phase D, item 1 above) should happen before this decision
is locked in, since it determines what the actual headline number is.

**Update 2026-10-23:** the final rerun is in (Phase D above), and it is now the input this
decision was waiting on. Its result fits Option 2's framing more cleanly than the intermediate
numbers did: precision rose to 83% with zero unsafe fabrications reaching the user, while recall
fell to 21% on the easiest possible input (typed text, OCR confidence ≥0.87 everywhere) — i.e. each
upstream fix (OCR engine, then the fabrication backstop) removed a failure mode and exposed the
next, ending at small-LLM name-to-value binding as the sole ceiling. Still Ilan's call.

---

## Phase F — Patent filing (parallel track, time-sensitive, independent of the paper plan)

Per the prior-art report, this runs alongside the above, not after it — every further public
disclosure (Zenodo is already public; any resubmission adds more) advances the disclosure clock:

1. File narrowly on fail-closed capability registration: numeric confidence threshold τ over
   backing data-source quality + on-device registration of native device capabilities. Cite and
   distinguish from arXiv:2608.01050 (Wix) and ScopeGate in the application itself.
2. File device_profile.json as a narrow claim tied to the exact field schema and "read by both AI
   runtime and native/sensor layers at init" — not device-aware backend selection generally
   (anticipated by NNAPI/LiteRT/QNN).
3. Demote or drop the sensor-context escalation tiers from the core filing — Qualcomm US 9,813,906
   and the Daon family substantially box this in; pursuing it narrowly (live physical-sensor fusion
   specifically, the gap Daon leaves) is optional, not a priority.
4. This phase needs patent counsel, not further chat-based drafting — recording it here so it
   isn't lost, not to execute it in this session.

---

## Sequencing and immediate next step

Phase A and Phase C's calibration curve can proceed now with no new data collection — the real
data both need already exists in `phase_d/logs/` (now including `final_run/`). Phase D's blocking
gap — the final rerun against the fully-fixed build — closed 2026-10-23, so Phase E's scope
decision now has final numbers to stand on.

**Immediate next step, pending Ilan's go-ahead:** take the Phase E scope decision using the
2026-10-23 final-run numbers (21% recall / 83% precision / 0.33 F1), then proceed with Phase A's
Related Work rewrite, which needs no new captures. Phase C's OCR-gate curve is done (2026-10-23);
the recommended PaddleOCR τ 0.87 is applied in code; whether to add per-line confidence logging for
the Rx-line gate is an open decision. Phase C item 3 (registration-gate τ) and Phase D
items 3 (capture-method confound) and 5 (OCR related-work paragraph) remain open.
