/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.completion

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.cosmicide.core.editor.model.TextChangeEvent
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.core.editor.state.EditorState

/**
 * A 0-based character range within a snippet session.
 *
 * @property index Tabstop index (1, 2, ... for argument/placeholder stops; 0 for final exit).
 * @property startOffset Absolute 0-based start offset in the editor buffer.
 * @property endOffset Absolute 0-based end offset in the editor buffer.
 */
data class SnippetTabstop(
    val index: Int,
    var startOffset: Int,
    var endOffset: Int
)

/**
 * Manages interactive snippet placeholder sessions in [EditorState]:
 * selects the first placeholder on insertion, tracks buffer edits to keep
 * remaining tabstop offsets accurate, and advances through placeholders (or
 * jumps to the final exit offset after the closing bracket) on Enter/Tab.
 */
class SnippetSessionManager(private val state: EditorState) {

    var isActive by mutableStateOf(false)
        private set

    private var tabstops: MutableList<SnippetTabstop> = mutableListOf()
    private var currentStepIndex: Int = 0
    private var exitOffset: Int = 0
    private var sessionStartOffset: Int = 0
    private var sessionEndOffset: Int = 0
    private var isInternalUpdate: Boolean = false

    /**
     * Starts a snippet session for text already inserted into [state.buffer].
     *
     * @param baseOffset Absolute buffer offset where the snippet begins.
     * @param snippetLength Length of the inserted snippet text.
     * @param relativeTabstops Tabstops with offsets relative to [baseOffset], ordered by tabstop index (excluding $0).
     * @param relativeExitOffset Final cursor offset relative to [baseOffset] (e.g. $0 or after closing bracket).
     */
    fun startSession(
        baseOffset: Int,
        snippetLength: Int,
        relativeTabstops: List<SnippetTabstop>,
        relativeExitOffset: Int
    ) {
        if (relativeTabstops.isEmpty()) {
            cancel()
            return
        }
        sessionStartOffset = baseOffset
        sessionEndOffset = baseOffset + snippetLength
        exitOffset = baseOffset + relativeExitOffset
        tabstops = relativeTabstops.map {
            SnippetTabstop(
                index = it.index,
                startOffset = baseOffset + it.startOffset,
                endOffset = baseOffset + it.endOffset
            )
        }.toMutableList()
        currentStepIndex = 0
        isActive = true
        applyCurrentTabstopSelection()
    }

    /**
     * Advances to the next tabstop, or moves the cursor to [exitOffset] and ends
     * the session once all tabstops are completed.
     *
     * @return true if an active session handled the advance; false otherwise.
     */
    fun nextTabstop(): Boolean {
        if (!isActive) return false
        currentStepIndex++
        if (currentStepIndex < tabstops.size) {
            applyCurrentTabstopSelection()
        } else {
            val targetPos = state.buffer.offsetToPosition(
                exitOffset.coerceIn(0, state.buffer.charCount)
            )
            cancel()
            state.setCursor(targetPos)
        }
        return true
    }

    fun cancel() {
        isActive = false
        tabstops.clear()
        currentStepIndex = 0
    }

    internal fun onBufferChanged(event: TextChangeEvent) {
        if (!isActive || isInternalUpdate) return

        val editStart = state.buffer.positionToOffset(event.newRange.start)
        val oldLen = event.oldText.length
        val newLen = event.newText.length
        val oldEditEnd = editStart + oldLen
        val delta = newLen - oldLen

        if (editStart < sessionStartOffset || oldEditEnd > sessionEndOffset) {
            cancel()
            return
        }

        sessionEndOffset = (sessionEndOffset + delta).coerceAtLeast(sessionStartOffset)

        if (exitOffset >= oldEditEnd) {
            exitOffset += delta
        } else if (exitOffset > editStart) {
            exitOffset = editStart + newLen
        }

        val activeStop = tabstops.getOrNull(currentStepIndex)
        for (stop in tabstops) {
            if (stop === activeStop && editStart >= stop.startOffset && oldEditEnd <= stop.endOffset) {
                stop.endOffset = (stop.endOffset + delta).coerceAtLeast(stop.startOffset)
            } else if (oldEditEnd <= stop.startOffset) {
                stop.startOffset += delta
                stop.endOffset += delta
            } else if (editStart >= stop.startOffset && oldEditEnd <= stop.endOffset) {
                stop.endOffset = (stop.endOffset + delta).coerceAtLeast(stop.startOffset)
            } else if (editStart < stop.endOffset && oldEditEnd > stop.startOffset) {
                stop.endOffset = (stop.endOffset + delta).coerceAtLeast(stop.startOffset)
            }
        }
    }

    internal fun onCursorChanged(pos: TextPosition) {
        if (!isActive || isInternalUpdate) return
        val activeStop = tabstops.getOrNull(currentStepIndex) ?: run {
            cancel()
            return
        }
        val offset = state.buffer.positionToOffset(pos)
        if (offset < activeStop.startOffset || offset > activeStop.endOffset) {
            cancel()
        }
    }

    private fun applyCurrentTabstopSelection() {
        val stop = tabstops.getOrNull(currentStepIndex) ?: run {
            cancel()
            return
        }
        val maxLen = state.buffer.charCount
        val startPos = state.buffer.offsetToPosition(stop.startOffset.coerceIn(0, maxLen))
        val endPos = state.buffer.offsetToPosition(stop.endOffset.coerceIn(0, maxLen))

        isInternalUpdate = true
        try {
            if (startPos == endPos) {
                state.setCursor(startPos)
            } else {
                state.setSelectionRange(TextRange(startPos, endPos))
            }
        } finally {
            isInternalUpdate = false
        }
    }
}
