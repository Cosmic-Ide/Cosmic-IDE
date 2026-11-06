/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp.semantic

import org.eclipse.lsp4j.SemanticTokensEdit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SemanticTokensDecoderTest {

    private val types = listOf("type", "class", "function", "variable", "parameter")
    private val modifiers = listOf("declaration", "readonly", "static", "deprecated")

    @Test
    fun `decode returns empty list when data is too short`() {
        assertTrue(SemanticTokensDecoder.decode(emptyList()).isEmpty())
        assertTrue(SemanticTokensDecoder.decode(listOf(1, 2, 3)).isEmpty())
    }

    @Test
    fun `decode correctly decodes relative 5-tuples on same line`() {
        // Token 1: line 0, col 5, len 4, type "class" (idx 1), mod declaration (1 << 0 = 1)
        // Token 2: line 0, col +6 = 11, len 3, type "function" (idx 2), mod readonly (1 << 1 = 2)
        val data = listOf(
            0, 5, 4, 1, 1,
            0, 6, 3, 2, 2
        )

        val tokens = SemanticTokensDecoder.decode(data, types, modifiers)
        assertEquals(2, tokens.size)

        assertEquals(0, tokens[0].line)
        assertEquals(5, tokens[0].startColumn)
        assertEquals(4, tokens[0].length)
        assertEquals("class", tokens[0].tokenType)
        assertTrue(tokens[0].hasModifier(0)) // declaration

        assertEquals(0, tokens[1].line)
        assertEquals(11, tokens[1].startColumn)
        assertEquals(3, tokens[1].length)
        assertEquals("function", tokens[1].tokenType)
        assertTrue(tokens[1].hasModifier(1)) // readonly
    }

    @Test
    fun `decode correctly decodes tokens across multiple lines`() {
        // Token 1: line 2, col 4, len 5, type "variable" (idx 3)
        // Token 2: line 2 + 3 = 5, col 8, len 6, type "parameter" (idx 4)
        val data = listOf(
            2, 4, 5, 3, 0,
            3, 8, 6, 4, 0
        )

        val tokens = SemanticTokensDecoder.decode(data, types, modifiers)
        assertEquals(2, tokens.size)

        assertEquals(2, tokens[0].line)
        assertEquals(4, tokens[0].startColumn)
        assertEquals(5, tokens[0].length)
        assertEquals("variable", tokens[0].tokenType)

        assertEquals(5, tokens[1].line)
        assertEquals(8, tokens[1].startColumn)
        assertEquals(6, tokens[1].length)
        assertEquals("parameter", tokens[1].tokenType)
    }

    @Test
    fun `decodeByLine groups tokens by line`() {
        val data = listOf(
            0, 2, 3, 0, 0,
            0, 5, 4, 1, 0,
            1, 0, 8, 2, 0
        )

        val grouped = SemanticTokensDecoder.decodeByLine(data, types, modifiers)
        assertEquals(2, grouped.size)
        assertEquals(2, grouped[0]?.size)
        assertEquals(1, grouped[1]?.size)
    }

    @Test
    fun `applyDelta correctly applies replacement edits`() {
        val initial = listOf(0, 5, 4, 1, 0, 0, 6, 3, 2, 0)
        // Replace second token (indices 5..9) with new token
        val edit = SemanticTokensEdit(5, 5, listOf(1, 2, 5, 3, 0))

        val updated = SemanticTokensDecoder.applyDelta(initial, listOf(edit))
        assertEquals(listOf(0, 5, 4, 1, 0, 1, 2, 5, 3, 0), updated)
    }
}
