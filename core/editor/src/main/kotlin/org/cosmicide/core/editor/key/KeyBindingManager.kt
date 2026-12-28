package org.cosmicide.core.editor.key

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import org.cosmicide.core.editor.model.TextPosition
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Manages key actions and shortcut bindings for the editor.
 * Allows custom shortcuts, actions, and custom key event listeners to be registered.
 */
class KeyBindingManager {

    private val actions = ConcurrentHashMap<String, EditorKeyAction>()
    private val keyBindings = CopyOnWriteArrayList<Pair<KeyShortcut, String>>()
    private val customHandlers = CopyOnWriteArrayList<(EditorKeyContext) -> Boolean>()

    init {
        registerDefaultActions()
    }

    private fun registerDefaultActions() {
        DefaultEditorKeyActions.allDefaultActions().forEach { action ->
            registerAction(action)
        }
    }

    /**
     * Registers a new or custom action. If [action.defaultShortcut] is present,
     * it binds the shortcut automatically unless already bound.
     */
    fun registerAction(action: EditorKeyAction, bindDefaultShortcut: Boolean = true) {
        actions[action.id] = action
        if (bindDefaultShortcut && action.defaultShortcut != null) {
            bind(action.defaultShortcut, action.id)
        }
    }

    /**
     * Binds a shortcut to an action ID.
     */
    fun bind(shortcut: KeyShortcut, actionId: String) {
        keyBindings.removeAll { it.first == shortcut }
        keyBindings.add(0, shortcut to actionId)
    }

    /**
     * Unbinds the given shortcut.
     */
    fun unbind(shortcut: KeyShortcut) {
        keyBindings.removeAll { it.first == shortcut }
    }

    /**
     * Finds action by ID.
     */
    fun getAction(actionId: String): EditorKeyAction? = actions[actionId]

    /**
     * Returns all registered actions.
     */
    fun getActions(): Map<String, EditorKeyAction> = actions.toMap()

    /**
     * Executes the action with the given ID directly if enabled.
     */
    fun executeAction(actionId: String, context: EditorKeyContext): Boolean {
        val action = actions[actionId] ?: return false
        if (!action.isEnabled(context)) return false
        return action.execute(context)
    }

    /**
     * Adds a custom key handler that runs before mapped actions.
     * Return true to consume the key event.
     */
    fun addCustomHandler(handler: (EditorKeyContext) -> Boolean) {
        customHandlers.add(0, handler)
    }

    /**
     * Removes a previously registered custom handler.
     */
    fun removeCustomHandler(handler: (EditorKeyContext) -> Boolean) {
        customHandlers.remove(handler)
    }

    /**
     * Dispatches key input by explicit key parameters and context.
     */
    fun handleKeyInput(
        key: Key,
        isCtrl: Boolean,
        isShift: Boolean,
        isAlt: Boolean,
        isMeta: Boolean,
        context: EditorKeyContext
    ): Boolean {
        // 1. Completion popup navigation
        if (context.state.completionManager.isVisible) {
            when (key) {
                Key.DirectionUp -> {
                    context.state.completionManager.selectPrevious()
                    return true
                }
                Key.DirectionDown -> {
                    context.state.completionManager.selectNext()
                    return true
                }
                Key.Enter, Key.NumPadEnter, Key.Tab -> {
                    if (context.state.completionManager.applySelected()) {
                        return true
                    }
                }
                Key.Escape -> {
                    context.state.completionManager.dismiss()
                    return true
                }
            }
        }

        // 2. Custom handlers
        for (handler in customHandlers) {
            if (handler(context)) return true
        }

        // 3. Mapped action shortcuts
        for ((shortcut, actionId) in keyBindings) {
            if (shortcut.matches(key, isCtrl, isShift, isAlt, isMeta)) {
                val action = actions[actionId]
                if (action != null && action.isEnabled(context)) {
                    if (action.execute(context)) {
                        return true
                    }
                }
            }
        }

        // 4. Cursor navigation (arrows)
        when (key) {
            Key.DirectionLeft -> {
                val cur = context.state.cursorPosition
                if (cur.column > 0) {
                    context.state.setCursor(cur.copy(column = cur.column - 1), extendSelection = isShift)
                } else if (cur.line > 0) {
                    val prevLine = cur.line - 1
                    val prevLen = context.state.buffer.getLineLength(prevLine)
                    context.state.setCursor(TextPosition(prevLine, prevLen), extendSelection = isShift)
                }
                return true
            }
            Key.DirectionRight -> {
                val cur = context.state.cursorPosition
                val lineLen = context.state.buffer.getLineLength(cur.line)
                if (cur.column < lineLen) {
                    context.state.setCursor(cur.copy(column = cur.column + 1), extendSelection = isShift)
                } else if (cur.line < context.state.buffer.lineCount - 1) {
                    context.state.setCursor(TextPosition(cur.line + 1, 0), extendSelection = isShift)
                }
                return true
            }
            Key.DirectionUp -> {
                val cur = context.state.cursorPosition
                if (cur.line > 0) {
                    val prevLine = cur.line - 1
                    val prevLen = context.state.buffer.getLineLength(prevLine)
                    val newCol = cur.column.coerceIn(0, prevLen)
                    context.state.setCursor(TextPosition(prevLine, newCol), extendSelection = isShift)
                }
                return true
            }
            Key.DirectionDown -> {
                val cur = context.state.cursorPosition
                if (cur.line < context.state.buffer.lineCount - 1) {
                    val nextLine = cur.line + 1
                    val nextLen = context.state.buffer.getLineLength(nextLine)
                    val newCol = cur.column.coerceIn(0, nextLen)
                    context.state.setCursor(TextPosition(nextLine, newCol), extendSelection = isShift)
                }
                return true
            }
            Key.MoveHome -> {
                val cur = context.state.cursorPosition
                val lineText = context.state.buffer.getLine(cur.line)
                val firstNonWs = lineText.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
                val targetCol = if (cur.column == firstNonWs) 0 else firstNonWs
                context.state.setCursor(TextPosition(cur.line, targetCol), extendSelection = isShift)
                return true
            }
            Key.MoveEnd -> {
                val cur = context.state.cursorPosition
                val lineLen = context.state.buffer.getLineLength(cur.line)
                context.state.setCursor(TextPosition(cur.line, lineLen), extendSelection = isShift)
                return true
            }
        }

        if (context.options.readOnly) return false

        // 5. Standard Text Editing (Snippet navigation, Enter auto-indent, Tab, Backspace, Delete)
        when (key) {
            Key.Escape -> {
                if (context.state.snippetSessionManager.isActive) {
                    context.state.snippetSessionManager.cancel()
                    return true
                }
            }
            Key.Enter, Key.NumPadEnter -> {
                if (!isShift && !isCtrl && !isAlt && context.state.snippetSessionManager.nextTabstop()) {
                    return true
                }
                if (context.options.autoIndent) {
                    context.state.insertNewline(context.options.tabSize, context.options.useSpaces)
                } else {
                    context.state.insertText("\n")
                }
                return true
            }
            Key.Tab -> {
                if (!isShift && !isCtrl && !isAlt && context.state.snippetSessionManager.nextTabstop()) {
                    return true
                }
                if (isShift) {
                    context.state.unindent(context.options.tabSize)
                } else {
                    context.state.insertTab(context.options.tabSize, context.options.useSpaces)
                }
                return true
            }
            Key.Backspace -> {
                context.state.deleteBack(context.options.autoCloseBrackets)
                return true
            }
            Key.Delete -> {
                context.state.deleteForward()
                return true
            }
        }

        return false
    }

    /**
     * Dispatches the key event through completion navigation, custom handlers,
     * mapped action bindings, and standard navigation/editing.
     */
    fun handleKeyEvent(context: EditorKeyContext): Boolean {
        val isKeyDown = runCatching { context.event.type == KeyEventType.KeyDown }.getOrDefault(true)
        if (!isKeyDown) return false

        return runCatching {
            handleKeyInput(
                key = context.event.key,
                isCtrl = context.event.isCtrlPressed,
                isShift = context.event.isShiftPressed,
                isAlt = context.event.isAltPressed,
                isMeta = context.event.isMetaPressed,
                context = context
            )
        }.getOrDefault(false)
    }

    companion object {
        fun createDefault(): KeyBindingManager = KeyBindingManager()
    }
}
