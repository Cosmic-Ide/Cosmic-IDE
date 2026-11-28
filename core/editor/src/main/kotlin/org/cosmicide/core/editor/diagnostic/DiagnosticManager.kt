/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.diagnostic

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import org.cosmicide.core.editor.model.TextBufferListener
import org.cosmicide.core.editor.model.TextChangeEvent
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.core.editor.span.SpanStyle
import org.cosmicide.core.editor.span.SquiggleStyle
import org.cosmicide.core.editor.state.EditorState

/**
 * Manages diagnostics for an [EditorState], associating squiggles with text in the buffer,
 * tracking edits (retaining squiggles on backspace/edits), and reconciling new compiler analysis
 * by reusing unchanged diagnostics, updating ones with parts in common, and removing resolved ones.
 */
class DiagnosticManager(private val state: EditorState) : TextBufferListener {

    companion object {
        const val SQUIGGLE_PRIORITY = 100
    }

    var diagnostics by mutableStateOf<List<DiagnosticItem>>(emptyList())
        private set

    var activeDiagnostic by mutableStateOf<DiagnosticItem?>(null)
        private set

    init {
        state.buffer.addListener(this)
    }

    /**
     * Reconciles new incoming diagnostics with existing tracked diagnostics:
     * - Reuses unchanged diagnostics.
     * - Redraws/updates those with parts in common (same code/message, overlapping range, or overlapping text).
     * - Removes those that no longer exist in the new analysis.
     */
    fun updateDiagnostics(newDiagnostics: List<DiagnosticItem>) {
        val existing = diagnostics
        val reconciled = mutableListOf<DiagnosticItem>()
        val unmatchedExisting = existing.toMutableList()

        for (incoming in newDiagnostics) {
            val incomingText = if (incoming.associatedText.isNotEmpty()) {
                incoming.associatedText
            } else if (isValidRange(incoming.range)) {
                state.buffer.getText(incoming.range)
            } else ""

            val incomingItem = if (incoming.associatedText.isEmpty()) {
                incoming.copy(associatedText = incomingText)
            } else incoming

            // 1. Exact match (range + severity + message) -> REUSE
            val exactMatchIdx = unmatchedExisting.indexOfFirst {
                it.range == incomingItem.range &&
                it.severity == incomingItem.severity &&
                it.message == incomingItem.message
            }

            if (exactMatchIdx >= 0) {
                val reused = unmatchedExisting.removeAt(exactMatchIdx)
                val actions = if (incomingItem.actions.isNotEmpty()) incomingItem.actions else reused.actions
                reconciled.add(reused.copy(actions = actions))
                continue
            }

            // 2. Common match (same code/message or overlapping range/parts in common) -> REDRAW / UPDATE
            val commonMatchIdx = unmatchedExisting.indexOfFirst { ex ->
                ex.severity == incomingItem.severity && (
                    ex.message == incomingItem.message ||
                    (ex.code != null && ex.code == incomingItem.code) ||
                    (ex.range.start.line == incomingItem.range.start.line && hasOverlap(ex.range, incomingItem.range)) ||
                    (ex.associatedText.isNotEmpty() && incomingText.isNotEmpty() &&
                     (ex.associatedText.contains(incomingText) || incomingText.contains(ex.associatedText)))
                )
            }

            if (commonMatchIdx >= 0) {
                val matched = unmatchedExisting.removeAt(commonMatchIdx)
                val actions = if (incomingItem.actions.isNotEmpty()) incomingItem.actions else matched.actions
                reconciled.add(incomingItem.copy(id = matched.id, actions = actions))
                continue
            }

            // 3. New diagnostic
            reconciled.add(incomingItem)
        }

        // Diagnostics remaining in unmatchedExisting were removed/resolved by the compiler
        diagnostics = reconciled
        syncSquiggles(reconciled)
        updateActiveDiagnostic(state.cursorPosition)
    }

    fun clearDiagnostics() {
        diagnostics = emptyList()
        state.spanManager.clearSpansWithPriority(SQUIGGLE_PRIORITY)
        activeDiagnostic = null
    }

    fun onCursorPositionChanged(position: TextPosition) {
        updateActiveDiagnostic(position)
    }

    private fun updateActiveDiagnostic(position: TextPosition) {
        activeDiagnostic = findDiagnosticAt(position.line, position.column)
    }

    fun findDiagnosticAt(line: Int, column: Int): DiagnosticItem? {
        return diagnostics.firstOrNull { diag ->
            val r = diag.range
            when {
                line < r.start.line || line > r.end.line -> false
                line == r.start.line && line == r.end.line -> {
                    if (r.start.column == r.end.column) {
                        column == r.start.column || column == (r.start.column - 1).coerceAtLeast(0)
                    } else {
                        column in r.start.column..r.end.column
                    }
                }
                line == r.start.line -> column >= r.start.column
                line == r.end.line -> column <= r.end.column
                else -> true
            }
        }
    }

    /**
     * Dynamically shifts and retains diagnostics and squiggles as text is typed or backspaced.
     */
    override fun onContentChanged(event: TextChangeEvent) {
        if (diagnostics.isEmpty()) return

        val oldStart = event.oldRange.start
        val oldEnd = event.oldRange.end
        val lineDelta = event.lineDelta

        var changed = false
        val updatedList = mutableListOf<DiagnosticItem>()

        for (diag in diagnostics) {
            val r = diag.range
            val rStart = r.start
            val rEnd = r.end

            // 1. Diagnostic is completely before the edit
            if (rEnd.line < oldStart.line || (rEnd.line == oldStart.line && rEnd.column <= oldStart.column)) {
                updatedList.add(diag)
                continue
            }

            // 2. Diagnostic is completely after the edit (on later lines)
            if (rStart.line > oldEnd.line) {
                val shiftedStart = TextPosition(rStart.line + lineDelta, rStart.column)
                val shiftedEnd = TextPosition(rEnd.line + lineDelta, rEnd.column)
                updatedList.add(diag.copy(range = TextRange(shiftedStart, shiftedEnd)))
                changed = true
                continue
            }

            // 3. Single-line edit on the same line as single-line diagnostic
            if (rStart.line == rEnd.line && oldStart.line == oldEnd.line && oldEnd.line == rStart.line && lineDelta == 0) {
                val editStartCol = oldStart.column
                val editEndCol = oldEnd.column
                val charDelta = event.newText.length - (editEndCol - editStartCol)

                when {
                    // Edit strictly after diagnostic
                    editStartCol >= rEnd.column -> {
                        updatedList.add(diag)
                    }
                    // Edit strictly before diagnostic: shift columns
                    editEndCol <= rStart.column -> {
                        val shifted = TextRange(
                            TextPosition(rStart.line, (rStart.column + charDelta).coerceAtLeast(0)),
                            TextPosition(rEnd.line, (rEnd.column + charDelta).coerceAtLeast(0))
                        )
                        updatedList.add(diag.copy(range = shifted))
                        changed = true
                    }
                    // Edit overlaps diagnostic (e.g. backspacing over characters of the error)
                    else -> {
                        val newDiagStartCol = when {
                            editStartCol <= rStart.column -> {
                                editStartCol + event.newText.length
                            }
                            else -> rStart.column
                        }

                        val newDiagEndCol = when {
                            editEndCol >= rEnd.column -> {
                                (rEnd.column + charDelta).coerceAtLeast(newDiagStartCol)
                            }
                            else -> {
                                (rEnd.column + charDelta).coerceAtLeast(newDiagStartCol)
                            }
                        }

                        if (newDiagEndCol > newDiagStartCol) {
                            val newRange = TextRange(
                                TextPosition(rStart.line, newDiagStartCol),
                                TextPosition(rEnd.line, newDiagEndCol)
                            )
                            val remainingText = if (isValidRange(newRange)) state.buffer.getText(newRange) else ""
                            updatedList.add(diag.copy(range = newRange, associatedText = remainingText))
                            changed = true
                        } else {
                            // Entire diagnostic was backspaced away
                            changed = true
                        }
                    }
                }
                continue
            }

            // 4. Multi-line edit overlap
            if (oldStart.line <= rStart.line && oldEnd.line >= rEnd.line) {
                // Completely replaced or deleted
                changed = true
                continue
            }

            val newStartLine = if (rStart.line > oldEnd.line) rStart.line + lineDelta else rStart.line
            val newEndLine = if (rEnd.line > oldEnd.line) rEnd.line + lineDelta else rEnd.line
            if (newEndLine >= newStartLine) {
                val newRange = TextRange(
                    TextPosition(newStartLine, rStart.column),
                    TextPosition(newEndLine, rEnd.column)
                )
                updatedList.add(diag.copy(range = newRange))
                changed = true
            } else {
                changed = true
            }
        }

        if (changed) {
            diagnostics = updatedList
            syncSquiggles(updatedList)
            updateActiveDiagnostic(state.cursorPosition)
        }
    }

    private fun syncSquiggles(items: List<DiagnosticItem>) {
        state.spanManager.clearSpansWithPriority(SQUIGGLE_PRIORITY)
        for (item in items) {
            val style = when (item.severity) {
                DiagnosticSeverity.Error -> SpanStyle(
                    squiggleColor = Color(0xFFF38BA8),
                    squiggleStyle = SquiggleStyle.Wave
                )
                DiagnosticSeverity.Warning -> SpanStyle(
                    squiggleColor = Color(0xFFFAB387),
                    squiggleStyle = SquiggleStyle.Wave
                )
                DiagnosticSeverity.Information -> SpanStyle(
                    squiggleColor = Color(0xFF89B4FA),
                    squiggleStyle = SquiggleStyle.Solid
                )
                DiagnosticSeverity.Hint -> SpanStyle(
                    squiggleColor = Color(0xFF9399B2),
                    squiggleStyle = SquiggleStyle.Dotted
                )
            }
            val displayRange = sanitizeRange(item.range)
            if (displayRange != null && (displayRange.start != displayRange.end)) {
                state.spanManager.addRangeSpan(displayRange, style, priority = SQUIGGLE_PRIORITY)
            }
        }
    }

    private fun sanitizeRange(range: TextRange): TextRange? {
        val norm = range.normalized
        val lineCount = state.buffer.lineCount
        if (lineCount == 0) return null
        if (norm.start.line !in 0 until lineCount || norm.end.line !in 0 until lineCount) return null
        val startLineLen = state.buffer.getLineLength(norm.start.line)
        val endLineLen = state.buffer.getLineLength(norm.end.line)

        var startCol = norm.start.column.coerceIn(0, startLineLen)
        var endCol = norm.end.column.coerceIn(0, endLineLen)

        // If 0-width on the same line, expand by 1 character so the squiggle is visible
        if (norm.start.line == norm.end.line && startCol == endCol) {
            if (endCol < endLineLen) {
                endCol += 1
            } else if (startCol > 0) {
                startCol -= 1
            }
        }

        return TextRange(
            TextPosition(norm.start.line, startCol),
            TextPosition(norm.end.line, endCol)
        )
    }

    private fun isValidRange(range: TextRange): Boolean {
        val norm = range.normalized
        val lineCount = state.buffer.lineCount
        if (norm.start.line !in 0 until lineCount || norm.end.line !in 0 until lineCount) return false
        val startLineLen = state.buffer.getLineLength(norm.start.line)
        val endLineLen = state.buffer.getLineLength(norm.end.line)
        return norm.start.column <= startLineLen && norm.end.column <= endLineLen
    }

    private fun hasOverlap(r1: TextRange, r2: TextRange): Boolean {
        val norm1 = r1.normalized
        val norm2 = r2.normalized
        if (norm1.start.line != norm2.start.line) return false
        if (norm1.start.column == norm1.end.column || norm2.start.column == norm2.end.column) {
            return norm1.start.column in norm2.start.column..norm2.end.column ||
                   norm2.start.column in norm1.start.column..norm1.end.column
        }
        return norm1.start.column < norm2.end.column && norm1.end.column > norm2.start.column
    }
}
