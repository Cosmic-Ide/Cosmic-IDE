/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.model

/**
 * Bit-packed 64-bit representation of a terminal cell's foreground, background,
 * SGR text attributes, and wide-character flags. Zero heap allocations per cell.
 *
 * Bit layout:
 * - [0..23]   Foreground value (palette index 0..255 or 24-bit RGB)
 * - [24..47]  Background value (palette index 0..255 or 24-bit RGB)
 * - [48..49]  Foreground mode (0 = default, 1 = indexed 256, 2 = truecolor RGB)
 * - [50..51]  Background mode (0 = default, 1 = indexed 256, 2 = truecolor RGB)
 * - [52]      Bold
 * - [53]      Dim / Faint
 * - [54]      Italic
 * - [55..56]  Underline style (0 = none, 1 = single, 2 = double, 3 = curly)
 * - [57]      Blink
 * - [58]      Inverse
 * - [59]      Hidden / Invisible
 * - [60]      Strikethrough
 * - [61]      Wide character primary cell
 * - [62]      Wide character trailing spacer cell
 * - [63]      Has OSC 8 hyperlink
 */
object TerminalStyle {
    const val DEFAULT: Long = 0L

    const val COLOR_MODE_DEFAULT = 0
    const val COLOR_MODE_INDEXED = 1
    const val COLOR_MODE_TRUECOLOR = 2

    const val UNDERLINE_NONE = 0
    const val UNDERLINE_SINGLE = 1
    const val UNDERLINE_DOUBLE = 2
    const val UNDERLINE_CURLY = 3

    private const val COLOR_MASK = 0xFFFFFFL
    private const val BG_SHIFT = 24
    private const val FG_MODE_SHIFT = 48
    private const val BG_MODE_SHIFT = 50
    private const val MODE_MASK = 0x3L

    const val ATTR_BOLD: Long = 1L shl 52
    const val ATTR_DIM: Long = 1L shl 53
    const val ATTR_ITALIC: Long = 1L shl 54
    private const val UNDERLINE_SHIFT = 55
    private const val UNDERLINE_MASK = 0x3L shl UNDERLINE_SHIFT
    const val ATTR_BLINK: Long = 1L shl 57
    const val ATTR_INVERSE: Long = 1L shl 58
    const val ATTR_HIDDEN: Long = 1L shl 59
    const val ATTR_STRIKETHROUGH: Long = 1L shl 60
    const val FLAG_WIDE_CHAR: Long = 1L shl 61
    const val FLAG_WIDE_CONTINUATION: Long = 1L shl 62
    const val FLAG_HYPERLINK: Long = 1L shl 63

    /** Mask covering all visual attributes and colors (excluding wide-cell layout flags). */
    const val VISUAL_MASK: Long = (FLAG_WIDE_CHAR or FLAG_WIDE_CONTINUATION).inv()

    fun fgMode(style: Long): Int = ((style ushr FG_MODE_SHIFT) and MODE_MASK).toInt()
    fun bgMode(style: Long): Int = ((style ushr BG_MODE_SHIFT) and MODE_MASK).toInt()

    fun fgValue(style: Long): Int = (style and COLOR_MASK).toInt()
    fun bgValue(style: Long): Int = ((style ushr BG_SHIFT) and COLOR_MASK).toInt()

    fun withDefaultFg(style: Long): Long =
        style and (COLOR_MASK or (MODE_MASK shl FG_MODE_SHIFT)).inv()

    fun withDefaultBg(style: Long): Long =
        style and ((COLOR_MASK shl BG_SHIFT) or (MODE_MASK shl BG_MODE_SHIFT)).inv()

    fun withIndexedFg(style: Long, index: Int): Long {
        val cleared = withDefaultFg(style)
        return cleared or
            (index.toLong() and 0xFFL) or
            (COLOR_MODE_INDEXED.toLong() shl FG_MODE_SHIFT)
    }

    fun withIndexedBg(style: Long, index: Int): Long {
        val cleared = withDefaultBg(style)
        return cleared or
            ((index.toLong() and 0xFFL) shl BG_SHIFT) or
            (COLOR_MODE_INDEXED.toLong() shl BG_MODE_SHIFT)
    }

    fun withTrueColorFg(style: Long, r: Int, g: Int, b: Int): Long {
        val rgb = ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
        val cleared = withDefaultFg(style)
        return cleared or
            (rgb.toLong() and COLOR_MASK) or
            (COLOR_MODE_TRUECOLOR.toLong() shl FG_MODE_SHIFT)
    }

    fun withTrueColorBg(style: Long, r: Int, g: Int, b: Int): Long {
        val rgb = ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
        val cleared = withDefaultBg(style)
        return cleared or
            ((rgb.toLong() and COLOR_MASK) shl BG_SHIFT) or
            (COLOR_MODE_TRUECOLOR.toLong() shl BG_MODE_SHIFT)
    }

    fun isBold(style: Long): Boolean = (style and ATTR_BOLD) != 0L
    fun isDim(style: Long): Boolean = (style and ATTR_DIM) != 0L
    fun isItalic(style: Long): Boolean = (style and ATTR_ITALIC) != 0L
    fun underlineStyle(style: Long): Int = ((style and UNDERLINE_MASK) ushr UNDERLINE_SHIFT).toInt()
    fun isBlink(style: Long): Boolean = (style and ATTR_BLINK) != 0L
    fun isInverse(style: Long): Boolean = (style and ATTR_INVERSE) != 0L
    fun isHidden(style: Long): Boolean = (style and ATTR_HIDDEN) != 0L
    fun isStrikethrough(style: Long): Boolean = (style and ATTR_STRIKETHROUGH) != 0L
    fun isWideChar(style: Long): Boolean = (style and FLAG_WIDE_CHAR) != 0L
    fun isWideContinuation(style: Long): Boolean = (style and FLAG_WIDE_CONTINUATION) != 0L
    fun hasHyperlink(style: Long): Boolean = (style and FLAG_HYPERLINK) != 0L

    fun withUnderline(style: Long, underline: Int): Long {
        val clamped = underline.coerceIn(0, 3).toLong()
        return (style and UNDERLINE_MASK.inv()) or (clamped shl UNDERLINE_SHIFT)
    }

    fun withAttr(style: Long, attr: Long, enabled: Boolean): Long =
        if (enabled) style or attr else style and attr.inv()

    fun stripCellFlags(style: Long): Long =
        style and (FLAG_WIDE_CHAR or FLAG_WIDE_CONTINUATION).inv()

    /** Returns style suitable for erasing cells (only preserves background color). */
    fun eraseStyle(activeStyle: Long): Long {
        val bgBits = (COLOR_MASK shl BG_SHIFT) or (MODE_MASK shl BG_MODE_SHIFT)
        return activeStyle and bgBits
    }
}
