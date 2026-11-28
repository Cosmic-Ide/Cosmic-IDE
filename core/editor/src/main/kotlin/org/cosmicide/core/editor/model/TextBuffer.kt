package org.cosmicide.core.editor.model

import java.util.Collections

/**
 * High-performance, line-indexed mutable text buffer designed for code editing.
 *
 * Backed by an array of line buffers with cumulative line start offsets for
 * O(1) line queries and O(log N) offset-to-position mapping.
 */
class TextBuffer(initialText: CharSequence = "") {

    private val lines = ArrayList<StringBuilder>()
    private val lineStarts = ArrayList<Int>()

    private val listeners = mutableListOf<TextBufferListener>()

    init {
        setTextInternal(initialText)
    }

    val lineCount: Int
        get() = lines.size

    val charCount: Int
        get() = if (lines.isEmpty()) 0 else lineStarts.last() + lines.last().length

    fun addListener(listener: TextBufferListener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener)
        }
    }

    fun removeListener(listener: TextBufferListener) {
        listeners.remove(listener)
    }

    fun getLine(line: Int): String {
        checkLineIndex(line)
        return lines[line].toString()
    }

    fun getLineCharSequence(line: Int): CharSequence {
        checkLineIndex(line)
        return lines[line]
    }

    fun getLineLength(line: Int): Int {
        checkLineIndex(line)
        return lines[line].length
    }

    fun getText(): String {
        val totalChars = charCount
        val sb = java.lang.StringBuilder(totalChars)
        for (i in 0 until lines.size) {
            sb.append(lines[i])
            if (i < lines.size - 1) {
                sb.append('\n')
            }
        }
        return sb.toString()
    }

    fun getText(range: TextRange): String {
        val norm = range.normalized
        val start = clampPosition(norm.start)
        val end = clampPosition(norm.end)

        if (start == end) return ""

        if (start.line == end.line) {
            val lineSb = lines[start.line]
            val sCol = start.column.coerceIn(0, lineSb.length)
            val eCol = end.column.coerceIn(sCol, lineSb.length)
            return lineSb.substring(sCol, eCol)
        }

        val sb = java.lang.StringBuilder()
        // First line
        val firstLine = lines[start.line]
        val sCol = start.column.coerceIn(0, firstLine.length)
        sb.append(firstLine.substring(sCol))
        sb.append('\n')

        // Middle lines
        for (line in (start.line + 1) until end.line) {
            sb.append(lines[line])
            sb.append('\n')
        }

        // Last line
        val lastLine = lines[end.line]
        val eCol = end.column.coerceIn(0, lastLine.length)
        sb.append(lastLine.substring(0, eCol))

        return sb.toString()
    }

    /**
     * Replaces the entire buffer content with [newText].
     */
    fun setText(newText: CharSequence) {
        val oldText = getText()
        val oldRange = TextRange(TextPosition.Zero, TextPosition(lines.lastIndex.coerceAtLeast(0), lines.lastOrNull()?.length ?: 0))
        setTextInternal(newText)
        val newRange = TextRange(TextPosition.Zero, TextPosition(lines.lastIndex.coerceAtLeast(0), lines.lastOrNull()?.length ?: 0))
        notifyChange(oldRange, newRange, oldText, newText.toString())
    }

    private fun setTextInternal(text: CharSequence) {
        lines.clear()
        lineStarts.clear()

        var currentOffset = 0
        var lineStart = 0
        val len = text.length

        for (i in 0 until len) {
            if (text[i] == '\n') {
                val lineStr = text.subSequence(lineStart, i).toString()
                lines.add(StringBuilder(lineStr))
                lineStarts.add(currentOffset)
                currentOffset += lineStr.length + 1
                lineStart = i + 1
            }
        }
        // Final line
        val lastLineStr = if (lineStart <= len) text.subSequence(lineStart, len).toString() else ""
        lines.add(StringBuilder(lastLineStr))
        lineStarts.add(currentOffset)
    }

    /**
     * Inserts [text] at [position]. Returns the new cursor [TextPosition] after the inserted text.
     */
    fun insert(position: TextPosition, text: CharSequence): TextPosition {
        return replace(TextRange(position, position), text)
    }

    /**
     * Deletes text in [range]. Returns the cursor [TextPosition] at the deletion site.
     */
    fun delete(range: TextRange): TextPosition {
        return replace(range, "")
    }

    /**
     * Replaces text in [range] with [text]. Returns the cursor [TextPosition] immediately
     * after the inserted text.
     */
    fun replace(range: TextRange, text: CharSequence): TextPosition {
        val norm = range.normalized
        val start = clampPosition(norm.start)
        val end = clampPosition(norm.end)

        val oldText = getText(norm)
        val normalizedInsert = text.toString().replace("\r\n", "\n").replace('\r', '\n')
        val insertedLines = normalizedInsert.split('\n')

        // Suffix of the end line that survives
        val endLineBuffer = lines[end.line]
        val survivingSuffix = endLineBuffer.substring(end.column.coerceIn(0, endLineBuffer.length))

        // Prefix of start line that survives
        val startLineBuffer = lines[start.line]
        val survivingPrefix = startLineBuffer.substring(0, start.column.coerceIn(0, startLineBuffer.length))

        if (insertedLines.size == 1) {
            // Single-line insertion
            startLineBuffer.setLength(0)
            startLineBuffer.append(survivingPrefix)
            startLineBuffer.append(insertedLines[0])
            startLineBuffer.append(survivingSuffix)

            // Remove intermediate lines if replacing a multiline range
            if (end.line > start.line) {
                for (i in end.line downTo (start.line + 1)) {
                    lines.removeAt(i)
                }
            }
        } else {
            // Multi-line insertion
            // 1. First line becomes survivingPrefix + insertedLines[0]
            startLineBuffer.setLength(0)
            startLineBuffer.append(survivingPrefix)
            startLineBuffer.append(insertedLines[0])

            // 2. Remove intermediate lines if any
            if (end.line > start.line) {
                for (i in end.line downTo (start.line + 1)) {
                    lines.removeAt(i)
                }
            }

            // 3. Insert intermediate lines
            for (i in 1 until insertedLines.lastIndex) {
                lines.add(start.line + i, StringBuilder(insertedLines[i]))
            }

            // 4. Insert last line which has insertedLines.last() + survivingSuffix
            val lastInsertedLine = StringBuilder(insertedLines.last()).append(survivingSuffix)
            lines.add(start.line + insertedLines.lastIndex, lastInsertedLine)
        }

        recalculateLineStarts(start.line)

        val endCol = if (insertedLines.size == 1) {
            start.column + insertedLines[0].length
        } else {
            insertedLines.last().length
        }
        val endLine = start.line + insertedLines.lastIndex
        val newEndPos = TextPosition(endLine, endCol)

        notifyChange(norm, TextRange(start, newEndPos), oldText, normalizedInsert)
        return newEndPos
    }

    private fun recalculateLineStarts(fromLine: Int) {
        val startIdx = fromLine.coerceAtLeast(0)
        lineStarts.subList(startIdx, lineStarts.size).clear()

        var currentOffset = if (startIdx == 0) 0 else lineStarts[startIdx - 1] + lines[startIdx - 1].length + 1
        for (i in startIdx until lines.size) {
            lineStarts.add(currentOffset)
            currentOffset += lines[i].length + 1
        }
    }

    fun offsetToPosition(charOffset: Int): TextPosition {
        if (lines.isEmpty()) return TextPosition.Zero
        val clampedOffset = charOffset.coerceIn(0, charCount)

        var idx = Collections.binarySearch(lineStarts, clampedOffset)
        if (idx < 0) {
            idx = -(idx + 1) - 1
        }
        val line = idx.coerceIn(0, lines.lastIndex)
        val lineStart = lineStarts[line]
        val column = (clampedOffset - lineStart).coerceIn(0, lines[line].length)
        return TextPosition(line, column)
    }

    fun positionToOffset(pos: TextPosition): Int {
        val line = pos.line.coerceIn(0, lines.lastIndex.coerceAtLeast(0))
        if (lines.isEmpty()) return 0
        val lineStart = lineStarts[line]
        val col = pos.column.coerceIn(0, lines[line].length)
        return lineStart + col
    }

    fun clampPosition(pos: TextPosition): TextPosition {
        if (lines.isEmpty()) return TextPosition.Zero
        val line = pos.line.coerceIn(0, lines.lastIndex)
        val col = pos.column.coerceIn(0, lines[line].length)
        return TextPosition(line, col)
    }

    private fun checkLineIndex(line: Int) {
        if (line !in 0 until lines.size) {
            throw IndexOutOfBoundsException("Line index out of bounds: $line (lineCount: ${lines.size})")
        }
    }

    private fun notifyChange(
        oldRange: TextRange,
        newRange: TextRange,
        oldText: String,
        newText: String
    ) {
        val event = TextChangeEvent(oldRange, newRange, oldText, newText)
        for (listener in listeners) {
            listener.onContentChanged(event)
        }
    }
}

data class TextChangeEvent(
    val oldRange: TextRange,
    val newRange: TextRange,
    val oldText: String,
    val newText: String
) {
    val lineDelta: Int
        get() = (newRange.end.line - newRange.start.line) - (oldRange.end.line - oldRange.start.line)
}

fun interface TextBufferListener {
    fun onContentChanged(event: TextChangeEvent)
}
