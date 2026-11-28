package org.cosmicide.core.editor.state

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import org.cosmicide.core.editor.folding.FoldingModel
import org.cosmicide.core.editor.layout.LineMetrics
import org.cosmicide.core.editor.model.TextBuffer
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.core.editor.model.UndoRedoManager
import org.cosmicide.core.editor.span.SpanManager
import androidx.compose.runtime.mutableIntStateOf
import kotlin.math.max

/**
 * State object controlling a Compose CodeEditor instance.
 */
@Stable
class EditorState(
    val buffer: TextBuffer,
    val foldingModel: FoldingModel = FoldingModel(buffer),
    val spanManager: SpanManager = SpanManager(buffer),
    val undoRedoManager: UndoRedoManager = UndoRedoManager(buffer),
    val gutterManager: org.cosmicide.core.editor.gutter.GutterManager = org.cosmicide.core.editor.gutter.GutterManager(buffer),
) {
    val completionManager = org.cosmicide.core.editor.completion.CompletionManager(this)
    val diagnosticManager = org.cosmicide.core.editor.diagnostic.DiagnosticManager(this)
    val inlayHintManager = org.cosmicide.core.editor.inlay.InlayHintManager(this)
    val keyBindingManager = org.cosmicide.core.editor.key.KeyBindingManager()

    init {
        buffer.addListener {
            completionManager.onCursorOrBufferChanged()
        }
    }

    var cursorPosition by mutableStateOf(TextPosition.Zero)
    var selection by mutableStateOf(TextRange.Zero)

    var scrollX by mutableFloatStateOf(0f)
    var scrollY by mutableFloatStateOf(0f)

    var maxContentWidth by mutableFloatStateOf(0f)
    var viewportWidth by mutableFloatStateOf(0f)
    var viewportHeight by mutableFloatStateOf(0f)

    var lineMetrics by mutableStateOf<LineMetrics?>(null)
    var isCursorBlinkingOn by mutableStateOf(value = true)

    var fontSize: TextUnit by mutableStateOf(14.sp)
    var fontFamily: FontFamily by mutableStateOf(FontFamily.Monospace)

    var lineSpacingMultiplier: Float by mutableFloatStateOf(1.0f)
    var lineSpacingExtra: Float by mutableFloatStateOf(0f)
    var spaceWidthMultiplier: Float by mutableFloatStateOf(1.0f)

    var isReadOnly: Boolean by mutableStateOf(value = false)

    var activeExecutionLine by mutableStateOf<Int?>(null)
    var activeExecutionLineColor by mutableStateOf(androidx.compose.ui.graphics.Color(0x33F9E2AF))
    var debugInlineValues by mutableStateOf<Map<Int, String>>(emptyMap())

    fun setDebugExecutionState(line: Int?, inlineValues: Map<Int, String> = emptyMap()) {
        activeExecutionLine = line
        debugInlineValues = inlineValues
        gutterManager.setExecutionLine(line)
    }

    fun zoomBy(factor: Float) {
        val current = fontSize.value
        val newSize = (current * factor).coerceIn(9f, 36f)
        fontSize = newSize.sp
    }

    // Version counter to trigger Compose recomposition on buffer mutations
    var contentVersion by mutableIntStateOf(0)
        private set

    init {
        buffer.addListener {
            contentVersion++
        }
    }

    val hasSelection: Boolean
        get() = !selection.isCollapsed

    val selectedText: String
        get() = if (hasSelection) buffer.getText(selection) else ""

    fun insertText(text: String) {
        if (hasSelection) {
            val newPos = buffer.replace(selection, text)
            setCursor(newPos)
        } else {
            val newPos = buffer.insert(cursorPosition, text)
            setCursor(newPos)
        }
    }

    /**
     * Inserts a newline inheriting the preceding line's indentation level,
     * adding an extra indent level if the line opens a block (e.g. ends with '{', ':', '(', '['),
     * and expanding between opening and closing delimiters (e.g. '{|}' -> '{\n    |\n}').
     */
    fun insertNewline(tabSize: Int = 4) {
        val curPos = cursorPosition
        val line = curPos.line
        val currentLineText = if (line in 0 until buffer.lineCount) buffer.getLine(line) else ""
        val col = curPos.column.coerceIn(0, currentLineText.length)

        val prefixBeforeCursor = currentLineText.substring(0, col)
        val suffixAfterCursor = currentLineText.substring(col)

        // Inherit base indentation: if current line has leading whitespace, use it;
        // if current line is blank, scan backwards to find the last non-empty line's indent
        val baseIndent = if (currentLineText.isNotBlank()) {
            currentLineText.takeWhile { it == ' ' || it == '\t' }
        } else {
            var found = ""
            for (prevLineIdx in (line - 1) downTo 0) {
                val prev = buffer.getLine(prevLineIdx)
                if (prev.isNotBlank()) {
                    found = prev.takeWhile { it == ' ' || it == '\t' }
                    break
                }
            }
            found
        }

        val indentUnit = if (baseIndent.contains('\t')) "\t" else " ".repeat(tabSize)

        val trimmedPrefix = prefixBeforeCursor.trimEnd()
        val opensBlock = trimmedPrefix.endsWith('{') ||
                trimmedPrefix.endsWith(':') ||
                trimmedPrefix.endsWith('(') ||
                trimmedPrefix.endsWith('[') ||
                foldingModel.getRegionStartingAt(line) != null

        val trimmedSuffix = suffixAfterCursor.trimStart()
        val isSplittingBraces = (trimmedPrefix.endsWith('{') && trimmedSuffix.startsWith('}')) ||
                (trimmedPrefix.endsWith('(') && trimmedSuffix.startsWith(')')) ||
                (trimmedPrefix.endsWith('[') && trimmedSuffix.startsWith(']'))

        if (isSplittingBraces) {
            val textToInsert = "\n$baseIndent$indentUnit\n$baseIndent"
            buffer.replace(selection, textToInsert)
            setCursor(TextPosition(curPos.line + 1, (baseIndent + indentUnit).length))
        } else {
            val extraIndent = if (opensBlock) indentUnit else ""
            val textToInsert = "\n$baseIndent$extraIndent"
            val newPos = buffer.replace(selection, textToInsert)
            setCursor(newPos)
        }
    }

    fun deleteSelection() {
        if (hasSelection) {
            val target = selection.normalized.start
            buffer.delete(selection)
            setCursor(target)
        }
    }

    fun deleteBack() {
        if (hasSelection) {
            val target = selection.normalized.start
            buffer.delete(selection)
            setCursor(target)
        } else {
            if (cursorPosition == TextPosition.Zero) return
            val col = cursorPosition.column
            val line = cursorPosition.line
            if (col > 0) {
                val delRange = TextRange(TextPosition(line, col - 1), cursorPosition)
                buffer.delete(delRange)
                setCursor(TextPosition(line, col - 1))
            } else if (line > 0) {
                // Join with previous line
                val prevLineLen = buffer.getLineLength(line - 1)
                val delRange = TextRange(TextPosition(line - 1, prevLineLen), cursorPosition)
                buffer.delete(delRange)
                setCursor(TextPosition(line - 1, prevLineLen))
            }
        }
    }

    fun deleteForward() {
        if (hasSelection) {
            val target = selection.normalized.start
            buffer.delete(selection)
            setCursor(target)
        } else {
            val line = cursorPosition.line
            val col = cursorPosition.column
            val lineLen = buffer.getLineLength(line)

            if (col < lineLen) {
                val delRange = TextRange(cursorPosition, TextPosition(line, col + 1))
                buffer.delete(delRange)
            } else if (line < (buffer.lineCount - 1)) {
                val delRange = TextRange(cursorPosition, TextPosition(line + 1, 0))
                buffer.delete(delRange)
            }
        }
    }

    fun setCursor(pos: TextPosition, extendSelection: Boolean = false) {
        val clamped = buffer.clampPosition(pos)
        cursorPosition = clamped
        selection = if (extendSelection) {
            TextRange(selection.start, clamped)
        } else {
            TextRange(clamped, clamped)
        }
        isCursorBlinkingOn = true
        completionManager.onCursorOrBufferChanged()
        diagnosticManager.onCursorPositionChanged(clamped)
    }

    fun selectAll() {
        val lastLine = (buffer.lineCount - 1).coerceAtLeast(0)
        val lastCol = buffer.getLineLength(lastLine)
        selection = TextRange(TextPosition.Zero, TextPosition(lastLine, lastCol))
        cursorPosition = selection.end
    }

    fun selectWordAt(pos: TextPosition) {
        val line = pos.line.coerceIn(0, (buffer.lineCount - 1).coerceAtLeast(0))
        val text = buffer.getLine(line)
        if (text.isEmpty()) {
            setCursor(TextPosition(line, 0))
            return
        }

        val col = pos.column.coerceIn(0, text.length)
        var start = col
        var end = col

        fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || (c == '_')

        if (start < text.length && isWordChar(text[start])) {
            while (start > 0 && isWordChar(text[start - 1])) start--
            while (end < text.length && isWordChar(text[end])) end++
        } else if (start > 0 && isWordChar(text[start - 1])) {
            start--
            while (start > 0 && isWordChar(text[start - 1])) start--
            while (end < text.length && isWordChar(text[end])) end++
        }

        selection = TextRange(TextPosition(line, start), TextPosition(line, end))
        cursorPosition = selection.end
    }

    private val selectionHistory = mutableListOf<TextRange>()

    fun expandSelection() {
        if (!hasSelection) {
            selectWordAt(cursorPosition)
            if (hasSelection) {
                selectionHistory.add(selection)
            }
            return
        }

        val cur = selection.normalized
        selectionHistory.add(cur)

        val fullText = buffer.getText()
        val startOff = buffer.positionToOffset(cur.start)
        val endOff = buffer.positionToOffset(cur.end)

        // 1. Try expanding to enclosing quotes or brackets
        val openDelims = "([{\"'`"
        val closeDelims = ")]}\"'`"

        var bestStart = -1
        var bestEnd = -1

        for (i in (startOff - 1) downTo 0) {
            val ch = fullText[i]
            val delimIdx = openDelims.indexOf(ch)
            if (delimIdx >= 0) {
                val matchingClose = closeDelims[delimIdx]
                val closePos = fullText.indexOf(matchingClose, endOff)
                if (closePos != -1) {
                    bestStart = i
                    bestEnd = closePos + 1
                    break
                }
            }
        }

        if (bestStart != -1 && bestEnd != -1) {
            val newRange = TextRange(buffer.offsetToPosition(bestStart), buffer.offsetToPosition(bestEnd))
            if (newRange != cur) {
                selection = newRange
                cursorPosition = selection.end
                return
            }
        }

        // 2. Expand to full line
        val lineStart = TextPosition(cur.start.line, 0)
        val lineEnd = TextPosition(cur.end.line, buffer.getLineLength(cur.end.line))
        val lineRange = TextRange(lineStart, lineEnd)
        if (lineRange != cur) {
            selection = lineRange
            cursorPosition = selection.end
            return
        }

        // 3. Expand to full file
        selectAll()
    }

    fun shrinkSelection(): Boolean {
        val prev = selectionHistory.removeLastOrNull() ?: return false
        selection = prev
        cursorPosition = prev.end
        return true
    }

    val canUndo: Boolean get() = undoRedoManager.canUndo
    val canRedo: Boolean get() = undoRedoManager.canRedo

    fun foldAll() = foldingModel.collapseAll()
    fun unfoldAll() = foldingModel.expandAll()

    fun jumpToLine(line: Int) {
        val target = line.coerceIn(0, (buffer.lineCount - 1).coerceAtLeast(0))
        setCursor(TextPosition(target, 0))
    }

    fun undo() {
        undoRedoManager.undo()?.let { setCursor(it) }
    }

    fun redo() {
        undoRedoManager.redo()?.let { setCursor(it) }
    }

    fun scrollToCursor(gutterWidth: Float, renderer: org.cosmicide.core.editor.ui.CodeEditorRenderer? = null) {
        val metrics = lineMetrics ?: return
        val visualLine = foldingModel.physicalToVisual(cursorPosition.line)
        val cursorY = visualLine * metrics.lineHeight
        val layout = renderer?.getLineLayout(cursorPosition.line)
        val maxOffset = layout?.layoutInput?.text?.length ?: -1
        val cursorX = if (layout != null && cursorPosition.column in 0..maxOffset) {
            layout.getHorizontalPosition(cursorPosition.column, usePrimaryDirection = true)
        } else {
            cursorPosition.column * metrics.charWidth
        }

        // Vertical scroll containment
        if (cursorY < scrollY) {
            scrollY = cursorY
        } else if (cursorY + metrics.lineHeight > scrollY + viewportHeight) {
            scrollY = cursorY + metrics.lineHeight - viewportHeight
        }

        // Horizontal scroll containment
        val codeViewportWidth = max(50f, viewportWidth - gutterWidth)
        if (cursorX < scrollX) {
            scrollX = max(0f, cursorX - 50f)
        } else if (cursorX + 20f > scrollX + codeViewportWidth) {
            scrollX = cursorX + 20f - codeViewportWidth
        }
    }

    fun scrollToPosition(pos: TextPosition, center: Boolean = false) {
        setCursor(pos)
        val metrics = lineMetrics ?: return
        val visualLine = foldingModel.physicalToVisual(cursorPosition.line)
        val targetY = visualLine * metrics.lineHeight
        if (center && viewportHeight > 0f) {
            scrollY = max(0f, targetY - (viewportHeight / 2f))
        } else {
            if (targetY < scrollY) {
                scrollY = targetY
            } else if (targetY + metrics.lineHeight > scrollY + viewportHeight) {
                scrollY = targetY + metrics.lineHeight - viewportHeight
            }
        }
    }
}

@Composable
fun rememberCodeEditorState(
    initialText: String = "",
): EditorState {
    return remember {
        val buffer = TextBuffer(initialText)
        EditorState(buffer)
    }
}
