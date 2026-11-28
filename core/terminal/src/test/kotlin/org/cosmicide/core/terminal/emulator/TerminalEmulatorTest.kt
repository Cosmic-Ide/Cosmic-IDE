/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.emulator

import org.cosmicide.core.terminal.model.TerminalStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64

class TerminalEmulatorTest {

    private class RecordingListener : TerminalHostListener {
        val ptyReplies = ByteArrayOutputStream()
        val titles = mutableListOf<String>()
        val clipboards = mutableListOf<String>()
        val cwds = mutableListOf<String>()
        var bells = 0
        var dirtyCalls = 0

        override fun writeToPty(data: ByteArray, offset: Int, length: Int) {
            ptyReplies.write(data, offset, length)
        }

        override fun onTitleChanged(title: String) {
            titles.add(title)
        }

        override fun onBell() {
            bells++
        }

        override fun onClipboardCopy(text: String) {
            clipboards.add(text)
        }

        override fun onCurrentDirectoryChanged(uri: String) {
            cwds.add(uri)
        }

        override fun onScreenDirty() {
            dirtyCalls++
        }

        fun replyString(): String = ptyReplies.toByteArray().toString(Charsets.UTF_8)
    }

    private fun feed(emu: TerminalEmulator, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        emu.processBytes(bytes, 0, bytes.size)
    }

    @Test
    fun `parses SGR 16-color, 256-color, colon truecolor, and curly underline`() {
        val listener = RecordingListener()
        val emu = TerminalEmulator(40, 5, listener = listener)

        feed(
            emu,
            "\u001B[1;31;48;5;200mA" +
                "\u001B[38:2::10:20:30;4:3mB" +
                "\u001B[0mC"
        )

        val row = emu.activeBuffer.screenRow(0)
        val styleA = row.styles[0]
        assertTrue(TerminalStyle.isBold(styleA))
        assertEquals(TerminalStyle.COLOR_MODE_INDEXED, TerminalStyle.fgMode(styleA))
        assertEquals(1, TerminalStyle.fgValue(styleA))
        assertEquals(TerminalStyle.COLOR_MODE_INDEXED, TerminalStyle.bgMode(styleA))
        assertEquals(200, TerminalStyle.bgValue(styleA))

        val styleB = row.styles[1]
        assertEquals(TerminalStyle.COLOR_MODE_TRUECOLOR, TerminalStyle.fgMode(styleB))
        assertEquals((10 shl 16) or (20 shl 8) or 30, TerminalStyle.fgValue(styleB))
        assertEquals(TerminalStyle.UNDERLINE_CURLY, TerminalStyle.underlineStyle(styleB))

        val styleC = row.styles[2]
        assertEquals(TerminalStyle.DEFAULT, styleC)
    }

    @Test
    fun `delayed autowrap at right margin avoids premature blank line`() {
        val listener = RecordingListener()
        val emu = TerminalEmulator(5, 3, maxScrollbackRows = 10, listener = listener)

        feed(emu, "12345")
        assertEquals(0, emu.cursorRow)
        assertEquals(4, emu.cursorCol)
        assertEquals(0, emu.activeBuffer.scrollbackCount)

        // Next printable triggers wrap onto row 1 and marks row 0 softWrapped
        feed(emu, "6")
        assertEquals(1, emu.cursorRow)
        assertEquals(1, emu.cursorCol)
        assertTrue(emu.activeBuffer.screenRow(0).softWrapped)
        assertEquals("123456", emu.activeBuffer.extractText(0, 0, 1, 4))
    }

    @Test
    fun `DECSTBM scroll region confines newline scrolling inside margins`() {
        val listener = RecordingListener()
        val emu = TerminalEmulator(10, 5, maxScrollbackRows = 10, listener = listener)

        feed(emu, "TOP\r\nR1\r\nR2\r\nR3\r\nBOT")
        // Set scroll region rows 2..4 (1-based) and move cursor to row 4
        feed(emu, "\u001B[2;4r\u001B[4;1H\nADDED")

        assertEquals(0, emu.activeBuffer.scrollbackCount)
        assertEquals("TOP", emu.activeBuffer.extractText(0, 0, 0, 9))
        assertEquals("R2", emu.activeBuffer.extractText(1, 0, 1, 9))
        assertEquals("R3", emu.activeBuffer.extractText(2, 0, 2, 9))
        assertEquals("ADDED", emu.activeBuffer.extractText(3, 0, 3, 9))
        assertEquals("BOT", emu.activeBuffer.extractText(4, 0, 4, 9))
    }

    @Test
    fun `alternate screen 1049h and 1049l preserves primary buffer, scrollback, and cursor`() {
        val listener = RecordingListener()
        val emu = TerminalEmulator(10, 3, maxScrollbackRows = 10, listener = listener)

        feed(emu, "A\r\nB\r\nC\r\nD")
        val primaryRow = emu.cursorRow
        val primaryCol = emu.cursorCol
        assertEquals(1, emu.activeBuffer.scrollbackCount)

        feed(emu, "\u001B[?1049h\u001B[2J\u001B[1;1HALT")
        assertTrue(emu.isAlternateScreen)
        assertEquals("ALT", emu.activeBuffer.extractText(0, 0, 0, 9))

        feed(emu, "\u001B[?1049l")
        assertFalse(emu.isAlternateScreen)
        assertEquals(primaryRow, emu.cursorRow)
        assertEquals(primaryCol, emu.cursorCol)
        assertEquals("A\nB\nC\nD", emu.activeBuffer.extractText(0, 0, 3, 9))
    }

    @Test
    fun `handles DSR CPR, OSC title, OSC 8 link, OSC 10 query, OSC 52 clipboard, and DEC graphics`() {
        val listener = RecordingListener()
        val emu = TerminalEmulator(20, 5, listener = listener)

        val clipEncoded = Base64.getEncoder().encodeToString("copied-data".toByteArray())
        feed(
            emu,
            "\u001B[3;7H" +
                "\u001B[6n" +
                "\u001B]2;bash - Cosmic\u0007" +
                "\u001B]7;file://localhost/data/proj\u001B\\" +
                "\u001B]10;?\u0007" +
                "\u001B]52;c;$clipEncoded\u0007" +
                "\u001B]8;;https://example.org\u0007LINK\u001B]8;;\u0007" +
                "\u001B(0q\u001B(B"
        )

        val reply = listener.replyString()
        assertTrue(reply.contains("\u001B[3;7R"))
        assertTrue(reply.contains("\u001B]10;rgb:"))
        assertEquals(listOf("bash - Cosmic"), listener.titles)
        assertEquals(listOf("file://localhost/data/proj"), listener.cwds)
        assertEquals(listOf("copied-data"), listener.clipboards)
        assertEquals("https://example.org", emu.activeBuffer.detectUrlAt(2, 7))
        // DEC Special Graphics 'q' -> horizontal box-drawing line U+2500
        assertEquals(0x2500, emu.activeBuffer.screenRow(2).chars[10])
    }

    @Test
    fun `incremental UTF-8 stream decodes split multi-byte and wide characters`() {
        val listener = RecordingListener()
        val emu = TerminalEmulator(10, 2, listener = listener)

        // "中" (E4 B8 AD) + "🚀" (F0 9F 9A 80) split byte-by-byte across chunks
        val bytes = "中🚀".toByteArray(Charsets.UTF_8)
        for (b in bytes) {
            emu.processBytes(byteArrayOf(b), 0, 1)
        }

        val row = emu.activeBuffer.screenRow(0)
        assertEquals('中'.code, row.chars[0])
        assertTrue(TerminalStyle.isWideChar(row.styles[0]))
        assertTrue(TerminalStyle.isWideContinuation(row.styles[1]))
        assertEquals("🚀".codePointAt(0), row.chars[2])
        assertTrue(TerminalStyle.isWideChar(row.styles[2]))
        assertTrue(TerminalStyle.isWideContinuation(row.styles[3]))
    }

    @Test
    fun `synchronized output mode 2026 defers dirty callback until reset`() {
        val listener = RecordingListener()
        val emu = TerminalEmulator(20, 4, listener = listener)

        feed(emu, "\u001B[?2026hHello")
        assertEquals(0, listener.dirtyCalls)

        feed(emu, " World\u001B[?2026l")
        assertEquals(1, listener.dirtyCalls)
        assertEquals("Hello World", emu.activeBuffer.extractText(0, 0, 0, 19))
    }
}
