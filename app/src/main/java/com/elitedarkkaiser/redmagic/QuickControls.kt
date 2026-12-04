package com.elitedarkkaiser.redmagic

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import com.elitedarkkaiser.redmagic.parts.PartsPrefs
import com.elitedarkkaiser.redmagic.parts.PartsRuntime
import com.elitedarkkaiser.redmagic.parts.PerformanceProfile
import com.elitedarkkaiser.redmagic.parts.SeparationMode
import com.elitedarkkaiser.redmagic.ui.Icons
import com.elitedarkkaiser.redmagic.ui.Palette
import kotlin.math.roundToInt

/**
 * The quick controls notification: the performance mode, the fan and charge separation, set from
 * the notification shade without opening the app.
 *
 * It is a notification and not a service. Nothing runs to keep it there: it is posted once and
 * stays until it is taken down, and a tap on it wakes the app for as long as the change takes.
 * Each control is the one the app's own page has, saved to the same place and applied the same
 * way, so the two cannot disagree for longer than it takes one of them to be redrawn.
 *
 * It is drawn in the app's colours, as far as a notification can be. The system draws the frame
 * and the background, and those follow the phone's light or dark setting and not the app's, so
 * the palette is built for whichever of the two the phone is in.
 */
internal object QuickControls {

    /** One of the settings the notification can carry. */
    enum class Group(val key: String, val title: String, val glyph: String) {
        PERFORMANCE("performance", "Performance mode", Icons.PERF),
        FAN("fan", "Fan", Icons.FAN),
        CHARGE("charge", "Charge separation", Icons.CHARGING);

        companion object {
            fun of(key: String?): Group? = entries.firstOrNull { it.key == key }
        }
    }

    const val ACTION_SET = "com.elitedarkkaiser.redmagic.quick.SET"
    const val ACTION_DISMISSED = "com.elitedarkkaiser.redmagic.quick.DISMISSED"
    const val EXTRA_GROUP = "group"
    const val EXTRA_VALUE = "value"

    /** What the fan row can be set to, besides a level from "1" to "5". */
    const val FAN_OFF = "off"
    const val FAN_AUTO = "auto"

    private const val CHANNEL = "quick_controls"
    private const val NOTIFICATION = 4701
    private const val PREFS = "quick_controls"
    private const val ENABLED = "enabled"
    private const val DISMISSED = "dismissed"
    private const val FAN_LEVEL = "fan_level"
    private const val SHOWN = "show_"

    /** How strongly a chip that is not the chosen one is washed with the accent, out of 255. */
    private const val WASH = 0x2E

    /** How long a run of changes is left to finish before the notification is drawn again. */
    private const val SETTLE_MS = 250L

    private val main = Handler(Looper.getMainLooper())
    private val queue = Any()

    /** What the notification on screen was drawn from, so that the same again is not posted. */
    @Volatile private var posted: String? = null

    /** Why the last thing asked for from the notification could not be done, if it could not. */
    @Volatile private var note: String? = null

    /**
     * Told after a change made from the notification has been applied, on the thread that applied
     * it. The app's screens hold some of this in memory and have to be told to read it again.
     */
    @Volatile var onApplied: (() -> Unit)? = null

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(c: Context): Boolean = prefs(c).getBoolean(ENABLED, false)

    fun setEnabled(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean(ENABLED, on).apply()
        if (on) sync(c) else post(c.applicationContext, force = true)
    }

    /** Whether [group] has a row. All three do until one is switched off. */
    fun shown(c: Context, group: Group): Boolean = prefs(c).getBoolean(SHOWN + group.key, true)

    fun setShown(c: Context, group: Group, on: Boolean) {
        prefs(c).edit().putBoolean(SHOWN + group.key, on).apply()
        post(c.applicationContext, force = true)
    }

    /** Whether the system would show a notification from this app at all. */
    fun allowed(c: Context): Boolean =
        c.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true

    /**
     * Puts the notification up if it is wanted and takes it down if it is not. For the moments the
     * user would expect it back: the app being opened, the phone starting, the setting changing.
     * Those also bring it back after it has been swiped away, which Android 14 and later allow
     * for any notification.
     */
    fun sync(c: Context) {
        val app = c.applicationContext
        // Off, and so already taken down: switching it off does that there and then.
        if (!enabled(app)) return
        if (prefs(app).getBoolean(DISMISSED, false)) {
            prefs(app).edit().putBoolean(DISMISSED, false).apply()
        }
        val showing = runCatching {
            app.getSystemService(NotificationManager::class.java)
                ?.activeNotifications?.any { it.id == NOTIFICATION } == true
        }.getOrDefault(false)
        post(app, force = !showing)
    }

    /**
     * Draws the notification again if what it shows has changed: one of its settings, or the
     * colours it is drawn in. Safe to call for any change at all, and from any thread: a run of
     * calls becomes one redraw, and a redraw that would look the same is not posted. Does not
     * bring back a notification that was swiped away.
     */
    fun refresh(c: Context) {
        val app = c.applicationContext
        if (!enabled(app)) return
        main.removeCallbacksAndMessages(queue)
        main.postAtTime({ post(app, force = false) }, queue, SystemClock.uptimeMillis() + SETTLE_MS)
    }

    /** The user swiped it away. It stays away until [sync]. */
    fun onDismissed(c: Context) {
        prefs(c).edit().putBoolean(DISMISSED, true).apply()
        posted = null
    }

    /**
     * The level the app has just read from the fan. Kept because a level set by hand is saved
     * nowhere else: the app's own slider reads it back from the fan each time.
     */
    fun onFanObserved(c: Context, level: Int) {
        val seen = level.coerceIn(0, 5)
        val p = prefs(c)
        if (p.getInt(FAN_LEVEL, -1) == seen) return
        p.edit().putInt(FAN_LEVEL, seen).apply()
        refresh(c)
    }

    /**
     * Sets [group] to [value], as a tap on the notification asks. Blocking, since the fan is
     * reached through a root shell: call it off the main thread.
     */
    fun set(c: Context, groupKey: String?, value: String?) {
        val app = c.applicationContext
        val group = Group.of(groupKey) ?: return
        value ?: return
        note = runCatching {
            when (group) {
                Group.PERFORMANCE -> PerformanceProfile.entries.firstOrNull { it.key == value }
                    ?.let { setPart(app, PartsPrefs.PROFILE, it.key) }
                Group.CHARGE -> SeparationMode.entries.firstOrNull { it.key == value }
                    ?.let { setPart(app, PartsPrefs.SEPARATION, it.key) }
                Group.FAN -> setFan(app, value)
            }
        }.getOrElse { "Couldn't apply that. ${it.message.orEmpty()}".trim() }
        // Now, and whatever it looks like: the tap is waiting to see something happen, and a
        // change that failed has to say so even though nothing else about the picture moved.
        main.removeCallbacksAndMessages(queue)
        post(app, force = true)
        runCatching { onApplied?.invoke() }
    }

    /**
     * One of the settings the device controls service looks after. Saved the way the app's own
     * page saves it, and the service is told. Returns why not, if it could not be applied.
     */
    private fun setPart(c: Context, key: String, value: String): String? {
        val prefs = PartsPrefs.prefs(c)
        val before = prefs.getString(key, null)
        prefs.edit().putString(key, value).apply()
        if (PartsRuntime.sync(c)) return null
        // Put back. Nothing was applied, and left as it is the app would name a mode that is not
        // the one in force.
        val why = PartsRuntime.status
        prefs.edit().apply { if (before == null) remove(key) else putString(key, before) }.apply()
        PartsRuntime.sync(c)
        return why
    }

    /**
     * The fan: off, left to the automatic curve, or held at a level. What the Cooling page's
     * switches and slider do between them, in the order they do it. Returns why not, if the fan
     * could not be reached.
     */
    private fun setFan(c: Context, value: String): String? {
        val level = value.toIntOrNull()
        if (value != FAN_OFF && value != FAN_AUTO && (level == null || level !in 1..5)) return null
        val wasAuto = isAutoFanEnabledStorage(c)
        // The same as a tap on the app's own switch: a choice made here is not to be undone by
        // the first-install reset if that is still waiting for root.
        FreshInstallDefaults.keepUserChoice(c, "fan")

        if (value == FAN_AUTO) {
            if (!HardwareController.enableFan(true)) return FAN_UNREACHABLE
            saveFanPowerEnabledStorage(c, true)
            saveAutoFanEnabledStorage(c, true)
            return runCatching { HardwareServiceActions.startAutoFan(c) }.fold(
                onSuccess = { null },
                onFailure = {
                    saveAutoFanEnabledStorage(c, false)
                    "Couldn't start automatic fan control. Open the app and switch it on there."
                }
            )
        }

        // The automatic curve first: left running, its next pass would set the fan back.
        HardwareServiceActions.stopAutoFan(c)
        val ok = if (level == null) HardwareController.enableFan(false) else HardwareController.setFanLevel(level)
        if (!ok) {
            if (wasAuto) runCatching { HardwareServiceActions.startAutoFan(c) }
            return FAN_UNREACHABLE
        }
        saveAutoFanEnabledStorage(c, false)
        saveFanPowerEnabledStorage(c, level != null)
        prefs(c).edit().putInt(FAN_LEVEL, level ?: 0).apply()
        return null
    }

    /** What the fan row has picked: [FAN_OFF], [FAN_AUTO] or a level from "1" to "5". */
    private fun fan(c: Context): String = when {
        !isFanPowerEnabledStorage(c) -> FAN_OFF
        isAutoFanEnabledStorage(c) -> FAN_AUTO
        // Switched on and standing still is a place the app's slider can be left. Here it is
        // shown as what it amounts to.
        else -> prefs(c).getInt(FAN_LEVEL, 0).coerceIn(0, 5).let { if (it == 0) FAN_OFF else it.toString() }
    }

    private fun fanLabel(fan: String, short: Boolean): String = when (fan) {
        FAN_OFF -> "Off"
        FAN_AUTO -> if (short) "Auto" else "Automatic"
        else -> "Level $fan"
    }

    private fun separationLabel(mode: SeparationMode): String = when (mode) {
        SeparationMode.OFF -> "Off"
        SeparationMode.GAMING -> "In games"
        SeparationMode.ALWAYS -> "Always"
    }

    private fun profileGlyph(profile: PerformanceProfile): String = when (profile) {
        PerformanceProfile.BALANCED -> Icons.BALANCED
        PerformanceProfile.PERFORMANCE -> Icons.GAUGE_HIGH
        PerformanceProfile.EXTREME -> Icons.EXPERIMENTAL
        PerformanceProfile.ULTRA -> Icons.TURBO
    }

    private fun separationGlyph(mode: SeparationMode): String = when (mode) {
        SeparationMode.OFF -> Icons.DISABLED
        SeparationMode.GAMING -> Icons.GAME_MODE
        SeparationMode.ALWAYS -> Icons.CHARGING
    }

    /** Whether the phone, and so the notification shade, is in its dark theme. */
    private fun systemDark(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            (Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    @Synchronized
    private fun post(c: Context, force: Boolean) {
        runCatching {
            val manager = c.getSystemService(NotificationManager::class.java) ?: return
            val groups = Group.entries.filter { shown(c, it) }
            if (!enabled(c) || groups.isEmpty() || !manager.areNotificationsEnabled()) {
                manager.cancel(NOTIFICATION)
                posted = null
                return
            }
            if (prefs(c).getBoolean(DISMISSED, false)) return

            val tones = Palette.rolesFor(c, systemDark())
            val profile = PartsPrefs.profile(c)
            val fan = fan(c)
            val separation = PartsPrefs.separation(c)
            val problem = note
            val signature = listOf(
                tones.primary, tones.onPrimary, tones.onSurface, tones.onSurfaceVariant, tones.error,
                groups.joinToString(",") { it.key }, profile.key, fan, separation.key, problem
            ).joinToString("|")
            if (!force && signature == posted) return

            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, "Quick controls", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "The fan, the performance mode and charge separation, from the notification shade"
                    setShowBadge(false)
                }
            )
            manager.notify(NOTIFICATION, build(c, groups, tones, profile, fan, separation, problem))
            posted = signature
        }
    }

    private fun build(
        c: Context,
        groups: List<Group>,
        tones: Palette.Roles,
        profile: PerformanceProfile,
        fan: String,
        separation: SeparationMode,
        problem: String?
    ): Notification {
        // The launcher's own intent, so that a tap brings the app forward as its icon would and
        // does not start a second copy of the screen on top of the first.
        val launch = c.packageManager.getLaunchIntentForPackage(c.packageName)
            ?: Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(c, NOTIFICATION, launch, flags)
        val gone = PendingIntent.getBroadcast(
            c, NOTIFICATION,
            Intent(c, QuickControlsReceiver::class.java).setAction(ACTION_DISMISSED), flags
        )

        val values = groups.associateWith { group ->
            when (group) {
                Group.PERFORMANCE -> profile.label
                Group.FAN -> fanLabel(fan, short = true)
                Group.CHARGE -> separationLabel(separation)
            }
        }
        // For wherever a notification is shown as words alone.
        val summary = groups.joinToString(" · ") { group ->
            when (group) {
                Group.PERFORMANCE -> profile.label
                Group.FAN -> "Fan ${fanLabel(fan, short = true).lowercase()}"
                Group.CHARGE -> "Charge separation ${separationLabel(separation).lowercase()}"
            }
        }

        return Notification.Builder(c, CHANNEL)
            .setSmallIcon(Icon.createWithBitmap(glyph(c, Icons.CONFIGURE, Color.WHITE, 24f)))
            .setColor(tones.primary)
            .setContentTitle("Quick controls")
            .setContentText(summary)
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(folded(c, groups, tones, values))
            .setCustomBigContentView(opened(c, groups, tones, profile, fan, separation, problem))
            .setContentIntent(open)
            .setDeleteIntent(gone)
            .setCategory(Notification.CATEGORY_STATUS)
            // Kept out of the bundle the system makes of an app's loose notifications: the
            // services this app runs each have one, and folded in among them this would be two
            // taps further away.
            .setGroup(CHANNEL)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .build()
    }

    /** Folded: a pill for each setting, saying what it is set to. Nothing in it is a button. */
    private fun folded(
        c: Context,
        groups: List<Group>,
        tones: Palette.Roles,
        values: Map<Group, String>
    ): RemoteViews {
        val views = RemoteViews(c.packageName, R.layout.qc_collapsed)
        for (group in groups) {
            val value = values.getValue(group)
            val pill = RemoteViews(c.packageName, R.layout.qc_pill)
            pill.setInt(R.id.qc_pill_fill, "setColorFilter", tones.primary)
            pill.setInt(R.id.qc_pill_fill, "setImageAlpha", WASH)
            pill.setImageViewBitmap(R.id.qc_pill_glyph, glyph(c, group.glyph, tones.primary, 14f))
            pill.setTextViewText(R.id.qc_pill_label, value)
            pill.setTextColor(R.id.qc_pill_label, tones.onSurface)
            pill.setContentDescription(R.id.qc_pill, "${group.title}: $value")
            views.addView(R.id.qc_pills, pill)
        }
        return views
    }

    /** One choice in a row. */
    private class Choice(val value: String, val name: String, val glyph: String?, val label: String?)

    /** Opened up: a named row of choices for each setting, the one in force filled in. */
    private fun opened(
        c: Context,
        groups: List<Group>,
        tones: Palette.Roles,
        profile: PerformanceProfile,
        fan: String,
        separation: SeparationMode,
        problem: String?
    ): RemoteViews {
        val views = RemoteViews(c.packageName, R.layout.qc_expanded)

        fun row(group: Group, captionId: Int, rowId: Int, caption: String, picked: String,
            opens: Boolean, choices: List<Choice>) {
            if (group !in groups) {
                views.setViewVisibility(captionId, View.GONE)
                views.setViewVisibility(rowId, View.GONE)
                return
            }
            views.setTextViewText(captionId, caption)
            views.setTextColor(captionId, tones.onSurfaceVariant)
            choices.forEachIndexed { index, choice ->
                views.addView(rowId, chip(c, tones, group, index, choice, choice.value == picked, opens))
            }
        }

        row(Group.PERFORMANCE, R.id.qc_caption_performance, R.id.qc_row_performance,
            Group.PERFORMANCE.title, profile.key, opens = true,
            choices = PerformanceProfile.entries.map { Choice(it.key, it.label, profileGlyph(it), it.label) })

        // Seven to a row, which leaves none of them room to open up. The caption says which is
        // picked, in the words the chips have no room for.
        row(Group.FAN, R.id.qc_caption_fan, R.id.qc_row_fan,
            "${Group.FAN.title} · ${fanLabel(fan, short = false)}", fan, opens = false,
            choices = listOf(
                Choice(FAN_OFF, "Off", Icons.DISABLED, null),
                Choice(FAN_AUTO, "Automatic", Icons.AUTO_FAN, null)
            ) + (1..5).map { Choice(it.toString(), "Level $it", null, it.toString()) })

        row(Group.CHARGE, R.id.qc_caption_charge, R.id.qc_row_charge,
            Group.CHARGE.title, separation.key, opens = true,
            choices = SeparationMode.entries.map {
                Choice(it.key, separationLabel(it), separationGlyph(it), separationLabel(it))
            })

        if (!problem.isNullOrBlank()) {
            views.setViewVisibility(R.id.qc_note, View.VISIBLE)
            views.setTextViewText(R.id.qc_note, problem)
            views.setTextColor(R.id.qc_note, tones.error)
        }
        return views
    }

    /**
     * A chip, in the manner of the app's own: round and washed with the accent at rest, and
     * filled, squarer and, where [opens] gives it the room, opened up to show its name once it is
     * the one picked.
     *
     * Its shape and its words are views and only its icon is a picture. A chip drawn whole would
     * have to be drawn at a width, and how wide the system makes a notification is not known
     * here.
     */
    private fun chip(
        c: Context,
        tones: Palette.Roles,
        group: Group,
        index: Int,
        choice: Choice,
        on: Boolean,
        opens: Boolean
    ): RemoteViews {
        val wide = on && opens
        val chip = RemoteViews(c.packageName, if (wide) R.layout.qc_chip_wide else R.layout.qc_chip)
        val ink = if (on) tones.onPrimary else tones.onSurface

        chip.setImageViewResource(R.id.qc_chip_fill, if (on) R.drawable.qc_chip_soft else R.drawable.qc_chip_round)
        chip.setInt(R.id.qc_chip_fill, "setColorFilter", tones.primary)
        chip.setInt(R.id.qc_chip_fill, "setImageAlpha", if (on) 0xFF else WASH)

        if (choice.glyph != null) {
            chip.setImageViewBitmap(R.id.qc_chip_glyph, glyph(c, choice.glyph, ink, 16f))
        } else {
            chip.setViewVisibility(R.id.qc_chip_glyph, View.GONE)
        }
        // Words where there is no icon to stand for them, and beside the icon once opened up.
        val words = choice.label.takeIf { choice.glyph == null || wide }
        if (words != null) {
            chip.setTextViewText(R.id.qc_chip_label, words)
            chip.setTextColor(R.id.qc_chip_label, ink)
            if (choice.glyph != null) {
                val gap = (6f * c.resources.displayMetrics.density).roundToInt()
                chip.setViewPadding(R.id.qc_chip_label, gap, 0, 0, 0)
            }
        } else {
            chip.setViewVisibility(R.id.qc_chip_label, View.GONE)
        }

        chip.setContentDescription(
            R.id.qc_chip,
            "${group.title}: ${choice.name}" + if (on) ", selected" else ""
        )
        // The one picked is a button too. A tap that fell through it would open the app, and
        // asking again for what is already set costs nothing.
        chip.setOnClickPendingIntent(
            R.id.qc_chip,
            PendingIntent.getBroadcast(
                c,
                // Told apart by this: two intents that differ only in their extras are one and
                // the same to the system, and every chip would carry the last one's value.
                100 + group.ordinal * 16 + index,
                Intent(c, QuickControlsReceiver::class.java)
                    .setAction(ACTION_SET)
                    .putExtra(EXTRA_GROUP, group.key)
                    .putExtra(EXTRA_VALUE, choice.value)
                    // Handled ahead of the system's background queue: a tap is waiting on it.
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        )
        return chip
    }

    /**
     * [glyph] from the app's icon font as a picture [boxDp] square. A notification is drawn by the
     * system, which has its own fonts and none of this app's.
     */
    private fun glyph(c: Context, glyph: String, color: Int, boxDp: Float): Bitmap {
        val size = (boxDp * c.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Icons.typeface(c)
            textAlign = Paint.Align.CENTER
            this.color = color
            textSize = size * 0.88f
        }
        // Some of the font's icons are wider than they are tall, and those are brought in to fit.
        val width = paint.measureText(glyph)
        if (width > size) paint.textSize *= size / width
        val metrics = paint.fontMetrics
        Canvas(bitmap).drawText(glyph, size / 2f, size / 2f - (metrics.ascent + metrics.descent) / 2f, paint)
        return bitmap
    }

    private const val FAN_UNREACHABLE = "Couldn't reach the fan. Check root access."
}
