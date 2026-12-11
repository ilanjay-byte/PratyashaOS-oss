# AgentOS — Distribution-Path Decoupling: Brief for Claude Code

## Context

This brief summarizes a technical feedback thread received on LinkedIn from an Android
SME, following publication of the AgentOS white paper (Zenodo:
https://doi.org/10.5281/zenodo.22655167). The exchange surfaced a real architectural
gap not addressed in the current design or paper. This is a planning brief, not a
finished spec — the goal is to investigate the codebase against the questions below
and propose a concrete plan, not to assume the answers are already correct.

Reminder: this project is a research experiment, not a production-ready product.
The goal of any resulting plan should be to make the *architecture's real
constraints legible and decoupled where possible* — not to over-engineer a
production-grade multi-distribution-mode system prematurely.

## The feedback thread (condensed)

**Comment 1 (initial critique):** Device-Owner provisioning requires a factory
reset and realistically an enterprise MDM channel to reach any real device. This
means the architecture can be correct and still never reach an organic consumer
install — it's a distribution wall, not a limitation of the orchestration logic
itself. The commenter asked whether we'd evaluated what capabilities would be lost
running as a plain **AccessibilityService** instead (the zero-wall,
Play-Store-installable alternative).

**Our response:** Acknowledged the wall is real. Identified that AccessibilityService
is not a clean swap — it loses silent permission grants (`setPermissionGrantState`),
true launcher takeover (`addPersistentPreferredActivity`), and silent kiosk lock
(`startLockTask()` degrades to a dismissible "Screen pinning?" prompt outside
Device-Owner — a degradation we'd already hit directly in Firebase Test Lab CI,
per `docs/ARCHITECTURE.md` §5 / the firebase-test-lab.yml exclusion). Also flagged
that AccessibilityService is the same API surface most GUI-automation agents
(AutoDroid etc.) build on — adopting it as the distribution path would pull the
architecture toward the tap-simulation paradigm this work explicitly argues
against. Proposed Android's **default Assistant role** (`VoiceInteractionService`)
as a fairer comparison — same "one Settings toggle, no factory reset, no MDM"
profile, but designed for a single-NL-entry-surface use case rather than
repurposed from an accessibility API. Explicitly flagged as untested.

**Comment 2 (follow-up):** Accepted the Assistant-role framing as the better
comparison, but noted it has its own distribution wall: the Assistant role is a
**single slot per device** — a user has to actively move off their existing default
(commonly Gemini) to install AgentOS as their assistant. Cheaper than a factory
reset, but not "no wall," a different wall. Then asked the precise architectural
question this brief exists to resolve:

> **Does the planner need the silent grants, or is that only the kiosk path?**

**Our response (pending verification):** Answered that fail-closed capability
registration (§4 of the paper) gates on backing data-source *confidence* at
invocation time, not on *how* the underlying Android permission was obtained —
so silent granting is characterized as a kiosk-specific deployment convenience
(handed-off demo units, unattended enterprise fleets), not something the
orchestration/registry logic is architecturally coupled to. **This answer was
given from the paper's stated design principles, not verified against the actual
registry/ToolSpec/SafetyEvaluator code.** That verification is the first concrete
task below.

## What needs investigating and planning

1. **Verify the "planner doesn't need silence" claim against real code.**
   Audit `ToolRegistry`, `ToolSpec`, the confidence-source evaluation path (§4.2:
   `confidence(tool, context) ≥ τ(tool)`), and the `SafetyEvaluator` for any
   implicit assumption that a permission is *already granted* at registration or
   planning time (as Device-Owner silent grants guarantee) versus a design that
   correctly handles a tool whose permission is **not yet granted** and must
   trigger a normal one-time runtime-permission flow before or during dispatch.
   Report findings honestly — if there *is* a hidden coupling anywhere (e.g. code
   that assumes `checkSelfPermission` always returns `GRANTED` because
   provisioning already handled it), that's a real finding to fix, not to paper
   over.

2. **Design (don't yet build) a "distribution mode" as a first-class config
   dimension**, following the same pattern the architecture already uses for
   hardware capability (`device_profile.json`). Candidate shape to evaluate, not
   a final schema:
   - `provisioningMode`: `"device_owner_kiosk"` | `"assistant_role"` |
     `"accessibility_service"` (future) — analogous to how `aiDelegateId`
     already records a measured-not-assumed hardware fact.
   - A per-mode capability matrix: which of {silent grants, launcher takeover,
     silent kiosk lock} are available under each mode, so the Device Layer can
     report this honestly rather than the rest of the system assuming
     Device-Owner-only behavior unconditionally.

3. **Identify exactly which native tool executors and orchestration paths, if
   any, currently assume silent grants or kiosk containment as a precondition**,
   versus which would degrade gracefully to a standard one-time permission
   dialog with zero other change. Produce a list, not a rewrite — this is a scan
   task first.

4. **Scope (not yet implement) a real Assistant-role experiment.** What would it
   take to register AgentOS as a `VoiceInteractionService` and drive the same
   classify-route-execute pipeline (§3.1) as the entry surface, without launcher
   takeover or kiosk lock? Identify the minimum viable slice for a first real
   test on hardware — this is the "honest next experiment" already flagged
   publicly as not yet attempted.

5. **Flag, don't silently resolve, any finding that contradicts the paper's
   published claims.** If the audit in (1) finds a real dependency on silent
   grants somewhere in the planner, that's a correction owed to the Zenodo
   record and the pending arXiv/HotMobile submissions, not something to quietly
   patch and move on from.

## What "addressed" looks like for this pass

Not a production multi-distribution-mode system. A concrete, honest answer to
"does the planner need silent grants" backed by actual code inspection (not just
design-principle reasoning), plus a scoped plan for a first Assistant-role
experiment — sized appropriately for a research project, not a shipping product.
