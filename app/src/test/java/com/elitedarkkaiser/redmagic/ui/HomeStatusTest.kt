package com.elitedarkkaiser.redmagic.ui

import android.app.Application
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], application = Application::class)
class HomeStatusTest {
    private fun context() = ContextThemeWrapper(RuntimeEnvironment.getApplication(),
        com.google.android.material.R.style.Theme_Material3_DayNight_NoActionBar)
    @Test fun readyNeedsOnlyTheSupportedDeviceAndLiveRootAndClearsWhileRechecking() {
        val context = context()
        val strip = CompatStrip(context, M3(context))
        assertFalse(strip.isReady)
        strip.applyStatus(true, "RedMagic 10 Pro", true)
        assertTrue(strip.isReady)
        assertTrue(strip.contentDescription.contains("Ready for control"))
        strip.beginCheck()
        assertFalse(strip.isReady)
        strip.applyStatus(true, "RedMagic 10 Pro", false)
        assertFalse(strip.isReady)
        assertTrue(strip.contentDescription.contains("Root access needed"))
        strip.applyStatus(true, "RedMagic 10 Pro", true)
        assertTrue(strip.isReady)
    }

    @Test fun rootRevocationAndUnsupportedDeviceClearReadiness() {
        val context = context()
        val strip = CompatStrip(context, M3(context))
        strip.applyStatus(true, "RedMagic 10 Pro", true)
        strip.setRoot(false, "Revoked")
        assertFalse(strip.isReady)
        assertTrue(strip.contentDescription.contains("Root access needed"))
        strip.setRoot(true, "Granted again")
        assertTrue(strip.isReady)
        strip.applyStatus(false, "Other phone", true)
        assertFalse(strip.isReady)
        assertTrue(strip.contentDescription.contains("Device not supported"))
    }

    @Test fun homeKeepsRootReadingsHiddenUntilRootIsConfirmed() {
        val context = context()
        val result = HomeTabUi.create(HomeTabDeps(
            scrollTabContainer = { LinearLayout(context).apply { orientation = LinearLayout.VERTICAL } },
            openFeature = {}, isRedMagic10Pro = { true }, deviceCompatModelSummary = { "NX789J" },
            hasRootAccess = { null }, recheckDeviceCompatibility = {},
            setLight = { _, _ -> }, setFan = { _, done -> done() }, lastFanLevel = { 3 }
        ))
        val refs = result.refs
        fun shown(target: View) = contains(result.view, target) && visible(target, result.view)
        fun labels() = (0 until refs.phone.childCount).map { refs.phone.getChildAt(it) }
            .count { it.isClickable && it.visibility == View.VISIBLE }
        assertFalse(refs.compat.isReady)
        assertFalse("nothing is known to be missing yet", shown(refs.compat))
        assertFalse(shown(refs.cpuUsageValue))
        assertEquals("no part is labelled", 0, labels())

        refs.setAvailability(true, true)
        refs.compat.applyStatus(true, "RedMagic 10 Pro", true)
        assertFalse(shown(refs.compat))
        listOf(refs.cpuUsageValue, refs.ramValue, refs.phone).forEach { assertTrue(shown(it)) }
        assertEquals(5, labels())
        refs.cpuUsageValue.text = "42%"
        refs.ramValue.text = "51%"

        // Repeated polls leave the cards alone. Revocation removes readings and says what is wrong,
        // which stays while it is looked at again; restored access reuses the same views.
        refs.setAvailability(false, true)
        refs.compat.applyStatus(true, "RedMagic 10 Pro", false)
        assertTrue(shown(refs.compat))
        val grid = result.view.getChildAt(0) as ViewGroup
        val existing = (0 until grid.childCount).map { grid.getChildAt(it) }
        assertTrue(existing.isNotEmpty())
        refs.setAvailability(false, true)
        refs.compat.applyStatus(true, "RedMagic 10 Pro", false)
        assertEquals(existing, (0 until grid.childCount).map { grid.getChildAt(it) })
        assertEquals("no part is labelled", 0, labels())
        assertFalse(shown(refs.cpuUsageValue))
        refs.compat.beginCheck()
        assertTrue(shown(refs.compat))
        refs.setAvailability(true, false)
        assertTrue(shown(refs.cpuUsageValue))
        assertEquals("no part is labelled", 0, labels())
        refs.setAvailability(true, true)
        refs.compat.applyStatus(true, "RedMagic 10 Pro", true)
        assertFalse(shown(refs.compat))
        assertEquals(5, labels())
        assertEquals("42%", refs.cpuUsageValue.text.toString())
        assertEquals("51%", refs.ramValue.text.toString())
    }

    private fun visible(target: View, root: View): Boolean = target.visibility == View.VISIBLE &&
        (target === root || (target.parent as? View)?.let { visible(it, root) } == true)

    private fun contains(root: View, target: View): Boolean = root === target ||
        (root is ViewGroup && (0 until root.childCount).any { contains(root.getChildAt(it), target) })
}
