package com.elitedarkkaiser.redmagic

import android.graphics.Color
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * The colours a light can be given, by the id everything saves them under.
 *
 * The chip's programs hold eight single colours. Any other is an id with its red, green and blue in
 * the low bits, far above the ids of the programs, and is lit by writing it into one of them: see
 * [LedProgram].
 */
internal object LedColor {
    private const val CUSTOM = 1 shl 24

    /** The programs' own colours, as the pickers show them. */
    private val STOCK = mapOf(
        1 to 0xFF0000, 3 to 0xFF8C00, 4 to 0xFFD600, 5 to 0x00E676,
        6 to 0x00E5FF, 7 to 0x1565FF, 8 to 0xA020F0, 9 to 0xFF69B4
    )

    /** The id of any colour, at its brightest: how bright it is lit is [LedBrightness]'s. */
    fun custom(rgb: Int): Int {
        val parts = listOf(Color.red(rgb), Color.green(rgb), Color.blue(rgb))
        val top = parts.max()
        if (top == 0) return CUSTOM or 0xFFFFFF
        val (r, g, b) = parts.map { (it * 255f / top).roundToInt() }
        return CUSTOM or (r shl 16) or (g shl 8) or b
    }

    fun isCustom(id: Int): Boolean = id ushr 24 == 1

    /** What [id] looks like on a screen, or null for one that is no single colour. */
    fun rgb(id: Int): Int? = if (isCustom(id)) id and 0xFFFFFF else STOCK[id]

    /**
     * What to write for a custom colour, red, green and blue, or null for one of the chip's own. A
     * light is as bright as the number it is given, where a screen is not, so the colour is
     * converted: the stock orange is 255, 64, 0 for the same reason.
     */
    fun written(id: Int): IntArray? {
        if (!isCustom(id)) return null
        return intArrayOf(id shr 16 and 255, id shr 8 and 255, id and 255)
            .map { ((it / 255f).pow(2.2f) * 255f).roundToInt() }.toIntArray()
    }

    /** The chip's own colour closest to [id], whose program a custom colour is written into. */
    fun stock(id: Int): Int {
        if (!isCustom(id)) return id
        fun apart(a: Int, b: Int) = listOf(16, 8, 0).sumOf { at ->
            val d = (a shr at and 255) - (b shr at and 255)
            d * d
        }
        return STOCK.minBy { (_, rgb) -> apart(rgb, id) }.key
    }
}
