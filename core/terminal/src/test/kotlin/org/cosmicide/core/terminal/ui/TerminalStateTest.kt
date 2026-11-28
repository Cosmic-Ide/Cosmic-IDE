/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.ui

import org.cosmicide.core.terminal.emulator.TerminalEmulator
import org.cosmicide.core.terminal.emulator.TerminalHostListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalStateTest {

    private fun createState(columns: Int = 40, rows: Int = 5): TerminalState {
        val emulator = TerminalEmulator(
            initialColumns = columns,
            initialRows = rows,
            maxScrollbackRows = 100,
            listener = object : TerminalHostListener {
                override fun writeToPty(data: ByteArray, offset: Int, length: Int) {}
            }
        )
        val sink = object : TerminalInputSink {
            override fun sendBytes(bytes: ByteArray, offset: Int, length: Int) {}
            override fun onTerminalResize(columns: Int, rows: Int) {}
        }
        return TerminalState(
            emulator = emulator,
            inputSink = sink,
            initialTypeface = null
        )
    }

    private fun feedLines(state: TerminalState, count: Int) {
        val sb = StringBuilder()
        for (i in 0 until count) {
            if (i > 0) sb.append("\r\n")
            sb.append("line-$i hello world")
        }
        val bytes = sb.toString().toByteArray(Charsets.UTF_8)
        state.emulator.processBytes(bytes, 0, bytes.size)
    }

    @Test
    fun `startWordSelectionAt selects contiguous word and selectedText extracts it`() {
        val state = createState()
        feedLines(state, 3)

        // Row 1 is "line-1 hello world"; col 8 is inside "hello" (cols 7..11)
        state.startWordSelectionAt(transcriptRow = 1, col = 8)

        assertEquals(TerminalSelection(1, 7, 1, 11), state.selection)
        assertEquals("hello", state.selectedText())
    }

    @Test
    fun `beginSelectionHandleDrag pins opposite corner and flips cleanly when crossing`() {
        val state = createState()
        feedLines(state, 6)

        // Select "hello" on row 2 (cols 7..11)
        state.selection = TerminalSelection(2, 7, 2, 11)

        // Grab start handle -> end (2, 11) is pinned as startRow/startCol, focus moves from (2, 7)
        state.beginSelectionHandleDrag(isStartHandle = true)
        assertEquals(TerminalSelection(2, 11, 2, 7), state.selection)

        // Drag upward into scrollback row 0
        state.updateSelectionFocus(transcriptRow = 0, col = 4)
        assertEquals(TerminalSelection(0, 4, 2, 11), state.selection?.normalized())

        // Cross past pinned anchor (2, 11) down to row 4, col 3
        state.updateSelectionFocus(transcriptRow = 4, col = 3)
        assertEquals(TerminalSelection(2, 11, 4, 3), state.selection?.normalized())
    }

    @Test
    fun `scrollByPixels scrolls into scrollback and clamps at boundaries`() {
        val state = createState(columns = 40, rows = 5)
        feedLines(state, 12) // 7 rows in scrollback

        val consumedUp = state.scrollByPixels(deltaYPx = 60f, cellHeightPx = 20f)
        assertEquals(60f, consumedUp, 0.01f)
        assertEquals(3f, state.scrollOffsetRows, 0.01f)

        // Over-scrolling upward clamps at scrollbackCount (7)
        val clampedUp = state.scrollByPixels(deltaYPx = 500f, cellHeightPx = 20f)
        assertEquals(80f, clampedUp, 0.01f)
        assertEquals(7f, state.scrollOffsetRows, 0.01f)

        // Scrolling back past bottom clamps at 0
        val clampedDown = state.scrollByPixels(deltaYPx = -500f, cellHeightPx = 20f)
        assertEquals(-140f, clampedDown, 0.01f)
        assertTrue(state.isScrolledToBottom())
    }

    @Test
    fun `scrollByPixels returns zero when alternate screen is active`() {
        val state = createState(columns = 40, rows = 5)
        feedLines(state, 10)
        val enterAlt = "\u001B[?1049h".toByteArray()
        state.emulator.processBytes(enterAlt, 0, enterAlt.size)

        val consumed = state.scrollByPixels(deltaYPx = 40f, cellHeightPx = 20f)
        assertEquals(0f, consumed, 0.01f)
        assertEquals(0f, state.scrollOffsetRows, 0.01f)
    }

    @Test
    fun `detectSelectedUrl returns url when selection covers link`() {
        val state = createState(columns = 60, rows = 5)
        val line = "visit https://example.com/docs now".toByteArray()
        state.emulator.processBytes(line, 0, line.size)

        state.startWordSelectionAt(transcriptRow = 0, col = 10)
        assertEquals("https://example.com/docs", state.detectSelectedUrl())

        state.startWordSelectionAt(transcriptRow = 0, col = 1)
        assertNull(state.detectSelectedUrl())
    }
}
