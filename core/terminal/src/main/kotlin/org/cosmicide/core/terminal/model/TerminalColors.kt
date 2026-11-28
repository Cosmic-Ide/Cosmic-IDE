/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.model

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb

/**
 * Full 256-color terminal palette plus default foreground, background, cursor,
 * and selection colors. Built around Material 3 adaptive color tokens.
 */
class TerminalColorScheme(
    val foreground: Int,
    val background: Int,
    val cursor: Int,
    val cursorText: Int,
    val selectionBackground: Int,
    ansi16: IntArray
) {
    val palette: IntArray = IntArray(256).also { p ->
        require(ansi16.size == 16) { "ANSI 16 palette must contain exactly 16 colors" }
        ansi16.copyInto(p, 0, 0, 16)

        // 6x6x6 RGB cube (indices 16..231)
        val levels = intArrayOf(0, 95, 135, 175, 215, 255)
        var idx = 16
        for (r in 0 until 6) {
            for (g in 0 until 6) {
                for (b in 0 until 6) {
                    p[idx++] = (0xFF shl 24) or (levels[r] shl 16) or (levels[g] shl 8) or levels[b]
                }
            }
        }

        // 24-step grayscale ramp (indices 232..255)
        for (i in 0 until 24) {
            val v = 8 + i * 10
            p[idx++] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
    }

    /**
     * Resolves the effective ARGB foreground and background colors for a cell,
     * applying bold-bright (optional), dim, and inverse video attributes.
     */
    fun resolveForeground(style: Long, boldAsBright: Boolean = true): Int {
        val inverse = TerminalStyle.isInverse(style)
        var argb = if (inverse) {
            rawBackground(style)
        } else {
            rawForeground(style, boldAsBright)
        }

        if (TerminalStyle.isDim(style) && !inverse) {
            argb = dimArgb(argb)
        }
        return argb
    }

    fun resolveBackground(style: Long, boldAsBright: Boolean = true): Int {
        return if (TerminalStyle.isInverse(style)) {
            rawForeground(style, boldAsBright)
        } else {
            rawBackground(style)
        }
    }

    private fun rawForeground(style: Long, boldAsBright: Boolean): Int {
        return when (TerminalStyle.fgMode(style)) {
            TerminalStyle.COLOR_MODE_INDEXED -> {
                var idx = TerminalStyle.fgValue(style) and 0xFF
                if (boldAsBright && idx in 0..7 && TerminalStyle.isBold(style)) {
                    idx += 8
                }
                palette[idx]
            }

            TerminalStyle.COLOR_MODE_TRUECOLOR -> {
                (0xFF shl 24) or (TerminalStyle.fgValue(style) and 0xFFFFFF)
            }

            else -> foreground
        }
    }

    private fun rawBackground(style: Long): Int {
        return when (TerminalStyle.bgMode(style)) {
            TerminalStyle.COLOR_MODE_INDEXED -> palette[TerminalStyle.bgValue(style) and 0xFF]
            TerminalStyle.COLOR_MODE_TRUECOLOR -> (0xFF shl 24) or (TerminalStyle.bgValue(style) and 0xFFFFFF)
            else -> background
        }
    }

    /** Formats an ARGB integer as an xterm `rgb:rrrr/gggg/bbbb` OSC 10/11/12 query reply. */
    fun toOscRgbString(argb: Int): String {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return "rgb:%02x%02x/%02x%02x/%02x%02x".format(r, r, g, g, b, b)
    }

    companion object {
        fun fromMaterialColorScheme(
            colorScheme: ColorScheme,
            isDark: Boolean
        ): TerminalColorScheme {
            val fg = colorScheme.onSurface.toArgb()
            val bg = colorScheme.surfaceContainer.toArgb()
            val cursor = colorScheme.primary.toArgb()
            val cursorText = colorScheme.onPrimary.toArgb()
            val selection = colorScheme.primary.copy(alpha = 0.28f).toArgb()

            val ansi16 = intArrayOf(
                // 0..7 Normal
                colorScheme.surfaceContainerLow.toArgb(),
                if (isDark) 0xFFE06C75.toInt() else 0xFFC82829.toInt(),
                if (isDark) 0xFF98C379.toInt() else 0xFF2E7D32.toInt(),
                adaptiveHsl(hue = 46f, sat = 0.92f, light = if (isDark) 0.66f else 0.40f),
                adaptiveHsl(hue = 220f, sat = 0.85f, light = if (isDark) 0.68f else 0.44f),
                if (isDark) 0xFFC678DD.toInt() else 0xFF8959A8.toInt(),
                adaptiveHsl(hue = 190f, sat = 0.85f, light = if (isDark) 0.65f else 0.39f),
                colorScheme.onSurfaceVariant.toArgb(),
                // 8..15 Bright
                colorScheme.outline.toArgb(),
                if (isDark) 0xFFFF7B86.toInt() else 0xFFE53935.toInt(),
                colorScheme.primary.toArgb(),
                adaptiveHsl(hue = if (isDark) 48f else 42f, sat = 0.95f, light = if (isDark) 0.78f else 0.48f),
                adaptiveHsl(hue = 224f, sat = 0.92f, light = if (isDark) 0.78f else 0.52f),
                if (isDark) 0xFFD98BF0.toInt() else 0xFFAA47BC.toInt(),
                adaptiveHsl(hue = 186f, sat = 0.92f, light = if (isDark) 0.76f else 0.44f),
                fg
            )

            return TerminalColorScheme(
                foreground = fg,
                background = bg,
                cursor = cursor,
                cursorText = cursorText,
                selectionBackground = selection,
                ansi16 = ansi16
            )
        }

        fun defaultDark(): TerminalColorScheme {
            val ansi16 = intArrayOf(
                0xFF1E222A.toInt(),
                0xFFE06C75.toInt(),
                0xFF98C379.toInt(),
                0xFFE5C07B.toInt(),
                0xFF61AFEF.toInt(),
                0xFFC678DD.toInt(),
                0xFF56B6C2.toInt(),
                0xFFABB2BF.toInt(),
                0xFF5C6370.toInt(),
                0xFFFF7B86.toInt(),
                0xFFB5E890.toInt(),
                0xFFFFDA92.toInt(),
                0xFF84C6FF.toInt(),
                0xFFE39BFF.toInt(),
                0xFF7CE0EC.toInt(),
                0xFFE6EDF3.toInt()
            )
            return TerminalColorScheme(
                foreground = 0xFFE6EDF3.toInt(),
                background = 0xFF161920.toInt(),
                cursor = 0xFF61AFEF.toInt(),
                cursorText = 0xFF161920.toInt(),
                selectionBackground = 0x4761AFEF,
                ansi16 = ansi16
            )
        }

        private fun adaptiveHsl(hue: Float, sat: Float, light: Float): Int =
            Color.hsl(hue, sat, light).toArgb()

        private fun dimArgb(argb: Int): Int {
            val a = argb ushr 24
            val r = (((argb ushr 16) and 0xFF) * 0.66f).toInt()
            val g = (((argb ushr 8) and 0xFF) * 0.66f).toInt()
            val b = ((argb and 0xFF) * 0.66f).toInt()
            return (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}
