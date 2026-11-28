package org.cosmicide.core.editor.key

import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.platform.ClipboardManager
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.core.editor.ui.CodeEditorOptions

/**
 * Execution context provided to an [EditorKeyAction].
 */
data class EditorKeyContext(
    val state: EditorState,
    val options: CodeEditorOptions,
    val clipboardManager: ClipboardManager?,
    val event: KeyEvent
)

/**
 * Represents an action that can be executed in response to a keyboard shortcut.
 */
data class EditorKeyAction(
    val id: String,
    val name: String,
    val defaultShortcut: KeyShortcut? = null,
    val isEnabled: (EditorKeyContext) -> Boolean = { true },
    val execute: (EditorKeyContext) -> Boolean
)
