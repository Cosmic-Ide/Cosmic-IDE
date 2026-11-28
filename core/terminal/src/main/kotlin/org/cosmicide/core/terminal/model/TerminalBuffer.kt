/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.model

/**
 * Circular ring-buffer holding both scrollback history and the active visible screen.
 *
 * Transcript indexing:
 * - `0 until scrollbackCount`: historical lines scrolled off the top (0 is oldest)
 * - `scrollbackCount until totalRows`: active visible screen rows (0..screenRows - 1)
 */
class TerminalBuffer(
    columns: Int,
    rows: Int,
    val maxScrollbackRows: Int,
    val graphemePool: GraphemePool = GraphemePool()
) {
    var columns: Int = columns.coerceAtLeast(1)
        private set

    var rows: Int = rows.coerceAtLeast(1)
        private set

    private var capacity: Int = maxScrollbackRows + this.rows
    private var ring: Array<TerminalRow?> = arrayOfNulls(capacity)
    private var head: Int = 0

    /** Number of historical rows currently stored above the active screen. */
    var scrollbackCount: Int = 0
        private set

    val totalRows: Int
        get() = scrollbackCount + rows

    private val hyperlinks = ArrayList<String>().apply { add("") } // index 0 = no link
    private val hyperlinkLookup = HashMap<String, Int>()

    init {
        for (i in 0 until this.rows) {
            ring[i] = TerminalRow(this.columns)
        }
    }

    fun internHyperlink(uri: String): Int {
        if (uri.isEmpty()) return 0
        hyperlinkLookup[uri]?.let { return it }
        val id = hyperlinks.size
        hyperlinks.add(uri)
        hyperlinkLookup[uri] = id
        return id
    }

    fun getHyperlinkUri(id: Int): String? {
        if (id <= 0 || id >= hyperlinks.size) return null
        return hyperlinks[id]
    }

    fun screenRow(screenY: Int): TerminalRow {
        val y = screenY.coerceIn(0, rows - 1)
        val idx = (head + scrollbackCount + y) % capacity
        return ring[idx] ?: TerminalRow(columns).also { ring[idx] = it }
    }

    fun transcriptRow(transcriptY: Int): TerminalRow? {
        if (transcriptY !in 0 until totalRows) return null
        val idx = (head + transcriptY) % capacity
        return ring[idx]
    }

    private fun setTranscriptRow(transcriptY: Int, row: TerminalRow) {
        val idx = (head + transcriptY) % capacity
        ring[idx] = row
    }

    /**
     * Scrolls rows within `[top..bottom]` (inclusive, 0-based screen coordinates) upward by `count` lines.
     * When `top == 0 && bottom == rows - 1`, uses O(1) ring-buffer rotation and preserves scrollback.
     */
    fun scrollUp(top: Int, bottom: Int, count: Int, eraseStyle: Long = TerminalStyle.DEFAULT) {
        if (count <= 0 || top > bottom) return
        val clampedTop = top.coerceIn(0, rows - 1)
        val clampedBottom = bottom.coerceIn(clampedTop, rows - 1)
        val regionHeight = clampedBottom - clampedTop + 1
        val shift = minOf(count, regionHeight)

        if (clampedTop == 0 && clampedBottom == rows - 1 && maxScrollbackRows > 0) {
            for (step in 0 until shift) {
                if (scrollbackCount < maxScrollbackRows) {
                    scrollbackCount++
                    val newIdx = (head + totalRows - 1) % capacity
                    val row = ring[newIdx] ?: TerminalRow(columns).also { ring[newIdx] = it }
                    row.resize(columns, TerminalStyle.eraseStyle(eraseStyle))
                    row.clear(eraseStyle)
                } else {
                    // Evict oldest row and reuse its TerminalRow instance at the bottom
                    val evicted = ring[head] ?: TerminalRow(columns)
                    ring[head] = null
                    head = (head + 1) % capacity
                    val bottomIdx = (head + totalRows - 1) % capacity
                    evicted.resize(columns, TerminalStyle.eraseStyle(eraseStyle))
                    evicted.clear(eraseStyle)
                    ring[bottomIdx] = evicted
                }
            }
            return
        }

        // Scroll within sub-region or without scrollback: rotate row references
        for (y in clampedTop..clampedBottom - shift) {
            val dstIdx = (head + scrollbackCount + y) % capacity
            val srcIdx = (head + scrollbackCount + y + shift) % capacity
            val tmp = ring[dstIdx]
            ring[dstIdx] = ring[srcIdx]
            ring[srcIdx] = tmp
        }
        for (y in (clampedBottom - shift + 1)..clampedBottom) {
            screenRow(y).clear(eraseStyle)
        }
    }

    /**
     * Scrolls rows within `[top..bottom]` (inclusive) downward by `count` lines.
     */
    fun scrollDown(top: Int, bottom: Int, count: Int, eraseStyle: Long = TerminalStyle.DEFAULT) {
        if (count <= 0 || top > bottom) return
        val clampedTop = top.coerceIn(0, rows - 1)
        val clampedBottom = bottom.coerceIn(clampedTop, rows - 1)
        val regionHeight = clampedBottom - clampedTop + 1
        val shift = minOf(count, regionHeight)

        for (y in clampedBottom downTo clampedTop + shift) {
            val dstIdx = (head + scrollbackCount + y) % capacity
            val srcIdx = (head + scrollbackCount + y - shift) % capacity
            val tmp = ring[dstIdx]
            ring[dstIdx] = ring[srcIdx]
            ring[srcIdx] = tmp
        }
        for (y in clampedTop until clampedTop + shift) {
            screenRow(y).clear(eraseStyle)
        }
    }

    fun clearScreen(eraseStyle: Long = TerminalStyle.DEFAULT) {
        for (y in 0 until rows) {
            screenRow(y).clear(eraseStyle)
        }
    }

    fun clearScrollback() {
        for (i in 0 until scrollbackCount) {
            ring[(head + i) % capacity] = null
        }
        head = (head + scrollbackCount) % capacity
        scrollbackCount = 0
    }

    fun clearAll(eraseStyle: Long = TerminalStyle.DEFAULT) {
        clearScrollback()
        clearScreen(eraseStyle)
        graphemePool.clear()
        hyperlinks.clear()
        hyperlinks.add("")
        hyperlinkLookup.clear()
    }

    /**
     * Resizes the terminal buffer to `(newCols, newRows)` and returns the updated
     * screen cursor position `(newCursorRow, newCursorCol)` as a packed Long (`row shl 32 or col`).
     */
    fun resize(
        newCols: Int,
        newRows: Int,
        cursorRow: Int,
        cursorCol: Int,
        reflow: Boolean,
        eraseStyle: Long = TerminalStyle.DEFAULT
    ): Long {
        val targetCols = newCols.coerceAtLeast(1)
        val targetRows = newRows.coerceAtLeast(1)

        if (targetCols == columns && targetRows == rows) {
            return packCursor(cursorRow.coerceIn(0, targetRows - 1), cursorCol.coerceIn(0, targetCols - 1))
        }

        if (!reflow) {
            return resizeWithoutReflow(targetCols, targetRows, cursorRow, cursorCol, eraseStyle)
        }

        return resizeWithReflow(targetCols, targetRows, cursorRow, cursorCol, eraseStyle)
    }

    private fun resizeWithoutReflow(
        newCols: Int,
        newRows: Int,
        cursorRow: Int,
        cursorCol: Int,
        eraseStyle: Long
    ): Long {
        val newCap = maxScrollbackRows + newRows
        val newRing = arrayOfNulls<TerminalRow>(newCap)
        val rowsToKeep = minOf(rows, newRows)
        for (y in 0 until rowsToKeep) {
            val row = screenRow(y)
            row.resize(newCols, eraseStyle)
            newRing[y] = row
        }
        for (y in rowsToKeep until newRows) {
            newRing[y] = TerminalRow(newCols)
        }
        ring = newRing
        capacity = newCap
        head = 0
        scrollbackCount = 0
        columns = newCols
        rows = newRows
        return packCursor(
            cursorRow.coerceIn(0, newRows - 1),
            cursorCol.coerceIn(0, newCols - 1)
        )
    }

    private fun resizeWithReflow(
        newCols: Int,
        newRows: Int,
        cursorRow: Int,
        cursorCol: Int,
        eraseStyle: Long
    ): Long {
        val cursorTranscriptRow = scrollbackCount + cursorRow.coerceIn(0, rows - 1)
        val clampedCursorCol = cursorCol.coerceIn(0, columns - 1)

        // Trim completely empty trailing screen rows below the cursor so resizing taller/shorter stays natural
        var lastUsedTranscriptRow = cursorTranscriptRow
        for (y in totalRows - 1 downTo cursorTranscriptRow + 1) {
            val r = transcriptRow(y)
            if (r != null && (r.softWrapped || r.contentLength() > 0)) {
                lastUsedTranscriptRow = y
                break
            }
        }

        val reflowedRows = ArrayList<TerminalRow>(lastUsedTranscriptRow + 16)
        var newCursorTranscriptRow = 0
        var newCursorCol = 0
        var cursorPlaced = false

        var rowIdx = 0
        while (rowIdx <= lastUsedTranscriptRow) {
            // Collect one logical line (run of softWrapped rows)
            val lineStart = rowIdx
            while (rowIdx < lastUsedTranscriptRow && (transcriptRow(rowIdx)?.softWrapped == true)) {
                rowIdx++
            }
            val lineEnd = rowIdx
            rowIdx++

            if (newCols == columns) {
                for (r in lineStart..lineEnd) {
                    val src = transcriptRow(r) ?: TerminalRow(newCols)
                    if (r == cursorTranscriptRow) {
                        newCursorTranscriptRow = reflowedRows.size
                        newCursorCol = clampedCursorCol.coerceIn(0, newCols - 1)
                        cursorPlaced = true
                    }
                    reflowedRows.add(src)
                }
                continue
            }

            // Re-wrap logical line to newCols
            var currentOut = TerminalRow(newCols)
            var outCol = 0

            // Find trimmed end of this logical line (unless cursor lies further right)
            val lastRowInLogical = transcriptRow(lineEnd)
            val lastRowLimit = if (lineEnd == cursorTranscriptRow) {
                maxOf(lastRowInLogical?.contentLength() ?: 0, clampedCursorCol + 1)
            } else {
                lastRowInLogical?.contentLength() ?: 0
            }

            for (r in lineStart..lineEnd) {
                val src = transcriptRow(r) ?: continue
                val maxC = if (r == lineEnd) minOf(src.columns, lastRowLimit) else src.columns
                var c = 0
                while (c < maxC) {
                    if (r == cursorTranscriptRow && c == clampedCursorCol && !cursorPlaced) {
                        newCursorTranscriptRow = reflowedRows.size
                        newCursorCol = outCol.coerceIn(0, newCols - 1)
                        cursorPlaced = true
                    }

                    val cellChar = src.chars[c]
                    val cellStyle = src.styles[c]
                    val cellLink = src.getHyperlinkId(c)

                    if (TerminalStyle.isWideContinuation(cellStyle)) {
                        c++
                        continue
                    }

                    val isWide = TerminalStyle.isWideChar(cellStyle) && newCols >= 2
                    val width = if (isWide) 2 else 1

                    if (outCol + width > newCols) {
                        currentOut.softWrapped = true
                        reflowedRows.add(currentOut)
                        currentOut = TerminalRow(newCols)
                        outCol = 0
                        if (r == cursorTranscriptRow && c == clampedCursorCol) {
                            newCursorTranscriptRow = reflowedRows.size
                            newCursorCol = 0
                            cursorPlaced = true
                        }
                    }

                    currentOut.setCell(outCol, cellChar, cellStyle, cellLink)
                    if (isWide && outCol + 1 < newCols) {
                        currentOut.setCell(
                            outCol + 1,
                            TerminalRow.SPACE_CODEPOINT,
                            TerminalStyle.stripCellFlags(cellStyle) or TerminalStyle.FLAG_WIDE_CONTINUATION,
                            cellLink
                        )
                    }
                    outCol += width
                    c += if (TerminalStyle.isWideChar(cellStyle)) 2 else 1
                }

                // If cursor was past maxC on the cursor row
                if (r == cursorTranscriptRow && !cursorPlaced) {
                    newCursorTranscriptRow = reflowedRows.size
                    newCursorCol = outCol.coerceIn(0, newCols - 1)
                    cursorPlaced = true
                }
            }

            currentOut.softWrapped = false
            reflowedRows.add(currentOut)
        }

        if (!cursorPlaced) {
            newCursorTranscriptRow = (reflowedRows.size - 1).coerceAtLeast(0)
            newCursorCol = 0
        }

        // Pad up to at least newRows
        while (reflowedRows.size < newRows) {
            reflowedRows.add(TerminalRow(newCols).apply { clear(eraseStyle) })
        }

        // Trim oldest if exceeding maxScrollbackRows + newRows
        val maxTotal = maxScrollbackRows + newRows
        val dropCount = (reflowedRows.size - maxTotal).coerceAtLeast(0)
        val keptStart = dropCount
        val keptCount = reflowedRows.size - keptStart

        val newCap = maxScrollbackRows + newRows
        val newRing = arrayOfNulls<TerminalRow>(newCap)
        for (i in 0 until keptCount) {
            newRing[i] = reflowedRows[keptStart + i]
        }

        ring = newRing
        capacity = newCap
        head = 0
        scrollbackCount = (keptCount - newRows).coerceAtLeast(0)
        columns = newCols
        rows = newRows

        val adjustedCursorRow = (newCursorTranscriptRow - dropCount - scrollbackCount)
            .coerceIn(0, newRows - 1)
        val adjustedCursorCol = newCursorCol.coerceIn(0, newCols - 1)
        return packCursor(adjustedCursorRow, adjustedCursorCol)
    }

    /**
     * Extracts text between two transcript coordinates `(startRow, startCol)` and `(endRow, endCol)`
     * inclusive, joining softly wrapped lines without inserting artificial newlines.
     */
    fun extractText(
        startRow: Int,
        startCol: Int,
        endRow: Int,
        endCol: Int
    ): String {
        if (totalRows == 0) return ""
        val r1 = startRow.coerceIn(0, totalRows - 1)
        val r2 = endRow.coerceIn(0, totalRows - 1)
        val (sRow, sCol, eRow, eCol) = if (r1 < r2 || (r1 == r2 && startCol <= endCol)) {
            Quad(r1, startCol.coerceIn(0, columns - 1), r2, endCol.coerceIn(0, columns - 1))
        } else {
            Quad(r2, endCol.coerceIn(0, columns - 1), r1, startCol.coerceIn(0, columns - 1))
        }

        val sb = StringBuilder()
        for (r in sRow..eRow) {
            val row = transcriptRow(r) ?: continue
            val fromCol = if (r == sRow) sCol else 0
            val rawToCol = if (r == eRow) eCol else columns - 1

            // Trim trailing spaces if copying up to the end of an unwrapped line
            val toCol = if (!row.softWrapped && rawToCol >= columns - 1) {
                minOf(rawToCol, maxOf(fromCol - 1, row.contentLength() - 1))
            } else {
                rawToCol
            }

            for (c in fromCol..toCol) {
                if (c !in 0 until row.columns) break
                if (TerminalStyle.isWideContinuation(row.styles[c])) continue
                graphemePool.appendCellTo(row.chars[c], sb)
            }

            if (r < eRow && !row.softWrapped) {
                sb.append('\n')
            }
        }
        return sb.toString()
    }

    /**
     * Detects an OSC 8 hyperlink or an HTTP(S)/file URL at `(transcriptRow, col)`.
     */
    fun detectUrlAt(transcriptRow: Int, col: Int): String? {
        val row = transcriptRow(transcriptRow) ?: return null
        if (col in 0 until row.columns) {
            val linkId = row.getHyperlinkId(col)
            if (linkId != 0) {
                return getHyperlinkUri(linkId)
            }
        }

        // Gather the full logical wrapped line containing transcriptRow
        var lineStart = transcriptRow
        while (lineStart > 0 && (transcriptRow(lineStart - 1)?.softWrapped == true)) {
            lineStart--
        }
        var lineEnd = transcriptRow
        while (lineEnd < totalRows - 1 && (transcriptRow(lineEnd)?.softWrapped == true)) {
            lineEnd++
        }

        val lineBuilder = StringBuilder()
        var targetCharOffset = 0
        var offsetComputed = false

        for (r in lineStart..lineEnd) {
            val tr = transcriptRow(r) ?: continue
            val limit = if (r == lineEnd) tr.contentLength() else tr.columns
            for (c in 0 until limit) {
                if (r == transcriptRow && c == col) {
                    targetCharOffset = lineBuilder.length
                    offsetComputed = true
                }
                if (TerminalStyle.isWideContinuation(tr.styles[c])) continue
                graphemePool.appendCellTo(tr.chars[c], lineBuilder)
            }
        }
        if (!offsetComputed) return null

        val lineStr = lineBuilder.toString()
        for (match in URL_REGEX.findAll(lineStr)) {
            if (targetCharOffset in match.range) {
                return match.value.trimEnd('.', ',', ';', ':', ')', ']', '>', '"', '\'')
            }
        }
        return null
    }

    private data class Quad(val a: Int, val b: Int, val c: Int, val d: Int)

    companion object {
        private val URL_REGEX = Regex("""https?://[^\s<>"'`]+|file://[^\s<>"'`]+""")

        fun packCursor(row: Int, col: Int): Long =
            (row.toLong() shl 32) or (col.toLong() and 0xFFFFFFFFL)

        fun unpackRow(packed: Long): Int = (packed shr 32).toInt()
        fun unpackCol(packed: Long): Int = packed.toInt()
    }
}
