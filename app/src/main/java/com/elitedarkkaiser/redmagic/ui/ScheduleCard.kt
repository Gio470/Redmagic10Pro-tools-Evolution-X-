package com.elitedarkkaiser.redmagic.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextUtils
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.elitedarkkaiser.redmagic.parts.PartsPolicy
import com.elitedarkkaiser.redmagic.parts.PartsPrefs
import java.util.Calendar

/**
 * The always-on schedule as one card: how long always-on display is off for and between which
 * times, the day drawn as a track with those hours filled in and a mark for now, and the two times
 * themselves as the things to press to change them.
 *
 * It was two times side by side and nothing else, which left the reader to work out the rest: how
 * long that is, whether it runs over midnight, and whether it is in force at the moment.
 */
@SuppressLint("ViewConstructor")
internal class ScheduleCard(private val activity: Activity) : LinearLayout(activity) {

    private val m3 = M3(activity)

    private val headline = TextView(activity).apply {
        m3.styleText(this, M3.Type.titleLarge, m3.onSurface)
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, 800, false)
    }
    private val hours = TextView(activity).apply {
        m3.styleText(this, M3.Type.bodyMedium, m3.onSurfaceVariant)
        setPadding(0, m3.dp(2), 0, 0)
    }
    private val status = TextView(activity).apply {
        m3.styleText(this, M3.Type.labelLarge, m3.primary)
        setPadding(0, m3.dp(6), 0, 0)
    }
    private val track = DayTrack(activity)
    private val startTime = timeText()
    private val endTime = timeText()
    private val startTile = tile(PartsPrefs.START, "Turns off", Icons.MOON, startTime)
    private val endTile = tile(PartsPrefs.END, "Back on", Icons.SUN, endTime)

    /** What the card was last drawn from, so that being asked again with nothing changed is free. */
    private var drawn = ""

    init {
        orientation = VERTICAL
        background = m3.cardShape(m3.rowSurface, M3.Metrics.groupCorner)
        setPadding(m3.dp(16), m3.dp(18), m3.dp(16), m3.dp(16))
        layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = m3.dp(M3.Space.xs) }

        addView(headline)
        addView(hours)
        addView(status)
        addView(track, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = m3.dp(18) })
        addView(LinearLayout(activity).apply {
            orientation = HORIZONTAL
            addView(startTile, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(endTile, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginStart = m3.dp(M3.Space.xs) })
        }, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = m3.dp(14) })

        refresh(animate = false)
    }

    /**
     * Draws the card from what is saved and what the time is. Cheap to call when neither has
     * changed, which is how the page calls it: on a timer, for the sake of the mark for now.
     */
    fun refresh(animate: Boolean = true) {
        val start = PartsPrefs.minutes(activity, PartsPrefs.START)
        val end = PartsPrefs.minutes(activity, PartsPrefs.END)
        val now = Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }
        val wide = DateFormat.is24HourFormat(activity)
        val key = "$start/$end/$now/$wide"
        if (key == drawn) return
        drawn = key

        val from = ClockText.of(activity, start)
        val to = ClockText.of(activity, end)
        val length = (end - start + DAY) % DAY
        if (length == 0) {
            headline.text = "No hours set"
            hours.text = "Both times are $from, so always-on display is left alone."
            status.visibility = GONE
        } else {
            headline.text = "Off for ${ClockText.span(length)}"
            hours.text = "Every day from $from to $to"
            val inside = PartsPolicy.inWindow(now, start, end)
            val left = ((if (inside) end else start) - now + DAY) % DAY
            status.text = if (inside) {
                "In the off hours now, for another ${ClockText.span(left)}"
            } else {
                "Off hours start in ${ClockText.span(left)}"
            }
            status.visibility = VISIBLE
        }

        startTime.text = from
        endTime.text = to
        startTile.contentDescription = "Turns off at $from. Tap to change."
        endTile.contentDescription = "Back on at $to. Tap to change."

        // The quarter marks under the track, in the phone's own 12 or 24 hour writing.
        track.setLabels(listOf(0, 360, 720, 1080, 0).map { minutes ->
            ClockText.of(activity, minutes).let { if (wide) it else it.replace(":00", "") }
        })
        track.setNow(now)
        track.setWindow(start, end, animate)
        track.contentDescription = if (length == 0) "No off hours set" else "Off from $from to $to"
    }

    private fun timeText() = TextView(activity).apply {
        setTextColor(m3.onSurface)
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, 800, false)
        maxLines = 1
        includeFontPadding = false
        // As large as fits. "12:30 AM" at a large font size is wider than half a card.
        setAutoSizeTextTypeUniformWithConfiguration(16, 28, 1, TypedValue.COMPLEX_UNIT_SP)
    }

    /** One end of the schedule: what it is, the time, and the picker behind a press. */
    private fun tile(key: String, label: String, glyph: String, time: TextView): View =
        LinearLayout(activity).apply {
            orientation = VERTICAL
            // A wash of the text colour over the card and not the next surface colour up. With
            // every card tinted that next colour is the card's own, and the tile would not show.
            background = m3.filled(ColorUtils.setAlphaComponent(m3.onSurface, 0x14), 20, m3.onSurface)
            setPadding(m3.dp(14), m3.dp(12), m3.dp(14), m3.dp(12))
            addView(LinearLayout(activity).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(activity).apply {
                    text = glyph
                    m3.styleGlyph(this, 13f, m3.primary)
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { marginEnd = m3.dp(8) })
                addView(TextView(activity).apply {
                    text = label
                    m3.styleText(this, M3.Type.labelLarge, m3.onSurfaceVariant)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            })
            // A fixed height for the time: sizing its text to fit needs a box to fit it to.
            addView(time, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, m3.dp(38))
                .apply { topMargin = m3.dp(4) })
            time.gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            m3.springPress(this)
            setOnClickListener { pressed ->
                UiSounds.play(activity, UiSounds.Sound.CLICK)
                UiHaptics.perform(pressed, UiHaptics.Kind.TAP)
                pick(key)
            }
        }

    private fun pick(key: String) {
        val turningOff = key == PartsPrefs.START
        val other = PartsPrefs.minutes(activity, if (turningOff) PartsPrefs.END else PartsPrefs.START)
        val otherText = ClockText.of(activity, other)
        TimeSheet.show(
            activity,
            title = if (turningOff) "Turns off at" else "Back on at",
            glyph = if (turningOff) Icons.MOON else Icons.SUN,
            minutes = PartsPrefs.minutes(activity, key),
            describe = { picked ->
                val length = (if (turningOff) other - picked else picked - other).let { (it + DAY) % DAY }
                val pickedText = ClockText.of(activity, picked)
                when {
                    length == 0 -> "The same as the other time, which leaves always-on display alone."
                    turningOff -> "Off from $pickedText to $otherText, ${ClockText.span(length)} in all."
                    else -> "Off from $otherText to $pickedText, ${ClockText.span(length)} in all."
                }
            }
        ) { picked ->
            PartsPrefs.set(activity, key, picked)
            refresh()
        }
    }

    private companion object {
        /** Minutes in a day. */
        const val DAY = 1440
    }
}

/**
 * A day as a track, midnight to midnight, with a stretch of it filled in and a mark for now.
 *
 * The stretch can run over midnight, and then it is two pieces, one at each end of the track. A
 * change to it is moved to and not jumped to: its start goes the short way round the clock and its
 * length grows or shrinks to the new one, so it never passes through "the whole day" on the way
 * from one short stretch to another.
 *
 * The mark for now has room left round it in the track. It is not given an edge in the card's
 * colour, which is the other way to make a mark show over both the filled and the empty track: a
 * card here can be glass, and then there is no one colour that is the card's.
 */
internal class DayTrack(context: Context) : View(context) {

    private val m3 = M3(context)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics)
    }
    private val rect = RectF()

    /** The track, less the room round the mark for now. */
    private val day = Path()

    /** Scratch: the two sides of that room, and whichever piece is being drawn. */
    private val sides = Path()
    private val shape = Path()

    /** Where the stretch starts, in minutes. Can be outside the day while a change is under way. */
    private var start = 0f

    /** How long it is, in minutes. */
    private var length = 0f

    /** What was last asked for, which is not what is drawn until the move to it has finished. */
    private var wantedStart = -1
    private var wantedLength = -1

    private var now = -1
    private var labels: List<String> = emptyList()
    private var glide: ValueAnimator? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    /** Five of them: for midnight, each quarter of the day, and midnight again. */
    fun setLabels(labels: List<String>) {
        if (labels == this.labels) return
        this.labels = labels
        invalidate()
    }

    /** Where in the day the mark for now goes, in minutes after midnight. */
    fun setNow(minute: Int) {
        if (minute == now) return
        now = minute
        invalidate()
    }

    /** Fills the track from [startMinute] to [endMinute], over midnight if that is the way round. */
    fun setWindow(startMinute: Int, endMinute: Int, animate: Boolean) {
        val toLength = ((endMinute - startMinute) % DAY + DAY) % DAY
        // Asked on a timer, for the sake of the mark: the same again must not disturb a move
        // that is under way.
        if (startMinute == wantedStart && toLength == wantedLength) return
        wantedStart = startMinute
        wantedLength = toLength

        // Stopped where it has got to, and the new move starts from there.
        glide?.cancel()
        glide = null
        val still = MotionPrefs.effective(context) == MotionPrefs.Preset.OFF
        if (!animate || still || !isLaidOut || !isAttachedToWindow) {
            start = startMinute.toFloat()
            length = toLength.toFloat()
            invalidate()
            return
        }

        val fromStart = wrap(start)
        val fromLength = length
        // The short way round: 23:00 to 01:00 is two hours forward, not twenty-two back.
        var toStart = startMinute.toFloat()
        if (toStart - fromStart > DAY / 2f) toStart -= DAY
        if (fromStart - toStart > DAY / 2f) toStart += DAY
        glide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = M3.Motion.long2
            interpolator = M3.Motion.emphasized
            addUpdateListener {
                val t = it.animatedValue as Float
                if (t >= 1f) {
                    // Exactly, and back inside the day if the short way round left it.
                    start = startMinute.toFloat()
                    length = toLength.toFloat()
                } else {
                    start = fromStart + (toStart - fromStart) * t
                    length = fromLength + (toLength - fromLength) * t
                }
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        // Finished and not left part way: the view can come back, and nothing would move it on.
        glide?.cancel()
        glide = null
        if (wantedStart >= 0) {
            start = wantedStart.toFloat()
            length = wantedLength.toFloat()
        }
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val metrics = labelPaint.fontMetrics
        val wanted = m3.dpF(MARK_OVER_DP + TRACK_DP + LABEL_GAP_DP) + (metrics.descent - metrics.ascent)
        setMeasuredDimension(
            getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(wanted.toInt() + 1, heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        if (w <= 0f) return
        val thickness = m3.dpF(TRACK_DP)
        val radius = thickness / 2f
        val over = m3.dpF(MARK_OVER_DP)
        val top = over
        val bottom = top + thickness

        // The track: a bar with round ends, and round the mark for now a gap in it with the
        // small corners a slider's track has beside its handle. Each side of the gap is a bar of
        // its own running off the end of the day, and the day's round end is what shapes it there.
        val marked = now in 0 until DAY
        val markHalf = m3.dpF(MARK_DP) / 2f
        val markX = (w * now / DAY).coerceIn(markHalf, (w - markHalf).coerceAtLeast(markHalf))
        rect.set(0f, top, w, bottom)
        day.rewind()
        day.addRoundRect(rect, radius, radius, Path.Direction.CW)
        if (marked) {
            val room = markHalf + m3.dpF(MARK_ROOM_DP)
            val corner = m3.dpF(2f)
            sides.rewind()
            rect.set(-thickness, top, markX - room, bottom)
            if (rect.width() > 0f) sides.addRoundRect(rect, corner, corner, Path.Direction.CW)
            rect.set(markX + room, top, w + thickness, bottom)
            if (rect.width() > 0f) sides.addRoundRect(rect, corner, corner, Path.Direction.CW)
            day.op(sides, Path.Op.INTERSECT)
        }

        // The day. A wash of the text colour and not a surface colour, so that it shows on
        // whatever the card under it is filled with.
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(m3.onSurface, 0x24)
        canvas.drawPath(day, paint)

        // The stretch, in one piece or in two.
        if (length > 0f) {
            paint.color = m3.primary
            val from = wrap(start)
            val to = from + length
            piece(canvas, from, minOf(to, DAY.toFloat()), top, bottom, radius, w)
            if (to > DAY) piece(canvas, 0f, to - DAY, top, bottom, radius, w)
        }

        // The quarters of the day: a tick under the track and what time it is there.
        val tick = m3.dpF(1f)
        val tickTop = bottom + over + m3.dpF(3f)
        val tickBottom = tickTop + m3.dpF(3f)
        val metrics = labelPaint.fontMetrics
        val baseline = bottom + m3.dpF(LABEL_GAP_DP) - metrics.ascent
        labelPaint.color = m3.onSurfaceVariant
        paint.color = ColorUtils.setAlphaComponent(m3.onSurfaceVariant, 0x80)
        for (quarter in 0..4) {
            val x = (w * quarter / 4f).coerceIn(tick / 2f, w - tick / 2f)
            rect.set(x - tick / 2f, tickTop, x + tick / 2f, tickBottom)
            canvas.drawRect(rect, paint)
            val label = labels.getOrNull(quarter) ?: continue
            val wide = labelPaint.measureText(label)
            // The first and the last stay inside the track's ends; the rest sit under their tick.
            val left = (x - wide / 2f).coerceIn(0f, (w - wide).coerceAtLeast(0f))
            canvas.drawText(label, left, baseline, labelPaint)
        }

        // Now: a bar across the track, standing a little above and below it.
        if (marked) {
            paint.color = m3.tertiary
            rect.set(markX - markHalf, top - over, markX + markHalf, bottom + over)
            canvas.drawRoundRect(rect, markHalf, markHalf, paint)
        }
    }

    /** One piece of the stretch, from minute [a] to minute [b] of the day. */
    private fun piece(canvas: Canvas, a: Float, b: Float, top: Float, bottom: Float, radius: Float, w: Float) {
        rect.set(w * a / DAY, top, w * b / DAY, bottom)
        // Run on past an end of the day it reaches, so that its own rounding is outside the track
        // and the track's end is what shapes it there.
        if (a <= 0f) rect.left -= radius * 2f
        if (b >= DAY) rect.right += radius * 2f
        // Round where it stops part way along, as far as its length lets it be.
        val r = minOf(radius, rect.width() / 2f)
        shape.rewind()
        shape.addRoundRect(rect, r, r, Path.Direction.CW)
        // Kept to the track, which also leaves the room round the mark for now.
        shape.op(day, Path.Op.INTERSECT)
        canvas.drawPath(shape, paint)
    }

    /** Into one day: 0 up to, not including, 1440. */
    private fun wrap(minutes: Float): Float = ((minutes % DAY) + DAY) % DAY

    private companion object {
        const val DAY = 1440

        /** How thick the track is. */
        const val TRACK_DP = 16f

        /** How wide the mark for now is, and how much room it is given on each side. */
        const val MARK_DP = 4f
        const val MARK_ROOM_DP = 3f

        /** How far the mark for now stands above the track and hangs below it. */
        const val MARK_OVER_DP = 5f

        /** From the bottom of the track to the top of the labels: room for the mark and the ticks. */
        const val LABEL_GAP_DP = 14f
    }
}
