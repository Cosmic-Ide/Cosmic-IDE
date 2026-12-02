/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.model

import org.cosmicide.core.editor.folding.FoldRegion
import org.cosmicide.core.editor.span.Span
import org.cosmicide.core.editor.span.SpanStyle
import org.cosmicide.core.editor.state.EditorState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BracketMatcherAndEditorStateTest {

    @Test
    fun `bracket matcher finds nested forward and backward pairs`() {
        val buffer = TextBuffer("fun foo(a: List<Int>) {\n    bar((1 + 2))\n}")

        // Opening brace on line 0 col 22 matches closing brace on line 2 col 0
        val forward = BracketMatcher.findMatchingPair(buffer, TextPosition(0, 23))
        assertNotNull(forward)
        assertEquals(TextPosition(0, 22), forward!!.first)
        assertEquals(TextPosition(2, 0), forward.second)

        // Closing brace on line 2 col 0 matches opening brace on line 0 col 22
        val backward = BracketMatcher.findMatchingPair(buffer, TextPosition(2, 1))
        assertNotNull(backward)
        assertEquals(TextPosition(2, 0), backward!!.first)
        assertEquals(TextPosition(0, 22), backward.second)

        // Nested parens on line 1
        val innerParen = BracketMatcher.findMatchingPair(buffer, TextPosition(1, 9))
        assertNotNull(innerParen)
        assertEquals(TextPosition(1, 8), innerParen!!.first)
        assertEquals(TextPosition(1, 14), innerParen.second)

        // No bracket nearby
        assertNull(BracketMatcher.findMatchingPair(buffer, TextPosition(0, 2)))
    }

    @Test
    fun `auto close brackets inserts pair, overtypes closing char, and deletes empty pair on backspace`() {
        val state = EditorState(TextBuffer("foo"))
        state.setCursor(TextPosition(0, 3))

        state.insertTextWithAutoClose("(", autoCloseBrackets = true)
        assertEquals("foo()", state.buffer.getText())
        assertEquals(TextPosition(0, 4), state.cursorPosition)

        // Overtype closing ')'
        state.insertTextWithAutoClose(")", autoCloseBrackets = true)
        assertEquals("foo()", state.buffer.getText())
        assertEquals(TextPosition(0, 5), state.cursorPosition)

        // Move back inside () and backspace deletes both
        state.setCursor(TextPosition(0, 4))
        state.deleteBack(autoCloseBrackets = true)
        assertEquals("foo", state.buffer.getText())
        assertEquals(TextPosition(0, 3), state.cursorPosition)
    }

    @Test
    fun `auto close brackets wraps selection`() {
        val state = EditorState(TextBuffer("hello"))
        state.selection = TextRange(TextPosition(0, 0), TextPosition(0, 5))
        state.cursorPosition = TextPosition(0, 5)

        state.insertTextWithAutoClose("(", autoCloseBrackets = true)
        assertEquals("(hello)", state.buffer.getText())
        assertEquals("hello", state.selectedText)
    }

    @Test
    fun `insertNewline splits braces and respects useSpaces`() {
        val state = EditorState(TextBuffer("fun main() {}"))
        state.setCursor(TextPosition(0, 12)) // between { and }

        state.insertNewline(tabSize = 4, useSpaces = true)
        assertEquals("fun main() {\n    \n}", state.buffer.getText())
        assertEquals(TextPosition(1, 4), state.cursorPosition)

        val tabState = EditorState(TextBuffer("fun main() {}"))
        tabState.setCursor(TextPosition(0, 12))
        tabState.insertNewline(tabSize = 4, useSpaces = false)
        assertEquals("fun main() {\n\t\n}", tabState.buffer.getText())
        assertEquals(TextPosition(1, 1), tabState.cursorPosition)
    }

    @Test
    fun `insertTab and unindent work on multi-line selections`() {
        val state = EditorState(TextBuffer("a\nb\nc"))
        state.selection = TextRange(TextPosition(0, 0), TextPosition(1, 1))
        state.cursorPosition = TextPosition(1, 1)

        state.insertTab(tabSize = 2, useSpaces = true)
        assertEquals("  a\n  b\nc", state.buffer.getText())

        state.unindent(tabSize = 2)
        assertEquals("a\nb\nc", state.buffer.getText())
    }

    @Test
    fun `toggleLineComment comments and uncomments selected lines`() {
        val state = EditorState(TextBuffer("val a = 1\nval b = 2"))
        state.selection = TextRange(TextPosition(0, 0), TextPosition(1, 5))
        state.cursorPosition = TextPosition(1, 5)

        state.toggleLineComment()
        assertEquals("// val a = 1\n// val b = 2", state.buffer.getText())

        state.toggleLineComment()
        assertEquals("val a = 1\nval b = 2", state.buffer.getText())
    }

    @Test
    fun `spanManager, foldingModel, and undoRedoManager expose reactive versions and flags`() {
        val state = EditorState(TextBuffer("a\nb\nc\nd"))
        assertFalse(state.canUndo)
        assertFalse(state.canRedo)

        val initialSpanVersion = state.spanManager.version
        state.spanManager.addSpan(0, Span(0, 1, SpanStyle.Default, priority = 10))
        assertTrue(state.spanManager.version > initialSpanVersion)

        val initialFoldVersion = state.foldingModel.version
        state.foldingModel.setRegions(listOf(FoldRegion(0, 2)))
        val afterSet = state.foldingModel.version
        assertTrue(afterSet > initialFoldVersion)
        state.foldingModel.toggleFold(0)
        assertTrue(state.foldingModel.version > afterSet)

        state.insertText("x")
        assertTrue(state.canUndo)
        state.undo()
        assertFalse(state.canUndo)
        assertTrue(state.canRedo)
        state.redo()
        assertTrue(state.canUndo)
        assertFalse(state.canRedo)
    }
}
