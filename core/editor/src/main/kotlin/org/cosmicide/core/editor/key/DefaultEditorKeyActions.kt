package org.cosmicide.core.editor.key

import android.content.ClipData
import androidx.compose.ui.input.key.Key
import org.cosmicide.core.editor.model.TextPosition

object DefaultEditorKeyActions {

    val SelectAll = EditorKeyAction(
        id = "editor.select_all",
        name = "Select All",
        defaultShortcut = KeyShortcut.ctrl(Key.A),
        execute = { ctx ->
            ctx.state.selectAll()
            true
        }
    )

    val Undo = EditorKeyAction(
        id = "editor.undo",
        name = "Undo",
        defaultShortcut = KeyShortcut.ctrl(Key.Z),
        isEnabled = { !it.options.readOnly },
        execute = { ctx ->
            ctx.state.undo()
            true
        }
    )

    val Redo = EditorKeyAction(
        id = "editor.redo",
        name = "Redo",
        defaultShortcut = KeyShortcut.ctrl(Key.Y),
        isEnabled = { !it.options.readOnly },
        execute = { ctx ->
            ctx.state.redo()
            true
        }
    )

    val RedoShift = EditorKeyAction(
        id = "editor.redo_shift",
        name = "Redo (Shift)",
        defaultShortcut = KeyShortcut.ctrlShift(Key.Z),
        isEnabled = { !it.options.readOnly },
        execute = { ctx ->
            ctx.state.redo()
            true
        }
    )

    val Copy = EditorKeyAction(
        id = "editor.copy",
        name = "Copy",
        defaultShortcut = KeyShortcut.ctrl(Key.C),
        execute = { ctx ->
            if (ctx.state.hasSelection && ctx.clipboardManager != null) {
                ctx.clipboardManager.let {
                    it.setPrimaryClip(ClipData.newPlainText("Cosmic IDE", ctx.state.selectedText))
                }
                true
            } else false
        }
    )

    val Cut = EditorKeyAction(
        id = "editor.cut",
        name = "Cut",
        defaultShortcut = KeyShortcut.ctrl(Key.X),
        isEnabled = { !it.options.readOnly },
        execute = { ctx ->
            if (ctx.state.hasSelection && ctx.clipboardManager != null) {
                ctx.clipboardManager.let {
                    it.setPrimaryClip(ClipData.newPlainText("Cosmic IDE", ctx.state.selectedText))
                }
                ctx.state.deleteBack()
                true
            } else false
        }
    )

    val Paste = EditorKeyAction(
        id = "editor.paste",
        name = "Paste",
        defaultShortcut = KeyShortcut.ctrl(Key.V),
        isEnabled = { !it.options.readOnly },
        execute = { ctx ->
            if (ctx.clipboardManager != null) {
                val text = ctx.clipboardManager.primaryClip?.getItemAt(0)?.text?.toString()
                if (!text.isNullOrEmpty()) {
                    ctx.state.insertText(text)
                    true
                } else false
            } else false
        }
    )

    val DuplicateLine = EditorKeyAction(
        id = "editor.duplicate_line",
        name = "Duplicate Line",
        defaultShortcut = KeyShortcut.ctrl(Key.D),
        isEnabled = { !it.options.readOnly },
        execute = { ctx ->
            val line = ctx.state.cursorPosition.line
            val lineText = ctx.state.buffer.getLine(line)
            ctx.state.buffer.insert(TextPosition(line, lineText.length), "\n$lineText")
            ctx.state.setCursor(TextPosition(line + 1, ctx.state.cursorPosition.column))
            true
        }
    )

    val DeleteLine = EditorKeyAction(
        id = "editor.delete_line",
        name = "Delete Line",
        defaultShortcut = KeyShortcut.ctrlShift(Key.K),
        isEnabled = { !it.options.readOnly },
        execute = { ctx ->
            val line = ctx.state.cursorPosition.line
            if (ctx.state.buffer.lineCount > 1) {
                if (line == ctx.state.buffer.lineCount - 1) {
                    val prevLen = ctx.state.buffer.getLineLength(line - 1)
                    val r = org.cosmicide.core.editor.model.TextRange(
                        TextPosition(line - 1, prevLen),
                        TextPosition(line, ctx.state.buffer.getLineLength(line))
                    )
                    ctx.state.buffer.delete(r)
                    ctx.state.setCursor(TextPosition(line - 1, ctx.state.cursorPosition.column.coerceAtMost(prevLen)))
                } else {
                    val r = org.cosmicide.core.editor.model.TextRange(
                        TextPosition(line, 0),
                        TextPosition(line + 1, 0)
                    )
                    ctx.state.buffer.delete(r)
                    val nextLen = ctx.state.buffer.getLineLength(line)
                    ctx.state.setCursor(TextPosition(line, ctx.state.cursorPosition.column.coerceAtMost(nextLen)))
                }
                true
            } else {
                ctx.state.buffer.replace(
                    org.cosmicide.core.editor.model.TextRange(TextPosition(0, 0), TextPosition(0, ctx.state.buffer.getLineLength(0))),
                    ""
                )
                ctx.state.setCursor(TextPosition(0, 0))
                true
            }
        }
    )

    val MoveLineUp = EditorKeyAction(
        id = "editor.move_line_up",
        name = "Move Line Up",
        defaultShortcut = KeyShortcut.alt(Key.DirectionUp),
        isEnabled = { !it.options.readOnly && it.state.cursorPosition.line > 0 },
        execute = { ctx ->
            val line = ctx.state.cursorPosition.line
            val curLineText = ctx.state.buffer.getLine(line)
            val prevLineText = ctx.state.buffer.getLine(line - 1)
            val range = org.cosmicide.core.editor.model.TextRange(
                TextPosition(line - 1, 0),
                TextPosition(line, curLineText.length)
            )
            ctx.state.buffer.replace(range, "$curLineText\n$prevLineText")
            ctx.state.setCursor(TextPosition(line - 1, ctx.state.cursorPosition.column.coerceAtMost(curLineText.length)))
            true
        }
    )

    val MoveLineDown = EditorKeyAction(
        id = "editor.move_line_down",
        name = "Move Line Down",
        defaultShortcut = KeyShortcut.alt(Key.DirectionDown),
        isEnabled = { !it.options.readOnly && it.state.cursorPosition.line < it.state.buffer.lineCount - 1 },
        execute = { ctx ->
            val line = ctx.state.cursorPosition.line
            val curLineText = ctx.state.buffer.getLine(line)
            val nextLineText = ctx.state.buffer.getLine(line + 1)
            val range = org.cosmicide.core.editor.model.TextRange(
                TextPosition(line, 0),
                TextPosition(line + 1, nextLineText.length)
            )
            ctx.state.buffer.replace(range, "$nextLineText\n$curLineText")
            ctx.state.setCursor(TextPosition(line + 1, ctx.state.cursorPosition.column.coerceAtMost(curLineText.length)))
            true
        }
    )

    val ToggleLineComment = EditorKeyAction(
        id = "editor.toggle_line_comment",
        name = "Toggle Line Comment",
        defaultShortcut = KeyShortcut.ctrl(Key.Slash),
        isEnabled = { !it.options.readOnly },
        execute = { ctx ->
            ctx.state.toggleLineComment()
            true
        }
    )

    val Unindent = EditorKeyAction(
        id = "editor.unindent",
        name = "Unindent",
        defaultShortcut = KeyShortcut.shift(Key.Tab),
        isEnabled = { !it.options.readOnly },
        execute = { ctx ->
            ctx.state.unindent(ctx.options.tabSize)
            true
        }
    )

    fun allDefaultActions(): List<EditorKeyAction> = listOf(
        SelectAll,
        Undo,
        Redo,
        RedoShift,
        Copy,
        Cut,
        Paste,
        DuplicateLine,
        DeleteLine,
        MoveLineUp,
        MoveLineDown,
        ToggleLineComment,
        Unindent
    )
}
