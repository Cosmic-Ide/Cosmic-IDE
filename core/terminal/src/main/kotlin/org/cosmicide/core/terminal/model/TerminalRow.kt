/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.model

/**
 * A single horizontal row in a terminal screen or scrollback buffer.
 * Uses flat primitive arrays for zero per-cell allocations.
 */
class TerminalRow(columns: Int) {
    var columns: Int = columns
        private set

    var chars: IntArray = IntArray(columns) { SPACE_CODEPOINT }
        private set

    var styles: LongArray = LongArray(columns) { TerminalStyle.DEFAULT }
        private set

    var hyperlinks: IntArray? = null
        private set

    /** True if this row wrapped softly onto the next row due to reaching the right margin. */
    var softWrapped: Boolean = false

    /** Dirty hint for incremental inspection or tests. */
    var dirty: Boolean = true

    fun clear(style: Long = TerminalStyle.DEFAULT) {
        clearRange(0, columns, style)
        softWrapped = false
    }

    fun clearRange(fromCol: Int, toColExclusive: Int, style: Long = TerminalStyle.DEFAULT) {
        val start = fromCol.coerceIn(0, columns)
        val end = toColExclusive.coerceIn(start, columns)
        val eraseStyle = TerminalStyle.eraseStyle(style)
        for (i in start until end) {
            chars[i] = SPACE_CODEPOINT
            styles[i] = eraseStyle
        }
        hyperlinks?.let { links ->
            for (i in start until end) {
                links[i] = 0
            }
        }
        dirty = true
    }

    fun setCell(col: Int, charValue: Int, style: Long, hyperlinkId: Int = 0) {
        if (col !in 0 until columns) return
        chars[col] = charValue
        styles[col] = if (hyperlinkId != 0) style or TerminalStyle.FLAG_HYPERLINK else style and TerminalStyle.FLAG_HYPERLINK.inv()
        if (hyperlinkId != 0) {
            val links = hyperlinks ?: IntArray(columns).also { hyperlinks = it }
            links[col] = hyperlinkId
        } else {
            hyperlinks?.set(col, 0)
        }
        dirty = true
    }

    fun getHyperlinkId(col: Int): Int {
        if (col !in 0 until columns) return 0
        return hyperlinks?.get(col) ?: 0
    }

    /**
     * Inserts `count` blank cells at `col`, shifting existing cells right and dropping
     * cells pushed past the right margin.
     */
    fun insertCells(col: Int, count: Int, style: Long) {
        if (col !in 0 until columns || count <= 0) return
        val n = minOf(count, columns - col)
        // Clear split wide characters at the boundary
        clearSplitWideAt(col)
        val moveCount = columns - col - n
        if (moveCount > 0) {
            System.arraycopy(chars, col, chars, col + n, moveCount)
            System.arraycopy(styles, col, styles, col + n, moveCount)
            hyperlinks?.let { links ->
                System.arraycopy(links, col, links, col + n, moveCount)
            }
        }
        clearRange(col, col + n, style)
        // If a wide char's primary cell ended up at the very last column without its continuation, clear it
        if (columns > 0 && TerminalStyle.isWideChar(styles[columns - 1])) {
            chars[columns - 1] = SPACE_CODEPOINT
            styles[columns - 1] = TerminalStyle.eraseStyle(styles[columns - 1])
        }
        dirty = true
    }

    /**
     * Deletes `count` cells starting at `col`, shifting remaining cells left and padding
     * the right end with blanks.
     */
    fun deleteCells(col: Int, count: Int, style: Long) {
        if (col !in 0 until columns || count <= 0) return
        val n = minOf(count, columns - col)
        clearSplitWideAt(col)
        if (col + n < columns) {
            clearSplitWideAt(col + n)
        }
        val moveCount = columns - col - n
        if (moveCount > 0) {
            System.arraycopy(chars, col + n, chars, col, moveCount)
            System.arraycopy(styles, col + n, styles, col, moveCount)
            hyperlinks?.let { links ->
                System.arraycopy(links, col + n, links, col, moveCount)
            }
        }
        clearRange(columns - n, columns, style)
        dirty = true
    }

    fun clearSplitWideAt(col: Int) {
        if (col !in 0 until columns) return
        val s = styles[col]
        if (TerminalStyle.isWideContinuation(s)) {
            chars[col] = SPACE_CODEPOINT
            styles[col] = TerminalStyle.eraseStyle(s)
            hyperlinks?.set(col, 0)
            if (col - 1 >= 0 && TerminalStyle.isWideChar(styles[col - 1])) {
                chars[col - 1] = SPACE_CODEPOINT
                styles[col - 1] = TerminalStyle.eraseStyle(styles[col - 1])
                hyperlinks?.set(col - 1, 0)
            }
        } else if (TerminalStyle.isWideChar(s)) {
            chars[col] = SPACE_CODEPOINT
            styles[col] = TerminalStyle.eraseStyle(s)
            hyperlinks?.set(col, 0)
            if (col + 1 < columns && TerminalStyle.isWideContinuation(styles[col + 1])) {
                chars[col + 1] = SPACE_CODEPOINT
                styles[col + 1] = TerminalStyle.eraseStyle(styles[col + 1])
                hyperlinks?.set(col + 1, 0)
            }
        }
    }

    fun resize(newColumns: Int, eraseStyle: Long = TerminalStyle.DEFAULT) {
        if (newColumns == columns) return
        val newChars = IntArray(newColumns) { SPACE_CODEPOINT }
        val newStyles = LongArray(newColumns) { eraseStyle }
        val copyCount = minOf(columns, newColumns)
        System.arraycopy(chars, 0, newChars, 0, copyCount)
        System.arraycopy(styles, 0, newStyles, 0, copyCount)

        // Ensure we don't leave an orphaned wide-char primary cell at the right edge
        if (newColumns > 0 && TerminalStyle.isWideChar(newStyles[newColumns - 1])) {
            newChars[newColumns - 1] = SPACE_CODEPOINT
            newStyles[newColumns - 1] = TerminalStyle.eraseStyle(newStyles[newColumns - 1])
        }

        val oldLinks = hyperlinks
        val newLinks = if (oldLinks != null) {
            IntArray(newColumns).also { System.arraycopy(oldLinks, 0, it, 0, copyCount) }
        } else null

        chars = newChars
        styles = newStyles
        hyperlinks = newLinks
        columns = newColumns
        dirty = true
    }

    /** Returns the index past the last non-space/non-default cell in this row. */
    fun contentLength(): Int {
        var end = columns
        while (end > 0) {
            val c = chars[end - 1]
            val s = styles[end - 1]
            if (c != SPACE_CODEPOINT || TerminalStyle.bgMode(s) != TerminalStyle.COLOR_MODE_DEFAULT) {
                break
            }
            end--
        }
        return end
    }

    fun textTrimmedEnd(graphemePool: GraphemePool): String {
        var end = columns
        while (end > 0) {
            val c = chars[end - 1]
            val s = styles[end - 1]
            if (c != SPACE_CODEPOINT || TerminalStyle.isWideContinuation(s)) {
                if (!TerminalStyle.isWideContinuation(s)) break
                // Wide continuation belongs to end - 2
                break
            }
            end--
        }
        if (end == 0) return ""
        val sb = StringBuilder(end)
        for (col in 0 until end) {
            if (TerminalStyle.isWideContinuation(styles[col])) continue
            graphemePool.appendCellTo(chars[col], sb)
        }
        return sb.toString()
    }

    companion object {
        const val SPACE_CODEPOINT = 32
    }
}
