/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp

import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.event.SubscriptionReceipt
import io.github.rosemoe.sora.lsp.editor.LspEditor
import io.github.rosemoe.sora.lsp.events.EventType
import io.github.rosemoe.sora.lsp.events.highlight.documentHighlight
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.subscribeAlways
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.eclipse.lsp4j.Position
import kotlin.time.Duration.Companion.milliseconds

/**
 * Coordinates LSP document highlights (`textDocument/documentHighlight`) for a [CodeEditor].
 *
 * Automatically highlights occurrences of the identifier symbol under the caret with
 * debouncing and clears highlights when the cursor moves off symbols or text is selected.
 */
class LspDocumentHighlightCoordinator(
    private val codeEditor: CodeEditor,
    private val lspEditor: LspEditor
) {
    private var highlightJob: Job? = null
    private var subscription: SubscriptionReceipt<SelectionChangeEvent>? = null
    private var lastHighlightedLine: Int = -1
    private var lastHighlightedColumn: Int = -1
    private var lastHighlightedSymbol: String? = null

    companion object {
        private const val DEBOUNCE_MILLIS = 150L
    }

    fun start() {
        if (subscription != null) return
        subscription = codeEditor.subscribeAlways<SelectionChangeEvent> { event ->
            onSelectionChanged(event)
        }
    }

    private fun onSelectionChanged(event: SelectionChangeEvent) {
        if (!lspEditor.isConnected) return
        if (lspEditor.editor !== codeEditor) return

        if (event.isSelected) {
            clearHighlights()
            return
        }

        val line = event.left.line
        val column = event.left.column
        val symbol = codeEditor.text.getIdentifierAt(line, column)
        if (symbol.isNullOrBlank()) {
            clearHighlights()
            return
        }

        if (symbol == lastHighlightedSymbol && line == lastHighlightedLine && column == lastHighlightedColumn) {
            return
        }

        highlightJob?.cancel()
        highlightJob = lspEditor.coroutineScope.launch(Dispatchers.IO) {
            delay(DEBOUNCE_MILLIS.milliseconds)
            if (codeEditor.cursor.isSelected) return@launch
            val currentSymbol = codeEditor.text.getIdentifierAt(
                codeEditor.cursor.leftLine,
                codeEditor.cursor.leftColumn
            )
            if (currentSymbol != symbol) return@launch

            lastHighlightedLine = line
            lastHighlightedColumn = column
            lastHighlightedSymbol = symbol
            lspEditor.eventManager.emitAsync(EventType.documentHighlight) {
                put(Position(line, column))
            }
        }
    }

    fun clearHighlights() {
        highlightJob?.cancel()
        highlightJob = null
        if (lastHighlightedSymbol != null) {
            lastHighlightedLine = -1
            lastHighlightedColumn = -1
            lastHighlightedSymbol = null
            lspEditor.showDocumentHighlight(null)
        }
    }

    fun dispose() {
        highlightJob?.cancel()
        highlightJob = null
        subscription?.unsubscribe()
        subscription = null
        lastHighlightedLine = -1
        lastHighlightedColumn = -1
        lastHighlightedSymbol = null
        lspEditor.showDocumentHighlight(null)
    }
}
