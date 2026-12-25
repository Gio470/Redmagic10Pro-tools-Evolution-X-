package com.elitedarkkaiser.redmagic

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.elitedarkkaiser.redmagic.gametrigger.TriggerForeground
import com.elitedarkkaiser.redmagic.gametrigger.TriggerRuntimeService

class TriggerAccessibilityService : AccessibilityService() {
    private fun windowPackage(event: AccessibilityEvent?): String? {
        val apps = runCatching {
            windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.mapNotNull { window ->
                window.root?.let { node ->
                    try {
                        node.packageName?.toString()?.let { TriggerForeground.Companion.AppWindow(it,
                            window.isFocused, window.isActive, window.layer) }
                    } finally { @Suppress("DEPRECATION") node.recycle() }
                }
            }
        }.getOrDefault(emptyList())
        return TriggerForeground.fromWindows(apps,
            event?.takeIf { it.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED }?.packageName?.toString())
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = windowPackage(event) ?: return
        if (MasterSwitches.gameModeEnabled(this) && getSavedGamePackagesStorage(this).contains(pkg)) {
            // Without usage access nothing would tell when the game is left again.
            if (PermissionActions.hasUsageStatsPermission(this)) gameMode { putExtra("foreground_pkg", pkg) }
        } else if (LedOwnership.gameModeHasLights && pkg != packageName && pkg != "com.android.systemui") {
            gameMode { putExtra(GameModeService.LOOK_SOON, true) }
        }
        TriggerRuntimeService.accessibilityHint(this, pkg)
    }

    private fun gameMode(extras: Intent.() -> Unit) {
        runCatching { startService(Intent(this, GameModeService::class.java).apply(extras)) }
            .onFailure { android.util.Log.w("RedmagicGameMode", "Game Mode could not be started", it) }
    }

    // Accessibility can be rebound independently; root owns the native mapping lifecycle.
    override fun onInterrupt() = Unit
    override fun onServiceConnected() {
        super.onServiceConnected()
        TriggerRuntimeService.sync(this)
    }

    /** Quick actions are not run from here: [TriggerRootService] reads the sensors itself. */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        // While root touch mode maps the triggers, the game should only see the touch, not F7/F8.
        return com.elitedarkkaiser.redmagic.gametrigger.RootTouchInjector.active &&
            (event.keyCode == KeyEvent.KEYCODE_F7 || event.keyCode == KeyEvent.KEYCODE_F8)
    }
}
