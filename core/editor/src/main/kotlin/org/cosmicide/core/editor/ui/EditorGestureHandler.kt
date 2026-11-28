package org.cosmicide.core.editor.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.cosmicide.core.editor.layout.LineMetrics
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.core.editor.state.EditorState
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

object EditorGestureHandler {

    fun offsetToPosition(
        offset: Offset,
        state: EditorState,
        metrics: LineMetrics,
        gutterWidth: Float,
        renderer: CodeEditorRenderer? = null,
        density: Density = Density(1f),
    ): TextPosition {
        val totalVLines = state.foldingModel.visualLineCount
        if (totalVLines == 0) return TextPosition.Zero

        val vLine = floor((offset.y + state.scrollY) / metrics.lineHeight).toInt()
            .coerceIn(0, totalVLines - 1)

        val pLine = state.foldingModel.visualToPhysical(vLine)
        val lineLen = state.buffer.getLineLength(pLine)
        if (lineLen == 0) return TextPosition(pLine, 0)

        val textStartX = gutterWidth + with(density) { 8.dp.toPx() }
        val relativeX = (offset.x - textStartX) + state.scrollX

        if (relativeX <= 0f) return TextPosition(pLine, 0)

        val layout = renderer?.getOrCreateLineLayout(pLine, state)
        val maxOffset = layout?.layoutInput?.text?.length ?: -1

        val col = if (layout != null && maxOffset > 0) {
            val totalLineWidth = layout.getHorizontalPosition(maxOffset, usePrimaryDirection = true)
            if (relativeX >= totalLineWidth) {
                lineLen
            } else {
                // Binary search for exact character boundary closest to relativeX
                var low = 0
                var high = maxOffset
                while (low < high) {
                    val mid = (low + high) / 2
                    val midPos = layout.getHorizontalPosition(mid, usePrimaryDirection = true)
                    val nextPos = layout.getHorizontalPosition((mid + 1).coerceAtMost(maxOffset), usePrimaryDirection = true)
                    val charMid = (midPos + nextPos) / 2f
                    if (relativeX < charMid) {
                        high = mid
                    } else {
                        low = mid + 1
                    }
                }
                renderer.annotatedToBufferCol(pLine, low).coerceIn(0, lineLen)
            }
        } else {
            (relativeX / metrics.charWidth).roundToInt().coerceIn(0, lineLen)
        }

        return TextPosition(pLine, col)
    }

    fun handleTap(
        offset: Offset,
        state: EditorState,
        metrics: LineMetrics,
        gutterWidth: Float,
        renderer: CodeEditorRenderer? = null,
        density: Density = Density(1f)
    ): Boolean {
        // Tap in gutter: check gutter item click / breakpoint toggle / fold toggle / line select
        if (offset.x < gutterWidth) {
            val totalVLines = state.foldingModel.visualLineCount
            if (totalVLines == 0) return true

            val vLine = floor((offset.y + state.scrollY) / metrics.lineHeight).toInt()
                .coerceIn(0, totalVLines - 1)
            val pLine = state.foldingModel.visualToPhysical(vLine)

            val foldAreaWidth = with(density) { 14.dp.toPx() }
            val foldAreaStart = gutterWidth - foldAreaWidth

            if (offset.x >= foldAreaStart && state.foldingModel.getRegionStartingAt(pLine) != null) {
                // Fold chevron toggle
                state.foldingModel.toggleFold(pLine)
            } else {
                // Gutter item tap or breakpoint toggle
                val items = state.gutterManager.getItemsForLine(pLine)
                val clickable = items.firstOrNull { it.onClick != null }
                if (clickable != null) {
                    clickable.onClick?.invoke()
                } else {
                    state.gutterManager.toggleBreakpoint(pLine)
                }
            }
            return true
        }

        // Tap in code area
        val pos = offsetToPosition(offset, state, metrics, gutterWidth, renderer, density)
        state.setCursor(pos)
        return false
    }

    fun handleDoubleTap(
        offset: Offset,
        state: EditorState,
        metrics: LineMetrics,
        gutterWidth: Float,
        renderer: CodeEditorRenderer? = null,
        density: Density = Density(1f)
    ) {
        if (offset.x < gutterWidth) return
        val pos = offsetToPosition(offset, state, metrics, gutterWidth, renderer, density)
        state.selectWordAt(pos)
    }

    fun handleDragStart(
        offset: Offset,
        state: EditorState,
        metrics: LineMetrics,
        gutterWidth: Float,
        renderer: CodeEditorRenderer? = null,
        density: Density = Density(1f)
    ): TextPosition {
        val pos = offsetToPosition(offset, state, metrics, gutterWidth, renderer, density)
        state.setCursor(pos)
        return pos
    }

    fun handleDrag(
        dragStart: TextPosition,
        currentOffset: Offset,
        state: EditorState,
        metrics: LineMetrics,
        gutterWidth: Float,
        renderer: CodeEditorRenderer? = null,
        density: Density = Density(1f)
    ) {
        val currentPos = offsetToPosition(currentOffset, state, metrics, gutterWidth, renderer, density)
        state.selection = TextRange(dragStart, currentPos)
        state.cursorPosition = currentPos
    }

    fun handleScroll(
        dragAmount: Offset,
        state: EditorState,
        metrics: LineMetrics,
        density: Density = Density(1f)
    ) {
        val totalVLines = state.foldingModel.visualLineCount
        val totalHeight = totalVLines * metrics.lineHeight
        val overscroll = with(density) { 200.dp.toPx() }
        val maxScrollY = max(0f, totalHeight - state.viewportHeight + overscroll)
        val maxScrollX = max(0f, state.maxContentWidth - state.viewportWidth + overscroll)

        state.scrollY = (state.scrollY - dragAmount.y).coerceIn(0f, maxScrollY)
        state.scrollX = (state.scrollX - dragAmount.x).coerceIn(0f, maxScrollX)
    }
}
