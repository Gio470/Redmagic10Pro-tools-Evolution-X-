package com.elitedarkkaiser.redmagic.gametrigger

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.ColorUtils
import com.elitedarkkaiser.redmagic.crosshair.Crosshair
import com.elitedarkkaiser.redmagic.crosshair.CrosshairLook
import com.elitedarkkaiser.redmagic.crosshair.CrosshairService
import com.elitedarkkaiser.redmagic.getSavedGamePackagesStorage
import com.elitedarkkaiser.redmagic.setSavedGamePackagesStorage
import com.elitedarkkaiser.redmagic.ui.CrosshairUi
import com.elitedarkkaiser.redmagic.ui.GlassPrefs
import com.elitedarkkaiser.redmagic.ui.GlassSliderThumb
import com.elitedarkkaiser.redmagic.ui.Icons
import com.elitedarkkaiser.redmagic.ui.LayoutRows
import com.elitedarkkaiser.redmagic.ui.LeftColor
import com.elitedarkkaiser.redmagic.ui.M3
import com.elitedarkkaiser.redmagic.ui.RightColor
import com.elitedarkkaiser.redmagic.ui.TriggerActions
import com.elitedarkkaiser.redmagic.ui.TriggerSides
import com.elitedarkkaiser.redmagic.ui.glassInk
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassItem
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassPad
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassRound
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassRow
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.LabelFormatter
import com.google.android.material.slider.Slider
import kotlin.math.roundToInt

/**
 * The floating trigger editor: a panel of glass over the game, with every control inside this one
 * touchable window. The window it is put in has to have the owners Compose needs: see [OverlayOwner].
 */
@SuppressLint("ViewConstructor")
class TriggerEditorMenu(
    private val context: Context,
    private val draft: TriggerEditorDraft,
    private val display: TriggerDisplayState,
    val state: State,
    private val updated: () -> Unit,
    private val orientationChanged: (NativeTgkOrientation) -> Unit,
    private val save: (Boolean) -> Unit,
    private val cancel: () -> Unit
) {
    class State {
        var leftSelected = true
        var collapsed = false
        var locked = false
        var step = 1
        var tab = TAB_PLACE

        /** The crosshair has just been asked for, and may be under the panel. */
        var clearMiddle = false
    }

    private val m3 = M3(context)
    private val ink = glassInk(m3)
    val view = column()

    /** What the service listens to for dragging the panel: the whole header. */
    val dragHandle: View
    private lateinit var subtitle: TextView
    private lateinit var badge: TextView
    private val status = text("").apply {
        setPadding(m3.dp(16), m3.dp(6), m3.dp(16), 0)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private var errorMessage: String? = null
    private val ready get() = display.orientation == draft.orientation

    /** Goes up with every change of the draft or [state], neither of which can be watched. */
    private val version = mutableIntStateOf(0)

    /** Has whatever composable calls it compose again when anything has changed. */
    private fun watch() { version.intValue }

    /** An arrow is held, and has already been the one step that Undo goes back. */
    private var nudging = false

    init {
        dragHandle = header()
        view.addView(dragHandle)
        view.addView(status)
        view.addView(ComposeView(context).apply { setContent { Body() } },
            lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        render()
    }

    /** What the window behind the panel is filled with: glass where the phone blurs behind it. */
    fun surface(blurred: Boolean): Drawable = GradientDrawable().apply {
        cornerRadius = m3.dpF(28f)
        val tint = when {
            !GlassPrefs.on -> 1f
            blurred -> GlassPrefs.now.menuTint
            else -> maxOf(GlassPrefs.now.menuTint, 0.95f)
        }
        setColor(ColorUtils.setAlphaComponent(m3.surfaceContainerHigh, (tint * 255f).roundToInt()))
        setStroke(m3.dp(1), ColorUtils.setAlphaComponent(m3.onSurface, 46))
    }

    // ---- Small building blocks -------------------------------------------------------------

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private fun text(label: String, style: M3.TypeStyle = M3.Type.bodySmall, color: Int = m3.onSurfaceVariant) =
        TextView(context).apply {
            text = label
            m3.styleText(this, style, color)
        }

    private fun lp(width: Int, height: Int, weight: Float = 0f) =
        LinearLayout.LayoutParams(width, height, weight)

    /** A titled group on its own tonal surface. */
    private fun section(parent: LinearLayout, label: String?, content: (LinearLayout) -> Unit) {
        val group = column().apply {
            background = m3.surfaceShape(ColorUtils.setAlphaComponent(m3.surfaceContainerLow, 150), 20)
            setPadding(m3.dp(12), m3.dp(10), m3.dp(12), m3.dp(12))
            if (label != null) addView(text(label, M3.Type.labelLarge, m3.primary).apply {
                setPadding(m3.dp(4), 0, 0, m3.dp(8))
            })
        }
        content(group)
        parent.addView(group, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = m3.dp(8)
        })
    }

    private fun edit(action: () -> Unit) {
        errorMessage = null
        action()
        render()
    }

    // ---- Called by the service ---------------------------------------------------------------

    fun select(left: Boolean) {
        state.leftSelected = left
        render()
    }

    fun showError(message: String) {
        errorMessage = message
        refreshPosition()
    }

    /** Shows what the draft and [state] are now, and lets the service follow. */
    fun render() {
        refreshPosition()
        updated()
    }

    /** The same without telling the service, for what it is itself in the middle of. */
    fun refreshPosition() {
        subtitle.text = "${draft.layout.name} · ${orientationLabel(draft.orientation)}"
        badge.visibility = if (draft.hasChanges) View.VISIBLE else View.GONE
        val message = errorMessage ?: if (!ready) {
            "Turn the phone to ${draft.orientation.name.lowercase()} to place these targets."
        } else null
        status.visibility = if (message != null) View.VISIBLE else View.GONE
        status.text = message
        status.setTextColor(if (errorMessage != null) m3.error else m3.onSurfaceVariant)
        version.intValue++
    }

    // ---- Layout ------------------------------------------------------------------------------

    private val showsCrosshair get() = ready && !state.collapsed && state.tab == TAB_CROSSHAIR

    /** On the crosshair's tab, low enough for the panel to fit beside the middle of the screen. */
    private fun bodyHeight(): Float {
        val high = display.height / context.resources.displayMetrics.density
        return when {
            !showsCrosshair -> high - 196f
            display.width > display.height -> high - 144f
            else -> high / 2f - 196f
        }.coerceIn(96f, 340f)
    }

    private fun header(): View {
        val handle = column().apply { setPadding(m3.dp(16), m3.dp(6), m3.dp(12), 0) }
        // The grip says "this moves" before anyone tries.
        handle.addView(FrameLayout(context).apply {
            addView(View(context).apply {
                background = m3.surfaceShape(ColorUtils.setAlphaComponent(m3.onSurface, 90), 2)
            }, FrameLayout.LayoutParams(m3.dp(32), m3.dp(4), Gravity.CENTER))
        }, lp(ViewGroup.LayoutParams.MATCH_PARENT, m3.dp(12)))
        handle.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(context).apply {
                setImageDrawable(runCatching { context.packageManager.getApplicationIcon(draft.profile.packageName) }
                    .getOrNull())
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, lp(m3.dp(32), m3.dp(32)).apply { marginEnd = m3.dp(10) })
            addView(column().apply {
                addView(text(draft.profile.appLabel, M3.Type.titleMedium, m3.onSurface).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                subtitle = text("").apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                addView(subtitle)
            }, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            badge = text("Unsaved", M3.Type.labelSmall, m3.onTertiaryContainer).apply {
                setPadding(m3.dp(8), m3.dp(4), m3.dp(8), m3.dp(4))
                background = m3.surfaceShape(m3.tertiaryContainer, 12)
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
            addView(badge, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = m3.dp(4)
            })
            addView(ComposeView(context).apply { setContent { HeaderButtons() } })
        })
        handle.contentDescription = "Drag to move the trigger editor"
        return handle
    }

    @Composable
    private fun HeaderButtons() {
        watch()
        Row(Modifier.padding(2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassRound(if (state.collapsed) Icons.CHEVRON_DOWN else Icons.CHEVRON_UP,
                if (state.collapsed) "Expand editor" else "Collapse editor", ink) {
                state.collapsed = !state.collapsed
                render()
            }
            GlassRound(Icons.XMARK, "Close editor without saving", ink) { cancel() }
        }
    }

    @Composable
    private fun Body() {
        watch()
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!ready) {
                val other = display.orientation
                GlassRow(listOf(GlassItem("Edit ${other.name.lowercase()} instead", Icons.CYCLE,
                    "Edit ${other.name.lowercase()} instead", on = true) { orientationChanged(other) }), ink)
            } else if (!state.collapsed) {
                Tabs()
                // Views, in a scroller of their own kind: its sliders ask for one before they let a
                // finger that starts on them scroll. As tall before the crosshair is on as after,
                // so that the panel is moved clear of it for good.
                if (showsCrosshair) AndroidView({
                    ScrollView(it).apply {
                        overScrollMode = View.OVER_SCROLL_NEVER
                        isVerticalScrollBarEnabled = false
                        addView(crosshair())
                    }
                }, Modifier.fillMaxWidth().height(bodyHeight().dp).clip(RoundedCornerShape(20.dp)))
                else key(state.tab) {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = bodyHeight().dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        when (state.tab) {
                            TAB_PLACE -> Place()
                            TAB_TRIGGERS -> Triggers()
                            TAB_LAYOUTS -> Layouts()
                            else -> Options()
                        }
                    }
                }
            }
            // The crosshair is kept as it is changed, so its tab has nothing to save.
            if (ready && !showsCrosshair) GlassRow(listOf(
                GlassItem("Undo", Icons.UNDO, enabled = !state.locked, weight = 0.6f, shown = draft.canUndo) {
                    edit { draft.undo() }
                },
                GlassItem("Save", Icons.CHECK, "Save") { save(false) },
                GlassItem("Save & enable", Icons.POWER, "Save & enable", on = true, weight = 1.6f) { save(true) }
            ), ink, height = 46.dp)
        }
    }

    /** The one picked opens up to say its name, as in the app's own bar. */
    @Composable
    private fun Tabs() {
        watch()
        GlassRow(listOf(
            Triple(TAB_PLACE, "Place", Icons.DROP_POSITION),
            Triple(TAB_TRIGGERS, "Triggers", Icons.TRIGGERS),
            Triple(TAB_LAYOUTS, "Layouts", Icons.LAYOUTS),
            Triple(TAB_OPTIONS, "Options", Icons.CONFIGURE),
            Triple(TAB_CROSSHAIR, "Crosshair", Icons.TARGET)
        ).map { (tab, name, glyph) ->
            val on = state.tab == tab
            GlassItem(name, glyph, name, on, weight = if (on) 2.6f else 1f, choice = true) {
                state.tab = tab
                state.clearMiddle = tab == TAB_CROSSHAIR
                render()
            }
        }, ink)
    }

    // ---- Tabs --------------------------------------------------------------------------------

    @Composable
    private fun Note(value: String, middle: Boolean = false) = BasicText(value, Modifier.fillMaxWidth(),
        TextStyle(Color(m3.onSurfaceVariant), 13.sp, textAlign = if (middle) TextAlign.Center else TextAlign.Start))

    @Composable
    private fun Tile(item: GlassItem) = GlassRow(listOf(item), ink, height = 48.dp)

    /** L on the left and R on the right, as on the phone, with the arrows for the one picked between. */
    @Composable
    private fun Place() {
        watch()
        val left = state.leftSelected
        val free = !state.locked
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Tile(GlassItem("Left target", label = "L", on = left, tint = LeftColor, choice = true) { select(true) })
                Tile(GlassItem("Swap L and R", Icons.SWAP, "Swap", enabled = free) { edit(draft::swap) })
                Tile(GlassItem("Line R up with L", Icons.ALIGN, "Align", enabled = free) { edit(draft::align) })
            }
            GlassPad("${state.step} px", ink, free,
                onStep = {
                    state.step = when (state.step) { 1 -> 5; 5 -> 10; else -> 1 }
                    render()
                },
                onMove = { dx, dy ->
                    if (!nudging) { nudging = true; draft.beginGesture() }
                    edit { draft.nudge(state.leftSelected, dx * state.step, dy * state.step) }
                },
                onMoved = {
                    nudging = false
                    draft.endGesture()
                    render()
                })
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Tile(GlassItem("Right target", label = "R", on = !left, tint = RightColor, choice = true) { select(false) })
                Tile(GlassItem(if (free) "Lock the targets" else "Unlock the targets",
                    if (free) Icons.LOCK_OPEN else Icons.LOCK, "Lock", on = !free) {
                    state.locked = !state.locked
                    render()
                })
                Tile(GlassItem("Reset the targets", Icons.CYCLE, "Reset", enabled = free) {
                    edit { draft.reset(display, m3.dp(18)) }
                })
            }
        }
        val rect = if (left) draft.mapping?.left else draft.mapping?.right
        Note(rect?.let { "${if (left) "L" else "R"} is at ${(it.left + it.right) / 2}, ${(it.top + it.bottom) / 2}" }
            ?: "Drag L and R on the screen.", middle = true)
    }

    @Composable
    private fun Triggers() {
        watch()
        val left = state.leftSelected
        TriggerSides(left, ink) { select(it) }
        TriggerActions(left,
            if (left) draft.profile.effectiveLeftBehavior() else draft.profile.effectiveRightBehavior(),
            if (left) draft.profile.effectiveLeftRapidFireCount() else draft.profile.effectiveRightRapidFireCount(),
            ink, Color(m3.onSurfaceVariant)
        ) { behavior, count -> edit { draft.setBehavior(left, behavior, count) } }
    }

    @Composable
    private fun Layouts() {
        watch()
        LayoutRows(draft.profile.layouts, draft.profile.activeLayoutId, ink,
            onPick = { layout ->
                edit {
                    draft.selectLayout(layout.id)
                    draft.attachDisplay(display, m3.dp(18))
                }
            },
            onCopy = { edit { draft.duplicateLayout() } })
        Note("Up to five for each game.")
    }

    @Composable
    private fun Options() {
        watch()
        GlassRow(NativeTgkOrientation.entries.map { value ->
            val name = orientationLabel(value)
            GlassItem(name, label = name, on = value == draft.orientation, choice = true) { orientationChanged(value) }
        }, ink)
        val haptics = draft.profile.hapticsEnabled
        val name = if (haptics) "Vibration on" else "Vibration off"
        GlassRow(listOf(GlassItem(name, Icons.HAPTICS, name, haptics) { edit { draft.setHaptics(!haptics) } }), ink)
        Note("Vibrates each time you press a trigger.")
    }

    private fun switchRow(parent: LinearLayout, label: String, description: TextView, checked: Boolean,
        changed: (Boolean) -> Unit): MaterialSwitch {
        val line = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = m3.dp(60)
            setPadding(m3.dp(4), 0, 0, 0)
        }
        line.addView(column().apply {
            addView(text(label, M3.Type.titleSmall, m3.onSurface))
            addView(description)
        }, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = m3.dp(8) })
        val switch = MaterialSwitch(context).apply {
            isChecked = checked
            contentDescription = label
            m3.tintSwitch(this)
            setOnCheckedChangeListener { _, value -> changed(value) }
        }
        line.addView(switch)
        line.setOnClickListener { switch.isChecked = !switch.isChecked }
        parent.addView(line)
        return switch
    }

    /**
     * The crosshair, changed over the game it is for. It is not part of the layout being edited:
     * it is kept at once, for every game, and nothing here builds the panel anew.
     */
    private fun crosshair(): View {
        val parent = column()
        val game = draft.profile.packageName
        val refreshers = mutableListOf<() -> Unit>()
        fun covered() = Crosshair.everywhere(context) || game in Crosshair.games(context)
        fun on() = Crosshair.enabled(context) && covered()
        fun look() = Crosshair.look(context)
        fun refresh() = refreshers.forEach { it() }
        fun change(next: CrosshairLook) { Crosshair.setLook(context, next); refresh() }

        val status = text("")
        val rest = column()
        refreshers += {
            status.text = when {
                !on() -> if (covered()) "An aim mark over your games" else "Also adds ${draft.profile.appLabel} to your games"
                !Crosshair.hasAccess(context) -> "Needs usage access in Android's settings"
                else -> CrosshairService.status ?: "Starting"
            }
            rest.visibility = if (on()) View.VISIBLE else View.GONE
        }
        section(parent, null) { group ->
            val switch = switchRow(group, "Crosshair", status, on()) { value ->
                if (value == on()) return@switchRow
                if (value && !covered())
                    setSavedGamePackagesStorage(context, getSavedGamePackagesStorage(context) + game)
                Crosshair.setEnabled(context, value)
                if (value) Crosshair.ensureAccess(context) { refresh() }
                refresh()
            }
            // It can be turned off from the notification too.
            refreshers += { if (switch.isChecked != on()) switch.isChecked = on() }
        }
        section(rest, "Shape") { CrosshairUi.shapes(it, refreshers, ::look, ::change) }
        section(rest, "Colour") { group ->
            // One picked with the colour wheel, in a version that had one for this.
            val own = look().color.takeIf { id -> CrosshairUi.colours.none { it.first == id } }
            CrosshairUi.swatches(group, CrosshairUi.colours + listOfNotNull(own?.let { it to "Custom colour" }),
                refreshers, ::look, ::change)
        }
        section(rest, null) { group ->
            slider(group, "Size", look().sizeDp, Crosshair.SIZES, "") { change(look().copy(sizeDp = it)) }
            slider(group, "Thickness", look().thicknessDp, Crosshair.THICKNESSES, "") { change(look().copy(thicknessDp = it)) }
            slider(group, "Opacity", look().opacity, Crosshair.MIN_OPACITY..Crosshair.MAX_OPACITY, "%") {
                change(look().copy(opacity = it))
            }
        }
        section(rest, "Position") { group ->
            CrosshairUi.position(group, refreshers) { x, y -> Crosshair.setShift(context, x, y); refresh() }
        }
        section(rest, null) { group ->
            switchRow(group, "Dark outline", text("Easier to see on bright scenes"), look().outline) {
                change(look().copy(outline = it))
            }
            switchRow(group, "Quick hide button", text("Tap it to hide or show the crosshair"), Crosshair.button(context)) {
                Crosshair.setButton(context, it)
            }
        }
        section(rest, null) { group ->
            switchRow(group, "Show in every app", text("Not only in your games"), Crosshair.everywhere(context)) {
                // Or it would be gone from under the user's finger.
                if (!it && game !in Crosshair.games(context))
                    setSavedGamePackagesStorage(context, getSavedGamePackagesStorage(context) + game)
                Crosshair.setEverywhere(context, it)
                Crosshair.ensureAccess(context) { refresh() }
                refresh()
            }
        }
        rest.addView(text("Saved as you change it, for all your games.").apply { setPadding(m3.dp(4), 0, m3.dp(4), 0) })
        parent.addView(rest)

        // The service finds the game in its own time.
        val tick = object : Runnable { override fun run() { refresh(); parent.postDelayed(this, 1_000L) } }
        parent.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { parent.post(tick) }
            override fun onViewDetachedFromWindow(v: View) { parent.removeCallbacks(tick) }
        })
        refresh()
        return parent
    }

    private fun slider(parent: LinearLayout, label: String, start: Int, range: IntRange, unit: String,
        changed: (Int) -> Unit) {
        val value = text("$start$unit", M3.Type.labelLarge, m3.onSurface)
        parent.addView(LinearLayout(context).apply {
            setPadding(m3.dp(4), m3.dp(4), m3.dp(4), 0)
            addView(text(label, M3.Type.titleSmall, m3.onSurface), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(value)
        })
        parent.addView(Slider(context).apply {
            valueFrom = range.first.toFloat()
            valueTo = range.last.toFloat()
            stepSize = 1f
            this.value = start.toFloat()
            labelBehavior = LabelFormatter.LABEL_GONE
            isTickVisible = false
            thumbTintList = ColorStateList.valueOf(m3.primary)
            trackActiveTintList = ColorStateList.valueOf(m3.primary)
            trackInactiveTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(m3.primary, 48))
            haloTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(m3.primary, 48))
            contentDescription = label
            if (GlassPrefs.on) {
                // Its real size, or the slider stretches it and cuts it off at the ends.
                thumbWidth = m3.dp(38)
                thumbHeight = m3.dp(24)
                setCustomThumbDrawable(GlassSliderThumb(context, m3.primary))
                trackHeight = m3.dp(12)
                thumbTrackGapSize = 0
            }
            addOnChangeListener { _, now, fromUser ->
                value.text = "${now.roundToInt()}$unit"
                if (fromUser) changed(now.roundToInt())
            }
        }, lp(ViewGroup.LayoutParams.MATCH_PARENT, m3.dp(48)))
    }

    private fun orientationLabel(value: NativeTgkOrientation) =
        value.name.lowercase().replaceFirstChar { it.uppercase() }

    companion object {
        const val TAB_PLACE = "Targets"
        const val TAB_TRIGGERS = "Behavior"
        const val TAB_LAYOUTS = "Layouts"
        const val TAB_OPTIONS = "Options"
        const val TAB_CROSSHAIR = "Crosshair"
    }
}
