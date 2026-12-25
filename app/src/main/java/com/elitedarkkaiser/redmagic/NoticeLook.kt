package com.elitedarkkaiser.redmagic

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.SweepGradient
import android.graphics.drawable.Icon
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.ColorUtils
import com.elitedarkkaiser.redmagic.QuickControls.Group
import com.elitedarkkaiser.redmagic.crosshair.CrosshairService
import com.elitedarkkaiser.redmagic.gametrigger.TriggerEditorService
import com.elitedarkkaiser.redmagic.gametrigger.TriggerRuntimeService
import com.elitedarkkaiser.redmagic.parts.CoolingOverrides
import com.elitedarkkaiser.redmagic.parts.PartsPrefs
import com.elitedarkkaiser.redmagic.parts.PerformanceProfile
import com.elitedarkkaiser.redmagic.parts.SeparationMode
import com.elitedarkkaiser.redmagic.ui.Icons
import com.elitedarkkaiser.redmagic.ui.Palette
import com.elitedarkkaiser.redmagic.ui.phone3d.PhoneLive
import com.elitedarkkaiser.redmagic.ui.phone3d.PhoneScene
import kotlin.math.roundToInt

/** Everything the notification is drawn from, read in one go. Two that are equal look the same. */
internal data class NoticeState(
    val tones: Tones,
    val density: Float,
    /** Whether there is room for icons beside the words on its buttons. */
    val roomy: Boolean,
    val groups: List<Group>,
    val temperature: String?,
    val fan: Fan,
    val profile: PerformanceProfile,
    val separation: SeparationMode,
    val lights: List<Lit>,
    /** The game whose trigger targets are being placed, and the way up it is to be held. */
    val placing: TriggerEditorService.Placing?,
    /** The mapped game that is in front. */
    val playing: TriggerRuntimeService.Playing?,
    /** What the crosshair is doing, or null while it is off. */
    val crosshair: String?,
    /** Why the last tap here could not be done. */
    val problem: String?,
    /** What is wrong with a feature that is running. */
    val trouble: String?
) {
    data class Tones(val primary: Int, val onPrimary: Int, val onSurface: Int, val onSurfaceVariant: Int, val error: Int)

    /** [level] is null while it is not known, which it is not for a moment after the app starts. */
    data class Fan(
        /** Automatic fan control is on. */
        val automatic: Boolean,
        /** Something else is keeping it from being set any lower. */
        val held: Boolean,
        /** A game's own settings have set it, and not the user. */
        val byGame: Boolean,
        val level: Int?,
        val paused: Boolean
    ) {
        val byItself get() = automatic || held
        val byHand get() = !byItself && !byGame
    }

    /** One of the lights: the colours it is lit in, or none for one that is off. */
    data class Lit(val light: NormalLights.Light, val colours: List<Int>) {
        val on get() = colours.isNotEmpty()
    }

    /** Nothing to set and nothing to say. */
    val empty get() = groups.isEmpty() && placing == null && playing == null && crosshair == null && problem == null && trouble == null

    companion object {
        fun read(c: Context): NoticeState {
            val roles = Palette.rolesFor(c, systemDark())
            val set = QuickControls.fan(c)
            // Unless it has been set going again since.
            val paused = CallLightingState.fanPaused(c) && (PhoneLive.fanNow ?: 0) == 0
            // As it was last written, by whichever feature did that. What was picked stands in for it
            // until something has been.
            val level = if (paused) 0 else PhoneLive.fanNow ?: when (set) {
                QuickControls.FAN_OFF -> 0
                QuickControls.FAN_AUTO -> null
                else -> set.toIntOrNull()
            }
            // Games, fast charging and the performance modes keep it from going below a level.
            val held = CoolingOverrides.floor.let { it > 0 && level == it && (CoolingOverrides.chosenUnderFloor() ?: it) < it }
            val byGame = GameModeService.heldFanLevel.let { it > 0 && level == it && set != it.toString() }
            return NoticeState(
                tones = Tones(roles.primary, roles.onPrimary, roles.onSurface, roles.onSurfaceVariant, roles.error),
                density = c.resources.displayMetrics.density,
                roomy = c.resources.configuration.let { it.fontScale <= 1.1f && it.smallestScreenWidthDp >= 370 },
                groups = Group.entries.filter { QuickControls.shown(c, it) },
                temperature = AppNotice.temperature(c),
                fan = Fan(automatic = set == QuickControls.FAN_AUTO, held = held, byGame = byGame, level = level, paused = paused),
                profile = PartsPrefs.profile(c),
                separation = PartsPrefs.separation(c),
                lights = NormalLights.Light.entries.map { light ->
                    val saved = NormalLights.saved(c, light)
                    Lit(light, if (!saved.enabled) emptyList()
                        else PhoneScene.coloursOf(saved, light == NormalLights.Light.FAN, FanLedCycle.colors(c)))
                },
                placing = TriggerEditorService.placing,
                playing = TriggerRuntimeService.playing,
                crosshair = CrosshairService.status,
                problem = AppNotice.problem(),
                trouble = MagicKeyRuntime.problem?.let { "Magic Key: $it" }
                    ?: "The crosshair needs permission".takeIf { CrosshairService.status == CrosshairService.NO_ACCESS }
            )
        }

        /** Whether the phone, and so the notification shade, is in its dark theme. */
        private fun systemDark(): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                (Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
    }
}

/**
 * How [AppNotice] looks. The system draws the frame and the background, which follow the phone's
 * light or dark setting and not the app's; the rest is the app's own colours and icons.
 *
 * What is in it can only be of the kinds of view, and can only be told the things, that Android
 * lets a notification have. One it could not draw would end the app, as this belongs to services.
 */
internal object NoticeLook {
    private const val TAP = 4701

    /** How strongly a button that is not on is washed with the accent, out of 255. */
    private const val WASH = 0x2E

    /** The same for a bar of the fan's level that is not lit, in the colour of the text. */
    private const val DIM = 0x47

    /** Before a glyph is brought in to fit: how much of its box it fills. */
    private const val GLYPH_FILL = 0.88f

    private val BARS = intArrayOf(R.id.qc_bar_1, R.id.qc_bar_2, R.id.qc_bar_3, R.id.qc_bar_4, R.id.qc_bar_5)
    private val LEVELS = intArrayOf(R.id.qc_level_1, R.id.qc_level_2, R.id.qc_level_3, R.id.qc_level_4, R.id.qc_level_5)

    // ---- The notification ----------------------------------------------------------------------

    /** Words alone, for the moment before there is anything better, and for when there cannot be. */
    fun plain(c: Context, channel: String, state: NoticeState? = null): Notification = base(c, channel, state).build()

    fun full(c: Context, channel: String, state: NoticeState): Notification =
        if (state.empty) plain(c, channel, state) else base(c, channel, state)
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(closed(c, state))
            .setCustomBigContentView(opened(c, state))
            .build()

    private fun base(c: Context, channel: String, state: NoticeState?): Notification.Builder {
        val gone = PendingIntent.getBroadcast(c, TAP,
            Intent(c, QuickControlsReceiver::class.java).setAction(QuickControls.ACTION_DISMISSED), FLAGS)
        return Notification.Builder(c, channel)
            .setSmallIcon(runCatching { Icon.createWithBitmap(glyph(c, Icons.FAN, Color.WHITE, 24f)) }
                .getOrElse { Icon.createWithResource(c, android.R.drawable.ic_menu_manage) })
            .setContentTitle(state?.let(::title) ?: "Redmagic Tools")
            // Wherever a notification is shown as words alone.
            .setContentText(state?.let(::summary) ?: "Running in the background")
            .setDeleteIntent(gone)
            .setCategory(Notification.CATEGORY_STATUS)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .apply {
                if (state != null) setColor(state.tones.primary)
                // Leaving the game would close what is being placed over it.
                if (state?.placing == null) setContentIntent(open(c))
                // Android may otherwise keep it back for ten seconds.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                }
            }
    }

    /**
     * The launcher's own intent, so that a tap brings the app forward as its icon would and does
     * not start a second copy of the screen on top of the first.
     */
    private fun open(c: Context): PendingIntent = PendingIntent.getActivity(
        c, TAP,
        c.packageManager.getLaunchIntentForPackage(c.packageName)
            ?: Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        FLAGS
    )

    // ---- What it says --------------------------------------------------------------------------

    private fun has(state: NoticeState, group: Group) = group in state.groups

    private fun title(state: NoticeState): String = state.placing?.game ?: state.playing?.game ?: state.temperature ?: when {
        has(state, Group.FAN) -> fanWords(state.fan)
        // The first of the others it has.
        has(state, Group.PERFORMANCE) -> state.profile.label
        has(state, Group.LIGHTS) -> if (state.lights.any { it.on }) "Lights on" else "Lights off"
        has(state, Group.CHARGE) -> Group.CHARGE.title
        else -> "Redmagic Tools"
    }

    /** The fan in two words, or three. */
    private fun fanWords(fan: NoticeState.Fan): String = when {
        fan.paused -> "Fan paused"
        fan.level == null -> "Fan automatic"
        fan.level == 0 -> "Fan off"
        else -> "Fan level ${fan.level}"
    }

    /** Under the title. */
    private fun under(state: NoticeState): String? {
        val fan = state.fan
        val withFan = has(state, Group.FAN)
        return when {
            state.placing != null -> "Turn the game to ${state.placing.side}, drag L and R, then save."
            state.playing != null -> listOfNotNull(
                state.temperature,
                when {
                    !withFan -> null
                    state.temperature != null && (fan.level ?: 0) > 0 -> "level ${fan.level}"
                    else -> fanWords(fan).let { if (state.temperature != null) it.replaceFirstChar(Char::lowercase) else it }
                }
            ).joinToString(" · ").ifEmpty { null }
            !withFan -> "Performance mode".takeIf { state.temperature == null && has(state, Group.PERFORMANCE) }
            state.temperature != null -> when {
                fan.paused -> "Fan paused for a call"
                fan.level == 0 && fan.byItself -> "Fan off, automatic"
                fan.byItself && fan.level != null -> "${fanWords(fan)}, automatic"
                fan.byGame -> "${fanWords(fan)}, Game Mode"
                else -> fanWords(fan)
            }
            fan.paused -> "For a call"
            fan.level == null -> null
            fan.byItself -> "Automatic"
            fan.byGame -> "Set by Game Mode"
            fan.level == 0 -> "Tap a bar to start it"
            else -> "Set by hand"
        }
    }

    private fun summary(state: NoticeState): String = state.problem ?: listOfNotNull(
        under(state),
        state.profile.label.takeIf { has(state, Group.PERFORMANCE) && state.placing == null && it != title(state) },
        "Lights on".takeIf { has(state, Group.LIGHTS) && state.placing == null && state.lights.any { it.on } && it != title(state) }
    ).joinToString(" · ").ifEmpty { "Running in the background" }

    // ---- Closed --------------------------------------------------------------------------------

    /** One line: how warm, how fast, and two buttons. */
    private fun closed(c: Context, state: NoticeState): RemoteViews {
        val tones = state.tones
        val fan = state.fan
        val withFan = has(state, Group.FAN)
        // What went wrong needs the room, and the game is on the screen.
        val game = if (state.problem != null) null else state.placing?.game ?: state.playing?.game
        val views = RemoteViews(c.packageName,
            if (game != null) R.layout.qc_closed_game else R.layout.qc_closed)

        val figure = game == null && state.temperature != null
        views.setTextViewText(R.id.qc_title, when {
            game != null -> game
            state.temperature != null -> state.temperature
            withFan -> "Fan"
            else -> title(state)
        })
        views.setTextColor(R.id.qc_title, tones.onSurface)
        // A figure is read at a glance, and a name has to fit.
        views.setTextViewTextSize(R.id.qc_title, TypedValue.COMPLEX_UNIT_SP, if (figure) 21f else 16f)

        if (state.problem != null) {
            views.setViewVisibility(R.id.qc_word, View.GONE)
            views.setViewVisibility(R.id.qc_note, View.VISIBLE)
            views.setTextViewText(R.id.qc_note, state.problem)
            views.setTextColor(R.id.qc_note, tones.error)
        } else {
            views.setTextViewText(R.id.qc_word, when {
                state.placing != null -> "Placing targets"
                game != null && state.temperature != null -> state.temperature
                !withFan -> ""
                fan.paused -> "Paused"
                fan.byItself || fan.level == null -> "Auto"
                fan.level == 0 -> "Off"
                else -> "Level ${fan.level}"
            })
            views.setTextColor(R.id.qc_word, tones.onSurfaceVariant)
        }
        if (state.problem != null || state.placing != null || !withFan) views.setViewVisibility(R.id.qc_bars, View.GONE)
        else bars(views, state)

        val buttons = mutableListOf(R.id.qc_quick_1, R.id.qc_quick_2)
        fun button(name: String, picture: Bitmap, does: PendingIntent) {
            val id = buttons.removeAt(0)
            views.setViewVisibility(id, View.VISIBLE)
            views.setImageViewBitmap(id, picture)
            views.setContentDescription(id, name)
            views.setOnClickPendingIntent(id, does)
        }
        if (state.placing != null) {
            button("Cancel", disc(c, tones, QUICK_DP, Icons.XMARK), TriggerEditorService.cancelIntent(c))
            return views
        }
        if (has(state, Group.LIGHTS)) {
            val on = state.lights.any { it.on }
            button(if (on) "Turn the lights off" else "Turn the lights on",
                disc(c, tones, QUICK_DP, Icons.LED, state.lights.firstOrNull { it.on }?.colours.orEmpty()),
                tap(c, Group.LIGHTS, if (on) QuickControls.LIGHTS_OFF else QuickControls.LIGHTS_ON))
        }
        if (has(state, Group.PERFORMANCE)) {
            val raised = state.profile != PerformanceProfile.BALANCED
            val to = if (raised) PerformanceProfile.BALANCED else PerformanceProfile.PERFORMANCE
            button("Performance mode: ${state.profile.label}. Switch to ${to.label}",
                disc(c, tones, QUICK_DP, glyphOf(state.profile), if (raised) listOf(tones.primary) else emptyList(), tones.onPrimary),
                tap(c, Group.PERFORMANCE, to.key))
        }
        return views
    }

    // ---- Open ----------------------------------------------------------------------------------

    private fun opened(c: Context, state: NoticeState): RemoteViews {
        val tones = state.tones
        val views = RemoteViews(c.packageName, R.layout.qc_open)
        val placing = state.placing != null
        val withFan = has(state, Group.FAN) && !placing

        views.setTextViewText(R.id.qc_title, title(state))
        views.setTextColor(R.id.qc_title, tones.onSurface)
        views.setTextViewTextSize(R.id.qc_title, TypedValue.COMPLEX_UNIT_SP,
            if (state.temperature != null && state.playing == null && !placing) 29f else 20f)
        val under = under(state)
        if (under != null) {
            views.setTextViewText(R.id.qc_sub, under)
            views.setTextColor(R.id.qc_sub, tones.onSurfaceVariant)
        } else {
            views.setViewVisibility(R.id.qc_sub, View.GONE)
        }
        if (withFan) {
            bars(views, state)
            LEVELS.forEachIndexed { index, id ->
                val level = index + 1
                // The one it is at, picked by hand, switches it off again.
                val off = state.fan.byHand && state.fan.level == level
                views.setContentDescription(id, if (off) "Turn the fan off" else "Fan level $level")
                views.setOnClickPendingIntent(id, tap(c, Group.FAN, if (off) QuickControls.FAN_OFF else level.toString()))
            }
        } else {
            views.setViewVisibility(R.id.qc_bars, View.GONE)
        }

        (state.problem ?: state.trouble)?.let {
            views.setViewVisibility(R.id.qc_note, View.VISIBLE)
            views.setTextViewText(R.id.qc_note, it)
            views.setTextColor(R.id.qc_note, tones.error)
        }
        actions(c, state).takeIf { it.isNotEmpty() }?.let { actions ->
            views.setViewVisibility(R.id.qc_actions, View.VISIBLE)
            actions.forEach { views.addView(R.id.qc_actions, it) }
        }
        if (placing) return views

        if (has(state, Group.PERFORMANCE)) {
            views.setViewVisibility(R.id.qc_chips, View.VISIBLE)
            PerformanceProfile.entries.forEach { views.addView(R.id.qc_chips, chip(c, state, it, it == state.profile)) }
        }
        rounds(c, state).takeIf { it.isNotEmpty() }?.let { rounds ->
            views.setViewVisibility(R.id.qc_rounds, View.VISIBLE)
            rounds.forEach { views.addView(R.id.qc_rounds, it) }
        }
        return views
    }

    /** The five bars, as many of them lit as the fan's level. */
    private fun bars(views: RemoteViews, state: NoticeState) = BARS.forEachIndexed { index, id ->
        val lit = index < (state.fan.level ?: 0)
        views.setInt(id, "setColorFilter", if (lit) state.tones.primary else state.tones.onSurfaceVariant)
        views.setInt(id, "setImageAlpha", if (lit) 0xFF else DIM)
    }

    /** What can be done about the game that is up, or is being set up. */
    private fun actions(c: Context, state: NoticeState): List<RemoteViews> {
        val tones = state.tones
        if (state.placing != null) return listOf(action(c, state, Icons.XMARK, "Cancel", TriggerEditorService.cancelIntent(c)))
        return buildList {
            state.playing?.let { add(action(c, state, Icons.RENAME, "Edit targets", TriggerRuntimeService.editIntent(c, it))) }
            when (state.crosshair) {
                null -> Unit
                CrosshairService.SHOWING, CrosshairService.HIDDEN -> {
                    val hidden = state.crosshair == CrosshairService.HIDDEN
                    add(action(c, state, if (hidden) Icons.PREVIEW else Icons.HIDE,
                        if (hidden) "Show crosshair" else "Hide crosshair", CrosshairService.toggleIntent(c), R.layout.qc_action_wide))
                    add(RemoteViews(c.packageName, R.layout.qc_action_round).apply {
                        setImageViewBitmap(R.id.qc_action, disc(c, tones, 36f, Icons.POWER))
                        setContentDescription(R.id.qc_action, "Turn off the crosshair")
                        setOnClickPendingIntent(R.id.qc_action, CrosshairService.offIntent(c))
                    })
                }
                else -> add(action(c, state, Icons.TARGET, "Turn off crosshair", CrosshairService.offIntent(c)))
            }
        }
    }

    private fun action(
        c: Context, state: NoticeState, glyph: String, name: String, does: PendingIntent, layout: Int = R.layout.qc_action
    ) = state.tones.let { tones ->
        RemoteViews(c.packageName, layout).apply {
            setInt(R.id.qc_action_fill, "setColorFilter", tones.primary)
            setInt(R.id.qc_action_fill, "setImageAlpha", WASH)
            if (state.roomy) setImageViewBitmap(R.id.qc_action_glyph, glyph(c, glyph, tones.onSurface, 14f))
            else setViewVisibility(R.id.qc_action_glyph, View.GONE)
            setTextViewText(R.id.qc_action_label, name)
            setTextColor(R.id.qc_action_label, tones.onSurface)
            setOnClickPendingIntent(R.id.qc_action, does)
        }
    }

    /**
     * A performance mode, in the manner of the app's own chips: round and washed with the accent at
     * rest, and filled, squarer and opened up to show its name once it is the one picked.
     *
     * Its shape and its words are views and only its icon is a picture. A chip drawn whole would
     * have to be drawn at a width, and how wide the system makes a notification is not known here.
     */
    private fun chip(c: Context, state: NoticeState, profile: PerformanceProfile, on: Boolean): RemoteViews {
        val tones = state.tones
        val chip = RemoteViews(c.packageName, if (on) R.layout.qc_chip_wide else R.layout.qc_chip)
        val ink = if (on) tones.onPrimary else tones.onSurface
        chip.setInt(R.id.qc_chip_fill, "setColorFilter", tones.primary)
        chip.setInt(R.id.qc_chip_fill, "setImageAlpha", if (on) 0xFF else WASH)
        if (on && !state.roomy) chip.setViewVisibility(R.id.qc_chip_glyph, View.GONE)
        else chip.setImageViewBitmap(R.id.qc_chip_glyph, glyph(c, glyphOf(profile), ink, 16f))
        if (on) {
            chip.setTextViewText(R.id.qc_chip_label, profile.label)
            chip.setTextColor(R.id.qc_chip_label, ink)
        }
        chip.setContentDescription(R.id.qc_chip,
            "${Group.PERFORMANCE.title}: ${profile.label}" + if (on) ", selected" else "")
        // The one picked is a button too. A tap that fell through it would open the app, and
        // asking again for what is already set costs nothing.
        chip.setOnClickPendingIntent(R.id.qc_chip, tap(c, Group.PERFORMANCE, profile.key))
        return chip
    }

    /** The round buttons, each a switch with its name under it. */
    private fun rounds(c: Context, state: NoticeState): List<RemoteViews> = buildList {
        val tones = state.tones
        fun round(name: String, says: String, picture: Bitmap, group: Group, value: String) = add(
            RemoteViews(c.packageName, R.layout.qc_round).apply {
                setImageViewBitmap(R.id.qc_round_disc, picture)
                setTextViewText(R.id.qc_round_label, name)
                setTextColor(R.id.qc_round_label, tones.onSurfaceVariant)
                if (!state.roomy) setTextViewTextSize(R.id.qc_round_label, TypedValue.COMPLEX_UNIT_SP, 10f)
                setContentDescription(R.id.qc_round, says)
                setOnClickPendingIntent(R.id.qc_round, tap(c, group, value))
            }
        )
        fun fill(on: Boolean) = if (on) listOf(tones.primary) else emptyList()

        if (has(state, Group.FAN)) {
            val on = state.fan.automatic
            round("Auto fan", "Automatic fan, ${if (on) "on" else "off"}",
                disc(c, tones, ROUND_DP, Icons.AUTO_FAN, fill(on), tones.onPrimary),
                Group.FAN, if (on) QuickControls.FAN_OFF else QuickControls.FAN_AUTO)
        }
        if (has(state, Group.LIGHTS)) state.lights.forEach { lit ->
            val (name, glyph) = when (lit.light) {
                NormalLights.Light.FAN -> "Fan" to Icons.FAN
                NormalLights.Light.LOGO -> "Logo" to Icons.LOGO
                NormalLights.Light.TRIGGERS -> "Triggers" to Icons.TRIGGERS
            }
            round(name, "$name light, ${if (lit.on) "on" else "off"}", disc(c, tones, ROUND_DP, glyph, lit.colours),
                Group.LIGHTS, QuickControls.lightValue(lit.light, !lit.on))
        }
        if (has(state, Group.CHARGE)) {
            val modes = SeparationMode.entries
            val now = state.separation
            val says = when (now) {
                SeparationMode.OFF -> "Charging"
                SeparationMode.GAMING -> "In games"
                SeparationMode.ALWAYS -> "Always"
            }
            round(says, "${Group.CHARGE.title}, ${if (now == SeparationMode.OFF) "off" else says.lowercase()}",
                disc(c, tones, ROUND_DP, Icons.CHARGING, fill(now != SeparationMode.OFF), tones.onPrimary),
                Group.CHARGE, modes[(now.ordinal + 1) % modes.size].key)
        }
    }

    // ---- How it is made ------------------------------------------------------------------------

    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    private const val ROUND_DP = 38f
    private const val QUICK_DP = 32f

    private fun glyphOf(profile: PerformanceProfile): String = when (profile) {
        PerformanceProfile.BALANCED -> Icons.BALANCED
        PerformanceProfile.PERFORMANCE -> Icons.GAUGE_HIGH
        PerformanceProfile.EXTREME -> Icons.EXPERIMENTAL
        PerformanceProfile.ULTRA -> Icons.TURBO
    }

    /** A tap that sets [group] to [value]. See [QuickControls.set]. */
    private fun tap(c: Context, group: Group, value: String): PendingIntent = PendingIntent.getBroadcast(
        c,
        100 + group.ordinal * 16 + QuickControls.values(group).indexOf(value),
        Intent(c, QuickControlsReceiver::class.java)
            .setAction(QuickControls.ACTION_SET)
            .putExtra(QuickControls.EXTRA_GROUP, group.key)
            .putExtra(QuickControls.EXTRA_VALUE, value)
            // Handled ahead of the system's background queue: a tap is waiting on it.
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
        FLAGS
    )

    /**
     * A round button as a picture: filled with [colours], or washed with the accent if there are
     * none. A pattern's go round from the left and over the top, as they do on the fan. [ink] is
     * for the glyph on them, or what shows best is picked.
     */
    private fun disc(
        c: Context, tones: NoticeState.Tones, boxDp: Float, glyph: String, colours: List<Int> = emptyList(), ink: Int? = null
    ): Bitmap {
        val size = pixels(c, boxDp)
        val middle = size / 2f
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        when (colours.size) {
            0 -> fill.color = ColorUtils.setAlphaComponent(tones.primary, WASH)
            1 -> fill.color = colours[0]
            else -> fill.shader = SweepGradient(middle, middle, IntArray(colours.size * 2 + 1) { i ->
                colours[((i + colours.size) / 2) % colours.size]
            }, null)
        }
        canvas.drawCircle(middle, middle, middle, fill)
        val on = when {
            colours.isEmpty() -> tones.onSurface
            ink != null -> ink
            // Where dark and white show equally well, and red is still under white.
            colours.map { ColorUtils.calculateLuminance(it) }.average() > 0.25 -> 0xFF15181C.toInt()
            else -> Color.WHITE
        }
        draw(c, canvas, glyph, on, middle, size * 0.42f)
        return bitmap
    }

    /**
     * [glyph] from the app's icon font as a picture [boxDp] square. A notification is drawn by the
     * system, which has its own fonts and none of this app's.
     */
    private fun glyph(c: Context, glyph: String, color: Int, boxDp: Float): Bitmap {
        val size = pixels(c, boxDp)
        return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            .also { draw(c, Canvas(it), glyph, color, size / 2f, size.toFloat()) }
    }

    private fun draw(c: Context, canvas: Canvas, glyph: String, color: Int, middle: Float, box: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Icons.typeface(c)
            textAlign = Paint.Align.CENTER
            this.color = color
            textSize = box * GLYPH_FILL
        }
        // Some of the font's icons are wider than they are tall, and those are brought in to fit.
        val width = paint.measureText(glyph)
        if (width > box) paint.textSize *= box / width
        val metrics = paint.fontMetrics
        canvas.drawText(glyph, middle, middle - (metrics.ascent + metrics.descent) / 2f, paint)
    }

    private fun pixels(c: Context, dp: Float) = (dp * c.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
}
