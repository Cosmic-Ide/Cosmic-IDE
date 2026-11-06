/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp.semantic

import io.github.rosemoe.sora.lang.styling.TextStyle
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import org.junit.Assert.assertEquals
import org.junit.Test

class FastSpanBuilderTest {

    private val defaultStyle = TextStyle.makeStyle(EditorColorScheme.TEXT_NORMAL)
    private val keywordStyle = TextStyle.makeStyle(EditorColorScheme.KEYWORD)
    private val functionStyle = TextStyle.makeStyle(EditorColorScheme.FUNCTION_NAME)
    private val variableStyle = TextStyle.makeStyle(EditorColorScheme.IDENTIFIER_VAR)

    @Test
    fun `buildLineSpans returns single normal span when tokens empty`() {
        val spans = FastSpanBuilder.buildLineSpans(emptyList(), defaultStyle) { null }
        assertEquals(1, spans.size)
        assertEquals(0, spans[0].column)
        assertEquals(defaultStyle, spans[0].style)
    }

    @Test
    fun `buildLineSpans creates spans for token starting at 0`() {
        val token = SemanticToken(0, 0, 5, "keyword")
        val spans = FastSpanBuilder.buildLineSpans(listOf(token), defaultStyle) { keywordStyle }

        assertEquals(2, spans.size)
        assertEquals(0, spans[0].column)
        assertEquals(keywordStyle, spans[0].style)

        assertEquals(5, spans[1].column)
        assertEquals(defaultStyle, spans[1].style)
    }

    @Test
    fun `buildLineSpans handles token starting with offset`() {
        val token = SemanticToken(0, 4, 6, "function")
        val spans = FastSpanBuilder.buildLineSpans(listOf(token), defaultStyle) { functionStyle }

        assertEquals(3, spans.size)
        assertEquals(0, spans[0].column)
        assertEquals(defaultStyle, spans[0].style)

        assertEquals(4, spans[1].column)
        assertEquals(functionStyle, spans[1].style)

        assertEquals(10, spans[2].column)
        assertEquals(defaultStyle, spans[2].style)
    }

    @Test
    fun `buildLineSpans handles multiple tokens with gaps`() {
        val token1 = SemanticToken(0, 0, 3, "keyword")
        val token2 = SemanticToken(0, 5, 4, "variable")
        val spans = FastSpanBuilder.buildLineSpans(listOf(token1, token2), defaultStyle) { token ->
            if (token.tokenType == "keyword") keywordStyle else variableStyle
        }

        // 0..3: keyword
        // 3..5: defaultStyle
        // 5..9: variable
        // 9..: defaultStyle
        assertEquals(4, spans.size)
        assertEquals(0, spans[0].column)
        assertEquals(keywordStyle, spans[0].style)

        assertEquals(3, spans[1].column)
        assertEquals(defaultStyle, spans[1].style)

        assertEquals(5, spans[2].column)
        assertEquals(variableStyle, spans[2].style)

        assertEquals(9, spans[3].column)
        assertEquals(defaultStyle, spans[3].style)
    }

    @Test
    fun `buildLineSpans handles contiguous tokens`() {
        val token1 = SemanticToken(0, 0, 3, "keyword")
        val token2 = SemanticToken(0, 3, 5, "variable")
        val spans = FastSpanBuilder.buildLineSpans(listOf(token1, token2), defaultStyle) { token ->
            if (token.tokenType == "keyword") keywordStyle else variableStyle
        }

        assertEquals(3, spans.size)
        assertEquals(0, spans[0].column)
        assertEquals(keywordStyle, spans[0].style)

        assertEquals(3, spans[1].column)
        assertEquals(variableStyle, spans[1].style)

        assertEquals(8, spans[2].column)
        assertEquals(defaultStyle, spans[2].style)
    }
}
