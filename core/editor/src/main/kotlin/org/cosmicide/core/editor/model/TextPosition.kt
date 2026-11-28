package org.cosmicide.core.editor.model

import androidx.compose.runtime.Immutable

/**
 * Represents a 0-based position in a text document.
 *
 * @param line 0-based physical line index.
 * @param column 0-based character/column offset within the line.
 */
@Immutable
data class TextPosition(
    val line: Int,
    val column: Int
) : Comparable<TextPosition> {

    init {
        require(line >= 0) { "line must be >= 0, was $line" }
        require(column >= 0) { "column must be >= 0, was $column" }
    }

    override fun compareTo(other: TextPosition): Int {
        val lineDiff = line.compareTo(other.line)
        return if (lineDiff != 0) lineDiff else column.compareTo(other.column)
    }

    companion object {
        val Zero = TextPosition(0, 0)
    }
}
