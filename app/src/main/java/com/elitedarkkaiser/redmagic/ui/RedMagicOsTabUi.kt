package com.elitedarkkaiser.redmagic.ui

import android.app.Activity
import android.view.View
import android.widget.LinearLayout
import com.elitedarkkaiser.redmagic.xposed.WindowModSettings

/**
 * RedMagic OS: tweaks to the stock system, which this app makes as an Xposed module. The cards are
 * greyed out until the module has loaded, and a row above them says what is missing. On any other
 * system the bar has no such tab.
 */
object RedMagicOsTabUi {
    internal fun decorate(item: IconifyGrid.Item): IconifyGrid.Item = when (item.title) {
        "Floating windows" -> item.copy(order = 0, wide = true, shape = CardShape.PENTAGON)
        "GameAssist" -> item.copy(order = 1, shape = CardShape.SOFT_BURST)
        "Volume Step Control" -> item.copy(order = 2, shape = CardShape.CLOVER)
        else -> item.copy(order = 3, wide = true, shape = CardShape.COOKIE_4)
    }

    /** [rebuild] is called when the settings the tab was built from have since been replaced. */
    fun create(activity: Activity, container: LinearLayout, rebuild: () -> Unit): LinearLayout {
        val context = container.context
        val m3 = M3(context)

        val onStatus = mutableListOf<(Map<String, String>?) -> Unit>()
        val fixes = ModuleCards.fixesCard(context, m3)
        val limit = ModuleCards.limitCard(context, m3, onStatus)

        // The master switch hides the rest, and the hooks stand down on the same flag.
        fun applyWindowMaster(on: Boolean) {
            val visibility = if (on) View.VISIBLE else View.GONE
            fixes.visibility = visibility
            limit.visibility = visibility
        }

        val windowsPage = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(ModuleCards.masterCard(context, m3) { on ->
                WindowModSettings.setEnabled(context, on)
                applyWindowMaster(on)
                ModuleCards.push(context)
            })
            addView(fixes)
            addView(limit)
        }
        // The first two are made of parts only RedMagic OS has. The others need just the module.
        val system = ModuleTweaks.Cards(activity, m3, listOf(
            SectionPages.Entry(
                "Floating windows", "Fixes and a limit for small windows", Icons.WINDOW, windowsPage),
            SectionPages.Entry(
                "GameAssist", "Tweaks for the game space", Icons.GAME_ASSIST,
                ModuleCards.gameAssistCard(context, m3))
        ))
        val others = ModuleTweaks.anySystem(activity, m3)
        applyWindowMaster(WindowModSettings.getEnabled(context))

        val notices = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        container.addView(notices)
        container.addView(IconifyGrid.build(context, (system.items + others.items).map(::decorate)))

        ModuleTweaks.check(container, redMagicOs = true, rebuild) { state ->
            system.gate(state.module.healthy)
            others.gate(state.module.loaded)
            onStatus.forEach { it(state.windows) }
            ModuleTweaks.notices(notices, m3, state, redMagicOs = true)
            notices.setPadding(0, 0, 0, if (notices.childCount > 0) m3.dp(12) else 0)
        }

        m3.connectRows(container)
        m3.tintWidgets(container)
        return container
    }
}
