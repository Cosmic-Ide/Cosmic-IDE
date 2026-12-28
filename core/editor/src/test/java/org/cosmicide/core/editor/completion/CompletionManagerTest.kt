package org.cosmicide.core.editor.completion

import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.core.editor.state.EditorState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompletionManagerTest {

    @Test
    fun testCompletionPrefixFilteringAndInsertion() {
        val buffer = TextBuffer("val msg = pr")
        val state = EditorState(buffer)
        state.setCursor(TextPosition(0, 12)) // cursor at "pr"

        val items = listOf(
            CompletionItem(label = "print", kind = CompletionItemKind.Function, insertText = "print()"),
            CompletionItem(label = "println", kind = CompletionItemKind.Function, insertText = "println()"),
            CompletionItem(label = "profile", kind = CompletionItemKind.Variable),
            CompletionItem(label = "format", kind = CompletionItemKind.Function)
        )

        val manager = state.completionManager
        manager.show(items, TextPosition(0, 10)) // anchor at 'p'

        assertTrue(manager.isVisible)
        assertEquals("pr", manager.prefix)
        assertEquals(3, manager.filteredItems.size) // print, println, profile
        assertEquals("print", manager.filteredItems[0].label)

        // Select next item
        manager.selectNext()
        assertEquals(1, manager.selectedIndex)
        assertEquals("println", manager.filteredItems[manager.selectedIndex].label)

        // Apply selected item
        val applied = manager.applySelected()
        assertTrue(applied)
        assertFalse(manager.isVisible)

        // Buffer should now have "val msg = println()"
        assertEquals("val msg = println()", state.buffer.getText())
        assertEquals(TextPosition(0, 19), state.cursorPosition)
    }

    @Test
    fun testCompletionDismissOnNewlineOrMismatch() {
        val buffer = TextBuffer("abc")
        val state = EditorState(buffer)
        state.setCursor(TextPosition(0, 2))

        val manager = state.completionManager
        manager.show(listOf(CompletionItem("abcd")), TextPosition(0, 0))
        assertTrue(manager.isVisible)

        // Move cursor to another line
        state.setCursor(TextPosition(0, 0))
        manager.dismiss()
        assertFalse(manager.isVisible)
    }

    @Test
    fun testPreselectedItemSelection() {
        val buffer = TextBuffer("get")
        val state = EditorState(buffer)
        state.setCursor(TextPosition(0, 3))

        val items = listOf(
            CompletionItem(label = "get", kind = CompletionItemKind.Function),
            CompletionItem(label = "getSize", kind = CompletionItemKind.Function, isPreselected = true),
            CompletionItem(label = "getTime", kind = CompletionItemKind.Function)
        )

        val manager = state.completionManager
        manager.show(items, TextPosition(0, 0))
        assertTrue(manager.isVisible)
        assertEquals(1, manager.selectedIndex)
        assertEquals("getSize", manager.filteredItems[manager.selectedIndex].label)
    }

    @Test
    fun testTouchSelectIndexWithoutDismiss() {
        val buffer = TextBuffer("foo")
        val state = EditorState(buffer)
        state.setCursor(TextPosition(0, 3))

        val items = listOf(
            CompletionItem(label = "foo1"),
            CompletionItem(label = "foo2"),
            CompletionItem(label = "foo3")
        )

        val manager = state.completionManager
        manager.show(items, TextPosition(0, 0))
        assertEquals(0, manager.selectedIndex)

        // User taps index 2 on touch screen to inspect details
        manager.selectIndex(2)
        assertEquals(2, manager.selectedIndex)
        assertTrue(manager.isVisible)
        assertEquals("foo3", manager.filteredItems[2].label)
    }

    @Test
    fun testBufferDeleteRemovingCursorLineDismissesWithoutCrash() {
        val buffer = TextBuffer("first\nsecond")
        val state = EditorState(buffer)
        state.setCursor(TextPosition(1, 0))

        val manager = state.completionManager
        manager.show(listOf(CompletionItem("second")), TextPosition(1, 0))
        assertTrue(manager.isVisible)

        // Mimic CodeEditor deleting the newline before updating state.cursorPosition
        state.buffer.delete(TextRange(TextPosition(0, 5), TextPosition(1, 0)))

        assertFalse(manager.isVisible)
    }
}
