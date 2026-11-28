/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalBufferTest {

    private fun writeAscii(row: TerminalRow, text: String, startCol: Int = 0, style: Long = TerminalStyle.DEFAULT) {
        for (i in text.indices) {
            val col = startCol + i
            if (col >= row.columns) break
            row.setCell(col, text[i].code, style, 0)
        }
    }

    @Test
    fun `ring buffer scrollback retains history up to maxScrollbackRows and evicts oldest`() {
        val buf = TerminalBuffer(columns = 10, rows = 3, maxScrollbackRows = 2)

        writeAscii(buf.screenRow(0), "L0")
        writeAscii(buf.screenRow(1), "L1")
        writeAscii(buf.screenRow(2), "L2")

        buf.scrollUp(0, 2, 1)
        assertEquals(1, buf.scrollbackCount)
        writeAscii(buf.screenRow(2), "L3")

        buf.scrollUp(0, 2, 1)
        assertEquals(2, buf.scrollbackCount)
        writeAscii(buf.screenRow(2), "L4")

        // Next scroll must evict L0 and keep L1..L5
        buf.scrollUp(0, 2, 1)
        assertEquals(2, buf.scrollbackCount)
        writeAscii(buf.screenRow(2), "L5")

        assertEquals(5, buf.totalRows)
        assertEquals("L1\nL2\nL3\nL4\nL5", buf.extractText(0, 0, 4, 9))
    }

    @Test
    fun `subregion scrollUp and scrollDown do not mutate scrollback`() {
        val buf = TerminalBuffer(columns = 6, rows = 4, maxScrollbackRows = 5)
        for (y in 0 until 4) {
            writeAscii(buf.screenRow(y), "ROW$y")
        }

        buf.scrollUp(top = 1, bottom = 2, count = 1)
        assertEquals(0, buf.scrollbackCount)
        assertEquals("ROW0\nROW2\n\nROW3", buf.extractText(0, 0, 3, 5))

        writeAscii(buf.screenRow(2), "NEW2")
        buf.scrollDown(top = 1, bottom = 2, count = 1)
        assertEquals("ROW0\n\nROW2\nROW3", buf.extractText(0, 0, 3, 5))
    }

    @Test
    fun `reflow resize wraps and unwraps softWrapped logical lines and tracks cursor`() {
        val buf = TerminalBuffer(columns = 10, rows = 3, maxScrollbackRows = 10)
        writeAscii(buf.screenRow(0), "abcdefghij")
        buf.screenRow(0).softWrapped = true
        writeAscii(buf.screenRow(1), "klmno")

        // Cursor at 'm' (row=1, col=2)
        val packedNarrow = buf.resize(newCols = 5, newRows = 4, cursorRow = 1, cursorCol = 2, reflow = true)
        assertEquals(5, buf.columns)
        assertEquals(4, buf.rows)
        val narrowRow = TerminalBuffer.unpackRow(packedNarrow)
        val narrowCol = TerminalBuffer.unpackCol(packedNarrow)
        assertEquals(2, narrowRow)
        assertEquals(2, narrowCol)
        assertEquals('m'.code, buf.screenRow(narrowRow).chars[narrowCol])
        assertTrue(buf.screenRow(0).softWrapped)
        assertTrue(buf.screenRow(1).softWrapped)
        assertFalse(buf.screenRow(2).softWrapped)

        // Expand wider: abcdefghijklmno fits on a single line again
        val packedWide = buf.resize(newCols = 20, newRows = 3, cursorRow = narrowRow, cursorCol = narrowCol, reflow = true)
        val wideRow = TerminalBuffer.unpackRow(packedWide)
        val wideCol = TerminalBuffer.unpackCol(packedWide)
        assertEquals(0, wideRow)
        assertEquals(12, wideCol)
        assertEquals('m'.code, buf.screenRow(wideRow).chars[wideCol])
        assertFalse(buf.screenRow(0).softWrapped)
        assertEquals("abcdefghijklmno", buf.extractText(0, 0, 0, 19))
    }

    @Test
    fun `extractText joins softWrapped lines and preserves hard newlines`() {
        val buf = TerminalBuffer(columns = 6, rows = 3, maxScrollbackRows = 5)
        writeAscii(buf.screenRow(0), "hello ")
        buf.screenRow(0).softWrapped = true
        writeAscii(buf.screenRow(1), "world")
        writeAscii(buf.screenRow(2), "next")

        assertEquals("hello world\nnext", buf.extractText(0, 0, 2, 5))
    }

    @Test
    fun `detectUrlAt resolves OSC 8 hyperlink and wrapped HTTP URL`() {
        val buf = TerminalBuffer(columns = 12, rows = 3, maxScrollbackRows = 5)
        val linkId = buf.internHyperlink("https://cosmicide.dev/docs")
        val label = "click here"
        for (i in label.indices) {
            buf.screenRow(0).setCell(i, label[i].code, TerminalStyle.DEFAULT, linkId)
        }

        // Wrapped HTTP URL across rows 1 and 2
        writeAscii(buf.screenRow(1), "see https://")
        buf.screenRow(1).softWrapped = true
        writeAscii(buf.screenRow(2), "example.org.")

        assertEquals("https://cosmicide.dev/docs", buf.detectUrlAt(0, 3))
        assertEquals("https://example.org", buf.detectUrlAt(1, 7))
        assertEquals("https://example.org", buf.detectUrlAt(2, 2))
        assertNull(buf.detectUrlAt(1, 1))
    }
}
