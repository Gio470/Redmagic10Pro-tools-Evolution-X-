package com.elitedarkkaiser.redmagic

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

class FanLedRestoreWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : Worker(appContext, workerParams) {

    override fun doWork(): Result {
        // The LED service puts it back as the screen comes on.
        if (!HardwareScreenPolicy.isScreenInteractive(applicationContext)) return Result.success()
        // A game or a call has the lights.
        if (!LedOwnership.canNormalApply(applicationContext)) return Result.success()

        return try {
            val ok = NormalLights.write(applicationContext, NormalLights.Light.FAN)
            if (ok) Result.success() else Result.retry()
        } catch (_: Throwable) {
            Result.retry()
        }
    }
}
