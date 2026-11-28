package org.cosmicide.core.editor.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextBufferTest {

    @Test
    fun testInitialTextAndLineAccess() {
        val text = "val a = 1\nval b = 2\nval c = 3"
        val buffer = TextBuffer(text)

        assertEquals(3, buffer.lineCount)
        assertEquals("val a = 1", buffer.getLine(0))
        assertEquals("val b = 2", buffer.getLine(1))
        assertEquals("val c = 3", buffer.getLine(2))
        assertEquals(text, buffer.getText())
    }

    @Test
    fun testSingleLineInsertAndDelete() {
        val buffer = TextBuffer("fun hello() {}")
        // Insert "World" into hello
        val posAfterInsert = buffer.insert(TextPosition(0, 9), "World")
        assertEquals(TextPosition(0, 14), posAfterInsert)
        assertEquals("fun helloWorld() {}", buffer.getLine(0))

        // Delete "World"
        val posAfterDelete = buffer.delete(TextRange(TextPosition(0, 9), TextPosition(0, 14)))
        assertEquals(TextPosition(0, 9), posAfterDelete)
        assertEquals("fun hello() {}", buffer.getLine(0))
    }

    @Test
    fun testMultiLineInsertAndSplit() {
        val buffer = TextBuffer("line 1\nline 2")
        // Press enter at end of line 1
        val pos = buffer.insert(TextPosition(0, 6), "\nmiddle line\nanother line")
        assertEquals(4, buffer.lineCount)
        assertEquals("line 1", buffer.getLine(0))
        assertEquals("middle line", buffer.getLine(1))
        assertEquals("another line", buffer.getLine(2))
        assertEquals("line 2", buffer.getLine(3))
        assertEquals(TextPosition(2, 12), pos)
    }

    @Test
    fun testMultiLineDeleteAndJoin() {
        val buffer = TextBuffer("line 1\nline 2\nline 3\nline 4")
        // Delete from line 1 col 4 to line 3 col 4
        buffer.delete(TextRange(TextPosition(0, 4), TextPosition(2, 4)))
        assertEquals(2, buffer.lineCount)
        assertEquals("line 3", buffer.getLine(0))
        assertEquals("line 4", buffer.getLine(1))
    }

    @Test
    fun testOffsetAndPositionConversions() {
        val buffer = TextBuffer("abc\ndefgh\n12")
        // 'a' = 0, 'b' = 1, 'c' = 2, '\n' = 3
        // 'd' = 4, 'e' = 5, 'f' = 6, 'g' = 7, 'h' = 8, '\n' = 9
        // '1' = 10, '2' = 11
        assertEquals(TextPosition(0, 0), buffer.offsetToPosition(0))
        assertEquals(TextPosition(0, 3), buffer.offsetToPosition(3))
        assertEquals(TextPosition(1, 0), buffer.offsetToPosition(4))
        assertEquals(TextPosition(1, 2), buffer.offsetToPosition(6))
        assertEquals(TextPosition(2, 2), buffer.offsetToPosition(12))

        assertEquals(0, buffer.positionToOffset(TextPosition(0, 0)))
        assertEquals(4, buffer.positionToOffset(TextPosition(1, 0)))
        assertEquals(6, buffer.positionToOffset(TextPosition(1, 2)))
        assertEquals(12, buffer.positionToOffset(TextPosition(2, 2)))
    }

    @Test
    fun testUndoRedoManager() {
        val buffer = TextBuffer("initial")
        val undoManager = UndoRedoManager(buffer)

        assertFalse(undoManager.canUndo)
        assertFalse(undoManager.canRedo)

        buffer.insert(TextPosition(0, 7), " text")
        undoManager.flushBatch()
        assertTrue(undoManager.canUndo)
        assertEquals("initial text", buffer.getText())

        undoManager.undo()
        assertEquals("initial", buffer.getText())
        assertTrue(undoManager.canRedo)

        undoManager.redo()
        assertEquals("initial text", buffer.getText())
    }
}
