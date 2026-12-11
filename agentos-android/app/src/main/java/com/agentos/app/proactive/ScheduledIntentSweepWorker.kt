package com.agentos.app.proactive

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Periodic safety net for [ScheduledIntentScheduler.sweep] — 15 minutes is `PeriodicWorkRequest`'s
 * own documented minimum interval, not a tuned value. The precise firing itself is
 * [ScheduledIntentFireReceiver]'s real `AlarmManager` callback; this only catches what that one
 * missed (a lost registration) and expires stale FIRED cards past their TTL.
 */
class ScheduledIntentSweepWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        ScheduledIntentScheduler.sweep(applicationContext)
        // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 2 Task 1 — piggybacks on this same cadence
        // rather than a second periodic worker, see MedicationScheduleSweep's own kdoc.
        MedicationScheduleSweep.sweep(applicationContext)
        // AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md Phase 2 — same piggyback reasoning;
        // "leave now" is time-sensitive throughout the day, this cadence is what makes that
        // real rather than a once-daily check.
        TravelRoutingPrompt.checkForUpcomingTrips(applicationContext)
        // Fitness-watch top-up (≤ every 2 h) — before the workout card so it sees tracked sleep.
        com.agentos.app.health.NoiseWatchSync.syncIfDue(applicationContext)
        // AGENTOS_HEALTH_FITNESS_PLAN.md — once-a-day, after 06:00; see its own date guard.
        WorkoutRecommendation.runIfNewDay(applicationContext)
        return Result.success()
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "scheduled_intent_sweep"

        /** Idempotent — safe to call from every `MainActivity.onCreate()`, same
         *  "already-running work is left alone" shape `IncomingCallListener.start()` already has. */
        fun enqueuePeriodic(appContext: Context) {
            val request = PeriodicWorkRequestBuilder<ScheduledIntentSweepWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(appContext)
                .enqueueUniquePeriodicWork(UNIQUE_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
