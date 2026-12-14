package com.elitedarkkaiser.redmagic

import android.app.Application

class RedMagicApplication : Application() {

    /**
     * Redraws the quick controls notification when something it shows is changed anywhere else.
     * Held here because a preference file keeps its listeners weakly, and one nothing else holds
     * is collected. Any change in these files asks: asking is cheap, and a redraw that would look
     * the same is not posted.
     */
    private val quickControlsWatcher =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            QuickControls.refresh(this)
        }

    /** The phone going light or dark, or its wallpaper colours changing, both of which it follows. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        QuickControls.refresh(this)
    }

    override fun onCreate() {
        super.onCreate()
        // First thing, so a crash anywhere after this point leaves a stack trace behind for
        // Settings to hand back. It only records and then delegates, so Android's own handling
        // is unchanged.
        CrashLog.install(this)
        // Colour is generated in process from a seed rather than applied to the Activity theme
        // -- see Palette. A theme overlay resolves once, on the way into an Activity, which is
        // exactly why changing the palette used to mean recreating one.
        com.elitedarkkaiser.redmagic.ui.AppTheme.appContext = this
        // Before anything can write to a light.
        LedBrightness.load(this)
        // Loads the interface sounds in the background so the first tap already has one.
        com.elitedarkkaiser.redmagic.ui.UiSounds.init(this)
        // For a phone that did not deliver the boot broadcast to this app, or was slow to: GMS
        // Optimizer is applied when the app first runs after a restart instead. Does nothing
        // while the switch is off, and nothing here beyond queueing the work.
        runCatching { GmsOptimizerKeeper.sync(this) }
        // The performance mode and charge separation, the fan's switches, and the theme colour:
        // the three files the quick controls notification is drawn from.
        listOf(
            com.elitedarkkaiser.redmagic.parts.PartsPrefs.NAME,
            com.elitedarkkaiser.redmagic.storage.AppPrefs.PREFS_NAME,
            "appearance"
        ).forEach {
            getSharedPreferences(it, MODE_PRIVATE).registerOnSharedPreferenceChangeListener(quickControlsWatcher)
        }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: android.app.Activity) {
                com.elitedarkkaiser.redmagic.gametrigger.TriggerRuntimeService.sync(activity)
            }
            override fun onActivityCreated(activity: android.app.Activity, state: android.os.Bundle?) = Unit
            override fun onActivityStarted(activity: android.app.Activity) = Unit
            override fun onActivityPaused(activity: android.app.Activity) = Unit
            override fun onActivityStopped(activity: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(activity: android.app.Activity, state: android.os.Bundle) = Unit
            override fun onActivityDestroyed(activity: android.app.Activity) = Unit
        })
    }
}
