/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import org.cosmicide.core.editor.layout.LineMetrics
import org.cosmicide.core.editor.model.TextPosition
import org.cosmicide.core.editor.model.TextRange
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.core.editor.theme.EditorTheme
import kotlin.math.max
import kotlin.math.roundToInt

private enum class HandleKind {
    START,
    END
}

/**
 * Draggable touch handles allowing users to expand and collapse the active
 * selection range in the code editor, matching standard Android EditText behavior.
 */
@Composable
fun EditorSelectionHandles(
    state: EditorState,
    theme: EditorTheme,
    metrics: LineMetrics,
    gutterWidth: Float,
    renderer: CodeEditorRenderer,
    onSelectionChanged: (TextRange) -> Unit,
    onDragStateChanged: (Boolean) -> Unit = {},
    onTapOutside: (TextPosition) -> Unit = {},
    onFling: ((Offset) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (!state.hasSelection) return

    val sel = state.selection.normalized
    val density = LocalDensity.current

    val startOffset = calculateAnchorOffset(sel.start, state, metrics, gutterWidth, renderer, density)
    val endOffset = calculateAnchorOffset(sel.end, state, metrics, gutterWidth, renderer, density)

    val handleColor = theme.selectionColor.copy(alpha = 1f).takeIf { it.alpha > 0.3f }
        ?: MaterialTheme.colorScheme.primary

    val handleRadius = 11.dp
    val handleRadiusPx = with(density) { handleRadius.toPx() }
    val hitRadiusPx = with(density) { 36.dp.toPx() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(state, metrics, gutterWidth, density) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)

                    val curSel = state.selection.normalized
                    val curStartOffset = calculateAnchorOffset(curSel.start, state, metrics, gutterWidth, renderer, density)
                    val curEndOffset = calculateAnchorOffset(curSel.end, state, metrics, gutterWidth, renderer, density)

                    val startCenter = Offset(curStartOffset.x - handleRadiusPx, curStartOffset.y + (handleRadiusPx * 1.2f))
                    val endCenter = Offset(curEndOffset.x + handleRadiusPx, curEndOffset.y + (handleRadiusPx * 1.2f))

                    val isStartVisible = isOffsetVisible(curStartOffset, state.viewportWidth, state.viewportHeight)
                    val isEndVisible = isOffsetVisible(curEndOffset, state.viewportWidth, state.viewportHeight)

                    val distToStart = minOf(
                        (down.position - startCenter).getDistance(),
                        (down.position - curStartOffset).getDistance()
                    )
                    val distToEnd = minOf(
                        (down.position - endCenter).getDistance(),
                        (down.position - curEndOffset).getDistance()
                    )

                    val hitStart = isStartVisible && distToStart <= hitRadiusPx
                    val hitEnd = isEndVisible && distToEnd <= hitRadiusPx

                    val grabbedKind = when {
                        hitStart && hitEnd -> if (distToStart <= distToEnd) HandleKind.START else HandleKind.END
                        hitStart -> HandleKind.START
                        hitEnd -> HandleKind.END
                        else -> null
                    }

                    if (grabbedKind == null) {
                        // User did not touch either handle - track tap or scroll on the editor canvas
                        val downTime = System.currentTimeMillis()
                        val downPos = down.position
                        var isPan = false
                        val velocityTracker = VelocityTracker()
                        velocityTracker.addPosition(down.uptimeMillis, down.position)

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.pressed) {
                                velocityTracker.addPosition(change.uptimeMillis, change.position)
                                val dist = (change.position - downPos).getDistance()
                                val slop = viewConfiguration.touchSlop * 0.5f
                                if (!isPan && dist > slop) {
                                    isPan = true
                                }
                                if (isPan) {
                                    val panDelta = change.positionChange()
                                    EditorGestureHandler.handleScroll(panDelta, state, metrics, density)
                                    change.consume()
                                }
                            } else {
                                // Finger lifted (UP)
                                val elapsed = System.currentTimeMillis() - downTime
                                if (!isPan && elapsed < 400L) {
                                    change.consume()
                                    // Clicked outside handles: clear selection, hide select toolbar, move cursor
                                    val handled = EditorGestureHandler.handleTap(
                                        downPos,
                                        state,
                                        metrics,
                                        gutterWidth,
                                        renderer,
                                        density
                                    )
                                    if (!handled) {
                                        onSelectionChanged(TextRange(state.cursorPosition, state.cursorPosition))
                                        onTapOutside(state.cursorPosition)
                                    }
                                } else if (isPan) {
                                    val velocity = velocityTracker.calculateVelocity()
                                    onFling?.invoke(Offset(velocity.x, velocity.y))
                                }
                                break
                            }
                        }
                        return@awaitEachGesture
                    }

                    down.consume()
                    onDragStateChanged(true)

                    val isStart = (grabbedKind == HandleKind.START)
                    val fixedAnchor = if (isStart) curSel.end else curSel.start
                    val initialAnchor = if (isStart) curStartOffset else curEndOffset

                    val lineCenterY = initialAnchor.y - metrics.lineHeight * 0.5f
                    val grabOffsetX = down.position.x - initialAnchor.x
                    val grabOffsetY = down.position.y - lineCenterY

                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.pressed) {
                                change.consume()
                                val currentPos = change.position

                                // Smooth auto-scroll when dragging near viewport top/bottom edges
                                val edgeThreshold = with(density) { 48.dp.toPx() }
                                if (state.viewportHeight > 0f) {
                                    if (currentPos.y < edgeThreshold) {
                                        val scrollSpeed = ((edgeThreshold - currentPos.y) * 0.35f).coerceIn(2f, 30f)
                                        state.scrollY = (state.scrollY - scrollSpeed).coerceAtLeast(0f)
                                    } else if (currentPos.y > state.viewportHeight - edgeThreshold) {
                                        val totalVLines = state.foldingModel.visualLineCount
                                        val totalHeight = totalVLines * metrics.lineHeight
                                        val overscroll = if (state.isReadOnly) 0f else with(density) { 150.dp.toPx() }
                                        val maxScrollY = max(0f, totalHeight - state.viewportHeight + overscroll)
                                        val scrollSpeed = ((currentPos.y - (state.viewportHeight - edgeThreshold)) * 0.35f).coerceIn(2f, 30f)
                                        state.scrollY = (state.scrollY + scrollSpeed).coerceAtMost(maxScrollY)
                                    }
                                }

                                val targetX = currentPos.x - grabOffsetX
                                val targetY = currentPos.y - grabOffsetY

                                val newPos = EditorGestureHandler.offsetToPosition(
                                    Offset(targetX, targetY),
                                    state,
                                    metrics,
                                    gutterWidth,
                                    renderer,
                                    density
                                )

                                // Prevent collapsing selection to 0-width (which destroys selection mode)
                                if (newPos != fixedAnchor) {
                                    val updatedRange = if (newPos < fixedAnchor) {
                                        TextRange(newPos, fixedAnchor)
                                    } else {
                                        TextRange(fixedAnchor, newPos)
                                    }
                                    state.selection = updatedRange
                                    state.cursorPosition = newPos
                                    onSelectionChanged(updatedRange)
                                }
                            } else {
                                break
                            }
                        }
                    } finally {
                        onDragStateChanged(false)
                    }
                }
            }
    ) {
        // Start handle (left teardrop)
        if (isOffsetVisible(startOffset, state.viewportWidth, state.viewportHeight)) {
            SelectionHandleItem(
                kind = HandleKind.START,
                anchorOffset = startOffset,
                color = handleColor
            )
        }

        // End handle (right teardrop)
        if (isOffsetVisible(endOffset, state.viewportWidth, state.viewportHeight)) {
            SelectionHandleItem(
                kind = HandleKind.END,
                anchorOffset = endOffset,
                color = handleColor
            )
        }
    }
}

@Composable
private fun SelectionHandleItem(
    kind: HandleKind,
    anchorOffset: Offset,
    color: Color
) {
    val touchSize = 44.dp
    val handleRadius = 11.dp

    // Anchor corresponds to the bottom of the line at the character position.
    // Left handle teardrop extends to the left; Right handle teardrop extends to the right.
    val density = LocalDensity.current
    val touchSizePx = with(density) { touchSize.toPx() }
    val handleRadiusPx = with(density) { handleRadius.toPx() }

    val posX = if (kind == HandleKind.START) {
        anchorOffset.x - touchSizePx + handleRadiusPx * 0.5f
    } else {
        anchorOffset.x - handleRadiusPx * 0.5f
    }
    val posY = anchorOffset.y - 2f

    Box(
        modifier = Modifier
            .offset { IntOffset(posX.roundToInt(), posY.roundToInt()) }
            .size(touchSize)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx: Float
            val cy: Float
            val startPoint: Offset

            if (kind == HandleKind.START) {
                // Top-right connects to the anchor, circle body is on the bottom-left
                startPoint = Offset(touchSizePx - handleRadiusPx * 0.5f, 0f)
                cx = startPoint.x - handleRadiusPx
                cy = handleRadiusPx * 1.2f
            } else {
                // Top-left connects to the anchor, circle body is on the bottom-right
                startPoint = Offset(handleRadiusPx * 0.5f, 0f)
                cx = startPoint.x + handleRadiusPx
                cy = handleRadiusPx * 1.2f
            }

            // Draw Teardrop path
            val path = Path().apply {
                moveTo(startPoint.x, startPoint.y)
                if (kind == HandleKind.START) {
                    lineTo(cx + handleRadiusPx, cy)
                    arcTo(
                        rect = Rect(cx - handleRadiusPx, cy - handleRadiusPx, cx + handleRadiusPx, cy + handleRadiusPx),
                        startAngleDegrees = 0f,
                        sweepAngleDegrees = 270f,
                        forceMoveTo = false
                    )
                    close()
                } else {
                    lineTo(cx - handleRadiusPx, cy)
                    arcTo(
                        rect = Rect(cx - handleRadiusPx, cy - handleRadiusPx, cx + handleRadiusPx, cy + handleRadiusPx),
                        startAngleDegrees = 180f,
                        sweepAngleDegrees = -270f,
                        forceMoveTo = false
                    )
                    close()
                }
            }

            // Outer subtle shadow/stroke
            drawPath(path = path, color = Color.Black.copy(alpha = 0.25f), style = Stroke(width = 3.dp.toPx()))
            // Inner filled teardrop
            drawPath(path = path, color = color, style = Fill)
            // Accent center dot
            drawCircle(color = Color.White.copy(alpha = 0.9f), radius = 3.dp.toPx(), center = Offset(cx, cy))
        }
    }
}

private fun calculateAnchorOffset(
    pos: TextPosition,
    state: EditorState,
    metrics: LineMetrics,
    gutterWidth: Float,
    renderer: CodeEditorRenderer,
    density: Density
): Offset {
    val totalVLines = state.foldingModel.visualLineCount
    if (totalVLines == 0) return Offset.Zero

    val vLine = state.foldingModel.physicalToVisual(pos.line).coerceIn(0, totalVLines - 1)
    val textStartX = gutterWidth + with(density) { 8.dp.toPx() }
    val lineBottomY = (vLine + 1) * metrics.lineHeight - state.scrollY

    val lineLen = state.buffer.getLineLength(pos.line)
    val col = pos.column.coerceIn(0, lineLen)
    val layout = renderer.getLineLayout(pos.line)
    val xOffset = if (layout != null && col in 0..layout.layoutInput.text.length) {
        layout.getHorizontalPosition(col, usePrimaryDirection = true)
    } else {
        col * metrics.charWidth
    }

    val x = textStartX + xOffset - state.scrollX
    return Offset(x, lineBottomY)
}

private fun isOffsetVisible(offset: Offset, viewportWidth: Float, viewportHeight: Float): Boolean {
    if (viewportWidth <= 0f || viewportHeight <= 0f) return true
    return offset.y >= -60f && offset.y <= viewportHeight + 60f &&
            offset.x >= -60f && offset.x <= viewportWidth + 60f
}
