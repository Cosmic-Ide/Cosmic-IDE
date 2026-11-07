/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.formatter

import io.github.rosemoe.sora.lsp.utils.toFileUri
import io.github.rosemoe.sora.text.Content
import kotlinx.coroutines.runBlocking
import org.cosmicide.editor.EditorFormatterProvider
import org.cosmicide.editor.EditorFormatterRequest
import org.cosmicide.editor.EditorFormatterResult
import org.cosmicide.editor.lsp.LspNavigationService
import org.cosmicide.editor.lsp.LspProjects
import org.cosmicide.editor.lsp.supportsFormatting
import org.cosmicide.editor.lsp.supportsRangeFormatting
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range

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
        val lspEditor = LspProjects.editorFor(request.file.toURI().toFileUri()) ?: return false
        if (!lspEditor.isConnected) return false
        val caps = lspEditor.requestManager.capabilities
        return if (request.range != null) {
            caps.supportsRangeFormatting()
        } else {
            caps.supportsFormatting()
        }
    }

    override fun format(request: EditorFormatterRequest): EditorFormatterResult {
        val lspEditor = LspProjects.editorFor(request.file.toURI().toFileUri())
            ?: return EditorFormatterResult(request.text)

        val range = request.range
        val textEdits = runBlocking {
            if (range != null) {
                val lspRange = Range(
                    Position(range.start.line, range.start.column),
                    Position(range.end.line, range.end.column)
                )
                LspNavigationService.queryRangeFormatting(lspEditor, lspRange)
            } else {
                LspNavigationService.queryDocumentFormatting(lspEditor)
            }
        }

        if (textEdits.isEmpty()) {
            return EditorFormatterResult(request.text)
        }

        val content = Content(request.text)
        LspNavigationService.applyTextEdits(content, textEdits)
        return EditorFormatterResult(content.toString())
    }
}
