/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.lsp

import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.syntax.textmate.TextMateGrammarRegistry
import org.eclipse.lsp4j.SemanticTokens
import org.eclipse.lsp4j.SemanticTokensLegend

/**
 * Generates standards-compliant LSP 3.16+ delta-encoded [SemanticTokens] for a document
 * backed by the extensible [TextMateGrammarRegistry].
 *
 * Supports built-in and plugin-contributed TextMate grammars, providing rich syntax
 * highlighting for documents without an active LSP server, or when the server lacks
 * semantic tokens capabilities.
 */
object LspSemanticTokensGenerator {

    fun generateSemanticTokens(
        buffer: TextBuffer,
        languageId: String,
        legend: SemanticTokensLegend? = null
    ): SemanticTokens {
        val tokenTypes = legend?.tokenTypes ?: LspSemanticTokensAdapter.DEFAULT_TOKEN_TYPES
        val data = TextMateGrammarRegistry.generateSemanticTokenData(
            buffer = buffer,
            languageOrExt = languageId,
            tokenTypes = tokenTypes
        )
        return SemanticTokens(data)
    }
}
