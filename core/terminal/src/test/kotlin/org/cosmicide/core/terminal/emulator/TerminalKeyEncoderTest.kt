/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.emulator

import android.view.KeyEvent
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TerminalKeyEncoderTest {

    @Test
    fun `encodes cursor arrows for normal, DECCKM application mode, and modifiers`() {
        assertEquals(
            "\u001B[A",
            TerminalKeyEncoder.encodeKeyCode(
                KeyEvent.KEYCODE_DPAD_UP,
                keyMod = 0,
                cursorApplicationMode = false,
                keypadApplicationMode = false
            )
        )
        assertEquals(
            "\u001BOA",
            TerminalKeyEncoder.encodeKeyCode(
                KeyEvent.KEYCODE_DPAD_UP,
                keyMod = 0,
                cursorApplicationMode = true,
                keypadApplicationMode = false
            )
        )
        assertEquals(
            "\u001B[1;5C",
            TerminalKeyEncoder.encodeKeyCode(
                KeyEvent.KEYCODE_DPAD_RIGHT,
                keyMod = TerminalKeyEncoder.MOD_CTRL,
                cursorApplicationMode = true,
                keypadApplicationMode = false
            )
        )
    }

    @Test
    fun `encodes function keys, backspace, tab, and alt modifiers`() {
        assertEquals(
            "\u001BOP",
            TerminalKeyEncoder.encodeKeyCode(KeyEvent.KEYCODE_F1, 0, false, false)
        )
        assertEquals(
            "\u001B[15~",
            TerminalKeyEncoder.encodeKeyCode(KeyEvent.KEYCODE_F5, 0, false, false)
        )
        assertEquals(
            "\u007F",
            TerminalKeyEncoder.encodeKeyCode(KeyEvent.KEYCODE_DEL, 0, false, false)
        )
        assertEquals(
            "\u001B\u007F",
            TerminalKeyEncoder.encodeKeyCode(KeyEvent.KEYCODE_DEL, TerminalKeyEncoder.MOD_ALT, false, false)
        )
        assertEquals(
            "\u001B[Z",
            TerminalKeyEncoder.encodeKeyCode(KeyEvent.KEYCODE_TAB, TerminalKeyEncoder.MOD_SHIFT, false, false)
        )
    }

    @Test
    fun `encodes ctrl and alt code points accurately`() {
        assertArrayEquals(
            byteArrayOf(3),
            TerminalKeyEncoder.encodeCodePoint('c'.code, ctrlPressed = true, altPressed = false)
        )
        assertArrayEquals(
            byteArrayOf(0x1B, 4),
            TerminalKeyEncoder.encodeCodePoint('D'.code, ctrlPressed = true, altPressed = true)
        )
        assertArrayEquals(
            byteArrayOf(0),
            TerminalKeyEncoder.encodeCodePoint('@'.code, ctrlPressed = true, altPressed = false)
        )
        assertArrayEquals(
            "λ".toByteArray(Charsets.UTF_8),
            TerminalKeyEncoder.encodeCodePoint('λ'.code, ctrlPressed = false, altPressed = false)
        )
    }

    @Test
    fun `encodes bracketed paste and strips embedded end markers`() {
        val raw = "echo hi\nline2\u001B[201~evil"
        assertEquals(
            "echo hi\rline2\u001B[201~evil",
            TerminalKeyEncoder.encodePaste(raw, bracketedPasteMode = false).toString(Charsets.UTF_8)
        )
        assertEquals(
            "\u001B[200~echo hi\rline2evil\u001B[201~",
            TerminalKeyEncoder.encodePaste(raw, bracketedPasteMode = true).toString(Charsets.UTF_8)
        )
    }

    @Test
    fun `encodes SGR 1006 and X10 mouse events`() {
        assertEquals(
            "\u001B[<0;12;5M",
            TerminalKeyEncoder.encodeMouseEvent(0, 12, 5, pressed = true, sgrMode = true)
                ?.toString(Charsets.US_ASCII)
        )
        assertEquals(
            "\u001B[<0;12;5m",
            TerminalKeyEncoder.encodeMouseEvent(0, 12, 5, pressed = false, sgrMode = true)
                ?.toString(Charsets.US_ASCII)
        )
        assertArrayEquals(
            byteArrayOf(0x1B, '['.code.toByte(), 'M'.code.toByte(), 32, 42, 37),
            TerminalKeyEncoder.encodeMouseEvent(0, 10, 5, pressed = true, sgrMode = false)
        )
        assertNull(TerminalKeyEncoder.encodeMouseEvent(0, 250, 5, pressed = true, sgrMode = false))
    }
}
