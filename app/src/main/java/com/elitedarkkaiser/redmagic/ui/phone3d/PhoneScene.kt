package com.elitedarkkaiser.redmagic.ui.phone3d

import android.opengl.Matrix
import com.elitedarkkaiser.redmagic.FanLedCycle
import com.elitedarkkaiser.redmagic.HardwareController
import com.elitedarkkaiser.redmagic.LedBrightness
import com.elitedarkkaiser.redmagic.LedColor
import com.elitedarkkaiser.redmagic.state.LedState
import com.elitedarkkaiser.redmagic.ui.MotionPrefs
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * What the phone model is doing from one frame to the next: where it is seen from, how fast its fan
 * turns, what its lights show, and where its Magic Key sits. [step] moves all of it on and fills in
 * a [Frame] to draw.
 *
 * scripts/phone_preview.html does the same in a browser. Keep the two in step.
 */
internal class PhoneScene {
    /**
     * Where the phone is looked at from, standing upright. Angles are degrees and [focus] is in the
     * phone's own millimetres, from make_phone_model.py; [fitW] by [fitH] is what has to stay in
     * view round it, and the sways are how far the phone drifts while it is left alone.
     */
    enum class Shot(
        val yaw: Float, val pitch: Float, val focus: FloatArray,
        val fitW: Float, val fitH: Float, val swayYaw: Float, val swayPitch: Float,
    ) {
        /** The whole back. */
        OVERVIEW(200f, 7f, floatArrayOf(0f, 0f, 0f), 100f, 184f, 6f, 2.5f),
        FAN(192f, 5f, floatArrayOf(27f, 38.3f, -4.45f), 28f, 20.5f, 4f, 2f),
        LOGO(188f, 4f, floatArrayOf(24.4f, -67.8f, -4.45f), 46f, 27f, 4f, 2f),

        /** The X by the cameras, which lights with the badge. */
        EMBLEM(172f, 4f, floatArrayOf(-21f, 62.5f, -4.45f), 40f, 24f, 4f, 2f),

        /** The Magic Key, on the right side. */
        KEY(246f, 4f, floatArrayOf(35f, -19.29f, -4.45f), 24f, 17f, 3f, 1.5f),

        /** The shoulder trigger nearer the cameras, on that side too. */
        TRIGGER(250f, 4f, floatArrayOf(36f, 67.71f, -2f), 26f, 22f, 3f, 1.5f),

        /** That side from end to end, with both triggers on it. */
        TRIGGERS(238f, 5f, floatArrayOf(22f, 0f, 0f), 64f, 176f, 4f, 2f),
        FRONT(-20f, 7f, floatArrayOf(0f, 0f, 0f), 100f, 184f, 6f, 2.5f),

        /** The back and that side at once, for [Part]s to be pointed at. It hardly drifts. */
        PARTS(236f, 5f, floatArrayOf(0f, -1.5f, 0f), 60f, 185f, 2.5f, 1f),
    }

    /** What on the phone a line can be drawn to: where it is, in its millimetres, and which way it faces. */
    enum class Part(val at: FloatArray, val facing: FloatArray) {
        VENT(floatArrayOf(38.07f, 39.21f, 0f), RIGHT),
        KEY(floatArrayOf(38.6f, -19.29f, 0f), RIGHT),

        /** The shoulder trigger away from the cameras. */
        TRIGGER(floatArrayOf(38.07f, -67.71f, 0f), RIGHT),
        /** Where its ring ends. */
        FAN(floatArrayOf(16.5f, 38.3f, -4.45f), BACK),
        LOGO(floatArrayOf(24.4f, -67.8f, -4.45f), BACK),
    }

    /** One frame's worth of what the renderer hands the shader. */
    class Frame {
        /** The phone's own millimetres to the studio's metres. */
        val place = FloatArray(16)
        val viewProj = FloatArray(16)

        /** Where it is seen from, in the studio's metres. */
        val eye = FloatArray(3)

        /** Four colours, one for each quarter of the fan's ring. */
        val fan = FloatArray(12)
        var fanLevel = 0f

        /** How far up each of those quarters is, on top of [fanLevel]. */
        val fanLit = FloatArray(4)
        val logo = FloatArray(3)
        var logoLevel = 0f
        val trigger = FloatArray(3)
        var triggerLevel = 0f
        var blur = 0f
        var blurTurn = 0f
        var rotorDegrees = 0f

        /** How far along its slot the Magic Key is: 0 where it rests, 1 pushed towards the cameras. */
        var key = 0f

        /** Where each [Part] is, where that is asked for: across and down the view, from 0 to 1, and how far it faces it. */
        var parts: FloatArray? = null

        /** Whether the next frame will differ from this one. */
        var moving = false
    }

    /** Lights to show in place of the phone's own: what a picker is choosing. Null follows the phone. */
    @Volatile var fanLedOverride: LedState? = null
    @Volatile var logoLedOverride: LedState? = null
    @Volatile var shoulderLedOverride: LedState? = null

    /** The rotation the fan's light runs when its colour is [FanLedCycle.CYCLE_COLOR]. */
    @Volatile var cycleColors: List<Int> = FanLedCycle.DEFAULT_COLORS
    @Volatile var cycleMs = FanLedCycle.DEFAULT_SPEED_MS

    /** The view it rests in. */
    @Volatile var home = Shot.OVERVIEW

    /** How far right of the middle it stands, in heights of the view. */
    @Volatile var aside = 0f

    /** Whether to say where each [Part] is. */
    @Volatile var pointing = false
    @Volatile var motion = MotionPrefs.Preset.Q_BOUNCY

    private var time = 0.0
    private var spin = 0f
    private var rotor = 0f
    private var blurTurn = 0f

    private var fanGlow = 0f
    private var logoGlow = 0f
    private var triggerGlow = 0f
    private var fanDim = dimmed(LedBrightness.Zone.FAN)
    private var logoDim = dimmed(LedBrightness.Zone.LOGO)
    private var triggerDim = dimmed(LedBrightness.Zone.TRIGGERS)
    private var fanEffect = "steady"
    private var logoEffect = "steady"
    private var triggerEffect = "steady"
    private val fanColours = FloatArray(12)
    private val logoColour = FloatArray(3)
    private val triggerColour = FloatArray(3)
    private val quarters = HashMap<Int, FloatArray>()
    private val fanClock = Clock()
    private val logoClock = Clock()
    private val triggerClock = Clock()

    // The Magic Key's place in its slot, and how fast it is going.
    private var key = 0f
    private var keySpeed = 0f
    private var keyShown = false

    /** yaw, pitch, the focus, the distance, and the two sways. */
    private var pose: FloatArray? = null
    private val velocity = FloatArray(POSE)
    private val target = FloatArray(POSE)

    // What the hand has done to the view, on top of the shot it rests in: turned it, brought it
    // nearer, pushed it aside. All of it stays until a tap puts the phone back.
    private var userYaw = 0f
    private var userPitch = 0f
    private var yawSpeed = 0f
    private var pitchSpeed = 0f

    /** How many times nearer than the shot stands. */
    private var zoom = 1f

    /** How far aside, in heights of the view. */
    private var panX = 0f
    private var panY = 0f
    private var held = false
    private var returning = false

    /** What the drift keeps time by, which stops while the phone is held. */
    private var drift = 0f

    /** The furthest and nearest it could be shown in the last frame, as [zoom] counts them. */
    private var zoomLow = 0.5f
    private var zoomHigh = 2f

    /** The views there is nothing to see in, on the finish last drawn. */
    private var absent = emptySet<Shot>()

    /** What it was told to look at for a moment, and until when. */
    private var lookShot = Shot.OVERVIEW
    private var lookUntil = 0.0

    // ---- The hand ----

    @Synchronized fun grab() {
        held = true
        returning = false
        yawSpeed = 0f
        pitchSpeed = 0f
        lookUntil = 0.0
    }

    /** Stops it coasting, as a finger put on it does, and says whether it was. */
    @Synchronized fun halt(): Boolean {
        val coasting = yawSpeed != 0f || pitchSpeed != 0f
        yawSpeed = 0f
        pitchSpeed = 0f
        return coasting
    }

    /** Round and over, in degrees, and how fast the hand was going. */
    @Synchronized fun turn(yaw: Float, pitch: Float, yawPerSecond: Float, pitchPerSecond: Float) {
        userYaw += yaw
        userPitch += pitch
        yawSpeed = yawPerSecond.coerceIn(-SPIN, SPIN)
        pitchSpeed = pitchPerSecond.coerceIn(-SPIN, SPIN)
    }

    /**
     * Nearer by [factor], about the point at ([x], [y]): heights of the view from its middle, to
     * the right and up. What was under that point stays under it.
     */
    @Synchronized fun zoomBy(factor: Float, x: Float, y: Float) {
        // From where it is shown, which is further off than was asked for while it is edge on.
        val from = min(zoom, zoomHigh)
        val to = (from * factor).coerceIn(zoomLow, zoomHigh)
        val ratio = to / from
        panX = x - aside + (panX + aside - x) * ratio
        panY = y + (panY - y) * ratio
        zoom = to
    }

    /** Aside, in heights of the view. */
    @Synchronized fun move(x: Float, y: Float) {
        panX += x
        panY += y
    }

    @Synchronized fun release() {
        held = false
        if (motion == MotionPrefs.Preset.OFF) {
            yawSpeed = 0f
            pitchSpeed = 0f
        }
    }

    /** A tap puts a phone that has been moved back where it rests, and takes one that has not on to its next view. */
    @Synchronized fun tap(between: List<Shot>) {
        if (displaced()) returning = true
        else between.filter { it !in absent }.let { home = it[(it.indexOf(home) + 1) % it.size] }
        lookUntil = 0.0
    }

    private fun displaced() = abs(shortWay(userYaw)) > 1f || abs(userPitch) > 1f ||
        abs(zoom - 1f) > 0.02f || abs(panX) > 0.01f || abs(panY) > 0.01f

    /** Turns to [shot] for a moment. */
    @Synchronized fun look(shot: Shot) {
        lookShot = shot
        lookUntil = time + 3.0
        // A light cannot be shown from wherever the hand left the phone.
        if (displaced()) returning = true
    }

    /**
     * The colours [state] lights its part in, for a legend beside the model: one, or the four of a
     * pattern going round from the top left. Only the fan's light has patterns, so [fan] says
     * whether it is that one.
     */
    fun coloursOf(state: LedState, fan: Boolean): List<Int> = coloursOf(state, fan, cycleColors)

    // ---- One frame ----

    @Synchronized fun step(dt: Float, aspect: Float, scale: Float, finish: PhoneModel.Finish, out: Frame) {
        absent = finish.absent
        if (home in absent) home = Shot.OVERVIEW
        time += dt
        val now = System.nanoTime()

        // The fan gathers speed quicker than it loses it. Its real speed, where the poll has read
        // one since it was last set; its level until then.
        val turning = PhoneLive.fanOn && PhoneLive.fanLevel > 0
        val want = if (!turning) 0f else {
            PhoneLive.rpm?.takeIf { it > 0 }?.let { (it / MAX_RPM).coerceIn(0.12f, 1f) } ?: (PhoneLive.fanLevel / 5f)
        }
        spin += (want - spin) * (1f - exp(-dt / if (want > spin) 0.5f else 1.3f))
        val pace = if (spin > 0.001f) spin.pow(0.6f) else 0f
        rotor = (rotor + dt * 0.9f * pace) % 1f
        blurTurn = (blurTurn + dt * 2.3f * pace) % 1f

        // Lights fade in and out rather than cut, and change colour the same way.
        val fanLed = fanLedOverride ?: PhoneLive.fanLed
        val logoLed = logoLedOverride ?: PhoneLive.logoLed
        val shoulderLed = shoulderLedOverride ?: PhoneLive.shoulderLed
        val fade = 1f - exp(-dt / 0.12f)
        val fanOn = if (fanLed.enabled) 1f else 0f
        val logoOn = if (logoLed.enabled) 1f else 0f
        val triggerOn = if (shoulderLed.enabled) 1f else 0f
        var coloursMoving = false
        var cycling = false
        if (fanLed.enabled) {
            fanEffect = effectOf(fanLed)
            var colour = colourOf(fanLed)
            if (colour == FanLedCycle.CYCLE_COLOR) {
                val list = cycleColors.ifEmpty { FanLedCycle.DEFAULT_COLORS }
                // The real fan's colour, while the rotation is running on it.
                val real = PhoneLive.fanLed
                val running = real.enabled && real.color in list && PhoneLive.fanLedSince != 0L &&
                    now - PhoneLive.fanLedSince < (cycleMs + CYCLE_LATE_MS) * 1_000_000L
                colour = if (running) real.color
                else list[(floor(time / (cycleMs / 1000.0)).toLong() % list.size).toInt()]
                cycling = true
            }
            val wanted = quarters.getOrPut(colour) { quartersOf(colour) }
            val blend = if (fanGlow < 0.05f) 1f else 1f - exp(-dt / 0.08f)
            for (i in 0 until 12) {
                if (abs(wanted[i] - fanColours[i]) > 0.003f) coloursMoving = true
                fanColours[i] += (wanted[i] - fanColours[i]) * blend
            }
        }
        if (logoLed.enabled) {
            logoEffect = effectOf(logoLed)
            linear(rgbOf(logoLed.color, 5), logoColour, 0)
        }
        if (shoulderLed.enabled) {
            triggerEffect = effectOf(shoulderLed)
            linear(rgbOf(shoulderLed.color, 5), triggerColour, 0)
        }
        val fanFor = fanClock.runningFor(fanLed, PhoneLive.fanLed, PhoneLive.fanLedSince, now)
        val logoFor = logoClock.runningFor(logoLed, PhoneLive.logoLed, PhoneLive.logoLedSince, now)
        val triggerFor = triggerClock.runningFor(shoulderLed, PhoneLive.shoulderLed, PhoneLive.shoulderLedSince, now)
        fanGlow += (fanOn - fanGlow) * fade
        logoGlow += (logoOn - logoGlow) * fade
        triggerGlow += (triggerOn - triggerGlow) * fade
        val fanDimmed = dimmed(LedBrightness.Zone.FAN)
        val logoDimmed = dimmed(LedBrightness.Zone.LOGO)
        val triggerDimmed = dimmed(LedBrightness.Zone.TRIGGERS)
        fanDim += (fanDimmed - fanDim) * fade
        logoDim += (logoDimmed - logoDim) * fade
        triggerDim += (triggerDimmed - triggerDim) * fade

        val still = motion == MotionPrefs.Preset.OFF

        // The Magic Key snaps from one end of its slot to the other, as it does under a thumb.
        val keyWanted = if (PhoneLive.magicKeyUp == true) 1f else 0f
        if (still || !keyShown) {
            key = keyWanted
            keySpeed = 0f
            keyShown = true
        } else {
            var left = dt
            while (left > 0f) {
                val h = minOf(left, 1f / 120f)
                keySpeed += (-KEY_SNAP * KEY_SNAP * (key - keyWanted) - 1.4f * KEY_SNAP * keySpeed) * h
                key += keySpeed * h
                left -= h
            }
            if (abs(key - keyWanted) < 0.001f && abs(keySpeed) < 0.02f) {
                key = keyWanted
                keySpeed = 0f
            }
        }

        // The view: a spring towards the shot, the hand's turn on top, and a slow drift.
        val shot = if (time < lookUntil) lookShot else home
        val half = tan(Math.toRadians(FOV / 2.0)).toFloat()
        target[0] = shot.yaw; target[1] = shot.pitch
        // Some finishes have what lights up somewhere else.
        val focus = finish.focus[shot] ?: shot.focus
        target[2] = focus[0]; target[3] = focus[1]; target[4] = shot.focus[2]
        target[5] = max(shot.fitH / 2f / half, shot.fitW / 2f / (half * aspect))
        target[6] = if (still) 0f else shot.swayYaw
        target[7] = if (still) 0f else shot.swayPitch
        val p = pose ?: target.copyOf().also {
            // It arrives turning, from further off.
            if (!still) { it[0] -= 140f; it[5] *= 1.3f }
            pose = it
        }
        if (still) {
            target.copyInto(p)
        } else {
            val omega = if (motion == MotionPrefs.Preset.Q_BOUNCY) 6.5f else 5.5f
            val damping = if (motion == MotionPrefs.Preset.Q_BOUNCY) 0.62f else 1f
            var left = dt
            while (left > 0f) {
                val h = minOf(left, 1f / 120f)
                for (i in 0 until POSE) {
                    velocity[i] += (-omega * omega * (p[i] - target[i]) - 2f * damping * omega * velocity[i]) * h
                    p[i] += velocity[i] * h
                }
                left -= h
            }
        }
        // The hand's part. Let go, the phone coasts to a stop and stays where it was left.
        if (!held) {
            userYaw += yawSpeed * dt
            userPitch += pitchSpeed * dt
            val slow = exp(-dt / 0.35f)
            yawSpeed *= slow
            pitchSpeed *= slow
            if (abs(yawSpeed) < 0.5f) yawSpeed = 0f
            if (abs(pitchSpeed) < 0.5f) pitchSpeed = 0f
            drift += dt
        }
        if (returning) {
            yawSpeed = 0f
            pitchSpeed = 0f
            // The short way round.
            userYaw = shortWay(userYaw)
            val keep = if (still) 0f else exp(-dt / 0.22f)
            userYaw *= keep
            userPitch *= keep
            panX *= keep
            panY *= keep
            zoom = zoom.pow(keep)
            if (abs(userYaw) < 0.05f && abs(userPitch) < 0.05f && abs(zoom - 1f) < 0.002f &&
                abs(panX) < 0.0005f && abs(panY) < 0.0005f
            ) {
                userYaw = 0f; userPitch = 0f; panX = 0f; panY = 0f; zoom = 1f
                returning = false
            }
        }
        // No nearer than the glass, no further than a little past the whole phone, and never over
        // the top of it.
        val reach = max(p[5], 1f)
        zoomLow = reach / (FAR * max(Shot.OVERVIEW.fitH / 2f / half, Shot.OVERVIEW.fitW / 2f / (half * aspect)))
        zoom = zoom.coerceIn(zoomLow, max(zoomLow, reach / NEAR))
        val tilt = userPitch.coerceIn(-TILT - p[1], TILT - p[1])
        if (tilt != userPitch) pitchSpeed = 0f
        userPitch = tilt

        // The drift is in degrees, so it is eased off as the phone comes nearer.
        val calm = min(1f, 1f / zoom)
        val yaw = p[0] + userYaw + p[6] * calm * sin(drift * 0.55f)
        val pitch = p[1] + userPitch + p[7] * calm * sin(drift * 0.41f + 1.3f)
        Matrix.setIdentityM(out.place, 0)
        Matrix.rotateM(out.place, 0, pitch, 1f, 0f, 0f)
        Matrix.rotateM(out.place, 0, yaw, 0f, 1f, 0f)
        Matrix.scaleM(out.place, 0, scale, scale, scale)
        Matrix.translateM(out.place, 0, -p[2], -p[3], -p[4])
        // The eye keeps clear of the phone however it is turned: it backs off along its own line
        // until it is out of a box a little bigger than the phone's, and comes back as that allows.
        val across = panX + aside
        val lineX = -2f * across * half
        val lineY = -2f * panY * half
        var clear = Float.MAX_VALUE
        for (axis in 0 until 3) {
            val along = (out.place[axis * 4] * lineX + out.place[axis * 4 + 1] * lineY + out.place[axis * 4 + 2]) / scale
            if (abs(along) < 1e-5f) continue
            val wall = if (along > 0f) BODY[axis] + GAP else -BODY[axis] - GAP
            clear = min(clear, (wall - p[2 + axis]) / along)
        }
        val nearest = max(NEAR, clear)
        zoomHigh = max(zoomLow, reach / nearest)
        val eye = max(reach / zoom, nearest) * scale
        // How much of the studio the height of the view takes in, out where the phone is.
        val span = 2f * eye * half

        // It can be pushed aside only as far as leaves some of it in view. Where the corners of its
        // box fall says how far that is.
        var left = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var low = Float.MAX_VALUE
        var high = -Float.MAX_VALUE
        for (corner in 0 until 8) {
            val x = if (corner and 1 == 0) -BODY[0] else BODY[0]
            val y = if (corner and 2 == 0) -BODY[1] else BODY[1]
            val z = if (corner and 4 == 0) -BODY[2] else BODY[2]
            val over = (out.place[0] * x + out.place[4] * y + out.place[8] * z + out.place[12]) / span
            val up = (out.place[1] * x + out.place[5] * y + out.place[9] * z + out.place[13]) / span
            left = min(left, over)
            right = max(right, over)
            low = min(low, up)
            high = max(high, up)
        }
        panX = within(panX, KEEP - aspect / 2f - right - aside, aspect / 2f - KEEP - left - aside)
        panY = within(panY, KEEP - 0.5f - high, 0.5f - KEEP - low)

        out.eye[0] = -(panX + aside) * span
        out.eye[1] = -panY * span
        out.eye[2] = eye
        // The whole phone stays between the near and far planes, wherever on it the view is centred.
        val depth = eye - out.place[14]
        Matrix.perspectiveM(out.viewProj, 0, FOV, aspect, max(0.004f, depth - 0.095f), depth + 0.095f)
        Matrix.translateM(out.viewProj, 0, (panX + aside) * span, panY * span, -eye)
        out.parts = if (pointing) FloatArray(Part.entries.size * 3).also { findParts(finish, out, it) } else null

        fanColours.copyInto(out.fan)
        for (quarter in 0 until 4) {
            out.fanLit[quarter] = LedMotion.level(LedBrightness.Zone.FAN, fanEffect, fanFor, quarter)
        }
        out.fanLevel = fanGlow * fanDim
        logoColour.copyInto(out.logo)
        out.logoLevel = logoGlow * logoDim * LedMotion.level(LedBrightness.Zone.LOGO, logoEffect, logoFor)
        triggerColour.copyInto(out.trigger)
        out.triggerLevel = triggerGlow * triggerDim * LedMotion.level(LedBrightness.Zone.TRIGGERS, triggerEffect, triggerFor)
        out.blur = 0.8f * ((spin - 0.04f) / 0.7f).coerceIn(0f, 1f)
        out.blurTurn = blurTurn
        out.rotorDegrees = rotor * 360f
        out.key = key

        // With motion off nothing drifts, so frames are only owed while something is changing.
        out.moving = !still || held || returning || yawSpeed != 0f || pitchSpeed != 0f || time < lookUntil ||
            spin > 0.002f || abs(want - spin) > 0.002f || key != keyWanted || keySpeed != 0f ||
            abs(fanOn - fanGlow) > 0.01f || abs(logoOn - logoGlow) > 0.01f || abs(triggerOn - triggerGlow) > 0.01f ||
            abs(fanDimmed - fanDim) > 0.005f || abs(logoDimmed - logoDim) > 0.005f || abs(triggerDimmed - triggerDim) > 0.005f ||
            (fanGlow > 0.01f && (fanEffect != "steady" || cycling || coloursMoving)) ||
            (logoGlow > 0.01f && logoEffect != "steady") || (triggerGlow > 0.01f && triggerEffect != "steady")
    }

    private val point = FloatArray(4)
    private val seen = FloatArray(4)

    /** Fills in [Frame.parts] for the view [out] has. */
    private fun findParts(finish: PhoneModel.Finish, out: Frame, into: FloatArray) {
        Part.entries.forEachIndexed { i, part ->
            part.at.copyInto(point)
            if (part == Part.LOGO) {
                // The badge is not in the same place on every finish. Beside it, not over it.
                finish.focus[Shot.LOGO]?.copyInto(point)
                point[0] -= BADGE
            }
            point[3] = 1f
            Matrix.multiplyMV(seen, 0, out.place, 0, point, 0)
            var facing = 0f
            var far = 0f
            var size = 0f
            for (axis in 0 until 3) {
                val towards = out.eye[axis] - seen[axis]
                val out3 = out.place[axis] * part.facing[0] + out.place[4 + axis] * part.facing[1] + out.place[8 + axis] * part.facing[2]
                facing += towards * out3
                far += towards * towards
                size += out3 * out3
            }
            Matrix.multiplyMV(point, 0, out.viewProj, 0, seen, 0)
            into[i * 3] = 0.5f + 0.5f * point[0] / point[3]
            into[i * 3 + 1] = 0.5f - 0.5f * point[1] / point[3]
            into[i * 3 + 2] = facing / sqrt(far * size)
        }
    }

    /** Tells how long a light has been running its effect, so the one drawn is where the real one is. */
    private class Clock {
        private var on = false
        private var effect = ""
        private var changedAt = 0L
        private var from = 0L

        /**
         * For the light as it is [shown], in nanoseconds at [now]. That is counted from [since], when
         * the real one was started, if the real one is doing the same: [live] is what it is doing.
         * Otherwise it is counted from when this one was changed.
         */
        fun runningFor(shown: LedState, live: LedState, since: Long, now: Long): Long {
            val wanted = effectOf(shown)
            if (shown.enabled && (!on || wanted != effect)) changedAt = now
            on = shown.enabled
            effect = wanted
            // One that has been switched off fades from wherever it had got to.
            if (on) from = if (since != 0L && live.enabled && effectOf(live) == wanted) since else changedAt
            return now - from + SEEN_LATE_NANOS
        }
    }

    companion object {
        /** The way out of the phone's right side, and of its back. */
        val RIGHT = floatArrayOf(1f, 0f, 0f)
        val BACK = floatArrayOf(0f, 0f, -1f)

        const val FOV = 20f
        const val POSE = 8

        /** How quick the Magic Key's spring is. */
        const val KEY_SNAP = 18f

        /**
         * The nearest what is looked at comes, in millimetres, and the furthest it goes, in
         * distances that show the whole phone.
         */
        const val NEAR = 45f
        const val FAR = 1.5f

        /** How near the eye comes to any part of the phone, in millimetres. */
        const val GAP = 12f

        /** How far it tips over, in degrees, and the fastest a flick sends it, in degrees a second. */
        const val TILT = 80f
        const val SPIN = 720f

        /** How much of the view's height the phone's box has to stay inside by. */
        const val KEEP = 0.2f

        /** From the middle of the badge to just past its edge, in millimetres. */
        const val BADGE = 7.5f

        /** Half the phone's size in millimetres, from make_phone_model.py. */
        val BODY = floatArrayOf(38.07f, 81.71f, 4.45f)

        fun shortWay(degrees: Float) = ((degrees + 180f) % 360f + 360f) % 360f - 180f

        /** [value] kept from [low] to [high], or midway where a view too small has let them cross. */
        fun within(value: Float, low: Float, high: Float) =
            if (low > high) (low + high) / 2f else value.coerceIn(low, high)

        /** The fan's top speed, from the phone's specifications. */
        const val MAX_RPM = 23000f

        /** An LED colour by id, as the pickers show it, or [otherwise]'s for an id that has none. */
        fun rgbOf(id: Int, otherwise: Int): Int = LedColor.rgb(id) ?: LedColor.rgb(otherwise) ?: 0

        /** About how long a frame takes from being worked out to being seen. */
        const val SEEN_LATE_NANOS = 35_000_000L

        /** How late the rotation's next colour may be before it is taken to have stopped. */
        const val CYCLE_LATE_MS = 1500

        /** How bright a light looks at the brightness it is set to. */
        fun dimmed(zone: LedBrightness.Zone) = LedMotion.looks(LedBrightness.level(zone) / 100f)

        fun linear(rgb: Int, out: FloatArray, at: Int) {
            out[at] = ((rgb shr 16 and 255) / 255f).pow(2.2f)
            out[at + 1] = ((rgb shr 8 and 255) / 255f).pow(2.2f)
            out[at + 2] = ((rgb and 255) / 255f).pow(2.2f)
        }

        /** A saved "preset:0x300210N" is the Nth four-colour pattern, flowing. */
        fun effectOf(state: LedState) = if (state.effect.startsWith("preset:")) "flow" else state.effect

        fun colourOf(state: LedState) =
            if (state.effect.startsWith("preset:")) 100 + (state.effect.last().digitToIntOrNull() ?: 1) else state.color

        /** See the one above. [cycle] are the colours of the fan's rotation. */
        fun coloursOf(state: LedState, fan: Boolean, cycle: List<Int>): List<Int> {
            val colour = if (fan) colourOf(state) else state.color
            val pattern = HardwareController.FAN_LED_PATTERNS.firstOrNull { it.first == colour }?.second
            val ids = when {
                fan && colour == FanLedCycle.CYCLE_COLOR -> cycle.ifEmpty { FanLedCycle.DEFAULT_COLORS }.take(4)
                fan && pattern != null && pattern.size >= 4 -> listOf(pattern[0], pattern[1], pattern[3], pattern[2])
                else -> listOf(colour)
            }
            // What the model falls back on for an id it does not know: red on the fan, green elsewhere.
            return ids.map { 0xFF000000.toInt() or rgbOf(it, if (fan) 1 else 5) }
        }

        /**
         * The ring's four quarters for a colour id. A pattern's colours come in the order the
         * swatches draw them, top left, top right, bottom left, bottom right; the ring wants them
         * going round.
         */
        fun quartersOf(colour: Int): FloatArray {
            val pattern = HardwareController.FAN_LED_PATTERNS.firstOrNull { it.first == colour }?.second
            val ids = if (pattern != null && pattern.size >= 4) listOf(pattern[0], pattern[1], pattern[3], pattern[2])
            else List(4) { colour }
            return FloatArray(12).also { out ->
                // What the hardware does with an id it does not know: red.
                ids.forEachIndexed { i, id -> linear(rgbOf(id, 1), out, i * 3) }
            }
        }
    }
}
