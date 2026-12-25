package com.elitedarkkaiser.redmagic.ui

import android.app.Activity
import android.os.Handler
import android.os.Looper
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassControls
import com.elitedarkkaiser.redmagic.ui.glassbar.HoldAction

/**
 * The glass controls that a page has of its own: one that no card opened, or that has more to it
 * than its card. Put on the page's content under R.id.page_glass before it is shown.
 */
internal class PageGlass(
    val name: String,
    /** What the bar's power button turns on and off. */
    val power: IconifyGrid.Master,
    action: GlassControls.Action
) {
    /** What the page is for. Set anew as that changes, with [changed] called after. */
    var action: GlassControls.Action = action
        set(value) { field = value; changed() }

    /** Set while the page is the one on top. */
    internal var changed: () -> Unit = {}
}

/**
 * Says what the glass controls over the bar stand for on the page that is open: its feature's own
 * switch, the fan's level, or which of the three light pages it is.
 */
internal class PageControls(
    private val activity: Activity,
    private val glass: GlassControls,
    private val fan: GlassControls.Fan,
    /** The fan's level is one set by hand, and automatic fan control has it. */
    private val fanByHand: () -> Boolean,
    private val fanAutomatic: () -> Boolean,
    /** The cards of the three light pages. */
    private val lights: () -> List<IconifyGrid.Item>
) {
    private val handler = Handler(Looper.getMainLooper())
    private var master: IconifyGrid.Master? = null
    private var own: PageGlass? = null
    private var onScreen = true

    /** A switch can move without this page's doing, as the cards' own can: the same look at it. */
    private val look = object : Runnable {
        override fun run() {
            sync()
            again()
        }
    }

    init {
        glass.onLight = { index ->
            lights().firstOrNull { it.title == LIGHTS[index] }?.let {
                PageHost.swap(activity, it, forward = index > glass.light)
            }
        }
    }

    /** The page on top has changed, or there is none any more. */
    fun pageChanged() {
        val card = PageHost.topCard(activity)
        own?.changed = {}
        val own = PageHost.topGlass(activity)
        this.own = own
        master = own?.power ?: card?.pageMaster ?: card?.master
        glass.action = own?.action
        own?.changed = { glass.action = own.action }
        sync()
        glass.light = LIGHTS.indexOf(card?.title)
        glass.fan = fan.takeIf { card?.title == FAN && master != null }
        glass.power = master?.let { on ->
            GlassControls.Power(own?.name ?: card?.title.orEmpty()) { wanted ->
                if (on.enabled() && on.read() != wanted) on.write(wanted)
                sync()
                again()
            }
        }
        again()
    }

    fun sync() {
        val master = master ?: return
        glass.powerOn = master.read()
        glass.powerReady = master.enabled()
        fan.manual = fanByHand()
        fan.automatic = fanAutomatic()
        fan.held = com.elitedarkkaiser.redmagic.parts.CoolingOverrides.floor
    }

    /** Nobody is looking while the app is off the screen. */
    fun setOnScreen(on: Boolean) {
        onScreen = on
        if (on) sync()
        again()
    }

    private fun again() {
        handler.removeCallbacks(look)
        // Soon, while a change is still being made.
        if (master != null && onScreen) handler.postDelayed(look, if (glass.powerReady) 1500L else 150L)
    }

    fun detach() {
        master = null
        handler.removeCallbacks(look)
    }

    companion object {
        private const val FAN = "Fan"
        private val LIGHTS = listOf("Fan LED", "Logo LED", "Trigger LED")

        /** How much more room, in dp, the page of [card] needs under it for its own controls. */
        fun roomDp(card: IconifyGrid.Item?, glass: PageGlass?): Int = when {
            glass != null -> 76
            card == null -> 0
            card.title == FAN && card.master != null -> 84
            card.title in LIGHTS -> 68
            else -> 0
        }

        /** What holding [item]'s card offers, or nothing. [write] switches it. */
        fun holdActions(activity: Activity?, item: IconifyGrid.Item, write: (Boolean) -> Unit): List<HoldAction> {
            val master = item.master ?: return emptyList()
            if (!master.enabled()) return emptyList()
            return buildList {
                add(HoldAction("Off", Icons.MOON) { write(false) })
                add(HoldAction("On", Icons.POWER) { write(true) })
                if (activity != null && item.onClick != null) {
                    if (item.title in LIGHTS) add(HoldAction("Colour", Icons.COLOR_PALETTE) {
                        PageHost.openFrom(item)
                        PageHost.showColours(activity)
                    })
                    add(HoldAction("Settings", Icons.SETTINGS) { PageHost.openFrom(item) })
                }
            }
        }
    }
}
