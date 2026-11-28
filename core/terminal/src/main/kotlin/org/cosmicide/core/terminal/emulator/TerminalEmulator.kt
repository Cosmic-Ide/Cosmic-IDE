/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.emulator

import org.cosmicide.core.terminal.model.TerminalBuffer
import org.cosmicide.core.terminal.model.TerminalColorScheme
import org.cosmicide.core.terminal.model.TerminalRow
import org.cosmicide.core.terminal.model.TerminalStyle
import org.cosmicide.core.terminal.model.UnicodeWidth
import java.util.Base64
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

interface TerminalHostListener {
    fun writeToPty(data: ByteArray, offset: Int = 0, length: Int = data.size)
    fun onTitleChanged(title: String) {}
    fun onBell() {}
    fun onClipboardCopy(text: String) {}
    fun onCurrentDirectoryChanged(uri: String) {}
    fun onScreenDirty() {}
}

enum class MouseTrackingMode {
    NONE,
    X10,
    VT200,
    BUTTON_EVENT,
    ANY_EVENT
}

/**
 * Pure Kotlin VT100/VT220/xterm-256color/TrueColor terminal emulator.
 *
 * Designed for low-latency PTY streaming: byte parsing runs on the background I/O
 * thread under [lock], while the UI renders directly from the active [TerminalBuffer]
 * and receives coalesced [TerminalHostListener.onScreenDirty] notifications.
 */
class TerminalEmulator(
    initialColumns: Int,
    initialRows: Int,
    maxScrollbackRows: Int = DEFAULT_SCROLLBACK_ROWS,
    private val listener: TerminalHostListener,
    var colorScheme: TerminalColorScheme = TerminalColorScheme.defaultDark()
) {
    val lock = ReentrantLock()

    private val primaryBuffer = TerminalBuffer(initialColumns, initialRows, maxScrollbackRows)
    private val altBuffer = TerminalBuffer(
        initialColumns,
        initialRows,
        maxScrollbackRows = 0,
        graphemePool = primaryBuffer.graphemePool
    )

    var activeBuffer: TerminalBuffer = primaryBuffer
        private set

    var isAlternateScreen: Boolean = false
        private set

    var columns: Int = initialColumns.coerceAtLeast(1)
        private set

    var rows: Int = initialRows.coerceAtLeast(1)
        private set

    var cursorRow: Int = 0
        private set

    var cursorCol: Int = 0
        private set

    var cursorVisible: Boolean = true
        private set

    var cursorStyle: CursorStyle = CursorStyle()
        private set

    var applicationCursorKeys: Boolean = false
        private set

    var applicationKeypad: Boolean = false
        private set

    var bracketedPasteMode: Boolean = false
        private set

    var focusReportingMode: Boolean = false
        private set

    var mouseTrackingMode: MouseTrackingMode = MouseTrackingMode.NONE
        private set

    var sgrMouseMode: Boolean = false
        private set

    var alternateScrollMode: Boolean = true
        private set

    var synchronizedOutputMode: Boolean = false
        private set

    var currentTitle: String = ""
        private set

    var currentWorkingDirectoryUri: String = ""
        private set

    private var activeStyle: Long = TerminalStyle.DEFAULT
    private var currentHyperlinkId: Int = 0

    private var scrollTop: Int = 0
    private var scrollBottom: Int = rows - 1

    private var autoWrapMode: Boolean = true
    private var originMode: Boolean = false
    private var insertMode: Boolean = false
    private var lineFeedNewLineMode: Boolean = false
    private var wrapPending: Boolean = false
    private var zwjPending: Boolean = false
    private var lastPrintedChar: Int = TerminalRow.SPACE_CODEPOINT

    private var g0DecGraphics: Boolean = false
    private var g1DecGraphics: Boolean = false
    private var useG1Charset: Boolean = false

    private val primarySavedCursor = SavedCursor()
    private val altSavedCursor = SavedCursor()

    private var tabStops: BooleanArray = createDefaultTabStops(columns)

    private val utf8Decoder = Utf8Decoder()
    private var parseState: ParseState = ParseState.GROUND

    // Escape / CSI / OSC parsing scratch state (reused with zero per-sequence allocations)
    private var escIntermediate: Int = 0
    private val csiRawBuffer = StringBuilder(64)
    private var csiPrivateMarker: Char = '\u0000'
    private val csiIntermediate = StringBuilder(4)
    private val oscBuffer = StringBuilder(256)
    private var oscEscSeen: Boolean = false
    private var dcsEscSeen: Boolean = false

    private var pendingTitle: String? = null
    private var pendingClipboard: String? = null
    private var pendingCwd: String? = null
    private var pendingBell: Boolean = false
    private var dirtySinceSyncStart: Boolean = false

    fun processBytes(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size) {
        if (length <= 0) return

        var shouldNotifyDirty = false
        var titleEvent: String? = null
        var clipEvent: String? = null
        var cwdEvent: String? = null
        var bellEvent = false

        lock.withLock {
            val wasSync = synchronizedOutputMode
            utf8Decoder.decode(bytes, offset, length) { cp ->
                processCodePoint(cp)
            }

            titleEvent = pendingTitle.also { pendingTitle = null }
            clipEvent = pendingClipboard.also { pendingClipboard = null }
            cwdEvent = pendingCwd.also { pendingCwd = null }
            bellEvent = pendingBell.also { pendingBell = false }

            if (synchronizedOutputMode) {
                dirtySinceSyncStart = true
            } else {
                if (wasSync || dirtySinceSyncStart || length > 0) {
                    dirtySinceSyncStart = false
                    shouldNotifyDirty = true
                }
            }
        }

        titleEvent?.let(listener::onTitleChanged)
        clipEvent?.let(listener::onClipboardCopy)
        cwdEvent?.let(listener::onCurrentDirectoryChanged)
        if (bellEvent) listener.onBell()
        if (shouldNotifyDirty) listener.onScreenDirty()
    }

    fun resize(newColumns: Int, newRows: Int) {
        val targetCols = newColumns.coerceAtLeast(1)
        val targetRows = newRows.coerceAtLeast(1)
        var changed = false

        lock.withLock {
            if (targetCols == columns && targetRows == rows) return

            if (isAlternateScreen) {
                val altPacked = altBuffer.resize(
                    newCols = targetCols,
                    newRows = targetRows,
                    cursorRow = cursorRow,
                    cursorCol = cursorCol,
                    reflow = false,
                    eraseStyle = activeStyle
                )
                primaryBuffer.resize(
                    newCols = targetCols,
                    newRows = targetRows,
                    cursorRow = primarySavedCursor.row,
                    cursorCol = primarySavedCursor.col,
                    reflow = true,
                    eraseStyle = TerminalStyle.DEFAULT
                ).also { packed ->
                    primarySavedCursor.row = TerminalBuffer.unpackRow(packed)
                    primarySavedCursor.col = TerminalBuffer.unpackCol(packed)
                }
                cursorRow = TerminalBuffer.unpackRow(altPacked)
                cursorCol = TerminalBuffer.unpackCol(altPacked)
            } else {
                val primaryPacked = primaryBuffer.resize(
                    newCols = targetCols,
                    newRows = targetRows,
                    cursorRow = cursorRow,
                    cursorCol = cursorCol,
                    reflow = true,
                    eraseStyle = activeStyle
                )
                altBuffer.resize(
                    newCols = targetCols,
                    newRows = targetRows,
                    cursorRow = 0,
                    cursorCol = 0,
                    reflow = false,
                    eraseStyle = TerminalStyle.DEFAULT
                )
                cursorRow = TerminalBuffer.unpackRow(primaryPacked)
                cursorCol = TerminalBuffer.unpackCol(primaryPacked)
            }

            columns = targetCols
            rows = targetRows
            scrollTop = 0
            scrollBottom = rows - 1
            wrapPending = false
            tabStops = createDefaultTabStops(columns)
            changed = true
        }

        if (changed) listener.onScreenDirty()
    }

    fun reset(fullReset: Boolean = true) {
        lock.withLock {
            if (fullReset) {
                isAlternateScreen = false
                activeBuffer = primaryBuffer
                primaryBuffer.clearAll()
                altBuffer.clearAll()
                currentTitle = ""
                currentWorkingDirectoryUri = ""
            }
            cursorRow = 0
            cursorCol = 0
            cursorVisible = true
            cursorStyle = CursorStyle()
            activeStyle = TerminalStyle.DEFAULT
            currentHyperlinkId = 0
            scrollTop = 0
            scrollBottom = rows - 1
            autoWrapMode = true
            originMode = false
            insertMode = false
            lineFeedNewLineMode = false
            applicationCursorKeys = false
            applicationKeypad = false
            bracketedPasteMode = false
            focusReportingMode = false
            mouseTrackingMode = MouseTrackingMode.NONE
            sgrMouseMode = false
            alternateScrollMode = true
            synchronizedOutputMode = false
            wrapPending = false
            zwjPending = false
            g0DecGraphics = false
            g1DecGraphics = false
            useG1Charset = false
            primarySavedCursor.reset()
            altSavedCursor.reset()
            tabStops = createDefaultTabStops(columns)
            utf8Decoder.reset()
            parseState = ParseState.GROUND
        }
        listener.onScreenDirty()
    }

    private fun processCodePoint(cp: Int) {
        // C0 controls are always handled immediately except inside OSC/DCS strings where
        // BEL/ESC terminate and other controls are ignored.
        if (cp < 0x20 || cp == 0x7F) {
            when (parseState) {
                ParseState.OSC_STRING -> {
                    when (cp) {
                        0x07 -> finishOsc(terminatedByBel = true)
                        0x1B -> oscEscSeen = true
                        0x18, 0x1A -> {
                            oscBuffer.clear()
                            oscEscSeen = false
                            parseState = ParseState.GROUND
                        }
                    }
                    return
                }

                ParseState.DCS_IGNORE, ParseState.SOS_PM_APC_IGNORE -> {
                    when (cp) {
                        0x1B -> dcsEscSeen = true
                        0x18, 0x1A -> {
                            dcsEscSeen = false
                            parseState = ParseState.GROUND
                        }
                    }
                    return
                }

                else -> {
                    when (cp) {
                        0x18, 0x1A -> { // CAN / SUB
                            parseState = ParseState.GROUND
                            return
                        }

                        0x1B -> { // ESC
                            parseState = ParseState.ESCAPE
                            escIntermediate = 0
                            return
                        }

                        0x7F -> return // DEL ignored
                        else -> {
                            handleC0Control(cp)
                            return
                        }
                    }
                }
            }
        }

        when (parseState) {
            ParseState.GROUND -> printCodePoint(cp)
            ParseState.ESCAPE -> handleEscape(cp)
            ParseState.ESCAPE_INTERMEDIATE -> handleEscapeIntermediate(cp)
            ParseState.CSI_ENTRY -> handleCsiEntry(cp)
            ParseState.CSI_PARAM -> handleCsiParam(cp)
            ParseState.CSI_INTERMEDIATE -> handleCsiIntermediate(cp)
            ParseState.CSI_IGNORE -> {
                if (cp in 0x40..0x7E) parseState = ParseState.GROUND
            }

            ParseState.OSC_STRING -> {
                if (oscEscSeen) {
                    oscEscSeen = false
                    if (cp == '\\'.code) {
                        finishOsc(terminatedByBel = false)
                    } else {
                        // Unexpected char after ESC inside OSC: abort OSC and interpret as ESC
                        oscBuffer.clear()
                        parseState = ParseState.ESCAPE
                        escIntermediate = 0
                        handleEscape(cp)
                    }
                } else if (oscBuffer.length < MAX_OSC_LENGTH) {
                    oscBuffer.appendCodePoint(cp)
                }
            }

            ParseState.DCS_IGNORE, ParseState.SOS_PM_APC_IGNORE -> {
                if (dcsEscSeen) {
                    dcsEscSeen = false
                    if (cp == '\\'.code) {
                        parseState = ParseState.GROUND
                    } else {
                        parseState = ParseState.ESCAPE
                        escIntermediate = 0
                        handleEscape(cp)
                    }
                }
            }
        }
    }

    private fun handleC0Control(cp: Int) {
        when (cp) {
            0x07 -> pendingBell = true // BEL
            0x08 -> { // BS
                wrapPending = false
                zwjPending = false
                if (cursorCol > 0) cursorCol--
            }

            0x09 -> { // HT
                wrapPending = false
                zwjPending = false
                cursorCol = nextTabStop(cursorCol)
            }

            0x0A, 0x0B, 0x0C -> { // LF, VT, FF
                wrapPending = false
                zwjPending = false
                lineFeed()
                if (lineFeedNewLineMode) cursorCol = 0
            }

            0x0D -> { // CR
                wrapPending = false
                zwjPending = false
                cursorCol = 0
            }

            0x0E -> useG1Charset = true // SO
            0x0F -> useG1Charset = false // SI
        }
    }

    private fun handleEscape(cp: Int) {
        when (cp) {
            '['.code -> {
                csiRawBuffer.clear()
                csiPrivateMarker = '\u0000'
                csiIntermediate.clear()
                parseState = ParseState.CSI_ENTRY
            }

            ']'.code -> {
                oscBuffer.clear()
                oscEscSeen = false
                parseState = ParseState.OSC_STRING
            }

            'P'.code -> { // DCS
                dcsEscSeen = false
                parseState = ParseState.DCS_IGNORE
            }

            'X'.code, '^'.code, '_'.code -> { // SOS, PM, APC
                dcsEscSeen = false
                parseState = ParseState.SOS_PM_APC_IGNORE
            }

            in 0x20..0x2F -> {
                escIntermediate = cp
                parseState = ParseState.ESCAPE_INTERMEDIATE
            }

            '7'.code -> { // DECSC
                saveCursor()
                parseState = ParseState.GROUND
            }

            '8'.code -> { // DECRC
                restoreCursor()
                parseState = ParseState.GROUND
            }

            'D'.code -> { // IND
                wrapPending = false
                lineFeed()
                parseState = ParseState.GROUND
            }

            'E'.code -> { // NEL
                wrapPending = false
                lineFeed()
                cursorCol = 0
                parseState = ParseState.GROUND
            }

            'H'.code -> { // HTS
                if (cursorCol in tabStops.indices) tabStops[cursorCol] = true
                parseState = ParseState.GROUND
            }

            'M'.code -> { // RI (Reverse Index)
                wrapPending = false
                reverseIndex()
                parseState = ParseState.GROUND
            }

            'c'.code -> { // RIS (Full Reset)
                reset(fullReset = true)
            }

            '='.code -> { // DECKPAM
                applicationKeypad = true
                parseState = ParseState.GROUND
            }

            '>'.code -> { // DECKPNM
                applicationKeypad = false
                parseState = ParseState.GROUND
            }

            else -> parseState = ParseState.GROUND
        }
    }

    private fun handleEscapeIntermediate(cp: Int) {
        if (cp in 0x20..0x2F) {
            escIntermediate = cp
            return
        }
        when (escIntermediate) {
            '('.code -> g0DecGraphics = (cp == '0'.code)
            ')'.code -> g1DecGraphics = (cp == '0'.code)
            '#'.code -> {
                if (cp == '8'.code) { // DECALN: fill screen with 'E'
                    for (r in 0 until rows) {
                        val row = activeBuffer.screenRow(r)
                        for (c in 0 until columns) {
                            row.setCell(c, 'E'.code, TerminalStyle.DEFAULT)
                        }
                    }
                }
            }
        }
        parseState = ParseState.GROUND
    }

    private fun handleCsiEntry(cp: Int) {
        when (cp) {
            in '0'.code..'9'.code, ';'.code, ':'.code -> {
                csiRawBuffer.appendCodePoint(cp)
                parseState = ParseState.CSI_PARAM
            }

            '<'.code, '='.code, '>'.code, '?'.code -> {
                csiPrivateMarker = cp.toChar()
                parseState = ParseState.CSI_PARAM
            }

            in 0x20..0x2F -> {
                csiIntermediate.appendCodePoint(cp)
                parseState = ParseState.CSI_INTERMEDIATE
            }

            in 0x40..0x7E -> {
                executeCsi(cp.toChar())
                parseState = ParseState.GROUND
            }

            else -> parseState = ParseState.CSI_IGNORE
        }
    }

    private fun handleCsiParam(cp: Int) {
        when (cp) {
            in '0'.code..'9'.code, ';'.code, ':'.code -> {
                if (csiRawBuffer.length < MAX_CSI_LENGTH) {
                    csiRawBuffer.appendCodePoint(cp)
                }
            }

            in 0x20..0x2F -> {
                if (csiIntermediate.length < 4) csiIntermediate.appendCodePoint(cp)
                parseState = ParseState.CSI_INTERMEDIATE
            }

            in 0x40..0x7E -> {
                executeCsi(cp.toChar())
                parseState = ParseState.GROUND
            }

            else -> parseState = ParseState.CSI_IGNORE
        }
    }

    private fun handleCsiIntermediate(cp: Int) {
        when (cp) {
            in 0x20..0x2F -> {
                if (csiIntermediate.length < 4) csiIntermediate.appendCodePoint(cp)
            }

            in 0x40..0x7E -> {
                executeCsi(cp.toChar())
                parseState = ParseState.GROUND
            }

            else -> parseState = ParseState.CSI_IGNORE
        }
    }

    private fun printCodePoint(rawCp: Int) {
        val cp = if (isDecGraphicsActive() && rawCp in 0x5F..0x7E) {
            mapDecGraphics(rawCp)
        } else {
            rawCp
        }

        val width = UnicodeWidth.wcwidth(cp)
        if (width < 0) return

        if (width == 0) {
            // Combining / variation selector / ZWJ attaches to previous visible cell
            if (cp == 0x200D) {
                zwjPending = true
            }
            appendCombiningToPreviousCell(cp)
            return
        }

        if (zwjPending) {
            zwjPending = false
            appendCombiningToPreviousCell(cp)
            return
        }

        val effectiveWidth = if (width == 2 && columns >= 2) 2 else 1
        lastPrintedChar = cp

        if (wrapPending) {
            wrapPending = false
            if (autoWrapMode) {
                activeBuffer.screenRow(cursorRow).softWrapped = true
                lineFeed()
                cursorCol = 0
            }
        }

        if (effectiveWidth == 2 && cursorCol >= columns - 1) {
            if (autoWrapMode) {
                // Pad leftover right cell and wrap onto next line
                val row = activeBuffer.screenRow(cursorRow)
                row.clearRange(cursorCol, columns, activeStyle)
                row.softWrapped = true
                lineFeed()
                cursorCol = 0
            } else {
                cursorCol = (columns - 2).coerceAtLeast(0)
            }
        }

        val row = activeBuffer.screenRow(cursorRow)
        if (insertMode) {
            row.insertCells(cursorCol, effectiveWidth, activeStyle)
        } else {
            row.clearSplitWideAt(cursorCol)
            if (effectiveWidth == 2 && cursorCol + 1 < columns) {
                row.clearSplitWideAt(cursorCol + 1)
            }
        }

        val baseStyle = TerminalStyle.stripCellFlags(activeStyle)
        if (effectiveWidth == 2 && cursorCol + 1 < columns) {
            row.setCell(cursorCol, cp, baseStyle or TerminalStyle.FLAG_WIDE_CHAR, currentHyperlinkId)
            row.setCell(
                cursorCol + 1,
                TerminalRow.SPACE_CODEPOINT,
                baseStyle or TerminalStyle.FLAG_WIDE_CONTINUATION,
                currentHyperlinkId
            )
        } else {
            row.setCell(cursorCol, cp, baseStyle, currentHyperlinkId)
        }

        if (cursorCol + effectiveWidth >= columns) {
            cursorCol = columns - effectiveWidth
            wrapPending = autoWrapMode
        } else {
            cursorCol += effectiveWidth
        }
    }

    private fun appendCombiningToPreviousCell(cp: Int) {
        val targetRow = activeBuffer.screenRow(cursorRow)
        var targetCol = if (wrapPending) cursorCol else (cursorCol - 1).coerceAtLeast(0)
        if (TerminalStyle.isWideContinuation(targetRow.styles[targetCol]) && targetCol > 0) {
            targetCol--
        }
        val existing = targetRow.chars[targetCol]
        val combined = activeBuffer.graphemePool.appendToCell(existing, cp)
        targetRow.setCell(
            targetCol,
            combined,
            targetRow.styles[targetCol],
            targetRow.getHyperlinkId(targetCol)
        )
    }

    private fun executeCsi(finalChar: Char) {
        val intermediate = csiIntermediate.toString()

        if (csiPrivateMarker == '?') {
            executePrivateCsi(finalChar, intermediate)
            return
        }
        if (csiPrivateMarker == '>') {
            if (finalChar == 'c') { // DA2
                reply("\u001B[>41;300;0c")
            }
            return
        }
        if (csiPrivateMarker != '\u0000') return

        if (intermediate == " ") {
            if (finalChar == 'q') { // DECSCUSR
                cursorStyle = CursorStyle.fromDecscusr(parseSingleParam(0))
            }
            return
        }
        if (intermediate.isNotEmpty()) return

        when (finalChar) {
            'A' -> { // CUU
                wrapPending = false
                val n = parseSingleParam(1).coerceAtLeast(1)
                val minRow = if (cursorRow >= scrollTop) scrollTop else 0
                cursorRow = (cursorRow - n).coerceAtLeast(minRow)
            }

            'B', 'e' -> { // CUD / VPR
                wrapPending = false
                val n = parseSingleParam(1).coerceAtLeast(1)
                val maxRow = if (cursorRow <= scrollBottom) scrollBottom else rows - 1
                cursorRow = (cursorRow + n).coerceAtMost(maxRow)
            }

            'C', 'a' -> { // CUF / HPR
                wrapPending = false
                val n = parseSingleParam(1).coerceAtLeast(1)
                cursorCol = (cursorCol + n).coerceAtMost(columns - 1)
            }

            'D' -> { // CUB
                wrapPending = false
                val n = parseSingleParam(1).coerceAtLeast(1)
                cursorCol = (cursorCol - n).coerceAtLeast(0)
            }

            'E' -> { // CNL
                wrapPending = false
                val n = parseSingleParam(1).coerceAtLeast(1)
                val maxRow = if (cursorRow <= scrollBottom) scrollBottom else rows - 1
                cursorRow = (cursorRow + n).coerceAtMost(maxRow)
                cursorCol = 0
            }

            'F' -> { // CPL
                wrapPending = false
                val n = parseSingleParam(1).coerceAtLeast(1)
                val minRow = if (cursorRow >= scrollTop) scrollTop else 0
                cursorRow = (cursorRow - n).coerceAtLeast(minRow)
                cursorCol = 0
            }

            'G', '`' -> { // CHA / HPA
                wrapPending = false
                val col1 = parseSingleParam(1).coerceAtLeast(1)
                cursorCol = (col1 - 1).coerceIn(0, columns - 1)
            }

            'H', 'f' -> { // CUP / HVP
                wrapPending = false
                val (p1, p2) = parseTwoParams(1, 1)
                val row1 = p1.coerceAtLeast(1)
                val col1 = p2.coerceAtLeast(1)
                cursorRow = if (originMode) {
                    (scrollTop + row1 - 1).coerceIn(scrollTop, scrollBottom)
                } else {
                    (row1 - 1).coerceIn(0, rows - 1)
                }
                cursorCol = (col1 - 1).coerceIn(0, columns - 1)
            }

            'I' -> { // CHT
                wrapPending = false
                val n = parseSingleParam(1).coerceAtLeast(1)
                repeat(n) { cursorCol = nextTabStop(cursorCol) }
            }

            'J' -> { // ED
                val mode = parseSingleParam(0)
                when (mode) {
                    0 -> {
                        val row = activeBuffer.screenRow(cursorRow)
                        row.clearSplitWideAt(cursorCol)
                        row.clearRange(cursorCol, columns, activeStyle)
                        row.softWrapped = false
                        for (y in cursorRow + 1 until rows) {
                            activeBuffer.screenRow(y).clear(activeStyle)
                        }
                    }

                    1 -> {
                        for (y in 0 until cursorRow) {
                            activeBuffer.screenRow(y).clear(activeStyle)
                        }
                        val row = activeBuffer.screenRow(cursorRow)
                        row.clearSplitWideAt(cursorCol)
                        row.clearRange(0, cursorCol + 1, activeStyle)
                    }

                    2 -> activeBuffer.clearScreen(activeStyle)

                    3 -> {
                        activeBuffer.clearScrollback()
                        activeBuffer.clearScreen(activeStyle)
                    }
                }
            }

            'K' -> { // EL
                val mode = parseSingleParam(0)
                val row = activeBuffer.screenRow(cursorRow)
                when (mode) {
                    0 -> {
                        row.clearSplitWideAt(cursorCol)
                        row.clearRange(cursorCol, columns, activeStyle)
                        row.softWrapped = false
                    }

                    1 -> {
                        row.clearSplitWideAt(cursorCol)
                        row.clearRange(0, cursorCol + 1, activeStyle)
                    }

                    2 -> row.clear(activeStyle)
                }
            }

            'L' -> { // IL
                wrapPending = false
                if (cursorRow in scrollTop..scrollBottom) {
                    val n = parseSingleParam(1).coerceAtLeast(1)
                    activeBuffer.scrollDown(cursorRow, scrollBottom, n, activeStyle)
                    cursorCol = 0
                }
            }

            'M' -> { // DL
                wrapPending = false
                if (cursorRow in scrollTop..scrollBottom) {
                    val n = parseSingleParam(1).coerceAtLeast(1)
                    activeBuffer.scrollUp(cursorRow, scrollBottom, n, activeStyle)
                    cursorCol = 0
                }
            }

            'P' -> { // DCH
                val n = parseSingleParam(1).coerceAtLeast(1)
                activeBuffer.screenRow(cursorRow).deleteCells(cursorCol, n, activeStyle)
            }

            'S' -> { // SU
                val n = parseSingleParam(1).coerceAtLeast(1)
                activeBuffer.scrollUp(scrollTop, scrollBottom, n, activeStyle)
            }

            'T' -> { // SD
                val n = parseSingleParam(1).coerceAtLeast(1)
                activeBuffer.scrollDown(scrollTop, scrollBottom, n, activeStyle)
            }

            'X' -> { // ECH
                val n = parseSingleParam(1).coerceAtLeast(1)
                val row = activeBuffer.screenRow(cursorRow)
                val end = (cursorCol + n).coerceAtMost(columns)
                row.clearSplitWideAt(cursorCol)
                if (end < columns) row.clearSplitWideAt(end)
                row.clearRange(cursorCol, end, activeStyle)
            }

            'Z' -> { // CBT
                wrapPending = false
                val n = parseSingleParam(1).coerceAtLeast(1)
                repeat(n) { cursorCol = prevTabStop(cursorCol) }
            }

            '@' -> { // ICH
                val n = parseSingleParam(1).coerceAtLeast(1)
                activeBuffer.screenRow(cursorRow).insertCells(cursorCol, n, activeStyle)
            }

            'b' -> { // REP
                val n = parseSingleParam(1).coerceIn(1, columns * rows)
                repeat(n) { printCodePoint(lastPrintedChar) }
            }

            'c' -> { // DA1
                if (parseSingleParam(0) == 0) {
                    reply("\u001B[?62;22c")
                }
            }

            'd' -> { // VPA
                wrapPending = false
                val row1 = parseSingleParam(1).coerceAtLeast(1)
                cursorRow = if (originMode) {
                    (scrollTop + row1 - 1).coerceIn(scrollTop, scrollBottom)
                } else {
                    (row1 - 1).coerceIn(0, rows - 1)
                }
            }

            'g' -> { // TBC
                when (parseSingleParam(0)) {
                    0 -> if (cursorCol in tabStops.indices) tabStops[cursorCol] = false
                    3 -> tabStops.fill(false)
                }
            }

            'h' -> setStandardModes(enabled = true)
            'l' -> setStandardModes(enabled = false)
            'm' -> applySgr()

            'n' -> { // DSR
                when (parseSingleParam(0)) {
                    5 -> reply("\u001B[0n")
                    6 -> {
                        val reportedRow = if (originMode) (cursorRow - scrollTop + 1) else (cursorRow + 1)
                        reply("\u001B[$reportedRow;${cursorCol + 1}R")
                    }
                }
            }

            'r' -> { // DECSTBM
                val (p1, p2) = parseTwoParams(1, rows)
                val top = (if (p1 == 0) 1 else p1) - 1
                val bottom = (if (p2 == 0) rows else p2) - 1
                if (top < bottom && top in 0 until rows && bottom in 0 until rows) {
                    scrollTop = top
                    scrollBottom = bottom
                    wrapPending = false
                    cursorRow = if (originMode) scrollTop else 0
                    cursorCol = 0
                }
            }

            's' -> saveCursor()
            'u' -> restoreCursor()
        }
    }

    private fun executePrivateCsi(finalChar: Char, intermediate: String) {
        if (intermediate.isNotEmpty()) return
        when (finalChar) {
            'h' -> setDecPrivateModes(enabled = true)
            'l' -> setDecPrivateModes(enabled = false)
        }
    }

    private fun setStandardModes(enabled: Boolean) {
        forEachCsiParam { param ->
            when (param) {
                4 -> insertMode = enabled
                20 -> lineFeedNewLineMode = enabled
            }
        }
    }

    private fun setDecPrivateModes(enabled: Boolean) {
        forEachCsiParam { param ->
            when (param) {
                1 -> applicationCursorKeys = enabled
                6 -> {
                    originMode = enabled
                    cursorRow = if (enabled) scrollTop else 0
                    cursorCol = 0
                    wrapPending = false
                }

                7 -> autoWrapMode = enabled
                12 -> cursorStyle = cursorStyle.copy(blinking = enabled)
                25 -> cursorVisible = enabled

                47, 1047 -> switchAlternateScreen(enabled, saveRestoreCursor = false)
                1048 -> if (enabled) saveCursor() else restoreCursor()
                1049 -> switchAlternateScreen(enabled, saveRestoreCursor = true)

                1000 -> mouseTrackingMode = if (enabled) MouseTrackingMode.VT200 else MouseTrackingMode.NONE
                1002 -> mouseTrackingMode = if (enabled) MouseTrackingMode.BUTTON_EVENT else MouseTrackingMode.NONE
                1003 -> mouseTrackingMode = if (enabled) MouseTrackingMode.ANY_EVENT else MouseTrackingMode.NONE
                1004 -> focusReportingMode = enabled
                1006 -> sgrMouseMode = enabled
                1007 -> alternateScrollMode = enabled
                2004 -> bracketedPasteMode = enabled
                2026 -> synchronizedOutputMode = enabled
            }
        }
    }

    private fun switchAlternateScreen(enable: Boolean, saveRestoreCursor: Boolean) {
        if (enable == isAlternateScreen) return
        if (enable) {
            if (saveRestoreCursor) saveCursor()
            isAlternateScreen = true
            activeBuffer = altBuffer
            altBuffer.clearScreen(TerminalStyle.DEFAULT)
            scrollTop = 0
            scrollBottom = rows - 1
            cursorRow = 0
            cursorCol = 0
            wrapPending = false
        } else {
            isAlternateScreen = false
            activeBuffer = primaryBuffer
            scrollTop = 0
            scrollBottom = rows - 1
            if (saveRestoreCursor) restoreCursor()
            wrapPending = false
        }
    }

    private fun applySgr() {
        val raw = csiRawBuffer
        if (raw.isEmpty()) {
            activeStyle = TerminalStyle.DEFAULT
            return
        }

        // Parse semicolon-separated groups; each group may contain ':' sub-parameters
        val groups = raw.split(';')
        var i = 0
        while (i < groups.size) {
            val group = groups[i]
            if (group.contains(':')) {
                val sub = group.split(':')
                val code = sub[0].toIntOrNull() ?: 0
                when (code) {
                    4 -> { // Underline sub-parameters: 4:0..4:5
                        val subMode = sub.getOrNull(1)?.toIntOrNull() ?: 1
                        val u = when (subMode) {
                            0 -> TerminalStyle.UNDERLINE_NONE
                            2 -> TerminalStyle.UNDERLINE_DOUBLE
                            3 -> TerminalStyle.UNDERLINE_CURLY
                            else -> TerminalStyle.UNDERLINE_SINGLE
                        }
                        activeStyle = TerminalStyle.withUnderline(activeStyle, u)
                    }

                    38, 48 -> {
                        val isFg = code == 38
                        when (sub.getOrNull(1)?.toIntOrNull()) {
                            5 -> {
                                val idx = sub.getOrNull(2)?.toIntOrNull()?.coerceIn(0, 255) ?: 0
                                activeStyle = if (isFg) {
                                    TerminalStyle.withIndexedFg(activeStyle, idx)
                                } else {
                                    TerminalStyle.withIndexedBg(activeStyle, idx)
                                }
                            }

                            2 -> {
                                // Supports both 38:2::R:G:B and 38:2:R:G:B
                                val hasColorspace = sub.size >= 6
                                val base = if (hasColorspace) 3 else 2
                                val r = sub.getOrNull(base)?.toIntOrNull()?.coerceIn(0, 255) ?: 0
                                val g = sub.getOrNull(base + 1)?.toIntOrNull()?.coerceIn(0, 255) ?: 0
                                val b = sub.getOrNull(base + 2)?.toIntOrNull()?.coerceIn(0, 255) ?: 0
                                activeStyle = if (isFg) {
                                    TerminalStyle.withTrueColorFg(activeStyle, r, g, b)
                                } else {
                                    TerminalStyle.withTrueColorBg(activeStyle, r, g, b)
                                }
                            }
                        }
                    }
                }
                i++
                continue
            }

            val code = if (group.isEmpty()) 0 else (group.toIntOrNull() ?: 0)
            when (code) {
                0 -> activeStyle = TerminalStyle.DEFAULT
                1 -> activeStyle = TerminalStyle.withAttr(activeStyle, TerminalStyle.ATTR_BOLD, true)
                2 -> activeStyle = TerminalStyle.withAttr(activeStyle, TerminalStyle.ATTR_DIM, true)
                3 -> activeStyle = TerminalStyle.withAttr(activeStyle, TerminalStyle.ATTR_ITALIC, true)
                4 -> activeStyle = TerminalStyle.withUnderline(activeStyle, TerminalStyle.UNDERLINE_SINGLE)
                5, 6 -> activeStyle = TerminalStyle.withAttr(activeStyle, TerminalStyle.ATTR_BLINK, true)
                7 -> activeStyle = TerminalStyle.withAttr(activeStyle, TerminalStyle.ATTR_INVERSE, true)
                8 -> activeStyle = TerminalStyle.withAttr(activeStyle, TerminalStyle.ATTR_HIDDEN, true)
                9 -> activeStyle = TerminalStyle.withAttr(activeStyle, TerminalStyle.ATTR_STRIKETHROUGH, true)
                21 -> activeStyle = TerminalStyle.withUnderline(activeStyle, TerminalStyle.UNDERLINE_DOUBLE)
                22 -> {
                    activeStyle = TerminalStyle.withAttr(activeStyle, TerminalStyle.ATTR_BOLD, false)
                    activeStyle = TerminalStyle.withAttr(activeStyle, TerminalStyle.ATTR_DIM, false)
                }

                23 -> activeStyle = TerminalStyle.withAttr(activeStyle, TerminalStyle.ATTR_ITALIC, false)
                24 -> activeStyle = TerminalStyle.withUnderline(activeStyle, TerminalStyle.UNDERLINE_NONE)
                25 -> activeStyle = TerminalStyle.withAttr(activeStyle, TerminalStyle.ATTR_BLINK, false)
                27 -> activeStyle = TerminalStyle.withAttr(activeStyle, TerminalStyle.ATTR_INVERSE, false)
                28 -> activeStyle = TerminalStyle.withAttr(activeStyle, TerminalStyle.ATTR_HIDDEN, false)
                29 -> activeStyle = TerminalStyle.withAttr(activeStyle, TerminalStyle.ATTR_STRIKETHROUGH, false)

                in 30..37 -> activeStyle = TerminalStyle.withIndexedFg(activeStyle, code - 30)
                39 -> activeStyle = TerminalStyle.withDefaultFg(activeStyle)
                in 40..47 -> activeStyle = TerminalStyle.withIndexedBg(activeStyle, code - 40)
                49 -> activeStyle = TerminalStyle.withDefaultBg(activeStyle)
                in 90..97 -> activeStyle = TerminalStyle.withIndexedFg(activeStyle, code - 90 + 8)
                in 100..107 -> activeStyle = TerminalStyle.withIndexedBg(activeStyle, code - 100 + 8)

                38, 48 -> {
                    val isFg = code == 38
                    val mode = groups.getOrNull(i + 1)?.toIntOrNull()
                    if (mode == 5 && i + 2 < groups.size) {
                        val idx = (groups[i + 2].toIntOrNull() ?: 0).coerceIn(0, 255)
                        activeStyle = if (isFg) {
                            TerminalStyle.withIndexedFg(activeStyle, idx)
                        } else {
                            TerminalStyle.withIndexedBg(activeStyle, idx)
                        }
                        i += 2
                    } else if (mode == 2 && i + 4 < groups.size) {
                        val r = (groups[i + 2].toIntOrNull() ?: 0).coerceIn(0, 255)
                        val g = (groups[i + 3].toIntOrNull() ?: 0).coerceIn(0, 255)
                        val b = (groups[i + 4].toIntOrNull() ?: 0).coerceIn(0, 255)
                        activeStyle = if (isFg) {
                            TerminalStyle.withTrueColorFg(activeStyle, r, g, b)
                        } else {
                            TerminalStyle.withTrueColorBg(activeStyle, r, g, b)
                        }
                        i += 4
                    }
                }

                58 -> {
                    // Underline color: consume trailing 5;n or 2;r;g;b params without misinterpreting
                    val mode = groups.getOrNull(i + 1)?.toIntOrNull()
                    if (mode == 5 && i + 2 < groups.size) i += 2
                    else if (mode == 2 && i + 4 < groups.size) i += 4
                }
            }
            i++
        }
    }

    private fun finishOsc(terminatedByBel: Boolean) {
        val raw = oscBuffer.toString()
        oscBuffer.clear()
        oscEscSeen = false
        parseState = ParseState.GROUND

        val sep = raw.indexOf(';')
        val codeStr = if (sep >= 0) raw.substring(0, sep) else raw
        val arg = if (sep >= 0) raw.substring(sep + 1) else ""
        val code = codeStr.toIntOrNull() ?: return
        val terminator = if (terminatedByBel) "\u0007" else "\u001B\\"

        when (code) {
            0, 1, 2 -> {
                currentTitle = arg
                pendingTitle = arg
            }

            7 -> {
                currentWorkingDirectoryUri = arg
                pendingCwd = arg
            }

            8 -> {
                // OSC 8 ; params ; uri
                val uriSep = arg.indexOf(';')
                val uri = if (uriSep >= 0) arg.substring(uriSep + 1) else ""
                currentHyperlinkId = if (uri.isEmpty()) 0 else activeBuffer.internHyperlink(uri)
            }

            10 -> if (arg == "?") reply("\u001B]10;${colorScheme.toOscRgbString(colorScheme.foreground)}$terminator")
            11 -> if (arg == "?") reply("\u001B]11;${colorScheme.toOscRgbString(colorScheme.background)}$terminator")
            12 -> if (arg == "?") reply("\u001B]12;${colorScheme.toOscRgbString(colorScheme.cursor)}$terminator")

            52 -> {
                val b64Sep = arg.indexOf(';')
                if (b64Sep >= 0) {
                    val b64 = arg.substring(b64Sep + 1)
                    if (b64 != "?") {
                        runCatching {
                            val decoded = String(Base64.getDecoder().decode(b64), Charsets.UTF_8)
                            pendingClipboard = decoded
                        }
                    }
                }
            }
        }
    }

    private fun lineFeed() {
        if (cursorRow == scrollBottom) {
            activeBuffer.scrollUp(scrollTop, scrollBottom, 1, activeStyle)
        } else if (cursorRow < rows - 1) {
            cursorRow++
        }
    }

    private fun reverseIndex() {
        if (cursorRow == scrollTop) {
            activeBuffer.scrollDown(scrollTop, scrollBottom, 1, activeStyle)
        } else if (cursorRow > 0) {
            cursorRow--
        }
    }

    private fun saveCursor() {
        val target = if (isAlternateScreen) altSavedCursor else primarySavedCursor
        target.row = cursorRow
        target.col = cursorCol
        target.style = activeStyle
        target.originMode = originMode
        target.autoWrapMode = autoWrapMode
        target.g0DecGraphics = g0DecGraphics
        target.g1DecGraphics = g1DecGraphics
        target.useG1Charset = useG1Charset
    }

    private fun restoreCursor() {
        val src = if (isAlternateScreen) altSavedCursor else primarySavedCursor
        cursorRow = src.row.coerceIn(0, rows - 1)
        cursorCol = src.col.coerceIn(0, columns - 1)
        activeStyle = src.style
        originMode = src.originMode
        autoWrapMode = src.autoWrapMode
        g0DecGraphics = src.g0DecGraphics
        g1DecGraphics = src.g1DecGraphics
        useG1Charset = src.useG1Charset
        wrapPending = false
    }

    private fun nextTabStop(fromCol: Int): Int {
        for (c in (fromCol + 1) until columns) {
            if (tabStops[c]) return c
        }
        return columns - 1
    }

    private fun prevTabStop(fromCol: Int): Int {
        for (c in (fromCol - 1) downTo 0) {
            if (tabStops[c]) return c
        }
        return 0
    }

    private fun isDecGraphicsActive(): Boolean =
        if (useG1Charset) g1DecGraphics else g0DecGraphics

    private fun parseSingleParam(default: Int): Int {
        if (csiRawBuffer.isEmpty()) return default
        val firstSep = csiRawBuffer.indexOf(';')
        val slice = if (firstSep >= 0) csiRawBuffer.substring(0, firstSep) else csiRawBuffer.toString()
        return if (slice.isEmpty()) default else (slice.toIntOrNull() ?: default)
    }

    private fun parseTwoParams(default1: Int, default2: Int): Pair<Int, Int> {
        if (csiRawBuffer.isEmpty()) return default1 to default2
        val firstSep = csiRawBuffer.indexOf(';')
        if (firstSep < 0) {
            val v1 = csiRawBuffer.toString().toIntOrNull() ?: default1
            return v1 to default2
        }
        val secondSep = csiRawBuffer.indexOf(';', firstSep + 1)
        val s1 = csiRawBuffer.substring(0, firstSep)
        val s2 = if (secondSep >= 0) {
            csiRawBuffer.substring(firstSep + 1, secondSep)
        } else {
            csiRawBuffer.substring(firstSep + 1)
        }
        val p1 = if (s1.isEmpty()) default1 else (s1.toIntOrNull() ?: default1)
        val p2 = if (s2.isEmpty()) default2 else (s2.toIntOrNull() ?: default2)
        return p1 to p2
    }

    private inline fun forEachCsiParam(action: (Int) -> Unit) {
        if (csiRawBuffer.isEmpty()) {
            action(0)
            return
        }
        var start = 0
        val len = csiRawBuffer.length
        while (start <= len) {
            val sep = csiRawBuffer.indexOf(';', start)
            val end = if (sep < 0) len else sep
            val v = if (end == start) 0 else (csiRawBuffer.substring(start, end).toIntOrNull() ?: 0)
            action(v)
            if (sep < 0) break
            start = sep + 1
        }
    }

    private fun reply(text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        listener.writeToPty(bytes, 0, bytes.size)
    }

    private enum class ParseState {
        GROUND,
        ESCAPE,
        ESCAPE_INTERMEDIATE,
        CSI_ENTRY,
        CSI_PARAM,
        CSI_INTERMEDIATE,
        CSI_IGNORE,
        OSC_STRING,
        DCS_IGNORE,
        SOS_PM_APC_IGNORE
    }

    private class SavedCursor {
        var row: Int = 0
        var col: Int = 0
        var style: Long = TerminalStyle.DEFAULT
        var originMode: Boolean = false
        var autoWrapMode: Boolean = true
        var g0DecGraphics: Boolean = false
        var g1DecGraphics: Boolean = false
        var useG1Charset: Boolean = false

        fun reset() {
            row = 0
            col = 0
            style = TerminalStyle.DEFAULT
            originMode = false
            autoWrapMode = true
            g0DecGraphics = false
            g1DecGraphics = false
            useG1Charset = false
        }
    }

    companion object {
        const val DEFAULT_SCROLLBACK_ROWS = 4000
        private const val MAX_CSI_LENGTH = 512
        private const val MAX_OSC_LENGTH = 65536

        private fun createDefaultTabStops(columns: Int): BooleanArray {
            val stops = BooleanArray(columns)
            var c = 8
            while (c < columns) {
                stops[c] = true
                c += 8
            }
            return stops
        }

        private fun mapDecGraphics(cp: Int): Int = when (cp) {
            0x5F -> 0x00A0 // Blank
            0x60 -> 0x25C6 // ◆
            0x61 -> 0x2592 // ▒
            0x62 -> 0x2409 // ␉
            0x63 -> 0x240C // ␌
            0x64 -> 0x240D // ␍
            0x65 -> 0x240A // ␊
            0x66 -> 0x00B0 // °
            0x67 -> 0x00B1 // ±
            0x68 -> 0x2424 // ␤
            0x69 -> 0x240B // ␋
            0x6A -> 0x2518 // ┘
            0x6B -> 0x2510 // ┐
            0x6C -> 0x250C // ┌
            0x6D -> 0x2514 // └
            0x6E -> 0x253C // ┼
            0x6F -> 0x23BA // ⎺
            0x70 -> 0x23BB // ⎻
            0x71 -> 0x2500 // ─
            0x72 -> 0x23BC // ⎼
            0x73 -> 0x23BD // ⎽
            0x74 -> 0x251C // ├
            0x75 -> 0x2524 // ┤
            0x76 -> 0x2534 // ┴
            0x77 -> 0x252C // ┬
            0x78 -> 0x2502 // │
            0x79 -> 0x2264 // ≤
            0x7A -> 0x2265 // ≥
            0x7B -> 0x03C0 // π
            0x7C -> 0x2260 // ≠
            0x7D -> 0x00A3 // £
            0x7E -> 0x00B7 // ·
            else -> cp
        }
    }
}
