/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp.semantic

import org.eclipse.lsp4j.SemanticTokensEdit

/**
 * Decodes LSP semantic token data according to the LSP 3.16+ relative encoding specification.
 */
object SemanticTokensDecoder {

    val DEFAULT_TOKEN_TYPES: List<String> = listOf(
        "type", "class", "enum", "interface", "struct", "typeParameter",
        "parameter", "variable", "property", "enumMember", "event",
        "function", "method", "macro", "keyword", "modifier", "comment",
        "string", "number", "regexp", "operator", "decorator", "label"
    )

    val DEFAULT_TOKEN_MODIFIERS: List<String> = listOf(
        "declaration", "definition", "readonly", "static", "deprecated",
        "abstract", "async", "modification", "documentation", "defaultLibrary"
    )

    /**
     * Decodes the raw 5-tuple sequence into a list of [SemanticToken]s.
     *
     * @param data Raw list of integers representing delta-encoded tokens
     * @param tokenTypes Token type legend list
     * @param tokenModifiers Token modifier legend list
     * @return Decoded semantic tokens sorted by document position
     */
    fun decode(
        data: List<Int>,
        tokenTypes: List<String> = DEFAULT_TOKEN_TYPES,
        tokenModifiers: List<String> = DEFAULT_TOKEN_MODIFIERS
    ): List<SemanticToken> {
        if (data.size < 5) return emptyList()

        val result = ArrayList<SemanticToken>(data.size / 5)
        var currentLine = 0
        var currentStartChar = 0
        var i = 0

        while (i + 4 < data.size) {
            val deltaLine = data[i]
            val deltaStartChar = data[i + 1]
            val length = data[i + 2]
            val tokenTypeIdx = data[i + 3]
            val tokenModifiersBitmask = data[i + 4]

            currentLine += deltaLine
            if (deltaLine > 0) {
                currentStartChar = deltaStartChar
            } else {
                currentStartChar += deltaStartChar
            }

            val type = tokenTypes.getOrNull(tokenTypeIdx) ?: "unknown"
            result.add(
                SemanticToken(
                    line = currentLine,
                    startColumn = currentStartChar,
                    length = length,
                    tokenType = type,
                    tokenModifiers = tokenModifiersBitmask
                )
            )
            i += 5
        }

        return result
    }

    /**
     * Decodes raw semantic tokens and groups them by line.
     *
     * Tokens on each line are guaranteed to be sorted by [SemanticToken.startColumn].
     */
    fun decodeByLine(
        data: List<Int>,
        tokenTypes: List<String> = DEFAULT_TOKEN_TYPES,
        tokenModifiers: List<String> = DEFAULT_TOKEN_MODIFIERS
    ): Map<Int, List<SemanticToken>> {
        val tokens = decode(data, tokenTypes, tokenModifiers)
        if (tokens.isEmpty()) return emptyMap()

        val map = LinkedHashMap<Int, MutableList<SemanticToken>>()
        for (token in tokens) {
            map.getOrPut(token.line) { ArrayList() }.add(token)
        }
        return map
    }

    /**
     * Applies delta edits to an existing raw semantic token data list.
     *
     * @param previousData Previous raw integers list
     * @param edits List of delta edits sorted by start offset
     * @return Transformed raw integers list
     */
    fun applyDelta(
        previousData: List<Int>,
        edits: List<SemanticTokensEdit>
    ): List<Int> {
        if (edits.isEmpty()) return previousData
        val result = ArrayList(previousData)

        // LSP requires edits to be applied in order, but when mutating indices,
        // applying from end to start or using offsets correctly preserves indices.
        // LSP spec says: "The edits are applied from left to right: start offsets refer to the state after the previous edit."
        for (edit in edits) {
            val start = edit.start.coerceIn(0, result.size)
            val deleteCount = edit.deleteCount.coerceAtMost(result.size - start)
            val insertData = edit.data ?: emptyList()

            repeat(deleteCount) {
                result.removeAt(start)
            }
            result.addAll(start, insertData)
        }

        return result
    }
}
