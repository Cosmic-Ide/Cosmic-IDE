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
        density: Density = Density(1f),
        enableBreakpoints: Boolean = true,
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
                } else if (enableBreakpoints) {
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

    internal fun bottomOverscrollPx(state: EditorState, density: Density): Float =
        if (state.isReadOnly) 0f else with(density) { 200.dp.toPx() }

    internal fun horizontalOverscrollPx(state: EditorState, density: Density): Float =
        if (state.isReadOnly) 0f else with(density) { 200.dp.toPx() }

    fun handleScroll(
        dragAmount: Offset,
        state: EditorState,
        metrics: LineMetrics,
        density: Density = Density(1f)
    ) {
        val totalVLines = state.foldingModel.visualLineCount
        val totalHeight = totalVLines * metrics.lineHeight
        val verticalOverscroll = bottomOverscrollPx(state, density)
        val horizontalOverscroll = horizontalOverscrollPx(state, density)
        val maxScrollY = max(0f, totalHeight - state.viewportHeight + verticalOverscroll)
        val maxScrollX = max(0f, state.maxContentWidth - state.viewportWidth + horizontalOverscroll)

        state.scrollY = (state.scrollY - dragAmount.y).coerceIn(0f, maxScrollY)
        state.scrollX = (state.scrollX - dragAmount.x).coerceIn(0f, maxScrollX)
    }

    /**
     * Applies an incremental pinch zoom + 2-finger pan step in unscaled document coordinates,
     * keeping the document point under the previous centroid pinned under [centroid] at the new scale.
     *
     * @return Updated pinch scale factor relative to [baseFontSize].
     */
    fun handlePinchTransform(
        state: EditorState,
        baseFontSize: Float,
        currentScale: Float,
        zoomFactor: Float,
        panDelta: Offset,
        centroid: Offset,
        metrics: LineMetrics,
        density: Density = Density(1f),
        minFontSize: Float = 8f,
        maxFontSize: Float = 40f,
    ): Float {
        val safeBase = baseFontSize.coerceAtLeast(1f)
        val safeCurrentScale = currentScale.coerceAtLeast(0.01f)
        val newScale = (safeCurrentScale * zoomFactor).coerceIn(
            minFontSize / safeBase,
            maxFontSize / safeBase
        )
        val prevCentroid = centroid - panDelta
        val verticalOverscroll = bottomOverscrollPx(state, density)
        val horizontalOverscroll = horizontalOverscrollPx(state, density)
        val totalHeight = state.foldingModel.visualLineCount * metrics.lineHeight
        val maxScrollY = max(0f, totalHeight - (state.viewportHeight / newScale) + verticalOverscroll)
        val maxScrollX = max(0f, state.maxContentWidth - (state.viewportWidth / newScale) + horizontalOverscroll)

        state.scrollY = (
            state.scrollY + (prevCentroid.y / safeCurrentScale) - (centroid.y / newScale)
        ).coerceIn(0f, maxScrollY)
        state.scrollX = (
            state.scrollX + (prevCentroid.x / safeCurrentScale) - (centroid.x / newScale)
        ).coerceIn(0f, maxScrollX)

        return newScale
    }

    /**
     * Re-anchors scroll offsets after committing the final font size and measuring [newMetrics],
     * compensating for quantized line height / glyph width changes and gutter width delta.
     */
    fun commitPinchZoom(
        state: EditorState,
        pinchScale: Float,
        anchorCentroid: Offset,
        oldMetrics: LineMetrics,
        newMetrics: LineMetrics,
        oldGutterWidth: Float,
        newGutterWidth: Float,
        density: Density = Density(1f),
    ) {
        val safeScale = pinchScale.coerceAtLeast(0.01f)
        val verticalOverscroll = bottomOverscrollPx(state, density)
        val horizontalOverscroll = horizontalOverscrollPx(state, density)
        val textGap = with(density) { 8.dp.toPx() }

        val anchorVisualLine = (state.scrollY + (anchorCentroid.y / safeScale)) / oldMetrics.lineHeight
        val newTotalHeight = state.foldingModel.visualLineCount * newMetrics.lineHeight
        val newMaxScrollY = max(0f, newTotalHeight - state.viewportHeight + verticalOverscroll)
        state.scrollY = (anchorVisualLine * newMetrics.lineHeight - anchorCentroid.y)
            .coerceIn(0f, newMaxScrollY)

        val oldTextStartX = oldGutterWidth + textGap
        val newTextStartX = newGutterWidth + textGap
        val anchorChar = (state.scrollX + (anchorCentroid.x / safeScale) - oldTextStartX) / oldMetrics.charWidth
        val charRatio = newMetrics.charWidth / oldMetrics.charWidth
        state.maxContentWidth = max(0f, state.maxContentWidth * charRatio)
        val newMaxScrollX = max(0f, state.maxContentWidth - state.viewportWidth + horizontalOverscroll)
        state.scrollX = (anchorChar * newMetrics.charWidth + newTextStartX - anchorCentroid.x)
            .coerceIn(0f, newMaxScrollX)
    }
}
