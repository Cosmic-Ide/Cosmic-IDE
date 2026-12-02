/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.model

/**
 * Pure bracket pair matching and auto-closing helper for [TextBuffer].
 */
object BracketMatcher {

    private val OPEN_TO_CLOSE = mapOf(
        '(' to ')',
        '[' to ']',
        '{' to '}'
    )

    private val CLOSE_TO_OPEN = mapOf(
        ')' to '(',
        ']' to '[',
        '}' to '{'
    )

    private val AUTO_CLOSE_PAIRS = mapOf(
        '(' to ')',
        '[' to ']',
        '{' to '}',
        '"' to '"',
        '\'' to '\'',
        '`' to '`'
    )

    private const val MAX_SCAN_LINES = 500

    /**
     * Returns the closing partner for [openChar] if auto-close applies, or null.
     */
    fun closingCharFor(openChar: Char): Char? = AUTO_CLOSE_PAIRS[openChar]

    /**
     * Returns true when [ch] is a closing delimiter that can be skipped (overtyped)
     * if the same character is already immediately ahead of the cursor.
     */
    fun isOvertypeClosingChar(ch: Char): Boolean {
        return ch == ')' || ch == ']' || ch == '}' || ch == '"' || ch == '\'' || ch == '`'
    }

    /**
     * Returns true when [left] and [right] form an empty auto-closed pair
     * (so Backspace can delete both characters at once).
     */
    fun isEmptyPair(left: Char, right: Char): Boolean = AUTO_CLOSE_PAIRS[left] == right

    /**
     * Finds the matching bracket pair adjacent to [cursor] (checking character immediately
     * before cursor first, then character at cursor).
     * Returns a pair of (sourceBracketPos, matchingBracketPos), or null if none found.
     */
    fun findMatchingPair(buffer: TextBuffer, cursor: TextPosition): Pair<TextPosition, TextPosition>? {
        if (buffer.lineCount == 0) return null
        val line = cursor.line.coerceIn(0, buffer.lineCount - 1)
        val lineText = buffer.getLine(line)
        val col = cursor.column.coerceIn(0, lineText.length)

        val candidates = buildList {
            if (col > 0) add(col - 1)
            if (col < lineText.length) add(col)
        }

        for (candidateCol in candidates) {
            val ch = lineText[candidateCol]
            val targetClose = OPEN_TO_CLOSE[ch]
            if (targetClose != null) {
                val match = scanForward(buffer, line, candidateCol, ch, targetClose)
                if (match != null) {
                    return TextPosition(line, candidateCol) to match
                }
            }
            val targetOpen = CLOSE_TO_OPEN[ch]
            if (targetOpen != null) {
                val match = scanBackward(buffer, line, candidateCol, ch, targetOpen)
                if (match != null) {
                    return TextPosition(line, candidateCol) to match
                }
            }
        }
        return null
    }

    private fun scanForward(
        buffer: TextBuffer,
        startLine: Int,
        startCol: Int,
        openChar: Char,
        closeChar: Char
    ): TextPosition? {
        var depth = 0
        val maxLine = (startLine + MAX_SCAN_LINES).coerceAtMost(buffer.lineCount - 1)
        for (line in startLine..maxLine) {
            val text = buffer.getLine(line)
            val beginCol = if (line == startLine) startCol else 0
            for (c in beginCol until text.length) {
                when (text[c]) {
                    openChar -> depth++
                    closeChar -> {
                        depth--
                        if (depth == 0) return TextPosition(line, c)
                    }
                }
            }
        }
        return null
    }

    private fun scanBackward(
        buffer: TextBuffer,
        startLine: Int,
        startCol: Int,
        closeChar: Char,
        openChar: Char
    ): TextPosition? {
        var depth = 0
        val minLine = (startLine - MAX_SCAN_LINES).coerceAtLeast(0)
        for (line in startLine downTo minLine) {
            val text = buffer.getLine(line)
            val endCol = if (line == startLine) startCol else text.length - 1
            for (c in endCol downTo 0) {
                when (text[c]) {
                    closeChar -> depth++
                    openChar -> {
                        depth--
                        if (depth == 0) return TextPosition(line, c)
                    }
                }
            }
        }
        return null
    }
}
