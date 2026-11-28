package org.cosmicide.core.editor.span

import androidx.compose.ui.graphics.Color
import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.junit.Assert.assertEquals
import org.junit.Test

class SpanManagerTest {

    @Test
    fun testSpanManagerStorageAndSplitting() {
        val buffer = TextBuffer("line 0\nline 1\nline 2")
        val manager = SpanManager(buffer)

        val keywordStyle = SpanStyle(color = Color.Blue)
        manager.addSpan(0, Span(0, 4, keywordStyle))

        assertEquals(1, manager.getSpansForLine(0).size)
        assertEquals(0, manager.getSpansForLine(1).size)

        // Multi-line span from line 0 col 2 to line 2 col 3
        val commentStyle = SpanStyle(color = Color.Green)
        manager.addRangeSpan(TextRange(TextPosition(0, 2), TextPosition(2, 3)), commentStyle)

        assertEquals(2, manager.getSpansForLine(0).size)
        assertEquals(1, manager.getSpansForLine(1).size)
        assertEquals(1, manager.getSpansForLine(2).size)

        // Line 1 span should span entire line (0 to 6)
        val l1Span = manager.getSpansForLine(1).first()
        assertEquals(0, l1Span.startColumn)
        assertEquals(6, l1Span.endColumn)
    }

    @Test
    fun testSpanShiftOnTextEdit() {
        val buffer = TextBuffer("line 0\nline 1\nline 2")
        val manager = SpanManager(buffer)

        manager.addSpan(2, Span(0, 4, SpanStyle(color = Color.Red)))
        assertEquals(1, manager.getSpansForLine(2).size)

        // Insert a newline between line 0 and line 1
        buffer.insert(TextPosition(0, 6), "\nnew line")

        // Spans on old line 2 should now be at line 3!
        assertEquals(0, manager.getSpansForLine(2).size)
        assertEquals(1, manager.getSpansForLine(3).size)
    }
}
