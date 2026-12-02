/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.formatter

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.cosmicide.common.Prefs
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
        val session = LspSessionManager.peekSession(project, request.file) ?: return false
        val caps = session.capabilities ?: return false
        return if (request.range != null) {
            caps.supportsRangeFormatting()
        } else {
            caps.supportsFormatting()
        }
    }

    override fun format(request: EditorFormatterRequest): EditorFormatterResult {
        return runBlocking(Dispatchers.IO) {
            formatAsync(request)
        }
    }

    override suspend fun formatAsync(request: EditorFormatterRequest): EditorFormatterResult =
        withContext(Dispatchers.IO) {
            val project = request.project ?: return@withContext EditorFormatterResult(request.text)
            val session = LspSessionManager.getSessionAsync(project, request.file)
                ?: return@withContext EditorFormatterResult(request.text)

            val range = request.range
            val docId = TextDocumentIdentifier(request.file.toURI().toString())
            val tabSize = runCatching { Prefs.tabSize }.getOrDefault(4)
            val useSpaces = runCatching { Prefs.useSpaces }.getOrDefault(true)
            val options = FormattingOptions(tabSize, useSpaces)

            val textEdits = if (range != null) {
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

            if (textEdits.isEmpty()) {
                return@withContext EditorFormatterResult(request.text)
            }

            val buffer = TextBuffer(request.text)
            val sorted = textEdits.withIndex().sortedWith { a, b ->
                val endLineCmp = b.value.range.end.line.compareTo(a.value.range.end.line)
                if (endLineCmp != 0) endLineCmp
                else {
                    val endCharCmp = b.value.range.end.character.compareTo(a.value.range.end.character)
                    if (endCharCmp != 0) endCharCmp
                    else {
                        val startLineCmp = b.value.range.start.line.compareTo(a.value.range.start.line)
                        if (startLineCmp != 0) startLineCmp
                        else {
                            val startCharCmp = b.value.range.start.character.compareTo(a.value.range.start.character)
                            if (startCharCmp != 0) startCharCmp else b.index.compareTo(a.index)
                        }
                    }
                }
            }
            for (indexed in sorted) {
                val edit = indexed.value
                val r = TextRange(
                    TextPosition(edit.range.start.line, edit.range.start.character),
                    TextPosition(edit.range.end.line, edit.range.end.character)
                )
                buffer.replace(r, edit.newText)
            }
            EditorFormatterResult(buffer.getText())
        }
}
