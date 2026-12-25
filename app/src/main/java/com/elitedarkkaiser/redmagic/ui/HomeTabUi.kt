package com.elitedarkkaiser.redmagic.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.elitedarkkaiser.redmagic.SystemStats
import com.elitedarkkaiser.redmagic.ui.glassbar.activity

/**
 * The phone itself, with a label to each part that can be read or set, over its processor and
 * memory. Above them, only while there is something wrong, what that is and what to do about it.
 */
internal object HomeTabUi {
    data class Refs(
        val compat: CompatStrip,
        /** Lays the cards out again only when access changes. The readings keep what they show. */
        val setAvailability: (rooted: Boolean, isPro: Boolean) -> Unit,
        val phone: HomeHero,
        val cpuUsageValue: TextView,
        val cpuSparkline: Sparkline,
        val cpuDetail: TextView,
        val cpuClusters: LinearLayout,
        val ramValue: TextView,
        val ramDetail: TextView,
        /** Memory in use again, for the drawer. */
        val ramRowValue: TextView,
        val ramRowBar: UsageBar,
        val swapValue: TextView,
        val swapBar: UsageBar,
        /** For when the tab is built again: a drawer would be left with views nothing writes to. */
        val closeDrawer: () -> Unit
    )

    data class Result(val view: LinearLayout, val refs: Refs)

    fun create(deps: HomeTabDeps): Result {
        val container = deps.scrollTabContainer()
        val context = container.context
        val m3 = M3(context)
        val small = snug(context)
        val m3s = M3(small)
        val compat = CompatStrip(context, m3).apply {
            onRecheck = { deps.recheckDeviceCompatibility() }
        }
        val isPro = deps.isRedMagic10Pro()
        val knownRoot = deps.hasRootAccess()
        val rooted = knownRoot == true
        compat.setDevice(isPro, if (isPro) "RedMagic 10 Pro" else deps.deviceCompatModelSummary())
        // Known from the start, the status card is there from the start, and nothing jumps.
        knownRoot?.let { compat.setRoot(it, if (it) "Superuser permission granted" else "Superuser permission is needed") }

        val hero = HomeHero(small, onRecheck = {
            compat.beginCheck()
            deps.recheckDeviceCompatibility()
        }, onOpen = deps.openFeature, onLight = deps.setLight, onFan = deps.setFan, lastFanLevel = deps.lastFanLevel)
        fun showStatus() = hero.show(compat.model, if (compat.isReady) "Ready" else if (compat.checking) "Checking" else compat.summary,
            if (compat.isReady) true else if (compat.checking) null else false)
        showStatus()

        // What the strip has no room for is in a drawer it opens. The views stay the same ones, so
        // they go on being written to whether or not it is open.
        var open: Panel? = null
        fun drawer(title: String, content: View) {
            val activity = context.activity() ?: return
            (content.parent as? ViewGroup)?.removeView(content)
            open = M3Dialog.drawer(activity, M3Dialog.panel(activity).apply {
                addView(M3Dialog.header(activity, title))
                addView(content)
            })
        }

        val cpuUsageValue = reading(small, m3s)
        val cpuSparkline = Sparkline(small).apply { contentDescription = "Recent processor load" }
        val cpuDetail = detail(context, m3)
        val cpuClusters = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val processor = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(cpuDetail)
            addView(cpuClusters)
        }

        val ramValue = reading(small, m3s)
        val ramDetail = TextView(small).apply {
            m3s.styleText(this, M3.Type.bodySmall, m3.onSurfaceVariant)
            letterSpacing = 0f
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            maxLines = 2
            setAutoSizeTextTypeUniformWithConfiguration(8, 12, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        val swapValue = TextView(context)
        val swapBar = UsageBar(context) { it.tertiary }
        val ramRowValue = TextView(context)
        val ramRowBar = UsageBar(context)
        val memory = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(meterRow(context, m3, "RAM", ramRowValue, ramRowBar))
            addView(meterRow(context, m3, "Swap", swapValue, swapBar))
        }

        val strip = ReadingStrip(small).apply {
            add("Processor", cpuUsageValue, cpuSparkline) { drawer("Processor", processor) }
            add("Memory", ramValue, ramDetail) { drawer("Memory", memory) }
        }
        val trouble = IconifyGrid.build(context, emptyList())
        container.addView(trouble)
        container.addView(hero)
        container.addView(strip, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = m3.dp(8) })

        var availability = rooted to isPro
        var laidOut: Triple<Boolean, Boolean, Boolean>? = null
        fun layOut() {
            val now = Triple(availability.first, availability.second, compat.needsAttention)
            val before = laidOut
            if (now == before) return
            laidOut = now
            val (hasRoot, supported, attention) = now
            if (attention != before?.third) {
                trouble.visibility = if (attention) View.VISIBLE else View.GONE
                IconifyGrid.fill(trouble, if (!attention) emptyList() else listOf(
                    IconifyGrid.Item("System status", null, Icons.SHIELD, hero = true,
                        shape = CardShape.COOKIE_9, status = { compat.summary }, extra = {
                            (compat.parent as? ViewGroup)?.removeView(compat)
                            compat
                        })))
            }
            // The fan, the lights and the key are there only on the phone that has them, for root.
            hero.arrange(controls = hasRoot && supported, canRecheck = !attention)
            strip.visibility = if (hasRoot) View.VISIBLE else View.GONE
        }
        layOut()
        compat.onChange = {
            showStatus()
            layOut()
        }
        val setAvailability: (Boolean, Boolean) -> Unit = { hasRoot, supported ->
            availability = hasRoot to supported
            layOut()
        }
        return Result(container, Refs(compat, setAvailability, hero, cpuUsageValue,
            cpuSparkline, cpuDetail, cpuClusters, ramValue, ramDetail, ramRowValue,
            ramRowBar, swapValue, swapBar, closeDrawer = { open?.dismiss() }))
    }

    private fun detail(context: Context, m3: M3) = TextView(context).apply {
        text = "--"
        m3.styleText(this, M3.Type.bodySmall, m3.onSurfaceVariant)
        setPadding(0, m3.dp(M3.Space.xs), 0, 0)
    }

    private fun reading(context: Context, m3: M3) = TextView(context).apply {
        text = "--"
        m3.styleText(this, M3.Type.titleLarge, m3.onSurface)
    }

    // ---- Live updates, kept here so the views and what writes to them stay in one file ---------

    /**
     * One cluster: how many cores, what they are clocked at, and how close that is to their
     * ceiling. The bar is what makes a row of frequencies readable -- "1.9 GHz" says nothing about
     * whether that is a core asleep or a core flat out without its maximum beside it, and even then
     * it is arithmetic the bar has already done.
     */
    fun clusterRow(context: Context, m3: M3, index: Int, cluster: SystemStats.CpuCluster): LinearLayout {
        val title = TextView(context).apply {
            // The kernel groups cores by their maximum clock, so cluster 0 is the fastest one --
            // "big"/"little" is the shape of that, not something the kernel actually labels.
            text = "Cluster $index · ${cluster.cores} core${if (cluster.cores == 1) "" else "s"}"
            m3.styleText(this, M3.Type.bodyMedium, m3.onSurface)
        }
        val value = TextView(context).apply {
            m3.styleText(this, M3.Type.bodyMedium, m3.onSurfaceVariant)
        }
        val bar = UsageBar(context) { it.secondary }

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, m3.dp(M3.Space.sm), 0, 0)
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(title, LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ))
                addView(value)
            })
            addView(bar)
            updateClusterRow(this, cluster)
        }
    }

    /** Writes a cluster's live figures into a row [clusterRow] built. */
    fun updateClusterRow(row: LinearLayout, cluster: SystemStats.CpuCluster) {
        val header = row.getChildAt(0) as? LinearLayout ?: return
        (header.getChildAt(1) as? TextView)?.text =
            "${SystemStats.formatFreq(cluster.currentKHz)} / ${SystemStats.formatFreq(cluster.maxKHz)}"
        val percent = if (cluster.maxKHz > 0L) {
            (cluster.currentKHz * 100 / cluster.maxKHz).toInt()
        } else {
            0
        }
        (row.getChildAt(1) as? UsageBar)?.setPercent(percent)
    }

    /** A secondary reading inside a card: its name and figure on a row, its bar beneath. */
    private fun meterRow(
        context: Context,
        m3: M3,
        title: String,
        valueView: TextView,
        bar: UsageBar
    ): LinearLayout {
        if (valueView.text.isNullOrEmpty()) valueView.text = "--"
        m3.styleText(valueView, M3.Type.bodyMedium, m3.onSurfaceVariant)

        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, m3.dp(M3.Space.md), 0, 0)
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(context).apply {
                    text = title
                    m3.styleText(this, M3.Type.titleMedium, m3.onSurface)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(valueView)
            })
            addView(bar)
        }
    }
}
