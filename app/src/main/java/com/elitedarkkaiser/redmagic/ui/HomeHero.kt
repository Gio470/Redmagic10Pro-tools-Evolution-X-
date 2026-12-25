package com.elitedarkkaiser.redmagic.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import com.elitedarkkaiser.redmagic.LedOwner
import com.elitedarkkaiser.redmagic.LedOwnership
import com.elitedarkkaiser.redmagic.MagicKeyRuntime
import com.elitedarkkaiser.redmagic.isAutoFanEnabledStorage
import com.elitedarkkaiser.redmagic.parts.CoolingOverrides
import com.elitedarkkaiser.redmagic.savedFanLedStateStorage
import com.elitedarkkaiser.redmagic.savedLogoLedStateStorage
import com.elitedarkkaiser.redmagic.savedShoulderLedStateStorage
import com.elitedarkkaiser.redmagic.state.LedState
import com.elitedarkkaiser.redmagic.ui.glassbar.GlassRound
import com.elitedarkkaiser.redmagic.ui.phone3d.PhoneHero
import com.elitedarkkaiser.redmagic.ui.phone3d.PhoneLive
import com.elitedarkkaiser.redmagic.ui.phone3d.PhoneScene
import com.elitedarkkaiser.redmagic.ui.phone3d.PhoneView
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Home's phone: the 3D model, doing what the real one is, with a label for each part that can be
 * read or set and a line from the label to the part. The lines follow the phone as it is turned.
 *
 * It is one view for as long as the tab lasts. Without the model the labels are two plain columns.
 */
@SuppressLint("ViewConstructor")
internal class HomeHero(
    context: Context,
    /** Looks at the phone and its root access again. */
    onRecheck: () -> Unit,
    /** Told the title of the Hardware card a tapped label is about. */
    private val onOpen: (String) -> Unit,
    /** Switches one of the three lights: 0 the fan's, 1 the logo's, 2 the triggers'. */
    private val onLight: (Int, Boolean) -> Unit,
    /** Sets the fan's level, or 0 for off, and calls back when that is done. */
    private val onFan: (Int, () -> Unit) -> Unit,
    /** The level the fan was last run at, for switching it on. */
    private val lastFanLevel: () -> Int,
) : ViewGroup(context) {
    private val m3 = M3(context)
    private val ink = glassInk(m3)

    /** The model, or null where it cannot be drawn. */
    private var phone: PhoneView? = PhoneHero.labelled(context)
    private val lines = Lines(context)
    private val spare by lazy(LazyThreadSafetyMode.NONE) { PhoneScene() }

    // ---- What the labels say ----

    private val name = Outlined(context).apply {
        m3.styleText(this, M3.Type.titleLarge, m3.onSurface)
        typeface = Typeface.create(Typeface.SANS_SERIF, 800, false)
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
    }
    private val dot = GradientDrawable().apply { shape = GradientDrawable.OVAL }
    private val status = Outlined(context).apply {
        m3.styleText(this, M3.Type.bodyMedium, m3.onSurfaceVariant)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    private val again = TextView(context).apply {
        text = Icons.CYCLE
        m3.styleGlyph(this, 12f, m3.onSurfaceVariant)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val state = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = m3.dp(48)
        setPadding(0, 0, m3.dp(10), 0)
        addView(View(context).apply { background = dot }, LinearLayout.LayoutParams(m3.dp(8), m3.dp(8))
            .apply { marginEnd = m3.dp(7) })
        addView(status)
        addView(again, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { marginStart = m3.dp(8) })
        background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(m3.onSurface, 26)), null,
            GradientDrawable().apply { cornerRadius = m3.dpF(20f); setColor(Color.WHITE) })
        setOnClickListener {
            tapped(this)
            onRecheck()
        }
    }
    private val header = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(state, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private val degrees = figure(38f)
    private val warmth = caption().apply { typeface = Typeface.create(Typeface.SANS_SERIF, 700, false) }
    private val temperature = label("Fan") {
        orientation = LinearLayout.VERTICAL
        setPadding(m3.dp(15), m3.dp(12), m3.dp(12), m3.dp(12))
        addView(caption("Temperature"))
        addView(degrees, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, sp(46f)))
        addView(warmth)
    }

    private val keyDoes = value()
    private val keyGlyph = TextView(context).apply {
        m3.styleGlyph(this, 15f, m3.primary)
        gravity = Gravity.CENTER
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val key = label("Magic Key") { pill("Magic Key", keyDoes, keyGlyph, 32) }

    private class Light(val title: String) {
        var on by mutableStateOf(false)
        var colours by mutableStateOf(emptyList<Int>())

        /** What it was just switched to, until the light itself says so. */
        var wanted: Boolean? = null
        lateinit var setting: TextView
        lateinit var label: View
    }
    private val lights = listOf(Light("Fan LED"), Light("Logo LED"), Light("Trigger LED"))
    private val logo = lightLabel(1, "Logo")
    private val triggers = lightLabel(2, "Triggers")

    private var fanOn by mutableStateOf(false)
    private var fanLevel by mutableIntStateOf(0)

    /** How many changes made here are still on their way to the fan. */
    private var fanChanges = 0
    private var rpm: Int? = null
    private var automatic = false
    private val speed = figure(30f)
    private val levelText = caption()
    private val fan = label("Fan") {
        orientation = LinearLayout.VERTICAL
        // Little at the end, where the buttons are larger than they look.
        setPadding(m3.dp(14), m3.dp(3), m3.dp(5), m3.dp(8))
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            addView(caption("Fan"), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(ComposeView(context).apply {
                setContent {
                    GlassRound(Icons.POWER, if (fanOn) "Fan, on" else "Fan, off", ink, on = fanOn, size = 38.dp, room = 48.dp,
                        action = if (fanOn) "Turn off" else "Turn on") { switchFan(!fanOn) }
                }
            }, LinearLayout.LayoutParams(m3.dp(48), m3.dp(48)))
        })
        val end = m3.dp(9)
        addView(speed, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, sp(38f)).apply { marginEnd = end })
        addView(ComposeView(context).apply { setContent { GlassLevels(if (fanOn) fanLevel else 0, ink, ::setFan) } },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = end })
        addView(levelText)
        addView(View(context).apply { setBackgroundColor(ColorUtils.setAlphaComponent(m3.onSurface, 30)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, m3.dp(1)).apply { topMargin = m3.dp(8); marginEnd = end })
        addView(LinearLayout(context).apply {
            lights[0].label = this
            clipChildren = false
            row("Light", value().also { lights[0].setting = it }, lightButton(0, "Fan light"))
            opens(this, "Fan LED", 12f)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = m3.dp(2) })
    }

    private val left = listOf(
        Label(temperature, PhoneScene.Part.VENT, TEMPERATURE_AT),
        Label(key, PhoneScene.Part.KEY, KEY_AT),
        Label(triggers, PhoneScene.Part.TRIGGER, TRIGGER_AT),
    )
    private val right = listOf(
        Label(fan, PhoneScene.Part.FAN, FAN_AT),
        Label(logo, PhoneScene.Part.LOGO, LOGO_AT),
    )
    private val labels = left + right
    private var showing = true

    /** One label, the part it is about, and how far down the phone its middle goes, if there is room. */
    private class Label(val view: View, val part: PhoneScene.Part, val at: Float)

    private val showLights = Runnable { showLights() }

    /** Runs on whichever thread wrote to the hardware. */
    private val lightsChanged = Runnable {
        removeCallbacks(showLights)
        post(showLights)
    }

    init {
        clipChildren = false
        clipToPadding = false
        layoutDirection = LAYOUT_DIRECTION_LTR
        phone?.let {
            it.whenPointed = lines::follow
            it.whenFailed = {
                phone = null
                lines.follow(null)
                requestLayout()
            }
            addView(it)
        }
        addView(lines)
        addView(header)
        labels.forEach { addView(it.view) }

        // What the poll last read, so the fan is already turning when the phone is first drawn.
        PhoneLive.seed(context)
        if (LiveHardware.read) PhoneLive.fanRead(LiveHardware.fanOn, LiveHardware.fanLevel, LiveHardware.rpm)
        fanOn = LiveHardware.fanOn
        fanLevel = LiveHardware.fanLevel.coerceIn(0, 5)
        rpm = LiveHardware.rpm
        automatic = isAutoFanEnabledStorage(context)
        showTemperature(null, "--")
        showSpeed()
        showLights()
        showKey()
    }

    // ---- What is written on them ----

    /** [ok] is null while that is still being looked at. */
    fun show(model: String, text: String, ok: Boolean?) {
        // "10 Pro" stays in one piece where the name takes two lines.
        val title = model.replace("10 Pro", "10\u00A0Pro")
        if (name.text.toString() != title) name.text = title
        if (status.text.toString() != text) status.text = text
        describeState()
        dot.setColor(when (ok) { true -> m3.primary; false -> m3.error; null -> m3.onSurfaceVariant })
    }

    /** [controls] when the labels would work. [canRecheck] when no other card offers it. */
    fun arrange(controls: Boolean, canRecheck: Boolean) {
        again.visibility = if (canRecheck) VISIBLE else GONE
        state.isClickable = canRecheck
        state.isFocusable = canRecheck
        describeState()
        if (showing == controls) return
        showing = controls
        val visibility = if (controls) VISIBLE else GONE
        labels.forEach { it.view.visibility = visibility }
        lines.visibility = visibility
        requestLayout()
    }

    private fun describeState() {
        state.contentDescription = if (state.isClickable) "${status.text}. Check the phone again." else status.text
    }

    fun showTemperature(tempF: Float?, display: String) {
        // The unit small beside the figure.
        val unit = display.indexOf('°')
        degrees.text = if (tempF == null) "--" else SpannableString(display).apply {
            if (unit > 0) setSpan(RelativeSizeSpan(0.5f), unit, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val (text, colour) = when {
            tempF == null -> "" to m3.onSurfaceVariant
            tempF >= TEMP_HOT_F -> "Hot" to m3.error
            tempF >= TEMP_WARM_F -> "Warm" to m3.tertiary
            else -> "Cool" to m3.primary
        }
        warmth.text = text
        warmth.setTextColor(colour)
        temperature.contentDescription = if (tempF == null) "Temperature" else "Temperature: $display, $text"
    }

    /** The speed it is turning at, which is a reading, and so is always shown. */
    fun showRpm(rpm: Int?) {
        this.rpm = rpm
        showSpeed()
        // Whatever else can change without telling anyone.
        showKey()
        showLights()
    }

    /** What the fan is set to. Not while a change made here is still being written. */
    fun showFan(on: Boolean, level: Int, automatic: Boolean) {
        if (fanChanges > 0) return
        fanOn = on
        fanLevel = level.coerceIn(0, 5)
        this.automatic = automatic
        showSpeed()
    }

    private fun showSpeed() {
        val turning = fanOn && rpm != null
        speed.text = if (!fanOn) "Off" else SpannableString("${rpm ?: "--"} RPM").apply {
            setSpan(RelativeSizeSpan(0.42f), length - 3, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        levelText.text = if (automatic && fanOn) "Automatic" else if (fanOn) "Level $fanLevel of 5" else "Pick a level"
        fan.contentDescription = if (turning) "Fan: $rpm RPM, ${levelText.text}" else "Fan: ${speed.text}"
    }

    private fun switchFan(on: Boolean) = setFan(if (on) lastFanLevel().coerceIn(1, 5) else 0)

    /** By hand, which takes it from automatic control. */
    private fun setFan(level: Int) {
        // Already so, both here and at the fan, which something else may have moved since.
        fun at(on: Boolean, now: Int) = on == level > 0 && (level == 0 || now == level)
        if (!automatic && at(fanOn, fanLevel) && at(PhoneLive.fanOn, PhoneLive.fanLevel)) return
        // Games, fast charging and the performance modes keep it from going below this.
        val held = CoolingOverrides.floor
        if (level < held) {
            UiToast.info(context, if (level == 0) "Automatic cooling is keeping the fan on" else "Automatic cooling holds level $held")
            showFan(true, maxOf(PhoneLive.fanLevel, held), automatic = true)
            if (level > 0) return
        } else {
            fanOn = level > 0
            if (level > 0) fanLevel = level
            automatic = false
            rpm = null
            showSpeed()
        }
        fanChanges++
        onFan(level) { fanChanges-- }
    }

    private fun showLights() {
        // While something else has the lights, what they are set to, which is what is switched here.
        val held = LedOwnership.current(context) != LedOwner.NORMAL
        val states = if (held) listOf(savedFanLedStateStorage(context), savedLogoLedStateStorage(context), savedShoulderLedStateStorage(context))
            else listOf(PhoneLive.fanLed, PhoneLive.logoLed, PhoneLive.shoulderLed)
        states.forEachIndexed { i, live ->
            val light = lights[i]
            if (light.wanted == live.enabled) light.wanted = null
            val state = live.copy(enabled = light.wanted ?: live.enabled)
            light.on = state.enabled
            light.colours = if (state.enabled) coloursOf(state, i == 0) else emptyList()
            val all = LightingTabUi.summary(state, i == 0)
            // The colour is on the button.
            val short = all.substringBefore(" · ")
            if (light.setting.text.toString() != short) light.setting.text = short
            light.label.contentDescription = "${light.title}: $all"
        }
    }

    private fun coloursOf(state: LedState, fan: Boolean) = scene.coloursOf(state, fan)

    /** For its colours, which it knows whether or not it is drawn. */
    private val scene: PhoneScene get() = phone?.scene ?: spare

    private fun switchLight(index: Int, on: Boolean) {
        lights[index].wanted = on
        onLight(index, on)
        showLights()
        when (LedOwnership.current(context)) {
            LedOwner.CHARGING -> UiToast.info(context, "Saved. Charging has the lights for now")
            LedOwner.CALL -> UiToast.info(context, "Saved. The call has the lights for now")
            LedOwner.GAME_MODE -> UiToast.info(context, "Saved. The game has the lights for now")
            LedOwner.NORMAL -> Unit
        }
        // It may be something else's to light for now, and never say so.
        postDelayed({ if (lights[index].wanted == on) { lights[index].wanted = null; showLights() } }, 3000L)
    }

    private fun showKey() {
        val action = MagicKeyRuntime.mode(context).label.let { mode -> MagicKeyUi.Action.entries.firstOrNull { it.mode == mode } }
        val does = action?.short ?: "Off"
        if (keyDoes.text.toString() == does) return
        keyDoes.text = does
        keyGlyph.text = action?.glyph ?: Icons.DISABLED
        keyGlyph.setTextColor(if (action != null) m3.primary else m3.onSurfaceVariant)
        key.contentDescription = "Magic Key: ${action?.title ?: "Off"}"
    }

    // ---- How they are made ----

    private fun sp(value: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics).toInt()

    private fun caption(text: String = "") = TextView(context).apply {
        this.text = text
        m3.styleText(this, M3.Type.bodySmall, m3.onSurfaceVariant)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    /** A setting in a word, drawn smaller where it would not fit. */
    private fun value() = TextView(context).apply {
        m3.styleText(this, M3.Type.titleMedium, m3.onSurface)
        letterSpacing = 0f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setAutoSizeTextTypeUniformWithConfiguration(10, 16, 1, TypedValue.COMPLEX_UNIT_SP)
    }

    /** A reading, as large as fits and no larger than [most] sp. */
    private fun figure(most: Float) = TextView(context).apply {
        setTextColor(m3.onSurface)
        typeface = Typeface.create(Typeface.SANS_SERIF, 600, false)
        letterSpacing = -0.03f
        includeFontPadding = false
        gravity = Gravity.CENTER_VERTICAL
        maxLines = 1
        setAutoSizeTextTypeUniformWithConfiguration(14, most.toInt(), 1, TypedValue.COMPLEX_UNIT_SP)
    }

    /** One of the app's cards, opening [title]'s page when tapped. */
    private fun label(title: String, fill: LinearLayout.() -> Unit) = LinearLayout(context).apply {
        // An edge of its own, for where it lies over the phone.
        background = m3.cardShape(m3.tintedSurface, CORNER_DP, ColorUtils.setAlphaComponent(m3.onSurface, 34))
        clipChildren = false
        clipToPadding = false
        fill()
        opens(this, title, CORNER_DP.toFloat())
        m3.springPress(this, 0.97f)
    }

    private fun opens(view: View, title: String, cornerDp: Float) {
        view.foreground = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(m3.onSurface, 26)), null,
            GradientDrawable().apply { cornerRadius = m3.dpF(cornerDp); setColor(Color.WHITE) })
        view.isClickable = true
        view.isFocusable = true
        view.setOnClickListener {
            tapped(it)
            onOpen(title)
        }
    }

    private fun LinearLayout.row(title: String, value: TextView, end: View, endDp: Int = 48) {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(caption(title))
            addView(value, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, sp(22f)))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(end, LinearLayout.LayoutParams(m3.dp(endDp), m3.dp(48)))
    }

    private fun LinearLayout.pill(title: String, value: TextView, end: View, endDp: Int = 48) {
        // A button, at 48, is larger than it looks.
        setPadding(m3.dp(15), m3.dp(5), m3.dp(if (endDp == 48) 2 else 10), m3.dp(5))
        row(title, value, end, endDp)
    }

    private fun lightButton(index: Int, name: String) = ComposeView(context).apply {
        setContent { GlassLight(name, lights[index].on, lights[index].colours, ink) { switchLight(index, it) } }
    }

    private fun lightLabel(index: Int, title: String) = label(lights[index].title) {
        pill(title, value().also { lights[index].setting = it }, lightButton(index, "$title light"))
    }.also { lights[index].label = it }

    // ---- Where they go ----

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val screen = resources.configuration.screenHeightDp
        val inner = minOf(width, m3.dp(MOST_WIDE_DP))
        val gap = m3.dp(GAP_DP)
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        fun exactly(size: Int) = MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY)
        val column = if (phone == null) (inner - gap) / 2 else (inner * 0.375f).toInt()
        header.measure(MeasureSpec.makeMeasureSpec(if (phone == null) inner else column + m3.dp(8), MeasureSpec.AT_MOST), free)
        labels.forEach { if (showing) it.view.measure(exactly(column), free) }
        // As much of the screen as there is over the bar, with the strip under it.
        val phoneTall = if (phone == null) 0 else m3.dp((screen - AROUND_DP).coerceIn(LEAST_TALL_DP, MOST_TALL_DP))
        place(inner, phoneTall)
        val height = maxOf(phoneTall, header.measuredHeight, if (showing) labels.maxOf { bottoms[it] ?: 0 } else 0)
        phone?.let {
            it.scene.aside = ((ASIDE - 0.5f) * inner) / height
            it.measure(exactly(width), exactly(height))
        }
        lines.measure(exactly(width), exactly(height))
        setMeasuredDimension(width, height)
    }

    private val tops = HashMap<Label, Int>()
    private val bottoms = HashMap<Label, Int>()

    /** Each label beside its part, or further down where the one over it has the room. */
    private fun place(inner: Int, phoneTall: Int) {
        if (!showing) return
        val gap = m3.dp(GAP_DP)
        fun down(column: List<Label>, from: Int) {
            var free = from
            column.forEach { label ->
                val tall = label.view.measuredHeight
                val top = maxOf(free, (label.at * phoneTall).toInt() - tall / 2)
                tops[label] = top
                bottoms[label] = top + tall
                free = top + tall + gap
            }
        }
        val under = header.measuredHeight
        down(left, under)
        down(right, if (phoneTall == 0) under else (FAN_PART_AT * phoneTall).toInt() + m3.dp(16))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val width = r - l
        val inner = minOf(width, m3.dp(MOST_WIDE_DP))
        val start = (width - inner) / 2
        phone?.layout(0, 0, width, b - t)
        lines.layout(0, 0, width, b - t)
        header.layout(start, 0, start + header.measuredWidth, header.measuredHeight)
        if (!showing) return
        fun put(column: List<Label>, x: (View) -> Int) = column.forEach {
            val from = x(it.view)
            val top = tops[it] ?: 0
            it.view.layout(from, top, from + it.view.measuredWidth, top + it.view.measuredHeight)
        }
        put(left) { start }
        put(right) { start + inner - it.measuredWidth }
        lines.invalidate()
    }

    /** From each label to its part of the phone, while that part can be seen. */
    private inner class Lines(context: Context) : View(context) {
        private var parts: FloatArray? = null
        private val path = Path()
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val dark = ColorUtils.calculateLuminance(m3.surface) < 0.5
        private val core = if (dark) m3.onSurface else m3.primary
        private val halo = m3.surface

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        /** What a frame of the phone says of where its parts are, or null when there is no phone. */
        fun follow(now: FloatArray?) {
            val before = parts
            parts = now
            // It hardly moves while it is left alone.
            if (before != null && now != null && now.indices.all { abs(before[it] - now[it]) < 0.0004f }) {
                parts = before
                return
            }
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val parts = parts ?: return
            if (!showing) return
            val ring = m3.dpF(5f)
            labels.forEach { label ->
                val i = label.part.ordinal * 3
                val x = parts[i] * width
                val y = parts[i + 1] * height
                val box = label.view
                // Turned away, under its own label, or off the edge.
                var seen = ((parts[i + 2] - 0.06f) / 0.16f).coerceIn(0f, 1f)
                if (x < ring || x > width - ring || y < ring || y > height - ring) seen = 0f
                val clear = maxOf(maxOf(box.left - x, x - box.right), maxOf(box.top - y, y - box.bottom))
                seen *= ((clear - ring) / ring).coerceIn(0f, 1f)
                // Under another one, it would point at nothing.
                if (labels.any { it !== label && x > it.view.left && x < it.view.right && y > it.view.top && y < it.view.bottom }) seen = 0f
                if (seen <= 0f) return@forEach
                path.rewind()
                val round = minOf(m3.dpF(CORNER_DP.toFloat()), box.height / 2f)
                val middle = (box.top + box.bottom) / 2f
                val toRight = x > box.right
                val edge = if (toRight) box.right.toFloat() else box.left.toFloat()
                val away = if (toRight) 1f else -1f
                val inX = x > box.left + ring && x < box.right - ring

                /** How far the label's rounded corner has drawn back, [from] its nearest side. */
                fun corner(from: Float): Float {
                    val into = (round - from).coerceIn(0f, round)
                    return round - sqrt(round * round - into * into)
                }
                if (!inX && y > box.top + ring && y < box.bottom - ring) {
                    path.moveTo(edge - away * corner(minOf(y - box.top, box.bottom - y)), y)
                    path.lineTo(x - away * ring, y)
                } else if (!inX) {
                    // Along from the part, then round to the label's top or bottom.
                    val above = y < middle
                    val end = (if (above) box.top else box.bottom).toFloat()
                    val on = (box.left + box.right) / 2f
                    val side = if (on > x) 1f else -1f
                    val turn = minOf(m3.dpF(12f), abs(on - x) - ring, abs(end - y))
                    if (turn <= 0f) return@forEach
                    path.moveTo(x + side * ring, y)
                    path.lineTo(on - side * turn, y)
                    path.quadTo(on, y, on, y + (if (above) turn else -turn))
                    path.lineTo(on, end)
                } else {
                    val above = y < middle
                    path.moveTo(x, if (above) y + ring else y - ring)
                    val back = corner(minOf(x - box.left, box.right - x))
                    path.lineTo(x, if (above) box.top + back else box.bottom - back)
                }
                path.addCircle(x, y, ring, Path.Direction.CW)
                line.color = ColorUtils.setAlphaComponent(halo, (130 * seen).toInt())
                line.strokeWidth = m3.dpF(3.5f)
                canvas.drawPath(path, line)
                line.color = ColorUtils.setAlphaComponent(core, (255 * seen).toInt())
                line.strokeWidth = m3.dpF(1.4f)
                canvas.drawPath(path, line)
                line.style = Paint.Style.FILL
                canvas.drawCircle(x, y, m3.dpF(2f), line)
                line.style = Paint.Style.STROKE
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        PhoneLive.watch(lightsChanged)
        showLights()
        showKey()
    }

    /** The other tabs change what is said here. */
    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != VISIBLE || !isAttachedToWindow) return
        showLights()
        showKey()
    }

    override fun onDetachedFromWindow() {
        PhoneLive.unwatch(lightsChanged)
        removeCallbacks(showLights)
        super.onDetachedFromWindow()
    }

    private companion object {
        const val CORNER_DP = 24
        const val GAP_DP = 8
        const val MOST_WIDE_DP = 440

        /** What is over and under the phone on a screen: the title, the strip and the bar. */
        const val AROUND_DP = 318
        const val LEAST_TALL_DP = 470
        const val MOST_TALL_DP = 620

        /** Where the phone's middle is, across the room there is. */
        const val ASIDE = 0.63f

        // How far down the phone each label's middle goes.
        const val TEMPERATURE_AT = 0.29f
        const val KEY_AT = 0.62f
        const val TRIGGER_AT = 0.9f
        const val FAN_AT = 0.52f
        const val LOGO_AT = 0.9f

        /** Where the fan is, which its label stays under. */
        const val FAN_PART_AT = 0.285f

        const val TEMP_WARM_F = 104f
        const val TEMP_HOT_F = 118f
    }
}

/** The processor and the memory, side by side on one card. Each half says more when it is tapped. */
@SuppressLint("ViewConstructor")
internal class ReadingStrip(context: Context) : LinearLayout(context) {
    private val m3 = M3(context)

    init {
        background = m3.cardShape(m3.tintedSurface, 24)
        gravity = Gravity.CENTER_VERTICAL
    }

    fun add(title: String, reading: TextView, beside: View, onOpen: () -> Unit) {
        if (childCount > 0) addView(View(context).apply { setBackgroundColor(ColorUtils.setAlphaComponent(m3.onSurface, 30)) },
            LayoutParams(m3.dp(1), m3.dp(30)))
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(m3.dp(15), m3.dp(9), m3.dp(13), m3.dp(9))
            addView(TextView(context).apply {
                text = title
                m3.styleText(this, M3.Type.bodySmall, m3.onSurfaceVariant)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(reading)
                addView(beside, LayoutParams(0, m3.dp(32), 1f).apply { marginStart = m3.dp(10) })
            })
            foreground = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(m3.onSurface, 26)), null,
                GradientDrawable().apply { cornerRadius = m3.dpF(24f); setColor(Color.WHITE) })
            isClickable = true
            isFocusable = true
            setOnClickListener {
                tapped(this)
                onOpen()
            }
            m3.springPress(this, 0.97f)
        }, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
}

/** Text with an edge in the page's colour, for the phone can be turned or moved under it. */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
private class Outlined(context: Context) : TextView(context) {
    private val edge = M3(context).run { surface to dpF(4f) }

    override fun onDraw(canvas: Canvas) {
        layout?.let {
            val colour = paint.color
            paint.color = edge.first
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = edge.second
            paint.strokeJoin = Paint.Join.ROUND
            canvas.save()
            canvas.translate(totalPaddingLeft.toFloat(), totalPaddingTop.toFloat())
            it.draw(canvas)
            canvas.restore()
            paint.style = Paint.Style.FILL
            paint.color = colour
        }
        super.onDraw(canvas)
    }
}

/**
 * [context] with its text no more than a fifth larger than usual. Round the phone there is only so
 * much room, and a name cut short says less than a smaller one.
 */
internal fun snug(context: Context): Context {
    val scale = context.resources.configuration.fontScale
    if (scale <= MOST_TEXT) return context
    return ContextThemeWrapper(context, 0).apply {
        applyOverrideConfiguration(Configuration().apply {
            fontScale = MOST_TEXT
            // The app's own light or dark, which would otherwise go back to the phone's.
            uiMode = context.resources.configuration.uiMode
        })
    }
}

private const val MOST_TEXT = 1.2f

private fun tapped(view: View) {
    UiHaptics.perform(view, UiHaptics.Kind.TAP)
    UiSounds.play(view.context, UiSounds.Sound.CLICK)
}
