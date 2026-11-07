/*
 * Cosmic IDE - An Android-based extensible modern IDE
 * Copyright (C) 2026 Cosmic IDE Open Source Project
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp

import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.event.SubscriptionReceipt
import io.github.rosemoe.sora.lsp.editor.LspEditor
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.subscribeAlways
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.SelectionRange
import java.util.ArrayDeque

/**
 * Coordinates smart semantic selection expansion and shrinking using LSP `textDocument/selectionRange`
 * with a fallback to lexical identifier -> line -> document expansion.
 */
class LspSelectionRangeCoordinator(
    private val editor: CodeEditor,
    private val lspEditorProvider: () -> LspEditor?
) {

    private val selectionStack = ArrayDeque<Pair<CharPosition, CharPosition>>()
    private val subscriptions = mutableListOf<SubscriptionReceipt<*>>()
    private var isInternalSelection = false

    init {
        subscriptions += editor.subscribeAlways<ContentChangeEvent> { _ ->
            selectionStack.clear()
        }
        subscriptions += editor.subscribeAlways<SelectionChangeEvent> { _ ->
            if (!isInternalSelection) {
                selectionStack.clear()
            }
        }
    }

    fun canShrink(): Boolean = selectionStack.isNotEmpty()

    suspend fun expandSelection(): Boolean = withContext(Dispatchers.Main) {
        val currentLeft = editor.cursor.left()
        val currentRight = editor.cursor.right()
        val isSelected = editor.cursor.isSelected

        val lspEditor = lspEditorProvider()
        var targetRange: Range? = null

        if (lspEditor != null && lspEditor.isConnected) {
            val rangesResult = withContext(Dispatchers.IO) {
                LspNavigationService.querySelectionRanges(
                    lspEditor,
                    listOf(Position(currentLeft.line, currentLeft.column))
                )
            }
            if (rangesResult.isNotEmpty()) {
                val hierarchy = mutableListOf<SelectionRange>()
                var curr: SelectionRange? = rangesResult.firstOrNull()
                while (curr != null) {
                    hierarchy.add(curr)
                    curr = curr.parent
                }

                val curStartIdx = currentLeft.index
                val curEndIdx = currentRight.index

                val candidate = hierarchy.firstOrNull { selRange ->
                    val (sIdx, eIdx) = LspNavigationService.calculateIndices(
                        editor.text,
                        selRange.range
                    )
                    if (!isSelected) {
                        sIdx <= curStartIdx && eIdx >= curStartIdx && sIdx < eIdx
                    } else {
                        sIdx <= curStartIdx && eIdx >= curEndIdx && (sIdx < curStartIdx || eIdx > curEndIdx)
                    }
                }
                targetRange = candidate?.range
            }
        }

        // Fallback lexical hierarchy if LSP returned no range
        if (targetRange == null) {
            targetRange = computeFallbackExpansion(currentLeft, currentRight, isSelected)
        }

        if (targetRange != null) {
            val (sIdx, eIdx) = LspNavigationService.calculateIndices(editor.text, targetRange)
            if (sIdx != currentLeft.index || eIdx != currentRight.index) {
                selectionStack.addLast(currentLeft to currentRight)
                applySelection(
                    targetRange.start.line,
                    targetRange.start.character,
                    targetRange.end.line,
                    targetRange.end.character
                )
                return@withContext true
            }
        }
        false
    }

    fun shrinkSelection(): Boolean {
        if (selectionStack.isEmpty()) return false
        val (prevLeft, prevRight) = selectionStack.removeLast()
        applySelection(prevLeft.line, prevLeft.column, prevRight.line, prevRight.column)
        return true
    }

    private fun computeFallbackExpansion(
        currentLeft: CharPosition,
        currentRight: CharPosition,
        isSelected: Boolean
    ): Range? {
        val content = editor.text
        if (!isSelected) {
            // Level 1: Identifier under cursor
            val idRange = content.getIdentifierRangeAt(currentLeft.line, currentLeft.column)
            if (idRange != null) return idRange

            // Or whole line if on whitespace
            val lineLen = content.getColumnCount(currentLeft.line)
            if (lineLen > 0) {
                return Range(Position(currentLeft.line, 0), Position(currentLeft.line, lineLen))
            }
        } else {
            val curStartLine = currentLeft.line
            val curEndLine = currentRight.line
            val isFullLine =
                currentLeft.column == 0 && currentRight.column == content.getColumnCount(curEndLine)

            if (!isFullLine) {
                // Expand to full line(s)
                return Range(
                    Position(curStartLine, 0),
                    Position(curEndLine, content.getColumnCount(curEndLine))
                )
            } else if (curStartLine > 0 || curEndLine < content.lineCount - 1) {
                // Expand to full document
                val lastLine = (content.lineCount - 1).coerceAtLeast(0)
                return Range(
                    Position(0, 0),
                    Position(lastLine, content.getColumnCount(lastLine))
                )
            }
        }
        return null
    }

    private fun applySelection(startLine: Int, startCol: Int, endLine: Int, endCol: Int) {
        isInternalSelection = true
        try {
            editor.setSelectionRegion(startLine, startCol, endLine, endCol)
        } finally {
            isInternalSelection = false
        }
    }

    fun dispose() {
        subscriptions.forEach { it.unsubscribe() }
        subscriptions.clear()
        selectionStack.clear()
    }
}
