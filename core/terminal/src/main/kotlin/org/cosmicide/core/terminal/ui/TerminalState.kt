/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.ui

import android.graphics.Typeface
import android.view.KeyEvent
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.cosmicide.core.terminal.emulator.TerminalEmulator
import org.cosmicide.core.terminal.emulator.TerminalKeyEncoder
import org.cosmicide.core.terminal.model.TerminalColorScheme
import org.cosmicide.core.terminal.model.TerminalRow
import org.cosmicide.core.terminal.model.TerminalStyle
import kotlin.concurrent.withLock
import kotlin.math.floor

data class TerminalSelection(
    val startRow: Int,
    val startCol: Int,
    val endRow: Int,
    val endCol: Int
) {
    fun normalized(): TerminalSelection {
        return if (startRow < endRow || (startRow == endRow && startCol <= endCol)) {
            this
        } else {
            TerminalSelection(endRow, endCol, startRow, startCol)
        }
    }
}

interface TerminalInputSink {
    fun sendBytes(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size)
    fun sendText(text: String) = sendBytes(text.toByteArray(Charsets.UTF_8))
    fun onTerminalResize(columns: Int, rows: Int)
    fun onUserInputActivity() {}
}

/**
 * Compose state holder bridging [TerminalEmulator] with [TerminalView].
 */
@Stable
class TerminalState(
    val emulator: TerminalEmulator,
    val inputSink: TerminalInputSink,
    initialColorScheme: TerminalColorScheme = TerminalColorScheme.defaultDark(),
    initialTypeface: Typeface? = Typeface.MONOSPACE,
    initialTextSizeDp: Int = 14
) {
    var colorScheme: TerminalColorScheme by mutableStateOf(initialColorScheme)
    var typeface: Typeface? by mutableStateOf(initialTypeface)
    var textSizeDp: Int by mutableIntStateOf(initialTextSizeDp)

    var ctrlLatched: Boolean by mutableStateOf(false)
    var altLatched: Boolean by mutableStateOf(false)

    /** Incremented on coalesced frame notifications to invalidate Canvas draws. */
    var frameTick: Int by mutableIntStateOf(0)

    /** Number of rows scrolled upward into scrollback history (0 = pinned to bottom). */
    var scrollOffsetRows: Float by mutableFloatStateOf(0f)

    var selection: TerminalSelection? by mutableStateOf(null)
    var isFocused: Boolean by mutableStateOf(false)
    var cursorBlinkVisible: Boolean by mutableStateOf(true)
    var showCursorActivityTick: Int by mutableIntStateOf(0)

    fun invalidateFrame() {
        frameTick++
        // Clamp scroll offset if scrollback was cleared or alternate screen entered
        emulator.lock.withLock {
            val maxScroll = if (emulator.isAlternateScreen) 0f else emulator.activeBuffer.scrollbackCount.toFloat()
            if (scrollOffsetRows > maxScroll) {
                scrollOffsetRows = maxScroll
            }
        }
    }

    fun updateColorScheme(scheme: TerminalColorScheme) {
        colorScheme = scheme
        emulator.lock.withLock {
            emulator.colorScheme = scheme
        }
        frameTick++
    }

    fun scrollByPixels(deltaYPx: Float, cellHeightPx: Float): Float {
        if (cellHeightPx <= 0f) return 0f
        val maxScroll = emulator.lock.withLock {
            if (emulator.isAlternateScreen) 0f else emulator.activeBuffer.scrollbackCount.toFloat()
        }
        if (maxScroll <= 0f) {
            scrollOffsetRows = 0f
            return 0f
        }
        val prev = scrollOffsetRows
        val next = (prev + deltaYPx / cellHeightPx).coerceIn(0f, maxScroll)
        scrollOffsetRows = next
        return (next - prev) * cellHeightPx
    }

    fun scrollToBottom() {
        scrollOffsetRows = 0f
    }

    fun isScrolledToBottom(): Boolean = scrollOffsetRows <= 0.01f

    fun clearSelection() {
        selection = null
    }

    fun selectAll() {
        emulator.lock.withLock {
            val buf = emulator.activeBuffer
            if (buf.totalRows == 0 || buf.columns == 0) return
            selection = TerminalSelection(
                startRow = 0,
                startCol = 0,
                endRow = buf.totalRows - 1,
                endCol = buf.columns - 1
            )
        }
    }

    fun startWordSelectionAt(transcriptRow: Int, col: Int) {
        emulator.lock.withLock {
            val buf = emulator.activeBuffer
            val r = transcriptRow.coerceIn(0, (buf.totalRows - 1).coerceAtLeast(0))
            val row = buf.transcriptRow(r) ?: return
            val c = col.coerceIn(0, (row.columns - 1).coerceAtLeast(0))

            var start = c
            var end = c
            val centerChar = row.chars[c]
            val isCenterSpace = centerChar == TerminalRow.SPACE_CODEPOINT && !TerminalStyle.isWideContinuation(row.styles[c])

            if (!isCenterSpace) {
                while (start > 0) {
                    val prevChar = row.chars[start - 1]
                    val prevStyle = row.styles[start - 1]
                    if (prevChar == TerminalRow.SPACE_CODEPOINT && !TerminalStyle.isWideContinuation(prevStyle)) break
                    if (isWordBreakChar(prevChar)) break
                    start--
                }
                while (end < row.columns - 1) {
                    val nextChar = row.chars[end + 1]
                    val nextStyle = row.styles[end + 1]
                    if (nextChar == TerminalRow.SPACE_CODEPOINT && !TerminalStyle.isWideContinuation(nextStyle)) break
                    if (isWordBreakChar(nextChar)) break
                    end++
                }
            }
            selection = TerminalSelection(r, start, r, end)
        }
    }

    /**
     * Prepares [selection] for dragging either the start or end handle by pinning the
     * opposite normalized endpoint in `(startRow, startCol)` and moving `(endRow, endCol)`
     * with the pointer, so crossing past the anchor flips cleanly without swapping handles.
     */
    fun beginSelectionHandleDrag(isStartHandle: Boolean) {
        val norm = selection?.normalized() ?: return
        selection = if (isStartHandle) {
            TerminalSelection(
                startRow = norm.endRow,
                startCol = norm.endCol,
                endRow = norm.startRow,
                endCol = norm.startCol
            )
        } else {
            norm
        }
    }

    fun updateSelectionFocus(transcriptRow: Int, col: Int) {
        val current = selection ?: return
        val maxRow = emulator.lock.withLock { (emulator.activeBuffer.totalRows - 1).coerceAtLeast(0) }
        val maxCol = emulator.lock.withLock { (emulator.columns - 1).coerceAtLeast(0) }
        val r = transcriptRow.coerceIn(0, maxRow)
        val c = col.coerceIn(0, maxCol)
        if (current.endRow == r && current.endCol == c) return
        selection = current.copy(endRow = r, endCol = c)
    }

    fun updateSelectionHandle(isStartHandle: Boolean, transcriptRow: Int, col: Int) {
        val current = selection ?: return
        val maxRow = emulator.lock.withLock { (emulator.activeBuffer.totalRows - 1).coerceAtLeast(0) }
        val maxCol = emulator.lock.withLock { (emulator.columns - 1).coerceAtLeast(0) }
        val r = transcriptRow.coerceIn(0, maxRow)
        val c = col.coerceIn(0, maxCol)

        selection = if (isStartHandle) {
            current.copy(startRow = r, startCol = c)
        } else {
            current.copy(endRow = r, endCol = c)
        }
    }

    fun selectedText(): String {
        val sel = selection?.normalized() ?: return ""
        return emulator.lock.withLock {
            emulator.activeBuffer.extractText(sel.startRow, sel.startCol, sel.endRow, sel.endCol)
        }
    }

    fun detectUrlInSelectionOrAt(transcriptRow: Int, col: Int): String? {
        return emulator.lock.withLock {
            emulator.activeBuffer.detectUrlAt(transcriptRow, col)
        }
    }

    fun detectSelectedUrl(): String? {
        val sel = selection?.normalized() ?: return null
        val text = selectedText().trim()
        if (text.startsWith("http://") || text.startsWith("https://") || text.startsWith("file://")) {
            return text.lineSequence().firstOrNull()?.trim()
        }
        return detectUrlInSelectionOrAt(sel.startRow, sel.startCol)
    }

    fun sendCodePoint(codePoint: Int, ctrlDown: Boolean = false, altDown: Boolean = false) {
        val ctrl = ctrlDown || ctrlLatched
        val alt = altDown || altLatched
        val bytes = TerminalKeyEncoder.encodeCodePoint(codePoint, ctrl, alt)
        clearLatchedModifiers()
        scrollToBottom()
        markCursorActive()
        inputSink.sendBytes(bytes)
    }

    fun sendText(text: String) {
        if (text.isEmpty()) return
        val ctrl = ctrlLatched
        val alt = altLatched
        clearLatchedModifiers()
        scrollToBottom()
        markCursorActive()

        if (!ctrl && !alt) {
            inputSink.sendText(text)
            return
        }

        // Apply latched Ctrl/Alt to first code point, then send remainder normally
        val firstCp = text.codePointAt(0)
        val firstLen = Character.charCount(firstCp)
        inputSink.sendBytes(TerminalKeyEncoder.encodeCodePoint(firstCp, ctrl, alt))
        if (firstLen < text.length) {
            inputSink.sendText(text.substring(firstLen))
        }
    }

    fun sendKeyCode(
        keyCode: Int,
        ctrlPressed: Boolean = false,
        altPressed: Boolean = false,
        shiftPressed: Boolean = false
    ): Boolean {
        val ctrl = ctrlPressed || ctrlLatched
        val alt = altPressed || altLatched
        val mod = TerminalKeyEncoder.modifierMask(ctrl, alt, shiftPressed)
        val (appCursor, appKeypad) = emulator.lock.withLock {
            emulator.applicationCursorKeys to emulator.applicationKeypad
        }
        val encoded = TerminalKeyEncoder.encodeKeyCode(keyCode, mod, appCursor, appKeypad) ?: return false
        clearLatchedModifiers()
        scrollToBottom()
        markCursorActive()
        inputSink.sendText(encoded)
        return true
    }

    fun handleHardwareKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val ctrl = event.isCtrlPressed || ctrlLatched
        val alt = event.isAltPressed || altLatched

        if (sendKeyCode(event.keyCode, ctrl, alt, event.isShiftPressed)) {
            return true
        }

        val cp = event.unicodeChar
        if (cp <= 0) return false
        sendCodePoint(cp, ctrl, alt)
        return true
    }

    fun sendPaste(text: String) {
        if (text.isEmpty()) return
        val bracketed = emulator.lock.withLock { emulator.bracketedPasteMode }
        val payload = TerminalKeyEncoder.encodePaste(text, bracketed)
        scrollToBottom()
        markCursorActive()
        inputSink.sendBytes(payload)
    }

    fun sendMouseClick(col0: Int, row0: Int) {
        val (mode, sgr) = emulator.lock.withLock {
            emulator.mouseTrackingMode to emulator.sgrMouseMode
        }
        if (mode == org.cosmicide.core.terminal.emulator.MouseTrackingMode.NONE) return
        val col1 = col0 + 1
        val row1 = row0 + 1
        TerminalKeyEncoder.encodeMouseEvent(0, col1, row1, pressed = true, sgrMode = sgr)?.let {
            inputSink.sendBytes(it)
        }
        TerminalKeyEncoder.encodeMouseEvent(0, col1, row1, pressed = false, sgrMode = sgr)?.let {
            inputSink.sendBytes(it)
        }
    }

    fun sendMouseWheel(up: Boolean, col0: Int, row0: Int) {
        val (mode, sgr, altScreen, altScroll) = emulator.lock.withLock {
            Quad(
                emulator.mouseTrackingMode,
                emulator.sgrMouseMode,
                emulator.isAlternateScreen,
                emulator.alternateScrollMode
            )
        }
        if (mode != org.cosmicide.core.terminal.emulator.MouseTrackingMode.NONE) {
            val button = if (up) 64 else 65
            TerminalKeyEncoder.encodeMouseEvent(button, col0 + 1, row0 + 1, pressed = true, sgrMode = sgr)?.let {
                inputSink.sendBytes(it)
            }
        } else if (altScreen && altScroll) {
            val keyCode = if (up) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
            sendKeyCode(keyCode)
        }
    }

    fun sendFocusEvent(focused: Boolean) {
        val enabled = emulator.lock.withLock { emulator.focusReportingMode }
        if (enabled) {
            inputSink.sendText(if (focused) "\u001B[I" else "\u001B[O")
        }
    }

    fun updateViewportSize(widthPx: Int, heightPx: Int, metrics: TerminalMetrics): Pair<Int, Int>? {
        if (widthPx <= 0 || heightPx <= 0) return null
        val cols = floor(widthPx / metrics.cellWidthPx).toInt().coerceAtLeast(4)
        val rows = floor(heightPx / metrics.cellHeightPx).toInt().coerceAtLeast(4)
        val changed = emulator.lock.withLock {
            emulator.columns != cols || emulator.rows != rows
        }
        if (changed) {
            inputSink.onTerminalResize(cols, rows)
        }
        return cols to rows
    }

    fun clearLatchedModifiers() {
        ctrlLatched = false
        altLatched = false
    }

    fun markCursorActive() {
        cursorBlinkVisible = true
        showCursorActivityTick++
        inputSink.onUserInputActivity()
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    companion object {
        private fun isWordBreakChar(cp: Int): Boolean {
            return cp == ' '.code || cp == '\t'.code || cp == '"'.code || cp == '\''.code ||
                cp == '('.code || cp == ')'.code || cp == '['.code || cp == ']'.code ||
                cp == '{'.code || cp == '}'.code || cp == '<'.code || cp == '>'.code ||
                cp == ';'.code || cp == ','.code
        }
    }
}
