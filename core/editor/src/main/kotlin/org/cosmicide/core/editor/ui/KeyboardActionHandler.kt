package org.cosmicide.core.editor.ui

import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.platform.ClipboardManager
import org.cosmicide.core.editor.key.EditorKeyContext
import org.cosmicide.core.editor.state.EditorState

/**
 * Dispatches key events to the [org.cosmicide.core.editor.key.KeyBindingManager].
 */
object KeyboardActionHandler {

    fun handleKeyEvent(
        event: KeyEvent,
        state: EditorState,
        options: CodeEditorOptions,
        clipboardManager: ClipboardManager?
    ): Boolean {
        val manager = options.keyBindingManager ?: state.keyBindingManager
        if (options.customKeyActions.isNotEmpty()) {
            options.customKeyActions.forEach { action ->
                manager.registerAction(action)
            }
        }
        val context = EditorKeyContext(state, options, clipboardManager, event)
        return manager.handleKeyEvent(context)
    }
}
