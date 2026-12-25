package com.elitedarkkaiser.redmagic

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Process
import com.elitedarkkaiser.redmagic.gametrigger.TriggerSetup

internal object GameModeActions {

    /** Has a game that is running put its fan level and lights on again. Nothing without one. */
    fun refresh(context: Context) {
        if (!GameModeService.running || !MasterSwitches.gameModeEnabled(context)) return
        runCatching { context.startService(Intent(context, GameModeService::class.java)) }
    }

    private fun ready(context: Context) =
        PermissionActions.hasUsageStatsPermission(context) && TriggerSetup.state(context).accessibility

    /**
     * Gets what Game Mode cannot do without, as root: Accessibility, which tells it a game has been
     * opened, and usage access, which tells it the game has been left. [done] is told on the main
     * thread whether it has both.
     */
    fun ensureAccess(context: Context, done: (Boolean) -> Unit) {
        val app = context.applicationContext
        Thread({
            runCatching {
                if (!PermissionActions.hasUsageStatsPermission(app)) {
                    RootShell.exec("cmd appops set --user ${Process.myUid() / 100_000} ${app.packageName} GET_USAGE_STATS allow")
                }
                // Drawing over other apps is for trigger mapping, and not asked for here.
                TriggerSetup.grant(app, readState = { TriggerSetup.state(app).copy(overlay = true) })
            }.onFailure { android.util.Log.w("RedmagicGameMode", "Access could not be set up", it) }
            Handler(Looper.getMainLooper()).post { done(ready(app)) }
        }, "game-mode-access").start()
    }
}
