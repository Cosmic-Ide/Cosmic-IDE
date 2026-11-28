/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.formatter

import kotlinx.coroutines.runBlocking
import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.editor.EditorFormatterProvider
import org.cosmicide.editor.EditorFormatterRequest
import org.cosmicide.editor.EditorFormatterResult
import org.cosmicide.editor.lsp.LspSessionManager
import org.cosmicide.editor.lsp.supportsFormatting
import org.cosmicide.editor.lsp.supportsRangeFormatting
import org.eclipse.lsp4j.DocumentFormattingParams
import org.eclipse.lsp4j.DocumentRangeFormattingParams
import org.eclipse.lsp4j.FormattingOptions
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.TextDocumentIdentifier

/**
 * Formats documents and selections using active Language Server connections via LSP.
 */
object LspEditorFormatterProvider : EditorFormatterProvider {
    override val id: String = "org.cosmicide.editor.formatter.lsp"
    override val displayName: String = "LSP Code Formatter"
    override val description: String =
        "Formats documents and ranges using connected Language Servers"
    override val priority: Int = 100

    override fun supports(request: EditorFormatterRequest): Boolean {
        val project = request.project ?: return false
        val session = LspSessionManager.getSessionFor(project, request.file) ?: return false
        val caps = session.capabilities ?: return false
        return if (request.range != null) {
            caps.supportsRangeFormatting()
        } else {
            caps.supportsFormatting()
        }
    }

    override fun format(request: EditorFormatterRequest): EditorFormatterResult {
        val project = request.project ?: return EditorFormatterResult(request.text)
        val session = LspSessionManager.getSessionFor(project, request.file)
            ?: return EditorFormatterResult(request.text)

        val range = request.range
        val docId = TextDocumentIdentifier(request.file.toURI().toString())
        val options = FormattingOptions(4, true)

        val textEdits = runBlocking {
            if (range != null) {
                val lspRange = Range(
                    Position(range.start.line, range.start.column),
                    Position(range.end.line, range.end.column)
                )
                val params = DocumentRangeFormattingParams(docId, options, lspRange)
                session.serverClient.rangeFormatting(params).orEmpty()
            } else {
                val params = DocumentFormattingParams(docId, options)
                session.serverClient.formatting(params).orEmpty()
            }
        }

        if (textEdits.isEmpty()) {
            return EditorFormatterResult(request.text)
        }

        val buffer = TextBuffer(request.text)
        val sorted = textEdits.sortedByDescending { it.range.start.line * 100000 + it.range.start.character }
        for (edit in sorted) {
            val r = TextRange(
                TextPosition(edit.range.start.line, edit.range.start.character),
                TextPosition(edit.range.end.line, edit.range.end.character)
            )
            buffer.replace(r, edit.newText)
        }
        return EditorFormatterResult(buffer.getText())
    }
}
