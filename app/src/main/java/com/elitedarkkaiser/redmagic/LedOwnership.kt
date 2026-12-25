package com.elitedarkkaiser.redmagic

import android.content.Context

enum class LedOwner {
    NORMAL,
    GAME_MODE,
    CALL,
    CHARGING
}

object LedOwnership {
    /**
     * Set by GameModeService while a game's profile has the lights.
     *
     * In memory and not saved, as it was: it says what a running service is doing. A saved copy
     * outlived the app being updated or ended in the middle of a game, after which nothing cleared
     * it and the normal lights, the colour rotation among them, were refused from then on.
     */
    @Volatile var gameModeHasLights = false

    fun current(context: Context): LedOwner {
        return when {
            // Looked at again, as the app may have been ended with the charger in.
            ChargingLedState.isActive(context) && ChargingLedState.isChargingNow(context) -> LedOwner.CHARGING
            CallLightingState.isActive(context) -> LedOwner.CALL
            gameModeHasLights -> LedOwner.GAME_MODE
            else -> LedOwner.NORMAL
        }
    }

    fun canNormalApply(context: Context): Boolean {
        return !LedPreview.isActive && current(context) == LedOwner.NORMAL
    }

    fun canGameModeApply(context: Context): Boolean {
        val owner = current(context)
        return !LedPreview.isActive && (owner == LedOwner.NORMAL || owner == LedOwner.GAME_MODE)
    }

    fun canCallApply(context: Context): Boolean {
        val owner = current(context)
        return !LedPreview.isActive && owner != LedOwner.CHARGING
    }
}

