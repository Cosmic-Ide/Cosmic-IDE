/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.editor.lsp.semantic

import io.github.rosemoe.sora.lang.styling.Span
import io.github.rosemoe.sora.lang.styling.TextStyle
import org.junit.Assert.assertEquals
import org.junit.Test

class SpanMergerTest {

    @Test
    fun `mergeLine returns base spans directly when semantic tokens are empty`() {
        val base = listOf(
            Span.obtain(0, TextStyle.makeStyle(1)),
            Span.obtain(10, TextStyle.makeStyle(2))
        )
        val result = SpanMerger.mergeLine(base, emptyList()) { null }
        assertEquals(base, result)
    }

    @Test
    fun `mergeLine overlays semantic token within single base span`() {
        // Line has single base span from col 0..
        val base = listOf(
            Span.obtain(0, TextStyle.makeStyle(1))
        )
        // Semantic token at col 5..10 with style 99
        val token = SemanticToken(0, 5, 5, "variable")
        val semStyle = TextStyle.makeStyle(99)

        val result = SpanMerger.mergeLine(base, listOf(token)) { semStyle }

        // Expected:
        // col 0 -> style 1
        // col 5 -> style 99
        // col 10 -> style 1
        assertEquals(3, result.size)
        assertEquals(0, result[0].column)
        assertEquals(TextStyle.makeStyle(1), result[0].style)

        assertEquals(5, result[1].column)
        assertEquals(semStyle, result[1].style)

        assertEquals(10, result[2].column)
        assertEquals(TextStyle.makeStyle(1), result[2].style)
    }

    @Test
    fun `mergeLine overlays semantic token spanning across base span boundary`() {
        // Base spans: 0..10 style 1, 10..20 style 2
        val base = listOf(
            Span.obtain(0, TextStyle.makeStyle(1)),
            Span.obtain(10, TextStyle.makeStyle(2))
        )
        // Token covers 5..15 with style 99
        val token = SemanticToken(0, 5, 10, "class")
        val semStyle = TextStyle.makeStyle(99)

        val result = SpanMerger.mergeLine(base, listOf(token)) { semStyle }

        // Expected:
        // col 0 -> style 1
        // col 5 -> style 99 (continues through col 10 without duplicate span)
        // col 15 -> style 2
        assertEquals(3, result.size)
        assertEquals(0, result[0].column)
        assertEquals(TextStyle.makeStyle(1), result[0].style)

        assertEquals(5, result[1].column)
        assertEquals(semStyle, result[1].style)

        assertEquals(15, result[2].column)
        assertEquals(TextStyle.makeStyle(2), result[2].style)
    }

    @Test
    fun `mergeLine falls back to base style when styleResolver returns null`() {
        val base = listOf(
            Span.obtain(0, TextStyle.makeStyle(1))
        )
        val token = SemanticToken(0, 5, 5, "unknown")

        val result = SpanMerger.mergeLine(base, listOf(token)) { null }
        // Effective style never changes, so only 1 span at col 0
        assertEquals(1, result.size)
        assertEquals(0, result[0].column)
        assertEquals(TextStyle.makeStyle(1), result[0].style)
    }

    @Test
    fun `mergeLine supports token at column 0`() {
        val base = listOf(
            Span.obtain(0, TextStyle.makeStyle(1))
        )
        val token = SemanticToken(0, 0, 4, "keyword")
        val semStyle = TextStyle.makeStyle(42)

        val result = SpanMerger.mergeLine(base, listOf(token)) { semStyle }

        // Expected:
        // col 0 -> style 42
        // col 4 -> style 1
        assertEquals(2, result.size)
        assertEquals(0, result[0].column)
        assertEquals(semStyle, result[0].style)

        assertEquals(4, result[1].column)
        assertEquals(TextStyle.makeStyle(1), result[1].style)
    }
}
