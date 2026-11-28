package org.cosmicide.core.editor.key

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import org.cosmicide.core.editor.dsl.codeEditorOptions
import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.core.editor.ui.CodeEditorOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyBindingManagerTest {

    private fun dummyContext(state: EditorState, options: CodeEditorOptions = CodeEditorOptions.Default): EditorKeyContext {
        // Create a dummy key event without calling android.view methods
        val dummyKeyEvent = object : Any() {}
        val keyEvent = @Suppress("CAST_NEVER_SUCCEEDS") (dummyKeyEvent as? KeyEvent)
            ?: runCatching { KeyEvent(android.view.KeyEvent(0, 0)) }.getOrNull()
            ?: error("Cannot instantiate dummy")

        return EditorKeyContext(state, options, null, keyEvent)
    }

    @Test
    fun testKeyShortcutMatching() {
        val shortcut = KeyShortcut.ctrl(Key.S)
        assertTrue(shortcut.matches(Key.S, isCtrl = true))
        assertFalse(shortcut.matches(Key.S, isCtrl = false))
        assertFalse(shortcut.matches(Key.A, isCtrl = true))
        assertFalse(shortcut.matches(Key.S, isCtrl = true, isShift = true))
    }

    @Test
    fun testDefaultSelectAllAction() {
        val buffer = TextBuffer("Line 1\nLine 2")
        val state = EditorState(buffer)
        val manager = KeyBindingManager()

        val context = dummyContext(state)
        val handled = manager.handleKeyInput(
            key = Key.A,
            isCtrl = true,
            isShift = false,
            isAlt = false,
            isMeta = false,
            context = context
        )

        assertTrue(handled)
        assertTrue(state.hasSelection)
        assertEquals(TextPosition(0, 0), state.selection.start)
        assertEquals(TextPosition(1, 6), state.selection.end)
    }

    @Test
    fun testCustomKeyActionRegistration() {
        val buffer = TextBuffer("test content")
        val state = EditorState(buffer)
        var customExecuted = false

        val customAction = EditorKeyAction(
            id = "test.custom_save",
            name = "Custom Save",
            defaultShortcut = KeyShortcut.ctrl(Key.S),
            execute = {
                customExecuted = true
                true
            }
        )

        val options = codeEditorOptions {
            customKeyActions = listOf(customAction)
        }

        val manager = state.keyBindingManager
        options.customKeyActions.forEach { manager.registerAction(it) }

        val context = dummyContext(state, options)
        val handled = manager.handleKeyInput(
            key = Key.S,
            isCtrl = true,
            isShift = false,
            isAlt = false,
            isMeta = false,
            context = context
        )

        assertTrue(handled)
        assertTrue(customExecuted)
    }

    @Test
    fun testDuplicateAndMoveLineActions() {
        val buffer = TextBuffer("Line 1\nLine 2\nLine 3")
        val state = EditorState(buffer)
        state.setCursor(TextPosition(1, 2))
        val manager = state.keyBindingManager

        val context = dummyContext(state)

        // Duplicate Line 2 (Ctrl+D)
        val dupHandled = manager.handleKeyInput(
            key = Key.D,
            isCtrl = true,
            isShift = false,
            isAlt = false,
            isMeta = false,
            context = context
        )
        assertTrue(dupHandled)
        assertEquals("Line 1\nLine 2\nLine 2\nLine 3", buffer.getText())
        assertEquals(TextPosition(2, 2), state.cursorPosition)

        // Move Line Down (Alt+Down)
        val moveDownHandled = manager.handleKeyInput(
            key = Key.DirectionDown,
            isCtrl = false,
            isShift = false,
            isAlt = true,
            isMeta = false,
            context = context
        )
        assertTrue(moveDownHandled)
        assertEquals("Line 1\nLine 2\nLine 3\nLine 2", buffer.getText())
        assertEquals(TextPosition(3, 2), state.cursorPosition)
    }

    @Test
    fun testEnterInheritsIndentLevelAndExtraBlockIndent() {
        val buffer = TextBuffer("    val x = 10")
        val state = EditorState(buffer)
        state.setCursor(TextPosition(0, 15))
        val manager = state.keyBindingManager

        val context = dummyContext(state)

        // Press Enter at end of indented line -> should inherit "    " (4 spaces)
        val handled = manager.handleKeyInput(
            key = Key.Enter,
            isCtrl = false,
            isShift = false,
            isAlt = false,
            isMeta = false,
            context = context
        )
        assertTrue(handled)
        assertEquals("    val x = 10\n    ", buffer.getText())
        assertEquals(TextPosition(1, 4), state.cursorPosition)

        // Press Enter between { and } -> should split braces with extra indent
        val buffer2 = TextBuffer("    fun test() {}")
        val state2 = EditorState(buffer2)
        state2.setCursor(TextPosition(0, 16)) // right between { and }
        val context2 = dummyContext(state2)

        val handled2 = manager.handleKeyInput(
            key = Key.Enter,
            isCtrl = false,
            isShift = false,
            isAlt = false,
            isMeta = false,
            context = context2
        )
        assertTrue(handled2)
        assertEquals("    fun test() {\n        \n    }", buffer2.getText())
        assertEquals(TextPosition(1, 8), state2.cursorPosition)
    }
}
