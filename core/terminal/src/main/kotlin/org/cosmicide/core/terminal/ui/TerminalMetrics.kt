/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.ui

import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.ceil
import kotlin.math.max

/**
 * Precomputed monospace cell metrics and cached [Typeface] variants for fast Canvas rendering.
 */
class TerminalMetrics private constructor(
    val textSizePx: Float,
    val regularTypeface: Typeface,
    val boldTypeface: Typeface,
    val italicTypeface: Typeface,
    val boldItalicTypeface: Typeface,
    val cellWidthPx: Float,
    val cellHeightPx: Float,
    val baselineOffsetPx: Float
) {
    companion object {
        fun measure(textSizePx: Float, typeface: Typeface): TerminalMetrics {
            val safeTextSize = textSizePx.coerceAtLeast(8f)
            val bold = Typeface.create(typeface, Typeface.BOLD)
            val italic = Typeface.create(typeface, Typeface.ITALIC)
            val boldItalic = Typeface.create(typeface, Typeface.BOLD_ITALIC)

            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.typeface = typeface
                this.textSize = safeTextSize
                this.isSubpixelText = true
            }

            val cellWidth = max(1f, paint.measureText("X"))
            val fm = paint.fontMetrics
            val rawHeight = ceil((fm.descent - fm.ascent).toDouble()).toFloat()
            val cellHeight = max(1f, rawHeight + ceil((safeTextSize * 0.14f).toDouble()).toFloat())
            val baselineOffset = -fm.ascent + (cellHeight - (fm.descent - fm.ascent)) * 0.5f

            return TerminalMetrics(
                textSizePx = safeTextSize,
                regularTypeface = typeface,
                boldTypeface = bold,
                italicTypeface = italic,
                boldItalicTypeface = boldItalic,
                cellWidthPx = cellWidth,
                cellHeightPx = cellHeight,
                baselineOffsetPx = baselineOffset
            )
        }
    }
}
