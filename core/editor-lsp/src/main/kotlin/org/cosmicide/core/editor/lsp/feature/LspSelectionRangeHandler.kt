package org.cosmicide.core.editor.lsp.feature

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.cosmicide.core.editor.lsp.LspServerClient
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.core.editor.state.EditorState
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.SelectionRange
import org.eclipse.lsp4j.SelectionRangeParams
import org.eclipse.lsp4j.TextDocumentIdentifier
import java.net.URI

/**
 * Handles smart selection expansion and shrinking via `textDocument/selectionRange`.
 */
class LspSelectionRangeHandler(
    private val state: EditorState,
    private val uri: URI,
    var client: LspServerClient,
    private val ioDispatcher: CoroutineDispatcher,
    private val mainDispatcher: CoroutineDispatcher
) {

    private val selectionRangeHistory = mutableListOf<TextRange>()

    suspend fun expandSelection(): Boolean = withContext(ioDispatcher) {
        val cursorPos = withContext(mainDispatcher) { state.cursorPosition }
        val params = SelectionRangeParams(
            TextDocumentIdentifier(uri.toString()),
            listOf(Position(cursorPos.line, cursorPos.column))
        )
        val ranges = client.selectionRange(params).orEmpty()
        val primary = ranges.firstOrNull() ?: return@withContext false

        withContext(mainDispatcher) {
            val currentSel = if (state.hasSelection) state.selection.normalized else null

            var candidate: SelectionRange? = primary
            var targetRange: TextRange? = null
            while (candidate != null) {
                val r = candidate.range
                val tr = TextRange(
                    TextPosition(r.start.line, r.start.character),
                    TextPosition(r.end.line, r.end.character)
                )
                val strictlyLarger = currentSel == null || (
                    tr.normalized.start <= currentSel.normalized.start &&
                    tr.normalized.end >= currentSel.normalized.end &&
                    tr != currentSel
                )
                if (strictlyLarger) {
                    targetRange = tr
                    break
                }
                candidate = candidate.parent
            }

            if (targetRange != null) {
                if (currentSel != null) {
                    selectionRangeHistory.add(currentSel)
                }
                state.selection = targetRange
                state.cursorPosition = targetRange.end
                true
            } else false
        }
    }

    fun shrinkSelection(): Boolean {
        val prev = selectionRangeHistory.removeLastOrNull() ?: return false
        state.selection = prev
        state.cursorPosition = prev.end
        return true
    }

    fun clearHistory() {
        selectionRangeHistory.clear()
    }
}
