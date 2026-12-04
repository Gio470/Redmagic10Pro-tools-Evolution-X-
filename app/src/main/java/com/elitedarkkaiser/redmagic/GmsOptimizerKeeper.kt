package com.elitedarkkaiser.redmagic

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Keeps GMS Optimizer on once it has been switched on.
 *
 * The switch used to run its script once and leave it at that, and the optimizer was reported to
 * work for a while and then stop. Some of what the script sets, Android keeps: app-op modes and
 * disabled components. The rest is not set for good. The module this came from ran its script at
 * every boot, and the switch never did. And the standby bucket and idle flag the script sets are
 * ones Android goes on moving by itself, as the app they belong to is used.
 *
 * So the script is run again in full once after each start of the phone, and the part that wears
 * off is put back on a timer in between (see [PerfTweaks.renewGmsOptimizer]). Both through
 * WorkManager, which outlives the app's process and keeps its schedule across a restart.
 */
object GmsOptimizerKeeper {

    private const val APPLY_WORK = "gms_optimizer_apply"
    private const val RENEW_WORK = "gms_optimizer_renew"

    /** How often the restrictions that wear off are put back. */
    const val RENEW_MINUTES = 30L

    /**
     * Sets the keeping up to match the switch. Called when the phone has started, when this app
     * has been updated or opened, and when the switch has been turned on.
     */
    fun sync(context: Context) {
        val app = context.applicationContext
        if (!PerfTweaksPrefs.getBoolean(app, PerfTweaksPrefs.KEY_GMS_OPTIMIZER)) return
        val manager = runCatching { WorkManager.getInstance(app) }.getOrNull() ?: return

        // Not yet applied since the phone started: now, and not at the next turn of the timer.
        if (PerfTweaks.gmsOptimizerDueInFull(app)) {
            manager.enqueueUniqueWork(
                APPLY_WORK,
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<GmsOptimizerWorker>()
                    // Root is not always there the moment the phone has started.
                    .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                    .build()
            )
        }
        manager.enqueueUniquePeriodicWork(
            RENEW_WORK,
            // Kept, so that being called again does not start the wait over each time.
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<GmsOptimizerWorker>(RENEW_MINUTES, TimeUnit.MINUTES)
                .setInitialDelay(RENEW_MINUTES, TimeUnit.MINUTES)
                .build()
        )
    }

    /** The switch has been turned off: nothing is to be put back any more. */
    fun stop(context: Context) {
        val manager = runCatching { WorkManager.getInstance(context.applicationContext) }.getOrNull() ?: return
        manager.cancelUniqueWork(APPLY_WORK)
        manager.cancelUniqueWork(RENEW_WORK)
    }
}

/** One run of the keeping: everything if the phone has started since, or what wears off if not. */
class GmsOptimizerWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : Worker(appContext, workerParams) {

    override fun doWork(): Result {
        val ok = runCatching { PerfTweaks.renewGmsOptimizer(applicationContext) }.getOrDefault(false)
        return when {
            ok -> Result.success()
            // A few tries, spaced out, and then it is left for the next turn of the timer.
            runAttemptCount < MAX_ATTEMPTS -> Result.retry()
            else -> Result.failure()
        }
    }

    private companion object {
        const val MAX_ATTEMPTS = 4
    }
}
