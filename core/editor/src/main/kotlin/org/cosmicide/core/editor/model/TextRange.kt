package org.cosmicide.core.editor.model

import androidx.compose.runtime.Immutable

/**
 * Represents a range between two text positions.
 * Note: [start] can be after [end] if selection was dragged backwards.
 * Use [normalized] to guarantee [start] <= [end].
 */
@Immutable
data class TextRange(
    val start: TextPosition,
    val end: TextPosition
) {
    constructor(line: Int, column: Int) : this(TextPosition(line, column), TextPosition(line, column))

    val isCollapsed: Boolean
        get() = start == end

    val isReversed: Boolean
        get() = start > end

    val normalized: TextRange
        get() = if (start <= end) this else TextRange(end, start)

    fun contains(pos: TextPosition): Boolean {
        val norm = normalized
        return pos >= norm.start && pos <= norm.end
    }

    fun intersects(other: TextRange): Boolean {
        val a = this.normalized
        val b = other.normalized
        return a.start <= b.end && b.start <= a.end
    }

    companion object {
        val Zero = TextRange(TextPosition.Zero, TextPosition.Zero)
    }
}
