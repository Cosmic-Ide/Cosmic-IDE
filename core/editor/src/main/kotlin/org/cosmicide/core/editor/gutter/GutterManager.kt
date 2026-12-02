package org.cosmicide.core.editor.gutter

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import org.cosmicide.core.editor.model.TextBuffer
import java.util.concurrent.CopyOnWriteArrayList

fun interface GutterBreakpointListener {
    fun onBreakpointToggled(line: Int, enabled: Boolean)
}

fun interface GutterBreakpointsShiftedListener {
    fun onBreakpointsShifted(activeBreakpointLines: Set<Int>)
}

/**
 * Manages gutter items, breakpoints, and indicators tied to document lines.
 *
 * Automatically tracks document edits and shifts line positions accordingly.
 */
class GutterManager(private val buffer: TextBuffer) {

    var items by mutableStateOf<List<GutterItem>>(emptyList())
        private set

    private val lineToItemsMap = HashMap<Int, MutableList<GutterItem>>()
    private val breakpointListeners = CopyOnWriteArrayList<GutterBreakpointListener>()
    private val shiftedListeners = CopyOnWriteArrayList<GutterBreakpointsShiftedListener>()

    init {
        buffer.addListener { event ->
            if (event.lineDelta != 0) {
                shiftItems(event.oldRange.start.line, event.lineDelta)
            }
        }
    }

    fun addBreakpointListener(listener: GutterBreakpointListener) {
        if (!breakpointListeners.contains(listener)) {
            breakpointListeners.add(listener)
        }
    }

    fun removeBreakpointListener(listener: GutterBreakpointListener) {
        breakpointListeners.remove(listener)
    }

    fun addBreakpointsShiftedListener(listener: GutterBreakpointsShiftedListener) {
        if (!shiftedListeners.contains(listener)) {
            shiftedListeners.add(listener)
        }
    }

    fun removeBreakpointsShiftedListener(listener: GutterBreakpointsShiftedListener) {
        shiftedListeners.remove(listener)
    }

    fun addItem(item: GutterItem) {
        val list = items.toMutableList()
        list.add(item)
        items = list
        rebuildMap()
    }

    fun removeItem(id: String) {
        items = items.filter { it.id != id }
        rebuildMap()
    }

    fun removeItemsAtLine(line: Int) {
        items = items.filter { it.line != line }
        rebuildMap()
    }

    fun getBreakpointLines(): Set<Int> {
        return items.asSequence()
            .filter { it.id.startsWith(BREAKPOINT_ID_PREFIX) }
            .map { it.line }
            .toSet()
    }

    fun hasBreakpointAt(line: Int): Boolean {
        return items.any { it.line == line && it.id.startsWith(BREAKPOINT_ID_PREFIX) }
    }

    /**
     * Toggles a breakpoint on [line]. Returns the created [GutterItem] or null if removed.
     */
    fun toggleBreakpoint(line: Int, color: Color = DEFAULT_BREAKPOINT_COLOR): GutterItem? {
        val existing = items.firstOrNull { it.line == line && it.id.startsWith(BREAKPOINT_ID_PREFIX) }
        return if (existing != null) {
            removeItem(existing.id)
            for (listener in breakpointListeners) {
                listener.onBreakpointToggled(line, false)
            }
            null
        } else {
            val bp = createBreakpointGutterItem(
                line = line,
                color = color,
                verified = true,
                conditional = false
            )
            addItem(bp)
            for (listener in breakpointListeners) {
                listener.onBreakpointToggled(line, true)
            }
            bp
        }
    }

    /**
     * Synchronizes the set of breakpoint lines in this gutter without triggering [GutterBreakpointListener].
     */
    fun setBreakpointLines(
        lines: Set<Int>,
        verifiedLines: Set<Int> = lines,
        conditionalLines: Set<Int> = emptySet(),
        color: Color = DEFAULT_BREAKPOINT_COLOR
    ) {
        val nonBreakpointItems = items.filterNot { it.id.startsWith(BREAKPOINT_ID_PREFIX) }
        val maxLine = (buffer.lineCount - 1).coerceAtLeast(0)
        val breakpointItems = lines
            .filter { it in 0..maxLine }
            .sorted()
            .map { line ->
                createBreakpointGutterItem(
                    line = line,
                    color = color,
                    verified = line in verifiedLines,
                    conditional = line in conditionalLines
                )
            }
        items = nonBreakpointItems + breakpointItems
        rebuildMap()
    }

    /**
     * Sets or clears the current paused debugger execution line indicator in the gutter.
     */
    fun setExecutionLine(line: Int?, color: Color = DEFAULT_EXECUTION_COLOR) {
        val withoutExecution = items.filterNot { it.id == EXECUTION_GUTTER_ID }
        if (line == null || line !in 0 until buffer.lineCount.coerceAtLeast(1)) {
            if (withoutExecution.size != items.size) {
                items = withoutExecution
                rebuildMap()
            }
            return
        }
        val execItem = GutterItem(
            id = EXECUTION_GUTTER_ID,
            line = line,
            iconColor = color,
            backgroundColor = color.copy(alpha = 0.22f),
            customDraw = { bounds ->
                val cx = bounds.center.x
                val cy = bounds.center.y
                val halfH = bounds.width * 0.34f
                val halfW = bounds.width * 0.32f
                val path = Path().apply {
                    moveTo(cx - halfW * 0.7f, cy - halfH)
                    lineTo(cx + halfW, cy)
                    lineTo(cx - halfW * 0.7f, cy + halfH)
                    close()
                }
                drawPath(path = path, color = color, style = Fill)
            }
        )
        items = withoutExecution + execItem
        rebuildMap()
    }

    private fun createBreakpointGutterItem(
        line: Int,
        color: Color,
        verified: Boolean,
        conditional: Boolean
    ): GutterItem {
        return GutterItem(
            id = "${BREAKPOINT_ID_PREFIX}$line",
            line = line,
            iconColor = color,
            customDraw = { bounds ->
                val radius = minOf(bounds.width, bounds.height) * 0.34f
                if (verified) {
                    drawCircle(
                        color = color,
                        radius = radius,
                        center = bounds.center
                    )
                    if (conditional) {
                        drawCircle(
                            color = Color(0xFF1E1E2E),
                            radius = radius * 0.42f,
                            center = bounds.center
                        )
                    }
                } else {
                    drawCircle(
                        color = color.copy(alpha = 0.8f),
                        radius = radius,
                        center = bounds.center,
                        style = Stroke(width = (bounds.width * 0.08f).coerceAtLeast(2f))
                    )
                }
            }
        )
    }

    fun getItemsForLine(line: Int): List<GutterItem> {
        return lineToItemsMap[line] ?: emptyList()
    }

    fun hasItemsAtLine(line: Int): Boolean = lineToItemsMap.containsKey(line)

    fun clear() {
        items = emptyList()
        lineToItemsMap.clear()
    }

    private fun rebuildMap() {
        lineToItemsMap.clear()
        for (item in items) {
            lineToItemsMap.getOrPut(item.line) { ArrayList() }.add(item)
        }
    }

    private fun shiftItems(fromLine: Int, delta: Int) {
        var breakpointShifted = false
        items = items.mapNotNull { item ->
            if (item.line >= fromLine) {
                val newLine = item.line + delta
                if (newLine in 0 until buffer.lineCount) {
                    if (item.id.startsWith(BREAKPOINT_ID_PREFIX)) {
                        breakpointShifted = true
                        item.copy(id = "${BREAKPOINT_ID_PREFIX}$newLine", line = newLine)
                    } else {
                        item.copy(line = newLine)
                    }
                } else {
                    if (item.id.startsWith(BREAKPOINT_ID_PREFIX)) {
                        breakpointShifted = true
                    }
                    null
                }
            } else {
                item
            }
        }
        rebuildMap()
        if (breakpointShifted && shiftedListeners.isNotEmpty()) {
            val activeLines = getBreakpointLines()
            for (listener in shiftedListeners) {
                listener.onBreakpointsShifted(activeLines)
            }
        }
    }

    companion object {
        const val BREAKPOINT_ID_PREFIX = "breakpoint_"
        const val EXECUTION_GUTTER_ID = "dap_execution_line"
        val DEFAULT_BREAKPOINT_COLOR = Color(0xFFF38BA8)
        val DEFAULT_EXECUTION_COLOR = Color(0xFFF9E2AF)
    }
}
