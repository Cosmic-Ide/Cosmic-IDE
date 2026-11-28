/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.emulator

import android.view.KeyEvent

/**
 * Encodes Android hardware/soft key codes, code points, bracketed pastes,
 * and mouse events into VT/xterm escape sequences.
 */
object TerminalKeyEncoder {
    const val MOD_SHIFT = 1
    const val MOD_ALT = 2
    const val MOD_CTRL = 4

    fun modifierMask(ctrl: Boolean, alt: Boolean, shift: Boolean): Int =
        (if (shift) MOD_SHIFT else 0) or
                (if (alt) MOD_ALT else 0) or
                (if (ctrl) MOD_CTRL else 0)

    fun encodeKeyCode(
        keyCode: Int,
        keyMod: Int,
        cursorApplicationMode: Boolean,
        keypadApplicationMode: Boolean
    ): String? {
        val xtermMod = keyMod + 1
        val hasMod = keyMod != 0

        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER -> "\r"

            KeyEvent.KEYCODE_DPAD_UP -> transformCursorKey(
                'A',
                xtermMod,
                hasMod,
                cursorApplicationMode
            )

            KeyEvent.KEYCODE_DPAD_DOWN -> transformCursorKey(
                'B',
                xtermMod,
                hasMod,
                cursorApplicationMode
            )

            KeyEvent.KEYCODE_DPAD_RIGHT -> transformCursorKey(
                'C',
                xtermMod,
                hasMod,
                cursorApplicationMode
            )

            KeyEvent.KEYCODE_DPAD_LEFT -> transformCursorKey(
                'D',
                xtermMod,
                hasMod,
                cursorApplicationMode
            )

            KeyEvent.KEYCODE_MOVE_HOME -> transformCursorKey(
                'H',
                xtermMod,
                hasMod,
                cursorApplicationMode
            )

            KeyEvent.KEYCODE_MOVE_END -> transformCursorKey(
                'F',
                xtermMod,
                hasMod,
                cursorApplicationMode
            )

            KeyEvent.KEYCODE_F1 -> transformFunctionKey1To4('P', xtermMod, hasMod)
            KeyEvent.KEYCODE_F2 -> transformFunctionKey1To4('Q', xtermMod, hasMod)
            KeyEvent.KEYCODE_F3 -> transformFunctionKey1To4('R', xtermMod, hasMod)
            KeyEvent.KEYCODE_F4 -> transformFunctionKey1To4('S', xtermMod, hasMod)
            KeyEvent.KEYCODE_F5 -> transformCsiTilde(15, xtermMod, hasMod)
            KeyEvent.KEYCODE_F6 -> transformCsiTilde(17, xtermMod, hasMod)
            KeyEvent.KEYCODE_F7 -> transformCsiTilde(18, xtermMod, hasMod)
            KeyEvent.KEYCODE_F8 -> transformCsiTilde(19, xtermMod, hasMod)
            KeyEvent.KEYCODE_F9 -> transformCsiTilde(20, xtermMod, hasMod)
            KeyEvent.KEYCODE_F10 -> transformCsiTilde(21, xtermMod, hasMod)
            KeyEvent.KEYCODE_F11 -> transformCsiTilde(23, xtermMod, hasMod)
            KeyEvent.KEYCODE_F12 -> transformCsiTilde(24, xtermMod, hasMod)

            KeyEvent.KEYCODE_SYSRQ -> "\u001B[32~"
            KeyEvent.KEYCODE_BREAK -> "\u001B[34~"
            KeyEvent.KEYCODE_ESCAPE -> "\u001B"

            KeyEvent.KEYCODE_INSERT -> transformCsiTilde(2, xtermMod, hasMod)
            KeyEvent.KEYCODE_FORWARD_DEL -> transformCsiTilde(3, xtermMod, hasMod)
            KeyEvent.KEYCODE_PAGE_UP -> transformCsiTilde(5, xtermMod, hasMod)
            KeyEvent.KEYCODE_PAGE_DOWN -> transformCsiTilde(6, xtermMod, hasMod)

            KeyEvent.KEYCODE_DEL -> {
                val base = if ((keyMod and MOD_CTRL) != 0) "\u0008" else "\u007F"
                if ((keyMod and MOD_ALT) != 0) "\u001B$base" else base
            }

            KeyEvent.KEYCODE_TAB -> {
                when {
                    (keyMod and MOD_SHIFT) != 0 -> "\u001B[Z"
                    (keyMod and MOD_ALT) != 0 -> "\u001B\t"
                    else -> "\t"
                }
            }

            KeyEvent.KEYCODE_ENTER -> if ((keyMod and MOD_ALT) != 0) "\u001B\r" else "\r"

            KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (keypadApplicationMode) "\u001BOM" else "\r"
            }

            KeyEvent.KEYCODE_NUMPAD_0 -> if (keypadApplicationMode) "\u001BOp" else "0"
            KeyEvent.KEYCODE_NUMPAD_1 -> if (keypadApplicationMode) "\u001BOq" else "1"
            KeyEvent.KEYCODE_NUMPAD_2 -> if (keypadApplicationMode) "\u001BOr" else "2"
            KeyEvent.KEYCODE_NUMPAD_3 -> if (keypadApplicationMode) "\u001BOs" else "3"
            KeyEvent.KEYCODE_NUMPAD_4 -> if (keypadApplicationMode) "\u001BOt" else "4"
            KeyEvent.KEYCODE_NUMPAD_5 -> if (keypadApplicationMode) "\u001BOu" else "5"
            KeyEvent.KEYCODE_NUMPAD_6 -> if (keypadApplicationMode) "\u001BOv" else "6"
            KeyEvent.KEYCODE_NUMPAD_7 -> if (keypadApplicationMode) "\u001BOw" else "7"
            KeyEvent.KEYCODE_NUMPAD_8 -> if (keypadApplicationMode) "\u001BOx" else "8"
            KeyEvent.KEYCODE_NUMPAD_9 -> if (keypadApplicationMode) "\u001BOy" else "9"
            KeyEvent.KEYCODE_NUMPAD_MULTIPLY -> if (keypadApplicationMode) "\u001BOj" else "*"
            KeyEvent.KEYCODE_NUMPAD_ADD -> if (keypadApplicationMode) "\u001BOk" else "+"
            KeyEvent.KEYCODE_NUMPAD_COMMA -> if (keypadApplicationMode) "\u001BOl" else ","
            KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> if (keypadApplicationMode) "\u001BOm" else "-"
            KeyEvent.KEYCODE_NUMPAD_DOT -> if (keypadApplicationMode) "\u001BOn" else "."
            KeyEvent.KEYCODE_NUMPAD_DIVIDE -> if (keypadApplicationMode) "\u001BOo" else "/"
            KeyEvent.KEYCODE_NUMPAD_EQUALS -> if (keypadApplicationMode) "\u001BOX" else "="

            KeyEvent.KEYCODE_SPACE -> {
                val base = if ((keyMod and MOD_CTRL) != 0) "\u0000" else " "
                if ((keyMod and MOD_ALT) != 0) "\u001B$base" else base
            }

            else -> null
        }
    }

    fun applyCtrlModifier(codePoint: Int): Int = when (codePoint) {
        in 'a'.code..'z'.code -> codePoint - 'a'.code + 1
        in 'A'.code..'Z'.code -> codePoint - 'A'.code + 1
        ' '.code, '@'.code, '2'.code -> 0
        '['.code, '3'.code -> 27
        '\\'.code, '4'.code -> 28
        ']'.code, '5'.code -> 29
        '^'.code, '6'.code -> 30
        '_'.code, '7'.code, '/'.code -> 31
        '8'.code, '?'.code -> 127
        else -> codePoint
    }

    fun encodeCodePoint(codePoint: Int, ctrlPressed: Boolean, altPressed: Boolean): ByteArray {
        val mapped = if (ctrlPressed) applyCtrlModifier(codePoint) else codePoint
        val text = if (mapped in 0..31 || mapped == 127) {
            mapped.toChar().toString()
        } else {
            String(Character.toChars(mapped))
        }
        val payload = if (altPressed) "\u001B$text" else text
        return payload.toByteArray(Charsets.UTF_8)
    }

    fun encodePaste(text: String, bracketedPasteMode: Boolean): ByteArray {
        val normalized = text.replace("\r\n", "\r").replace('\n', '\r')
        val out = if (bracketedPasteMode) {
            // Strip embedded end-of-paste markers to prevent paste injection
            val safe = normalized.replace("\u001B[201~", "")
            "\u001B[200~$safe\u001B[201~"
        } else {
            normalized
        }
        return out.toByteArray(Charsets.UTF_8)
    }

    /**
     * Encodes a 1-based `(col1, row1)` mouse event for SGR (`?1006`) or X10/Normal (`?1000`) reporting.
     * `button` uses xterm encoding: 0=left, 1=middle, 2=right, 3=release (non-SGR), 64=wheelUp, 65=wheelDown.
     */
    fun encodeMouseEvent(
        button: Int,
        col1: Int,
        row1: Int,
        pressed: Boolean,
        sgrMode: Boolean
    ): ByteArray? {
        val c = col1.coerceAtLeast(1)
        val r = row1.coerceAtLeast(1)
        return if (sgrMode) {
            val suffix = if (pressed) 'M' else 'm'
            "\u001B[<$button;$c;$r$suffix".toByteArray(Charsets.US_ASCII)
        } else {
            val b = if (pressed) button else 3
            if (c > 223 || r > 223) return null
            byteArrayOf(
                0x1B,
                '['.code.toByte(),
                'M'.code.toByte(),
                (32 + b).toByte(),
                (32 + c).toByte(),
                (32 + r).toByte()
            )
        }
    }

    private fun transformCursorKey(
        finalChar: Char,
        xtermMod: Int,
        hasMod: Boolean,
        applicationMode: Boolean
    ): String {
        return when {
            hasMod -> "\u001B[1;$xtermMod$finalChar"
            applicationMode -> "\u001BO$finalChar"
            else -> "\u001B[$finalChar"
        }
    }

    private fun transformFunctionKey1To4(
        finalChar: Char,
        xtermMod: Int,
        hasMod: Boolean
    ): String {
        return if (hasMod) "\u001B[1;$xtermMod$finalChar" else "\u001BO$finalChar"
    }

    private fun transformCsiTilde(
        code: Int,
        xtermMod: Int,
        hasMod: Boolean
    ): String {
        return if (hasMod) "\u001B[$code;$xtermMod~" else "\u001B[$code~"
    }
}
