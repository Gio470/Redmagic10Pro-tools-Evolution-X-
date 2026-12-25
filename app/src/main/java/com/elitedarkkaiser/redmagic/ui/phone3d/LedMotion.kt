package com.elitedarkkaiser.redmagic.ui.phone3d

import com.elitedarkkaiser.redmagic.LedBrightness.Zone
import kotlin.math.pow

/**
 * How the phone's lights move, for the 3D model to move with them.
 *
 * The light chip plays each effect by itself, from a program the driver hands it, and what is here
 * was read out of those programs (RedMagicOS 10.0.15): how long each step lasts and the levels it
 * runs between. That the times are milliseconds and a step runs straight from one level to the
 * other is how the programs read, not something the chip's maker says.
 *
 * scripts/phone_preview.html has the same numbers.
 */
internal object LedMotion {
    private class Step(val ms: Int, val from: Float, val to: Float)

    private fun rise(ms: Int) = Step(ms, 0f, 1f)
    private fun hold(ms: Int) = Step(ms, 1f, 1f)
    private fun fall(ms: Int) = Step(ms, 1f, 0f)
    private fun dark(ms: Int) = Step(ms, 0f, 0f)

    /** The fan's flow: each quarter of the ring lights as the one before it goes out. */
    private const val FLOW_STEP_MS = 260

    private val fan = mapOf(
        "breathe" to listOf(rise(500), hold(500), fall(500), dark(500)),
        "flashing" to listOf(rise(250), fall(250)),
        "burst" to listOf(rise(125), fall(125), dark(150)),
        "flow" to listOf(rise(FLOW_STEP_MS), fall(FLOW_STEP_MS), dark(3 * FLOW_STEP_MS)),
    )
    private val logo = mapOf(
        "breathe" to listOf(rise(450), hold(450), fall(450), dark(450)),
        "flashing" to listOf(rise(250), fall(250)),
    )
    private val triggers = mapOf(
        "breathe" to listOf(rise(600), hold(600), fall(600)),
        "flashing" to listOf(rise(250), fall(250)),
    )

    private fun steps(zone: Zone, effect: String) = when (zone) {
        Zone.FAN -> fan
        Zone.LOGO -> logo
        Zone.TRIGGERS -> triggers
    }[effect]

    /** Whether [zone] does anything but stay lit under [effect]. */
    fun moves(zone: Zone, effect: String) = steps(zone, effect) != null

    /**
     * How bright [zone] looks [nanos] after its program was started. The fan's flow is not the same
     * all the way round: [quarter] counts from the top left of the back, clockwise.
     */
    fun level(zone: Zone, effect: String, nanos: Long, quarter: Int = 0): Float {
        val steps = steps(zone, effect) ?: return 1f
        val late = if (effect == "flow") quarter * FLOW_STEP_MS * NANOS_PER_MS else 0L
        val whole = steps.sumOf { it.ms } * NANOS_PER_MS
        var at = Math.floorMod(nanos - late, whole) / NANOS_PER_MS.toFloat()
        for (step in steps) {
            if (at < step.ms) return looks(step.from + (step.to - step.from) * at / step.ms)
            at -= step.ms
        }
        return looks(steps.last().to)
    }

    /**
     * How bright a light looks at a part of its power, from 0 to 1. Not in proportion: at a tenth of
     * it a real one is still plainly lit.
     */
    fun looks(power: Float) = power.pow(0.7f)

    private const val NANOS_PER_MS = 1_000_000L
}
