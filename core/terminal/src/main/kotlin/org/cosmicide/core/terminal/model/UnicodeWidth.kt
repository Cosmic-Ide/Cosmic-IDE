/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.model

/**
 * Fast Unicode character display width estimator (wcwidth-compatible) for terminal grids.
 *
 * Returns:
 * - `-1` for C0/C1 control characters
 * - `0` for non-spacing combining marks, format characters, variation selectors, and ZWJ
 * - `2` for East Asian Wide / Fullwidth characters and pictographic emoji
 * - `1` for standard printable characters
 */
object UnicodeWidth {

    fun wcwidth(codePoint: Int): Int {
        // Fast path for printable ASCII
        if (codePoint in 0x20..0x7E) return 1
        if (codePoint == 0) return 0
        if (codePoint < 0x20 || codePoint in 0x7F..0x9F) return -1

        // Soft hyphen is 1 in most terminals, zero-width spaces/joiners are 0
        if (codePoint == 0x200B || codePoint == 0x200C || codePoint == 0x200D ||
            codePoint == 0xFEFF || codePoint in 0x2060..0x206F
        ) {
            return 0
        }

        // Variation selectors (text/emoji presentation & supplemental)
        if (codePoint in 0xFE00..0xFE0F || codePoint in 0xE0100..0xE01EF) {
            return 0
        }

        // Combining marks and non-spacing characters
        val type = Character.getType(codePoint)
        if (type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt() ||
            type == Character.FORMAT.toInt()
        ) {
            return 0
        }

        // Hangul Jamo medial vowels and final consonants have 0 width
        if (codePoint in 0x1160..0x11FF || codePoint in 0xD7B0..0xD7FF) {
            return 0
        }

        // East Asian Wide / Fullwidth + Emoji blocks
        if (isWideCodePoint(codePoint)) return 2

        return 1
    }

    private fun isWideCodePoint(cp: Int): Boolean {
        if (cp < 0x1100) return false
        return cp in 0x1100..0x115F || // Hangul Jamo init. consonants
            cp == 0x231A || cp == 0x231B || // Watch, Hourglass
            cp == 0x2329 || cp == 0x232A || // Angle brackets
            cp in 0x23E9..0x23F3 || // Media symbols
            cp in 0x23F8..0x23FA ||
            cp == 0x25FD || cp == 0x25FE ||
            cp == 0x2614 || cp == 0x2615 ||
            cp in 0x2648..0x2653 || // Zodiac
            cp == 0x267F || cp == 0x2693 || cp == 0x26A1 ||
            cp == 0x26AA || cp == 0x26AB ||
            cp == 0x26BD || cp == 0x26BE ||
            cp == 0x26C4 || cp == 0x26C5 || cp == 0x26CE || cp == 0x26D4 ||
            cp == 0x26EA || cp == 0x26F2 || cp == 0x26F3 || cp == 0x26F5 ||
            cp == 0x26FA || cp == 0x26FD ||
            cp == 0x2705 || cp == 0x270A || cp == 0x270B || cp == 0x2728 ||
            cp == 0x274C || cp == 0x274E ||
            cp in 0x2753..0x2755 || cp == 0x2757 ||
            cp in 0x2795..0x2797 || cp == 0x27B0 || cp == 0x27BF ||
            cp == 0x2B1B || cp == 0x2B1C || cp == 0x2B50 || cp == 0x2B55 ||
            cp in 0x2E80..0x303E || // CJK Radicals..Ideographic Space
            cp in 0x3040..0x33FF || // Hiragana, Katakana, Bopomofo, Kanbun, CJK Compat
            cp in 0x3400..0x4DBF || // CJK Unified Ideographs Ext A
            cp in 0x4E00..0xA4CF || // CJK Unified Ideographs, Yi
            cp in 0xA960..0xA97F || // Hangul Jamo Extended-A
            cp in 0xAC00..0xD7A3 || // Hangul Syllables
            cp in 0xF900..0xFAFF || // CJK Compatibility Ideographs
            cp in 0xFE10..0xFE19 || // Vertical forms
            cp in 0xFE30..0xFE6F || // CJK Compatibility Forms
            cp in 0xFF00..0xFF60 || // Fullwidth Forms
            cp in 0xFFE0..0xFFE6 ||
            cp in 0x16FE0..0x16FFF ||
            cp in 0x17000..0x187FF || // Tangut
            cp in 0x18800..0x18AFF ||
            cp in 0x1B000..0x1B2FF || // Kana Supplement
            cp in 0x1F000..0x1FAFF || // Mahjong, Playing Cards, Emoji blocks
            cp in 0x20000..0x2FFFD || // CJK Ext B..F
            cp in 0x30000..0x3FFFD    // CJK Ext G+
    }
}
