package com.elitedarkkaiser.redmagic.ui

import android.app.Activity
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.elitedarkkaiser.redmagic.xposed.ControlCenterImport
import com.elitedarkkaiser.redmagic.xposed.GameAssistSettings
import com.elitedarkkaiser.redmagic.xposed.ModuleStatus
import com.elitedarkkaiser.redmagic.xposed.SoftwareControlsSettings
import com.elitedarkkaiser.redmagic.xposed.WindowModSettings

/**
 * What the two tabs with Xposed tweaks on them share. The RedMagic OS tab has them all; on any
 * other system there is no such tab, and Software has the ones that need just the module.
 */
internal object ModuleTweaks {
    private const val CONTROL_CENTER = "com.redmagic.control"

    /** The cards of [entries], greyed out until [gate] says that what they change is there. */
    class Cards(activity: Activity, m3: M3, entries: List<SectionPages.Entry>) {
        private val pages = entries.map { it.content }.onEach {
            m3.connectRows(it)
            m3.tintWidgets(it)
        }

        // Found now, while they are still on their pages: SectionPages.item moves each one onto
        // its card, out of the trees that are switched on and off here.
        private val masters = pages.mapNotNull { M3.MasterSwitch.find(it) }
        val items: List<IconifyGrid.Item> = entries.map { SectionPages.item(activity, it) }

        init { gate(false) }

        fun gate(on: Boolean) {
            pages.forEach {
                setTreeEnabled(it, on)
                it.alpha = if (on) 1f else M3.Metrics.disabledAlpha
            }
            masters.forEach { setTreeEnabled(it, on) }
        }
    }

    /** The tweaks that need only the module, whatever the system. */
    fun anySystem(activity: Activity, m3: M3) = Cards(activity, m3, listOf(
        SectionPages.Entry("Volume Step Control", "Volume steps per press", Icons.SOUND_MODE,
            SoftwareControlsUi.volumePage(activity, m3)),
        SectionPages.Entry("Launcher recents", "Hide a launcher's card in recents", Icons.HOME,
            SoftwareControlsUi.launcherPage(activity, m3))
    ))

    class State(
        val module: ModuleStatus.Summary,
        val windows: Map<String, String>?,
        val controlCenter: Boolean
    )

    /**
     * One pass over root for a whole tab, off the main thread. [done] is told on the main thread
     * how the module is, or [rebuild] that the settings the tab was built from have been replaced.
     */
    fun check(view: View, redMagicOs: Boolean, rebuild: () -> Unit, done: (State) -> Unit) {
        val app = view.context.applicationContext
        Thread {
            if (ControlCenterImport.run(app)) {
                view.post { rebuild() }
                return@Thread
            }
            val module = ModuleStatus.read()
            val controlCenter = installed(app, CONTROL_CENTER)
            if (module.loaded) {
                // Again, in case the last write was refused.
                if (redMagicOs) {
                    WindowModSettings.pushToDevice(app)
                    GameAssistSettings.pushToDevice(app)
                }
                SoftwareControlsSettings.pushVolume(app)
                SoftwareControlsSettings.pushLauncher(app)
            }
            val windows = if (redMagicOs) WindowModSettings.readModuleStatus() else null
            view.post { done(State(module, windows, controlCenter)) }
        }.start()
    }

    /** Fills [notices] with a row for each thing that stands in the way. */
    fun notices(notices: LinearLayout, m3: M3, state: State, redMagicOs: Boolean) {
        fun notice(title: String, text: String, glyph: String) =
            notices.addView(m3.row(title = title, supporting = text, glyph = glyph))
        notices.removeAllViews()
        if (!state.module.loaded) notice("Module is off",
            "Turn on Redmagic Tools in LSPosed, then restart your phone.", Icons.INFO)
        if (redMagicOs && state.module.loaded && !state.module.healthy) notice("Some tweaks didn't load",
            "Floating windows and GameAssist don't match this version of RedMagic OS.", Icons.WARNING)
        if (state.controlCenter) notice("Control Center is still installed",
            "Turn it off in LSPosed or uninstall it. Both apps change the same things.", Icons.WARNING)
        m3.connectRows(notices)
    }

    private fun installed(context: Context, name: String): Boolean =
        runCatching { context.packageManager.getPackageInfo(name, 0) }.isSuccess

    /**
     * Switches every control under [view] on or off, and stops taps reaching them. A disabled
     * ViewGroup still hands touches to its children, so each child is switched as well.
     */
    private fun setTreeEnabled(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) setTreeEnabled(view.getChildAt(i), enabled)
        }
    }
}
