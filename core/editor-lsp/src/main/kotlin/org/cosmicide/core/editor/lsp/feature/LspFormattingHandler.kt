package org.cosmicide.core.editor.lsp.feature

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.cosmicide.core.editor.lsp.LspEditorCallbacks
import org.cosmicide.core.editor.lsp.LspServerClient
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.core.editor.state.EditorState
import org.eclipse.lsp4j.DocumentFormattingParams
import org.eclipse.lsp4j.DocumentOnTypeFormattingParams
import org.eclipse.lsp4j.DocumentRangeFormattingParams
import org.eclipse.lsp4j.FormattingOptions
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.TextEdit
import java.net.URI

/**
 * Handles document formatting, range formatting, and on-type formatting.
 */
class LspFormattingHandler(
    private val state: EditorState,
    private val uri: URI,
    var client: LspServerClient,
    private val callbacks: () -> LspEditorCallbacks,
    private val ioDispatcher: CoroutineDispatcher,
    private val mainDispatcher: CoroutineDispatcher
) {

    suspend fun formatDocument(tabSize: Int = 4, insertSpaces: Boolean = true): Boolean =
        withContext(ioDispatcher) {
            runCatching {
                val options = FormattingOptions(tabSize, insertSpaces)
                val params =
                    DocumentFormattingParams(TextDocumentIdentifier(uri.toString()), options)
                val edits = client.formatting(params).orEmpty()

                if (edits.isNotEmpty()) {
                    withContext(mainDispatcher) {
                        applyTextEdits(edits)
                        callbacks().onShowMessage("Document formatted", false)
                    }
                    true
                } else {
                    withContext(mainDispatcher) {
                        callbacks().onShowMessage("Already formatted", false)
                    }
                    false
                }
            }.getOrDefault(false)
        }

    suspend fun formatRange(
        range: TextRange,
        tabSize: Int = 4,
        insertSpaces: Boolean = true
    ): Boolean = withContext(ioDispatcher) {
        runCatching {
            val options = FormattingOptions(tabSize, insertSpaces)
            val lspRange = Range(
                Position(range.start.line, range.start.column),
                Position(range.end.line, range.end.column)
            )
            val params = DocumentRangeFormattingParams().apply {
                textDocument = TextDocumentIdentifier(uri.toString())
                this.options = options
                this.range = lspRange
            }
            val edits = client.rangeFormatting(params).orEmpty()

            if (edits.isNotEmpty()) {
                withContext(mainDispatcher) {
                    applyTextEdits(edits)
                    callbacks().onShowMessage("Selection formatted", false)
                }
                true
            } else false
        }.getOrDefault(false)
    }

    suspend fun checkOnTypeFormatting(
        ch: Char,
        position: TextPosition,
        tabSize: Int = 4,
        insertSpaces: Boolean = true
    ) =
        withContext(ioDispatcher) {
            val provider =
                client.serverCapabilities?.documentOnTypeFormattingProvider ?: return@withContext
            val firstChar = provider.firstTriggerCharacter
            val moreChars = provider.moreTriggerCharacter.orEmpty()
            val chStr = ch.toString()
            if (chStr == firstChar || chStr in moreChars) {
                val params = DocumentOnTypeFormattingParams().apply {
                    textDocument = TextDocumentIdentifier(uri.toString())
                    this.position = Position(position.line, position.column)
                    this.ch = chStr
                    this.options = FormattingOptions(tabSize, insertSpaces)
                }
                val edits = client.onTypeFormatting(params).orEmpty()
                if (edits.isNotEmpty()) {
                    withContext(mainDispatcher) {
                        applyTextEdits(edits)
                    }
                }
            }
        }

    fun applyTextEdits(edits: List<TextEdit>) {
        if (edits.isEmpty()) return
        val sorted = edits.withIndex().sortedWith { a, b ->
            val endCmp = comparePositions(b.value.range.end, a.value.range.end)
            if (endCmp != 0) endCmp
            else {
                val startCmp = comparePositions(b.value.range.start, a.value.range.start)
                if (startCmp != 0) startCmp else b.index.compareTo(a.index)
            }
        }
        for (indexedEdit in sorted) {
            val range = indexedEdit.value.range
            val r = TextRange(
                TextPosition(range.start.line, range.start.character),
                TextPosition(range.end.line, range.end.character)
            )
            state.buffer.replace(r, indexedEdit.value.newText)
        }
    }

    private fun comparePositions(a: Position, b: Position): Int {
        val lineDiff = a.line.compareTo(b.line)
        return if (lineDiff != 0) lineDiff else a.character.compareTo(b.character)
    }
}
