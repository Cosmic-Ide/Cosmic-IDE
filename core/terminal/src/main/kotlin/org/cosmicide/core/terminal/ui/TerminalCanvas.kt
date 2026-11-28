/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.terminal.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas as NativeCanvas
import android.graphics.Paint
import android.graphics.Path as NativePath
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.cosmicide.core.terminal.emulator.CursorShape
import org.cosmicide.core.terminal.model.GraphemePool
import org.cosmicide.core.terminal.model.TerminalColorScheme
import org.cosmicide.core.terminal.model.TerminalRow
import org.cosmicide.core.terminal.model.TerminalStyle
import kotlin.concurrent.withLock
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

/**
 * Action shown in the floating selection toolbar when text is selected in [TerminalView].
 */
@Immutable
data class TerminalSelectionAction(
    val id: String,
    val label: String,
    val icon: ImageVector? = null,
    val isVisible: (TerminalState) -> Boolean = { true },
    val onClick: (TerminalState) -> Unit,
)

/**
 * Pure Jetpack Compose hardware-accelerated terminal canvas with low-latency IME input,
 * smooth momentum scrollback, pinch-to-zoom, auto-scrolling touch selection handles,
 * and extensible Material 3 selection actions.
 */
@Composable
fun TerminalView(
    state: TerminalState,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester = remember { FocusRequester() },
    requestFocusOnMount: Boolean = false,
    extraSelectionActions: List<TerminalSelectionAction> = emptyList(),
    onTextSizeChange: (Int) -> Unit = {},
    onFocusChanged: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val hostView = LocalView.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val coroutineScope = rememberCoroutineScope()
    val imeRequester = remember { TerminalImeRequester() }
    val renderer = remember { TerminalCanvasRenderer() }

    val textSizePx = with(density) { state.textSizeDp.dp.toPx() }
    val resolvedTypeface = state.typeface ?: android.graphics.Typeface.MONOSPACE
    val metrics = remember(textSizePx, resolvedTypeface) {
        TerminalMetrics.measure(textSizePx, resolvedTypeface)
    }

    val currentState by rememberUpdatedState(state)
    val currentMetrics by rememberUpdatedState(metrics)
    val currentOnTextSizeChange by rememberUpdatedState(onTextSizeChange)
    val currentOnFocusChanged by rememberUpdatedState(onFocusChanged)

    var viewportWidthPx by remember { mutableIntStateOf(0) }
    var viewportHeightPx by remember { mutableIntStateOf(0) }
    var flingJob by remember { mutableStateOf<Job?>(null) }

    var isDraggingSelection by remember { mutableStateOf(false) }
    var activeDragPointerPos by remember { mutableStateOf(Offset.Zero) }
    var activeDragGrabOffset by remember { mutableStateOf(Offset.Zero) }

    val handleRadiusPx = with(density) { 10.dp.toPx() }
    val handleHitRadiusPx = with(density) { 36.dp.toPx() }
    val autoScrollEdgeZonePx = with(density) { 48.dp.toPx() }
    val autoScrollMaxStepPx = with(density) { 12.dp.toPx() }

    LaunchedEffect(isDraggingSelection) {
        if (!isDraggingSelection) return@LaunchedEffect
        while (isDraggingSelection) {
            withFrameNanos {
                val vh = viewportHeightPx.toFloat()
                val vw = viewportWidthPx.toFloat()
                val pos = activeDragPointerPos
                if (vh > 0f && vw > 0f) {
                    var scrollDeltaPx = 0f
                    if (pos.y < autoScrollEdgeZonePx) {
                        val intensity = ((autoScrollEdgeZonePx - pos.y) / autoScrollEdgeZonePx)
                            .coerceIn(0.15f, 2.5f)
                        scrollDeltaPx = intensity * autoScrollMaxStepPx
                    } else if (pos.y > vh - autoScrollEdgeZonePx) {
                        val intensity = ((pos.y - (vh - autoScrollEdgeZonePx)) / autoScrollEdgeZonePx)
                            .coerceIn(0.15f, 2.5f)
                        scrollDeltaPx = -intensity * autoScrollMaxStepPx
                    }

                    if (scrollDeltaPx != 0f) {
                        val consumed = currentState.scrollByPixels(
                            scrollDeltaPx,
                            currentMetrics.cellHeightPx
                        )
                        if (consumed != 0f) {
                            val rawTarget = pos - activeDragGrabOffset
                            val clampedTarget = Offset(
                                rawTarget.x.coerceIn(0f, (vw - 1f).coerceAtLeast(0f)),
                                rawTarget.y.coerceIn(0f, (vh - 1f).coerceAtLeast(0f))
                            )
                            val (tRow, col) = screenPointToTranscriptCell(
                                clampedTarget,
                                currentState,
                                currentMetrics
                            )
                            currentState.updateSelectionFocus(tRow, col)
                        }
                    }
                }
            }
        }
    }

    // Blink cursor when focused and active style requests blink
    LaunchedEffect(state.isFocused, state.showCursorActivityTick, state.frameTick) {
        val shouldBlink = state.isFocused && state.emulator.lock.withLock {
            state.emulator.cursorVisible && state.emulator.cursorStyle.blinking
        }
        if (!shouldBlink) {
            state.cursorBlinkVisible = true
            return@LaunchedEffect
        }
        state.cursorBlinkVisible = true
        while (true) {
            delay(530.milliseconds)
            state.cursorBlinkVisible = !state.cursorBlinkVisible
        }
    }

    LaunchedEffect(metrics, viewportWidthPx, viewportHeightPx) {
        if (viewportWidthPx > 0 && viewportHeightPx > 0) {
            state.updateViewportSize(viewportWidthPx, viewportHeightPx, metrics)
        }
    }

    LaunchedEffect(requestFocusOnMount) {
        if (requestFocusOnMount) {
            focusRequester.requestFocus()
            imeRequester.requestShow(keyboardController)
        }
    }

    val showKeyboard: () -> Unit = {
        focusRequester.requestFocus()
        imeRequester.requestShow(keyboardController)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { size ->
                viewportWidthPx = size.width
                viewportHeightPx = size.height
                currentState.updateViewportSize(size.width, size.height, currentMetrics)
            }
            .focusRequester(focusRequester)
            .terminalInput(
                state = state,
                hostView = hostView,
                imeRequester = imeRequester,
                onFocusChanged = currentOnFocusChanged
            )
            .focusable()
    ) {
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .pointerInput(state) {
                    val touchSlop = viewConfiguration.touchSlop
                    val longPressMs = viewConfiguration.longPressTimeoutMillis

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        flingJob?.cancel()
                        flingJob = null

                        val downPos = down.position
                        val downTime = down.uptimeMillis
                        var upTime = downTime
                        var isScrolling = false
                        var isPinching = false
                        var isSelecting = false
                        var pinchAccum = 1f
                        var altScrollAccumPx = 0f

                        // Hit-test existing selection handles first so handle drags never fight canvas scroll
                        val activeSel = currentState.selection
                        if (activeSel != null) {
                            val norm = activeSel.normalized()
                            val topRow = currentState.emulator.lock.withLock {
                                (currentState.emulator.activeBuffer.scrollbackCount - currentState.scrollOffsetRows)
                                    .coerceAtLeast(0f)
                            }
                            val cellW = currentMetrics.cellWidthPx
                            val cellH = currentMetrics.cellHeightPx
                            val sAnchor = Offset(
                                norm.startCol * cellW,
                                (norm.startRow - topRow + 1f) * cellH
                            )
                            val eAnchor = Offset(
                                (norm.endCol + 1) * cellW,
                                (norm.endRow - topRow + 1f) * cellH
                            )
                            val sCenter = Offset(
                                sAnchor.x - handleRadiusPx,
                                sAnchor.y + handleRadiusPx * 1.2f
                            )
                            val eCenter = Offset(
                                eAnchor.x + handleRadiusPx,
                                eAnchor.y + handleRadiusPx * 1.2f
                            )

                            val sVisible = sAnchor.y in -cellH..(size.height + cellH * 2f)
                            val eVisible = eAnchor.y in -cellH..(size.height + cellH * 2f)

                            val distStart = minOf(
                                (downPos - sCenter).getDistance(),
                                (downPos - sAnchor).getDistance()
                            )
                            val distEnd = minOf(
                                (downPos - eCenter).getDistance(),
                                (downPos - eAnchor).getDistance()
                            )

                            val hitStart = sVisible && distStart <= handleHitRadiusPx
                            val hitEnd = eVisible && distEnd <= handleHitRadiusPx

                            val grabbedStart: Boolean? = when {
                                hitStart && hitEnd -> distStart <= distEnd
                                hitStart -> true
                                hitEnd -> false
                                else -> null
                            }

                            if (grabbedStart != null) {
                                down.consume()
                                currentState.beginSelectionHandleDrag(grabbedStart)
                                val cellCenterX = if (grabbedStart) {
                                    (norm.startCol + 0.5f) * cellW
                                } else {
                                    (norm.endCol + 0.5f) * cellW
                                }
                                val cellCenterY = if (grabbedStart) {
                                    sAnchor.y - cellH * 0.5f
                                } else {
                                    eAnchor.y - cellH * 0.5f
                                }
                                activeDragGrabOffset = Offset(
                                    downPos.x - cellCenterX,
                                    downPos.y - cellCenterY
                                )
                                activeDragPointerPos = downPos
                                isDraggingSelection = true

                                try {
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!ch.pressed) break
                                        ch.consume()
                                        activeDragPointerPos = ch.position
                                        val rawTarget = ch.position - activeDragGrabOffset
                                        val clampedTarget = Offset(
                                            rawTarget.x.coerceIn(0f, (size.width - 1f).coerceAtLeast(0f)),
                                            rawTarget.y.coerceIn(0f, (size.height - 1f).coerceAtLeast(0f))
                                        )
                                        val (tRow, col) = screenPointToTranscriptCell(
                                            clampedTarget,
                                            currentState,
                                            currentMetrics
                                        )
                                        currentState.updateSelectionFocus(tRow, col)
                                    }
                                } finally {
                                    isDraggingSelection = false
                                }
                                return@awaitEachGesture
                            }
                        }

                        val velocityTracker = VelocityTracker()
                        velocityTracker.addPosition(down.uptimeMillis, down.position)

                        val longPressJob = coroutineScope.launch {
                            delay(longPressMs.milliseconds)
                            if (!isScrolling && !isPinching) {
                                isSelecting = true
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                val (tRow, col) = screenPointToTranscriptCell(
                                    downPos,
                                    currentState,
                                    currentMetrics
                                )
                                currentState.startWordSelectionAt(tRow, col)
                                currentState.beginSelectionHandleDrag(isStartHandle = false)
                                activeDragGrabOffset = Offset.Zero
                                activeDragPointerPos = downPos
                                isDraggingSelection = true
                            }
                        }

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                event.changes.firstOrNull { it.id == down.id }?.let {
                                    upTime = it.uptimeMillis
                                }
                                val pressedCount = event.changes.count { it.pressed }
                                if (pressedCount == 0) break

                                if (pressedCount >= 2) {
                                    longPressJob.cancel()
                                    isPinching = true
                                    isScrolling = false
                                    isSelecting = false
                                    isDraggingSelection = false
                                    val zoom = event.calculateZoom()
                                    if (zoom != 1f) {
                                        pinchAccum *= zoom
                                        if (pinchAccum >= 1.08f) {
                                            pinchAccum = 1f
                                            currentOnTextSizeChange(currentState.textSizeDp + 1)
                                        } else if (pinchAccum <= 0.92f) {
                                            pinchAccum = 1f
                                            currentOnTextSizeChange(currentState.textSizeDp - 1)
                                        }
                                    }
                                    event.changes.forEach { it.consume() }
                                    continue
                                }

                                if (isPinching) continue

                                val change = event.changes.firstOrNull { it.id == down.id }
                                    ?: event.changes.first()

                                val delta = change.positionChange()
                                val totalDist = (change.position - downPos).getDistance()

                                if (isSelecting) {
                                    activeDragPointerPos = change.position
                                    val clamped = Offset(
                                        change.position.x.coerceIn(0f, (size.width - 1f).coerceAtLeast(0f)),
                                        change.position.y.coerceIn(0f, (size.height - 1f).coerceAtLeast(0f))
                                    )
                                    val (tRow, col) = screenPointToTranscriptCell(
                                        clamped,
                                        currentState,
                                        currentMetrics
                                    )
                                    currentState.updateSelectionFocus(tRow, col)
                                    change.consume()
                                    continue
                                }

                                if (!isScrolling && totalDist > touchSlop) {
                                    longPressJob.cancel()
                                    isScrolling = true
                                }

                                if (isScrolling && delta != Offset.Zero) {
                                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                                    val consumedY = currentState.scrollByPixels(
                                        deltaYPx = delta.y,
                                        cellHeightPx = currentMetrics.cellHeightPx
                                    )
                                    if (consumedY == 0f && abs(delta.y) > 0f) {
                                        // Alternate screen / mouse wheel scroll fallback
                                        altScrollAccumPx += delta.y
                                        val step = currentMetrics.cellHeightPx * 1.3f
                                        while (abs(altScrollAccumPx) >= step) {
                                            val up = altScrollAccumPx > 0f
                                            val (col0, row0) = screenPointToScreenCell(
                                                change.position,
                                                currentMetrics
                                            )
                                            currentState.sendMouseWheel(up, col0, row0)
                                            altScrollAccumPx -= if (up) step else -step
                                        }
                                    }
                                    change.consume()
                                }
                            }
                        } finally {
                            longPressJob.cancel()
                            isDraggingSelection = false
                        }

                        if (isScrolling) {
                            val vel = velocityTracker.calculateVelocity()
                            val vy = vel.y
                            if (abs(vy) > 120f && !currentState.emulator.lock.withLock {
                                    currentState.emulator.isAlternateScreen
                                }
                            ) {
                                flingJob = coroutineScope.launch {
                                    val decay = androidx.compose.animation.core.exponentialDecay<Float>(
                                        frictionMultiplier = 0.7f
                                    )
                                    var lastVal = 0f
                                    try {
                                        androidx.compose.animation.core.Animatable(0f).animateDecay(
                                            initialVelocity = vy * 0.85f,
                                            animationSpec = decay
                                        ) {
                                            val dy = value - lastVal
                                            lastVal = value
                                            val consumed = currentState.scrollByPixels(
                                                dy,
                                                currentMetrics.cellHeightPx
                                            )
                                            if (abs(dy) > 0.5f && consumed == 0f) {
                                                throw CancellationException("Scroll boundary")
                                            }
                                        }
                                    } catch (_: CancellationException) {
                                    }
                                }
                            }
                        } else if (!isPinching && !isSelecting) {
                            val elapsed = upTime - downTime
                            if (elapsed < longPressMs + 200L) {
                                if (currentState.selection != null) {
                                    currentState.clearSelection()
                                } else {
                                    val (col0, row0) = screenPointToScreenCell(
                                        downPos,
                                        currentMetrics
                                    )
                                    currentState.sendMouseClick(col0, row0)
                                    showKeyboard()
                                }
                            }
                        }
                    }
                }
        ) {
            // Observe Compose states to trigger Canvas redraws smoothly
            val tick = state.frameTick
            val scrollOffset = state.scrollOffsetRows
            val selection = state.selection
            val blinkVisible = state.cursorBlinkVisible
            val focused = state.isFocused
            val scheme = state.colorScheme
            // Suppress unused warning; read creates Compose snapshot subscription
            @Suppress("UNUSED_VARIABLE")
            val unusedTick = tick

            drawIntoCanvas { canvas ->
                renderer.draw(
                    canvas = canvas.nativeCanvas,
                    widthPx = size.width,
                    heightPx = size.height,
                    state = state,
                    metrics = metrics,
                    scheme = scheme,
                    scrollOffsetRows = scrollOffset,
                    selection = selection,
                    isFocused = focused,
                    cursorBlinkVisible = blinkVisible
                )
            }
        }

        // Draggable teardrop handles + Material 3 contextual action pill
        val activeSelection = state.selection
        if (activeSelection != null) {
            TerminalSelectionOverlay(
                state = state,
                selection = activeSelection,
                metrics = metrics,
                viewportWidthPx = wPx,
                viewportHeightPx = hPx,
                showActionBar = !isDraggingSelection,
                extraSelectionActions = extraSelectionActions,
                onCopy = {
                    val copied = state.selectedText()
                    if (copied.isNotEmpty()) {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Terminal", copied))
                    }
                    state.clearSelection()
                },
                onPaste = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val text = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
                    if (!text.isNullOrEmpty()) {
                        state.sendPaste(text)
                    }
                    state.clearSelection()
                },
                onSelectAll = {
                    state.selectAll()
                },
                onOpenUrl = { url ->
                    runCatching {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(intent)
                    }
                    state.clearSelection()
                }
            )
        }

        // Scroll-to-bottom FAB when scrolled up in scrollback history
        AnimatedVisibility(
            visible = !state.isScrolledToBottom(),
            enter = fadeIn() + scaleIn(),
            exit = fadeOut() + scaleOut(),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(12.dp)
        ) {
            SmallFloatingActionButton(
                onClick = { state.scrollToBottom() },
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Jump to bottom"
                )
            }
        }
    }
}

@Composable
private fun TerminalSelectionOverlay(
    state: TerminalState,
    selection: TerminalSelection,
    metrics: TerminalMetrics,
    viewportWidthPx: Float,
    viewportHeightPx: Float,
    showActionBar: Boolean,
    extraSelectionActions: List<TerminalSelectionAction>,
    onCopy: () -> Unit,
    onPaste: () -> Unit,
    onSelectAll: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val norm = selection.normalized()
    val density = LocalDensity.current
    val topVisibleRow = remember(state.frameTick, state.scrollOffsetRows) {
        state.emulator.lock.withLock {
            val buf = state.emulator.activeBuffer
            (buf.scrollbackCount - state.scrollOffsetRows).coerceAtLeast(0f)
        }
    }

    val startX = norm.startCol * metrics.cellWidthPx
    val startY = (norm.startRow - topVisibleRow) * metrics.cellHeightPx
    val endX = (norm.endCol + 1) * metrics.cellWidthPx
    val endY = (norm.endRow - topVisibleRow) * metrics.cellHeightPx

    val handleRadiusDp = 10.dp
    val handleRadiusPx = with(density) { handleRadiusDp.toPx() }
    val handleColor = MaterialTheme.colorScheme.primary

    Box(modifier = Modifier.fillMaxSize()) {
        // Smooth geometric teardrop handles (hit-tested cleanly in parent Canvas gesture)
        Canvas(modifier = Modifier.fillMaxSize()) {
            fun drawTeardrop(anchor: Offset, pointLeft: Boolean) {
                if (anchor.y < 0f || anchor.y > size.height + metrics.cellHeightPx) return
                val cx = if (pointLeft) anchor.x - handleRadiusPx else anchor.x + handleRadiusPx
                val cy = anchor.y + handleRadiusPx * 1.2f
                val circleRect = Rect(
                    cx - handleRadiusPx,
                    cy - handleRadiusPx,
                    cx + handleRadiusPx,
                    cy + handleRadiusPx
                )
                val path = Path().apply {
                    moveTo(anchor.x, anchor.y)
                    if (pointLeft) {
                        lineTo(cx + handleRadiusPx, cy)
                        arcTo(
                            rect = circleRect,
                            startAngleDegrees = 0f,
                            sweepAngleDegrees = 270f,
                            forceMoveTo = false
                        )
                    } else {
                        lineTo(cx - handleRadiusPx, cy)
                        arcTo(
                            rect = circleRect,
                            startAngleDegrees = 180f,
                            sweepAngleDegrees = -270f,
                            forceMoveTo = false
                        )
                    }
                    close()
                }
                drawPath(
                    path = path,
                    color = Color.Black.copy(alpha = 0.22f),
                    style = Stroke(width = 2.5.dp.toPx())
                )
                drawPath(path = path, color = handleColor, style = Fill)
                drawCircle(
                    color = Color.White.copy(alpha = 0.9f),
                    radius = 2.75.dp.toPx(),
                    center = Offset(cx, cy)
                )
            }

            drawTeardrop(Offset(startX, startY + metrics.cellHeightPx), pointLeft = true)
            drawTeardrop(Offset(endX, endY + metrics.cellHeightPx), pointLeft = false)
        }

        // Measured floating Material 3 pill toolbar (auto-hidden while actively dragging)
        val detectedUrl = remember(norm, state.frameTick) { state.detectSelectedUrl() }
        var barWidthPx by remember { mutableIntStateOf(0) }
        var barHeightPx by remember { mutableIntStateOf(0) }
        val marginPx = with(density) { 10.dp.toPx() }
        val clearancePx = with(density) { 10.dp.toPx() }
        val handleClearancePx = handleRadiusPx * 2.5f + clearancePx

        val effectiveBarH = if (barHeightPx > 0) barHeightPx.toFloat() else with(density) { 40.dp.toPx() }
        val effectiveBarW = if (barWidthPx > 0) barWidthPx.toFloat() else with(density) { 220.dp.toPx() }

        val targetY = when {
            startY - effectiveBarH - clearancePx >= marginPx -> {
                (startY - effectiveBarH - clearancePx)
                    .coerceIn(marginPx, (viewportHeightPx - effectiveBarH - marginPx).coerceAtLeast(marginPx))
            }

            endY + metrics.cellHeightPx + handleClearancePx + effectiveBarH <= viewportHeightPx - marginPx -> {
                endY + metrics.cellHeightPx + handleClearancePx
            }

            else -> {
                marginPx
            }
        }

        val anchorMidX = if (norm.startRow == norm.endRow) {
            (startX + endX) * 0.5f
        } else {
            viewportWidthPx * 0.5f
        }
        val maxX = (viewportWidthPx - effectiveBarW - marginPx).coerceAtLeast(marginPx)
        val targetX = (anchorMidX - effectiveBarW * 0.5f).coerceIn(marginPx, maxX)

        AnimatedVisibility(
            visible = showActionBar,
            enter = fadeIn() + scaleIn(initialScale = 0.92f),
            exit = fadeOut() + scaleOut(targetScale = 0.92f),
            modifier = Modifier
                .offset { IntOffset(targetX.roundToInt(), targetY.roundToInt()) }
                .wrapContentSize()
        ) {
            Surface(
                modifier = Modifier.onSizeChanged {
                    barWidthPx = it.width
                    barHeightPx = it.height
                },
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(
                    0.75.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                ),
                shadowElevation = 8.dp,
                tonalElevation = 4.dp
            ) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SelectionMenuChip("Copy", Icons.Rounded.ContentCopy, onClick = onCopy)
                    SelectionMenuDivider()
                    SelectionMenuChip("Paste", Icons.Rounded.ContentPaste, onClick = onPaste)
                    SelectionMenuDivider()
                    SelectionMenuChip("All", Icons.Rounded.SelectAll, onClick = onSelectAll)
                    if (detectedUrl != null) {
                        SelectionMenuDivider()
                        SelectionMenuChip("Open", Icons.Rounded.OpenInBrowser) {
                            onOpenUrl(detectedUrl)
                        }
                    }
                    extraSelectionActions.forEach { action ->
                        if (action.isVisible(state)) {
                            SelectionMenuDivider()
                            SelectionMenuChip(action.label, action.icon) {
                                action.onClick(state)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectionMenuDivider() {
    VerticalDivider(
        modifier = Modifier.height(18.dp),
        thickness = 0.75.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    )
}

@Composable
private fun SelectionMenuChip(
    label: String,
    icon: ImageVector?,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.width(5.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

private fun screenPointToScreenCell(
    pos: Offset,
    metrics: TerminalMetrics,
): Pair<Int, Int> {
    val col = floor(pos.x / metrics.cellWidthPx).toInt().coerceAtLeast(0)
    val row = floor(pos.y / metrics.cellHeightPx).toInt().coerceAtLeast(0)
    return col to row
}

private fun screenPointToTranscriptCell(
    pos: Offset,
    state: TerminalState,
    metrics: TerminalMetrics,
): Pair<Int, Int> {
    val col = floor(pos.x / metrics.cellWidthPx).toInt().coerceAtLeast(0)
    val screenRow = floor(pos.y / metrics.cellHeightPx).toInt().coerceAtLeast(0)
    return state.emulator.lock.withLock {
        val buf = state.emulator.activeBuffer
        val topTranscript = (buf.scrollbackCount - state.scrollOffsetRows).coerceAtLeast(0f)
        val tRow = (topTranscript + screenRow).toInt().coerceIn(0, (buf.totalRows - 1).coerceAtLeast(0))
        val c = col.coerceIn(0, (buf.columns - 1).coerceAtLeast(0))
        tRow to c
    }
}

/**
 * High-performance Skia Canvas renderer with run batching and zero per-frame cell allocations.
 */
private class TerminalCanvasRenderer {
    private val bgPaint = Paint().apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isSubpixelText = true
        fontFeatureSettings = "liga 0, clig 0, calt 0"
    }
    private val decorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val cursorStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val curlyPath = NativePath()
    private var asciiRunBuffer = CharArray(256)
    private val graphemeScratch = StringBuilder(16)

    fun draw(
        canvas: NativeCanvas,
        widthPx: Float,
        heightPx: Float,
        state: TerminalState,
        metrics: TerminalMetrics,
        scheme: TerminalColorScheme,
        scrollOffsetRows: Float,
        selection: TerminalSelection?,
        isFocused: Boolean,
        cursorBlinkVisible: Boolean
    ) {
        // 1. Clear full viewport background
        bgPaint.color = scheme.background
        canvas.drawRect(0f, 0f, widthPx, heightPx, bgPaint)

        val normSel = selection?.normalized()

        state.emulator.lock.withLock {
            val emu = state.emulator
            val buf = emu.activeBuffer
            val graphemePool = buf.graphemePool
            val cols = buf.columns
            val screenRows = buf.rows
            val scrollback = buf.scrollbackCount

            if (asciiRunBuffer.size < cols) {
                asciiRunBuffer = CharArray(cols)
            }

            val topRowFloat = if (emu.isAlternateScreen) {
                0f
            } else {
                (scrollback - scrollOffsetRows).coerceIn(0f, scrollback.toFloat())
            }
            val firstRow = floor(topRowFloat).toInt().coerceIn(0, (buf.totalRows - 1).coerceAtLeast(0))
            val subRowPixelOffset = (topRowFloat - firstRow) * metrics.cellHeightPx
            val visibleRowCount = ceil((heightPx + subRowPixelOffset) / metrics.cellHeightPx).toInt() + 1
            val lastRow = (firstRow + visibleRowCount).coerceAtMost(buf.totalRows - 1)

            val cursorTranscriptRow = scrollback + emu.cursorRow
            val cursorCol = emu.cursorCol
            val cursorVisible = emu.cursorVisible
            val cursorStyle = emu.cursorStyle

            textPaint.textSize = metrics.textSizePx
            val cellW = metrics.cellWidthPx
            val cellH = metrics.cellHeightPx

            for (tRow in firstRow..lastRow) {
                val row = buf.transcriptRow(tRow) ?: continue
                val rowTop = (tRow - firstRow) * cellH - subRowPixelOffset
                val rowBottom = rowTop + cellH
                val baseline = rowTop + metrics.baselineOffsetPx

                drawRowBackgrounds(canvas, row, cols, rowTop, rowBottom, cellW, scheme)

                if (normSel != null && tRow in normSel.startRow..normSel.endRow) {
                    val selStart = if (tRow == normSel.startRow) normSel.startCol else 0
                    val selEnd = if (tRow == normSel.endRow) normSel.endCol else cols - 1
                    if (selStart <= selEnd) {
                        bgPaint.color = scheme.selectionBackground
                        canvas.drawRect(
                            selStart * cellW,
                            rowTop,
                            (selEnd + 1) * cellW,
                            rowBottom,
                            bgPaint
                        )
                    }
                }

                drawRowTextAndDecorations(
                    canvas = canvas,
                    row = row,
                    cols = cols,
                    rowTop = rowTop,
                    rowBottom = rowBottom,
                    baseline = baseline,
                    cellW = cellW,
                    metrics = metrics,
                    scheme = scheme,
                    graphemePool = graphemePool
                )

                if (cursorVisible && tRow == cursorTranscriptRow && cursorCol in 0 until cols) {
                    drawCursor(
                        canvas = canvas,
                        row = row,
                        cursorCol = cursorCol,
                        rowTop = rowTop,
                        rowBottom = rowBottom,
                        baseline = baseline,
                        cellW = cellW,
                        metrics = metrics,
                        scheme = scheme,
                        graphemePool = graphemePool,
                        cursorShape = cursorStyle.shape,
                        isFocused = isFocused,
                        blinkVisible = cursorBlinkVisible
                    )
                }
            }

            // Thin vertical scrollbar when scrollback history exists and user is scrolled up
            if (!emu.isAlternateScreen && scrollback > 0 && scrollOffsetRows > 0.01f) {
                val totalRows = buf.totalRows.toFloat().coerceAtLeast(1f)
                val barMargin = 4f
                val barWidth = 6f
                val trackHeight = (heightPx - barMargin * 2f).coerceAtLeast(1f)
                val thumbHeight = ((screenRows / totalRows) * trackHeight).coerceIn(28f, trackHeight)
                val scrollFraction = (topRowFloat / scrollback.toFloat()).coerceIn(0f, 1f)
                val thumbTop = barMargin + scrollFraction * (trackHeight - thumbHeight)
                bgPaint.color = (scheme.foreground and 0x00FFFFFF) or 0x55000000
                canvas.drawRoundRect(
                    widthPx - barWidth - barMargin,
                    thumbTop,
                    widthPx - barMargin,
                    thumbTop + thumbHeight,
                    barWidth * 0.5f,
                    barWidth * 0.5f,
                    bgPaint
                )
            }
        }
    }

    private fun drawRowBackgrounds(
        canvas: NativeCanvas,
        row: TerminalRow,
        cols: Int,
        rowTop: Float,
        rowBottom: Float,
        cellW: Float,
        scheme: TerminalColorScheme
    ) {
        val rowCols = minOf(cols, row.columns)
        var col = 0
        while (col < rowCols) {
            val style = row.styles[col]
            val bg = scheme.resolveBackground(style)
            if (bg == scheme.background) {
                col++
                continue
            }
            val startCol = col
            col++
            while (col < rowCols && scheme.resolveBackground(row.styles[col]) == bg) {
                col++
            }
            bgPaint.color = bg
            canvas.drawRect(startCol * cellW, rowTop, col * cellW, rowBottom, bgPaint)
        }
    }

    private fun drawRowTextAndDecorations(
        canvas: NativeCanvas,
        row: TerminalRow,
        cols: Int,
        rowTop: Float,
        rowBottom: Float,
        baseline: Float,
        cellW: Float,
        metrics: TerminalMetrics,
        scheme: TerminalColorScheme,
        graphemePool: GraphemePool
    ) {
        val rowCols = minOf(cols, row.columns)
        var col = 0
        while (col < rowCols) {
            val style = row.styles[col]
            if (TerminalStyle.isWideContinuation(style)) {
                col++
                continue
            }

            val ch = row.chars[col]
            val hasDecor = TerminalStyle.underlineStyle(style) != TerminalStyle.UNDERLINE_NONE ||
                TerminalStyle.isStrikethrough(style) ||
                TerminalStyle.hasHyperlink(style)

            if (ch == TerminalRow.SPACE_CODEPOINT && !hasDecor) {
                col++
                continue
            }

            val isHidden = TerminalStyle.isHidden(style)
            val fgColor = scheme.resolveForeground(style)

            // Fast batched path for printable ASCII runs of identical visual style
            if (ch in 32..126 && !TerminalStyle.isWideChar(style)) {
                val runStyle = style and TerminalStyle.VISUAL_MASK
                val startCol = col
                var runLen = 0
                while (col < rowCols) {
                    val s = row.styles[col]
                    val c = row.chars[col]
                    if ((s and TerminalStyle.VISUAL_MASK) != runStyle ||
                        TerminalStyle.isWideChar(s) ||
                        TerminalStyle.isWideContinuation(s) ||
                        c !in 32..126
                    ) {
                        break
                    }
                    asciiRunBuffer[runLen++] = c.toChar()
                    col++
                }

                if (!isHidden) {
                    applyTextPaintStyle(style, fgColor, metrics)
                    canvas.drawText(asciiRunBuffer, 0, runLen, startCol * cellW, baseline, textPaint)
                }

                if (hasDecor) {
                    drawDecorations(
                        canvas = canvas,
                        style = style,
                        fgColor = fgColor,
                        left = startCol * cellW,
                        right = col * cellW,
                        rowTop = rowTop,
                        rowBottom = rowBottom,
                        baseline = baseline,
                        metrics = metrics
                    )
                }
                continue
            }

            // Single-cell path for Unicode, wide chars, box-drawing, and grapheme clusters
            val spanCols = if (TerminalStyle.isWideChar(style) && col + 1 < rowCols) 2 else 1
            if (!isHidden && ch != TerminalRow.SPACE_CODEPOINT) {
                applyTextPaintStyle(style, fgColor, metrics)
                if (ch >= 0) {
                    if (ch <= 0xFFFF) {
                        asciiRunBuffer[0] = ch.toChar()
                        canvas.drawText(asciiRunBuffer, 0, 1, col * cellW, baseline, textPaint)
                    } else {
                        graphemeScratch.setLength(0)
                        graphemeScratch.appendCodePoint(ch)
                        canvas.drawText(graphemeScratch, 0, graphemeScratch.length, col * cellW, baseline, textPaint)
                    }
                } else {
                    val cluster = graphemePool.get(ch)
                    if (cluster != null) {
                        canvas.drawText(cluster, col * cellW, baseline, textPaint)
                    }
                }
            }

            if (hasDecor) {
                drawDecorations(
                    canvas = canvas,
                    style = style,
                    fgColor = fgColor,
                    left = col * cellW,
                    right = (col + spanCols) * cellW,
                    rowTop = rowTop,
                    rowBottom = rowBottom,
                    baseline = baseline,
                    metrics = metrics
                )
            }
            col += spanCols
        }
    }

    private fun drawDecorations(
        canvas: NativeCanvas,
        style: Long,
        fgColor: Int,
        left: Float,
        right: Float,
        rowTop: Float,
        rowBottom: Float,
        baseline: Float,
        metrics: TerminalMetrics
    ) {
        val strokeW = (metrics.textSizePx * 0.07f).coerceAtLeast(1.5f)
        decorPaint.strokeWidth = strokeW
        decorPaint.color = fgColor

        val underlineMode = TerminalStyle.underlineStyle(style)
        val underlineY = (baseline + strokeW * 2f).coerceAtMost(rowBottom - strokeW)
        when (underlineMode) {
            TerminalStyle.UNDERLINE_SINGLE -> {
                canvas.drawLine(left, underlineY, right, underlineY, decorPaint)
            }

            TerminalStyle.UNDERLINE_DOUBLE -> {
                canvas.drawLine(left, underlineY - strokeW, right, underlineY - strokeW, decorPaint)
                canvas.drawLine(left, underlineY + strokeW * 1.2f, right, underlineY + strokeW * 1.2f, decorPaint)
            }

            TerminalStyle.UNDERLINE_CURLY -> {
                curlyPath.reset()
                val amp = strokeW * 1.1f
                val step = (metrics.cellWidthPx * 0.5f).coerceAtLeast(3f)
                var x = left
                var up = true
                curlyPath.moveTo(x, underlineY)
                while (x < right) {
                    val nextX = (x + step).coerceAtMost(right)
                    val targetY = if (up) underlineY - amp else underlineY + amp
                    curlyPath.lineTo(nextX, targetY)
                    x = nextX
                    up = !up
                }
                canvas.drawPath(curlyPath, decorPaint)
            }

            TerminalStyle.UNDERLINE_NONE -> {
                if (TerminalStyle.hasHyperlink(style)) {
                    decorPaint.color = (fgColor and 0x00FFFFFF) or 0x77000000
                    canvas.drawLine(left, underlineY, right, underlineY, decorPaint)
                }
            }
        }

        if (TerminalStyle.isStrikethrough(style)) {
            val strikeY = rowTop + (rowBottom - rowTop) * 0.52f
            decorPaint.color = fgColor
            canvas.drawLine(left, strikeY, right, strikeY, decorPaint)
        }
    }

    private fun drawCursor(
        canvas: NativeCanvas,
        row: TerminalRow,
        cursorCol: Int,
        rowTop: Float,
        rowBottom: Float,
        baseline: Float,
        cellW: Float,
        metrics: TerminalMetrics,
        scheme: TerminalColorScheme,
        graphemePool: GraphemePool,
        cursorShape: CursorShape,
        isFocused: Boolean,
        blinkVisible: Boolean
    ) {
        val style = row.styles[cursorCol]
        val spanCols = if (TerminalStyle.isWideChar(style) && cursorCol + 1 < row.columns) 2 else 1
        val left = cursorCol * cellW
        val right = left + spanCols * cellW

        if (!isFocused) {
            cursorStrokePaint.color = scheme.cursor
            cursorStrokePaint.strokeWidth = (metrics.textSizePx * 0.08f).coerceAtLeast(1.5f)
            canvas.drawRect(left + 1f, rowTop + 1f, right - 1f, rowBottom - 1f, cursorStrokePaint)
            return
        }

        if (!blinkVisible) return

        bgPaint.color = scheme.cursor
        when (cursorShape) {
            CursorShape.BLOCK -> {
                canvas.drawRect(left, rowTop, right, rowBottom, bgPaint)
                val ch = row.chars[cursorCol]
                if (ch != TerminalRow.SPACE_CODEPOINT && !TerminalStyle.isHidden(style)) {
                    applyTextPaintStyle(style, scheme.cursorText, metrics)
                    if (ch >= 0) {
                        graphemeScratch.setLength(0)
                        graphemeScratch.appendCodePoint(ch)
                        canvas.drawText(
                            graphemeScratch,
                            0,
                            graphemeScratch.length,
                            left,
                            baseline,
                            textPaint
                        )
                    } else {
                        graphemePool.get(ch)?.let { cluster ->
                            canvas.drawText(cluster, left, baseline, textPaint)
                        }
                    }
                }
            }

            CursorShape.UNDERLINE -> {
                val thickness = (metrics.cellHeightPx * 0.12f).coerceAtLeast(3f)
                canvas.drawRect(left, rowBottom - thickness, right, rowBottom, bgPaint)
            }

            CursorShape.BAR -> {
                val thickness = (cellW * 0.18f).coerceAtLeast(3f)
                canvas.drawRect(left, rowTop, left + thickness, rowBottom, bgPaint)
            }
        }
    }

    private fun applyTextPaintStyle(style: Long, color: Int, metrics: TerminalMetrics) {
        val bold = TerminalStyle.isBold(style)
        val italic = TerminalStyle.isItalic(style)
        textPaint.typeface = when {
            bold && italic -> metrics.boldItalicTypeface
            bold -> metrics.boldTypeface
            italic -> metrics.italicTypeface
            else -> metrics.regularTypeface
        }
        textPaint.color = color
    }
}
