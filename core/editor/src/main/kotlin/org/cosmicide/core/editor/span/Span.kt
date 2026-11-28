package org.cosmicide.core.editor.span

import androidx.compose.runtime.Immutable

@Immutable
data class Span(
    val startColumn: Int,
    val endColumn: Int,
    val style: SpanStyle,
    val priority: Int = 0
) : Comparable<Span> {

    init {
        require(startColumn >= 0) { "startColumn must be >= 0, was $startColumn" }
        require(endColumn >= startColumn) { "endColumn ($endColumn) must be >= startColumn ($startColumn)" }
    }

    override fun compareTo(other: Span): Int {
        val startDiff = startColumn.compareTo(other.startColumn)
        if (startDiff != 0) return startDiff
        // Higher priority rendered on top
        return priority.compareTo(other.priority)
    }
}
