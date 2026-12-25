package com.elitedarkkaiser.redmagic.ui.glassbar

import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.vector.PathParser

/**
 * The REDMAGIC logo, which stands for the RedMagic OS tab.
 *
 * It is a trademark of REDMAGIC (nubia), used here only to say what the tab is about. It is not
 * covered by this project's GPL-3.0 licence, and no right to it is passed on.
 */
object RedMagicMark {
    /** What [path] is drawn in: its own width and height. */
    const val WIDTH = 757f
    const val HEIGHT = 1044f

    private const val HALF_MIDDLE =
        "M237,0 L327,63 V425 L379,441 V471 L327,488 V754 " +
            "C326,844 338,967 351.5,1044 C286,954 235.5,827 237,699 V488 L334,456 L237,425 Z"
    private const val HALF_SIDE =
        "M89,165 L171,221 V404 L89,377 L170,509 V594 " +
            "C171,609 165,780 202,872 C115,790 90,655 89,479 L0,318 L89,347 Z"

    internal val path: Path by lazy {
        val left = PathParser().parsePathString(HALF_MIDDLE + HALF_SIDE).toPath()
        // The other half is the same one seen in a mirror.
        val right = Path().apply {
            addPath(left)
            transform(Matrix().apply {
                translate(WIDTH, 0f)
                scale(-1f, 1f)
            })
        }
        // Joined and not just laid side by side, which would show a line down the middle.
        Path.combine(PathOperation.Union, left, right)
    }
}
