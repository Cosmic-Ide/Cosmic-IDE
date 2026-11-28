package org.cosmicide.core.editor.folding

import androidx.compose.runtime.Immutable

/**
 * Represents a collapsible region of code between [startLine] and [endLine] inclusive.
 *
 * When collapsed, [startLine] remains visible (optionally displaying [placeholder]),
 * and lines from `startLine + 1` to `endLine` are hidden from the visual viewport.
 */
@Immutable
data class FoldRegion(
    val startLine: Int,
    val endLine: Int,
    val placeholder: String = "...",
    val isCollapsed: Boolean = false
) : Comparable<FoldRegion> {

    init {
        require(startLine >= 0) { "startLine must be >= 0, was $startLine" }
        require(endLine > startLine) { "endLine ($endLine) must be strictly greater than startLine ($startLine)" }
    }

    val hiddenLineCount: Int
        get() = if (isCollapsed) endLine - startLine else 0

    fun containsLine(physicalLine: Int): Boolean {
        return physicalLine in startLine..endLine
    }

    fun hidesLine(physicalLine: Int): Boolean {
        return isCollapsed && physicalLine in (startLine + 1)..endLine
    }

    override fun compareTo(other: FoldRegion): Int {
        val startDiff = startLine.compareTo(other.startLine)
        return if (startDiff != 0) startDiff else other.endLine.compareTo(endLine) // outer before inner
    }
}
