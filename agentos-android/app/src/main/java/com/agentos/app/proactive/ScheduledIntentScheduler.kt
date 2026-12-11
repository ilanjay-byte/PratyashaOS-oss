package com.agentos.app.proactive

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.agentos.app.data.AgentDatabase
import com.agentos.app.data.ScheduledIntentEntity
import com.agentos.core.AgentFlowController
import com.agentos.core.model.Domain
import com.agentos.core.model.TaskGraph
import com.google.gson.Gson
import java.util.UUID

/**
 * AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 0 — the real scheduling/firing/approval machinery
 * every proactive feature (Phase 1/2) builds on. The one rule every method here is written to
 * uphold: firing a proposal ([markFired]/[sweep]) only ever changes [ScheduledIntentEntity.status]
 * — it never calls [AgentFlowController.submitDirectAction] itself. That only happens in
 * [approve], from an explicit user tap on the resulting card — "none of them execute without a
 * tap" is enforced structurally here, not left as a UI-layer convention to remember.
 */
object ScheduledIntentScheduler {
    private const val TAG = "ScheduledIntentScheduler"

    /** Plan's own stated default TTL for an untouched SUGGEST card. */
    const val DEFAULT_TTL_MILLIS = 24 * 60 * 60 * 1000L

    private val gson = Gson()
    private data class TimeTriggerParams(val triggerAtMillis: Long)

    /**
     * Creates a new proposal for [triggerAtMillis] and registers the real, precise
     * `AlarmManager` firing for it. Returns null (no-op, nothing persisted or scheduled) if
     * [category] is muted — checked here, once, so every calling feature gets that behavior for
     * free rather than needing to remember to check [SuggestionPreferences] itself.
     */
    suspend fun schedule(
        appContext: Context,
        domain: Domain,
        graph: TaskGraph,
        category: String,
        description: String,
        triggerAtMillis: Long,
        ttlMillis: Long = DEFAULT_TTL_MILLIS,
        /** Feature-specific JSON kept with the card (e.g. the trip's starting point for a re-plan). */
        triggerParams: String = "{}",
    ): String? {
        if (SuggestionPreferences.isMuted(appContext, category)) {
            Log.i(TAG, "schedule: category=\"$category\" is muted, not scheduling")
            return null
        }
        val id = UUID.randomUUID().toString()
        val entity = ScheduledIntentEntity(
            id = id,
            domain = ScheduledIntentJson.encodeDomain(domain),
            taskGraphJson = ScheduledIntentJson.encodeGraph(graph),
            triggerType = ScheduledIntentEntity.TriggerType.TIME.name,
            triggerParams = gson.toJson(TimeTriggerParams(triggerAtMillis)),
            category = category,
            description = description,
            createdAt = System.currentTimeMillis(),
            expiresAt = triggerAtMillis + ttlMillis,
            status = ScheduledIntentEntity.Status.PENDING.name,
        )
        AgentDatabase.get(appContext).scheduledIntentDao().insert(entity)
        registerAlarm(appContext, id, triggerAtMillis)
        Log.i(TAG, "schedule: id=$id category=$category triggerAtMillis=$triggerAtMillis")
        return id
    }

    /**
     * A proposal that's due right now, not at some future trigger — Phase 1's live-event
     * features (day-ahead gap analysis on unlock, a parking-spot motion transition, a contact-
     * context lookup on an incoming call) all decide "propose this" at the moment they already
     * have everything they need, with nothing left to wait for. Skips [registerAlarm] entirely
     * (there's no future time to arm) and inserts straight into [ScheduledIntentEntity.Status.FIRED]
     * — same mute check and same "no execution happens here" contract as [schedule].
     */
    suspend fun proposeNow(
        appContext: Context,
        domain: Domain,
        graph: TaskGraph,
        category: String,
        description: String,
        ttlMillis: Long = DEFAULT_TTL_MILLIS,
        /** Feature-specific JSON kept with the card (e.g. the trip's starting point for a re-plan). */
        triggerParams: String = "{}",
    ): String? {
        if (SuggestionPreferences.isMuted(appContext, category)) {
            Log.i(TAG, "proposeNow: category=\"$category\" is muted, not proposing")
            return null
        }
        val id = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val entity = ScheduledIntentEntity(
            id = id,
            domain = ScheduledIntentJson.encodeDomain(domain),
            taskGraphJson = ScheduledIntentJson.encodeGraph(graph),
            triggerType = ScheduledIntentEntity.TriggerType.CONTEXT_STATE.name,
            triggerParams = triggerParams,
            category = category,
            description = description,
            createdAt = now,
            expiresAt = now + ttlMillis,
            status = ScheduledIntentEntity.Status.FIRED.name,
        )
        AgentDatabase.get(appContext).scheduledIntentDao().insert(entity)
        Log.i(TAG, "proposeNow: id=$id category=$category")
        return id
    }

    private fun registerAlarm(appContext: Context, id: String, triggerAtMillis: Long) {
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            id.hashCode(),
            Intent(appContext, ScheduledIntentFireReceiver::class.java).apply {
                putExtra(ScheduledIntentFireReceiver.EXTRA_ID, id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // Precise firing, survives Doze — this is a real, user-visible-time proposal (e.g. "here's
        // tomorrow's schedule"), not a bulk background job setAndAllowWhileIdle's own inexact
        // sibling would be appropriate for.
        alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
    }

    /** Called by [ScheduledIntentFireReceiver] (the real alarm) or [sweep] (the periodic safety
     *  net) — PENDING -> FIRED only. Never executes [ScheduledIntentEntity.taskGraphJson]. */
    suspend fun markFired(appContext: Context, id: String) {
        val dao = AgentDatabase.get(appContext).scheduledIntentDao()
        val entity = dao.get(id) ?: return
        if (entity.status != ScheduledIntentEntity.Status.PENDING.name) return
        dao.update(entity.copy(status = ScheduledIntentEntity.Status.FIRED.name))
        Log.i(TAG, "markFired: id=$id")
    }

    /**
     * The one place a proposal's [ScheduledIntentEntity.taskGraphJson] actually reaches
     * [AgentFlowController] — always from an explicit tap, per this file's own top-line rule.
     * [controller] is the caller's own live instance (the same one driving [AgentUiState]) —
     * this object holds no controller reference of its own, since one only exists for the
     * lifetime of a composed [com.agentos.app.ui.screen.AgentOSScreen]. The row is deleted, not
     * marked with a terminal status, once handed off — its job is done and the 4-value
     * [ScheduledIntentEntity.Status] enum has no "executed" state to leave it in.
     */
    /** Key in a card's triggerParams: approving fills the input with this text instead of running. */
    const val ASK_PREFILL = "askPrefill"

    /**
     * Runs the card's stored graph — or, for a card that asks for missing details (its
     * triggerParams carry [ASK_PREFILL]), returns the sentence to pre-fill instead, for the user
     * to finish and send. Either way the card is resolved and the dismiss streak reset.
     */
    suspend fun approve(appContext: Context, id: String, controller: AgentFlowController): String? {
        val dao = AgentDatabase.get(appContext).scheduledIntentDao()
        val entity = dao.get(id) ?: return null
        val domain = ScheduledIntentJson.decodeDomain(entity.domain)
        val graph = ScheduledIntentJson.decodeGraph(entity.taskGraphJson)
        dao.delete(id)
        // An approved proposal means this category is still wanted — clears any run of prior
        // dismissals so it doesn't count toward SuggestionPreferences' auto-mute streak.
        SuggestionPreferences.resetDismissStreak(appContext, entity.category)
        askPrefill(entity.triggerParams)?.let { return it }
        controller.submitDirectAction(domain, graph)
        return null
    }

    internal fun askPrefill(triggerParams: String): String? =
        runCatching { org.json.JSONObject(triggerParams).optString(ASK_PREFILL).takeIf { it.isNotBlank() } }.getOrNull()

    /** Dismissing without executing — the row stays (CANCELLED, not deleted) so a re-run of the
     *  same trigger condition doesn't immediately re-propose the exact thing just dismissed;
     *  callers that generate proposals should check for an existing CANCELLED row with the same
     *  natural key before creating a duplicate, the same "don't nag" spirit `SuggestionPreferences`
     *  gives at the category level, at the level of one specific proposal.
     *
     *  Also records the dismissal against [SuggestionPreferences]' per-category streak — the
     *  real "remember the user keeps saying no" half of Phase 0 Task 5 that never shipped (see
     *  that object's own kdoc). Since every capability's card already dismisses through this one
     *  shared method, this applies uniformly to all of them with no per-feature change needed. */
    /** Returns the category if this dismissal just auto-muted it (so the UI can say how to undo). */
    suspend fun dismiss(appContext: Context, id: String): String? {
        val dao = AgentDatabase.get(appContext).scheduledIntentDao()
        val entity = dao.get(id) ?: return null
        dao.update(entity.copy(status = ScheduledIntentEntity.Status.CANCELLED.name))
        val streak = SuggestionPreferences.recordDismissal(appContext, entity.category)
        if (SuggestionPreferences.shouldAutoMute(streak)) {
            Log.i(TAG, "dismiss: category=\"${entity.category}\" auto-muted after $streak consecutive dismissals")
            return entity.category
        }
        return null
    }

    /**
     * Periodic safety net (see [com.agentos.app.proactive.ScheduledIntentSweepWorker]) for two
     * things `AlarmManager`'s own precise callback already normally handles: a PENDING row whose
     * trigger time has passed without ever firing (a lost/cleared alarm registration), and a
     * FIRED row sitting untouched past its own [ScheduledIntentEntity.expiresAt] — the SUGGEST
     * tier's TTL, expiring an ignored card rather than leaving it forever.
     */
    suspend fun sweep(appContext: Context) {
        val dao = AgentDatabase.get(appContext).scheduledIntentDao()
        val now = System.currentTimeMillis()
        for (entity in dao.allWithStatus(ScheduledIntentEntity.Status.PENDING.name)) {
            if (entity.triggerType != ScheduledIntentEntity.TriggerType.TIME.name) continue
            val triggerAtMillis = parseTriggerAtMillis(entity.triggerParams) ?: continue
            if (triggerAtMillis <= now) dao.update(entity.copy(status = ScheduledIntentEntity.Status.FIRED.name))
        }
        for (entity in dao.allWithStatus(ScheduledIntentEntity.Status.FIRED.name)) {
            if (entity.expiresAt <= now) dao.update(entity.copy(status = ScheduledIntentEntity.Status.EXPIRED.name))
        }
    }

    /** Re-registers every still-PENDING TIME-triggered row's real `AlarmManager` alarm after a
     *  reboot (which wipes AlarmManager's own state — same platform fact
     *  [com.agentos.app.alarm.BootRescheduleReceiver] already handles for the alarm-clock system,
     *  a separate table). A trigger time already past while the device was off fires immediately
     *  on boot rather than being silently lost — the same honest choice
     *  `BootRescheduleReceiver`'s in-progress-snooze case already made. */
    suspend fun reregisterAllPending(appContext: Context) {
        val dao = AgentDatabase.get(appContext).scheduledIntentDao()
        val now = System.currentTimeMillis()
        for (entity in dao.allWithStatus(ScheduledIntentEntity.Status.PENDING.name)) {
            if (entity.triggerType != ScheduledIntentEntity.TriggerType.TIME.name) continue
            val triggerAtMillis = parseTriggerAtMillis(entity.triggerParams) ?: continue
            if (triggerAtMillis <= now) {
                markFired(appContext, entity.id)
            } else {
                registerAlarm(appContext, entity.id, triggerAtMillis)
            }
        }
    }

    private fun parseTriggerAtMillis(triggerParamsJson: String): Long? =
        runCatching { gson.fromJson(triggerParamsJson, TimeTriggerParams::class.java).triggerAtMillis }.getOrNull()
}
