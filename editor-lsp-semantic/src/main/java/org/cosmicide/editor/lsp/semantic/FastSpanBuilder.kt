/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp.semantic

import io.github.rosemoe.sora.lang.styling.Span
import io.github.rosemoe.sora.lang.styling.TextStyle
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme

/**
 * High-performance, single-pass span builder for Sora Editor that constructs
 * text spans directly from LSP semantic tokens without any TextMate or regex overhead.
 */
object FastSpanBuilder {

    /**
     * Builds line spans directly from [semanticTokens] on a single line in a single linear pass.
     *
     * @param semanticTokens Sorted list of semantic tokens on this line
     * @param defaultStyle Style to use outside of semantic token ranges (defaults to [EditorColorScheme.TEXT_NORMAL])
     * @param styleResolver Resolves a token into a Sora [TextStyle] long, or null to use [defaultStyle]
     * @return List of spans starting at column 0 with adjacent duplicates collapsed
     */
    fun buildLineSpans(
        semanticTokens: List<SemanticToken>,
        defaultStyle: Long = TextStyle.makeStyle(EditorColorScheme.TEXT_NORMAL),
        styleResolver: (SemanticToken) -> Long?
    ): List<Span> {
        if (semanticTokens.isEmpty()) {
            return listOf(Span.obtain(0, defaultStyle))
        }

        val result = ArrayList<Span>(semanticTokens.size * 2 + 1)
        var lastColumn = 0
        var lastStyle: Long = defaultStyle

        val firstToken = semanticTokens.first()
        if (firstToken.startColumn > 0) {
            result.add(Span.obtain(0, defaultStyle))
            lastStyle = defaultStyle
        }

        for (token in semanticTokens) {
            val startCol = token.startColumn.coerceAtLeast(0)
            val endCol = token.endColumn.coerceAtLeast(startCol)
            val tokenStyle = styleResolver(token) ?: defaultStyle

            if (startCol > lastColumn && lastStyle != defaultStyle) {
                result.add(Span.obtain(lastColumn, defaultStyle))
                lastStyle = defaultStyle
            }

            if (tokenStyle != lastStyle || result.isEmpty()) {
                result.add(Span.obtain(startCol, tokenStyle))
                lastStyle = tokenStyle
            }

            lastColumn = endCol
        }

        if (lastStyle != defaultStyle) {
            result.add(Span.obtain(lastColumn, defaultStyle))
        }

        return result
    }
}
