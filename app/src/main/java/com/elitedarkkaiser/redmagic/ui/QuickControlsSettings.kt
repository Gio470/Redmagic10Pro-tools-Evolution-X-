package com.elitedarkkaiser.redmagic.ui

import android.app.Activity
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.elitedarkkaiser.redmagic.NotificationAccess
import com.elitedarkkaiser.redmagic.QuickControls
import com.google.android.material.materialswitch.MaterialSwitch

/** Settings' page for the quick controls notification. See [QuickControls]. */
internal object QuickControlsSettings {

    /** The card's line: what the notification carries, or why there is none. */
    fun status(context: Context): String {
        if (!QuickControls.enabled(context)) return "Off"
        if (!NotificationAccess.allowed(context)) return "Notifications are blocked"
        val rows = QuickControls.Group.entries.filter { QuickControls.shown(context, it) }
        if (rows.isEmpty()) return "Nothing to show"
        return rows.joinToString(", ") { name(it).lowercase() }.replaceFirstChar { it.uppercase() }
    }

    /** A setting in a word, for the card's line. */
    private fun name(group: QuickControls.Group): String = when (group) {
        QuickControls.Group.PERFORMANCE -> "Performance"
        QuickControls.Group.FAN -> "Fan"
        QuickControls.Group.CHARGE -> "Charging"
    }

    private fun choices(group: QuickControls.Group): String = when (group) {
        QuickControls.Group.PERFORMANCE -> "Balanced, Performance, Extreme and Ultra"
        QuickControls.Group.FAN -> "Off, automatic, or a level from 1 to 5"
        QuickControls.Group.CHARGE -> "Off, in games, or always"
    }

    /**
     * Puts the notification up or takes it down. Turning it on is also what asks Android to let
     * the app show one. This page's switch does it, and so does the card on the last page of the
     * first-run guide.
     */
    fun turn(activity: Activity, on: Boolean) {
        QuickControls.setEnabled(activity, on)
        if (!on || NotificationAccess.allowed(activity)) return
        val host = activity as? NotificationAccess.Host
        if (host == null) {
            NotificationAccess.openSettings(activity)
        } else {
            host.requestNotifications { allowed ->
                if (allowed) QuickControls.sync(activity)
                else UiToast.error(activity, "Notifications are blocked for this app")
            }
        }
    }

    /** The switch that puts the notification up and takes it down. See [turn]. */
    private fun masterSwitch(activity: Activity, onChanged: (Boolean) -> Unit = {}): MaterialSwitch =
        MaterialSwitch(activity).apply {
            isChecked = QuickControls.enabled(activity)
            setOnCheckedChangeListener { _, checked ->
                turn(activity, checked)
                onChanged(checked)
            }
        }

    fun build(page: LinearLayout, activity: Activity, m3: M3) {
        lateinit var section: SwitchSection

        // Shown only while the switch is on and Android is not letting the notification through:
        // the one case where the switch says one thing and the shade another.
        val blocked = blockedCard(activity, m3)

        val master = masterSwitch(activity) { checked -> section.setExpanded(checked) }
        section = m3.sectionWithSwitch(
            "Quick controls", master, Icons.NOTIFICATION,
            "Keep these controls in the notification shade"
        )
        section.addView(blocked)
        section.addView(m3.groupHeader("Controls"))
        for (group in QuickControls.Group.entries) {
            val switch = MaterialSwitch(activity).apply {
                isChecked = QuickControls.shown(activity, group)
                setOnCheckedChangeListener { _, checked -> QuickControls.setShown(activity, group, checked) }
            }
            section.addView(m3.row(
                title = group.title,
                supporting = choices(group),
                glyph = group.glyph,
                trailing = switch,
                onClick = { switch.toggle() }
            ))
        }
        section.addView(m3.groupHeader("Android"))
        section.addView(m3.row(
            title = "Notification settings",
            supporting = "Android's settings for this notification",
            glyph = Icons.SETTINGS,
            onClick = { NotificationAccess.openSettings(activity) }
        ))
        section.setExpanded(master.isChecked, animate = false)
        page.addView(section)

        page.addView(pageNote(activity, "Expand the notification to change a setting."))
        page.addView(pageNote(activity,
            "If you swipe it away, it comes back when you reopen the app.", Icons.NOTIFICATION))
        page.addView(pageNote(activity, "Needs root on a RedMagic 10 Pro.", Icons.ROOT))

        // Allowing notifications happens in Android's own screens, which say nothing to this page
        // when it comes back. So it looks.
        whileShown(page) {
            val on = QuickControls.enabled(activity)
            val stuck = on && !NotificationAccess.allowed(activity)
            val wanted = if (stuck) View.VISIBLE else View.GONE
            if (blocked.visibility != wanted) {
                blocked.visibility = wanted
                // Just allowed: the notification can go up now.
                if (!stuck && on) QuickControls.sync(activity)
            }
        }
    }

    /** What is in the way, on the error colours, and a tap from the page that clears it. */
    private fun blockedCard(activity: Activity, m3: M3): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
        background = m3.filled(m3.errorContainer, M3.Shape.extraLarge, m3.onErrorContainer)
        setPadding(m3.dp(M3.Space.md), m3.dp(M3.Space.sm), m3.dp(M3.Space.md), m3.dp(M3.Space.sm))
        minimumHeight = m3.dp(M3.Metrics.listOneLine)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = m3.dp(M3.Space.xs) }
        addView(TextView(activity).apply {
            text = Icons.WARNING
            gravity = Gravity.CENTER
            m3.styleGlyph(this, 18f, m3.onErrorContainer)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(m3.dp(24), m3.dp(24)).apply { marginEnd = m3.dp(M3.Space.sm) })
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(activity).apply {
                text = "Notifications are blocked"
                m3.styleText(this, M3.Type.titleSmall, m3.onErrorContainer)
            })
            addView(TextView(activity).apply {
                text = "Tap to allow notifications for this app."
                m3.styleText(this, M3.Type.bodySmall, m3.onErrorContainer)
            })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        isClickable = true
        setOnClickListener { v ->
            UiSounds.play(activity, UiSounds.Sound.CLICK)
            UiHaptics.perform(v, UiHaptics.Kind.TAP)
            NotificationAccess.openSettings(activity)
        }
    }

    /** Runs [check] now and about once a second for as long as [view] is on screen. */
    private fun whileShown(view: View, check: () -> Unit) {
        val tick = object : Runnable {
            override fun run() {
                check()
                view.postDelayed(this, 1000L)
            }
        }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { view.post(tick) }
            override fun onViewDetachedFromWindow(v: View) { view.removeCallbacks(tick) }
        })
        if (view.isAttachedToWindow) view.post(tick)
    }
}
