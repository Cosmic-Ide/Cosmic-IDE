/*
 * This file is part of Cosmic IDE.
 * Cosmic IDE is a free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.
 * Cosmic IDE is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 * You should have received a copy of the GNU General Public License along with Cosmic IDE. If not, see <https://www.gnu.org/licenses/>.
 */

package org.cosmicide.core.editor.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.cosmicide.core.editor.layout.LineMetrics
import org.cosmicide.core.editor.state.EditorState
import org.cosmicide.core.editor.theme.EditorTheme
import kotlin.math.max
import kotlin.math.roundToInt

internal data class FastScrollThumb(
    val top: Float,
    val height: Float,
    val maxScroll: Float,
)

internal object FastScrollGeometry {

    fun computeThumb(
        viewportHeight: Float,
        totalContentHeight: Float,
        scrollY: Float,
        minThumbHeight: Float,
    ): FastScrollThumb? {
        if (viewportHeight <= 0f || totalContentHeight <= viewportHeight) return null
        val visibleRatio = (viewportHeight / totalContentHeight).coerceIn(0.05f, 1f)
        val thumbHeight = max(minThumbHeight, viewportHeight * visibleRatio)
            .coerceAtMost(viewportHeight * 0.85f)
        val maxScroll = max(1f, totalContentHeight - viewportHeight)
        val fraction = (scrollY / maxScroll).coerceIn(0f, 1f)
        val thumbTop = fraction * (viewportHeight - thumbHeight)
        return FastScrollThumb(
            top = thumbTop,
            height = thumbHeight,
            maxScroll = maxScroll,
        )
    }

    fun scrollYForTouch(
        touchY: Float,
        viewportHeight: Float,
        thumbHeight: Float,
        maxScroll: Float,
    ): Float {
        val trackRange = (viewportHeight - thumbHeight).coerceAtLeast(1f)
        val fraction = ((touchY - thumbHeight / 2f) / trackRange).coerceIn(0f, 1f)
        return fraction * maxScroll
    }
}

/**
 * Interactive right-edge fast scroller for [CodeEditor] with tap-to-jump,
 * drag-to-scrub, draw-phase thumb rendering (zero recomposition per scroll pixel),
 * and a floating line indicator pill.
 */
@Composable
internal fun EditorFastScroller(
    state: EditorState,
    theme: EditorTheme,
    metrics: LineMetrics,
    onFastScrollStart: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val minThumbHeightPx = with(density) { 32.dp.toPx() }
    val currentMetrics by rememberUpdatedState(metrics)

    val viewportHeight = state.viewportHeight
    val totalContentHeight = state.foldingModel.visualLineCount * metrics.lineHeight
    if (viewportHeight <= 0f || totalContentHeight <= viewportHeight) return

    var isDragging by remember { mutableStateOf(false) }
    var isScrollingRecently by remember { mutableStateOf(false) }

    LaunchedEffect(state) {
        var initialized = false
        snapshotFlow { state.scrollY }.collectLatest {
            if (!initialized) {
                initialized = true
                return@collectLatest
            }
            isScrollingRecently = true
            delay(1200L)
            isScrollingRecently = false
        }
    }

    val thumbWidth by animateDpAsState(
        targetValue = when {
            isDragging -> 8.dp
            isScrollingRecently -> 5.dp
            else -> 4.dp
        },
        label = "fastScrollThumbWidth",
    )
    val thumbAlpha by animateFloatAsState(
        targetValue = when {
            isDragging -> 0.95f
            isScrollingRecently -> 0.75f
            else -> 0.38f
        },
        label = "fastScrollThumbAlpha",
    )

    fun jumpTo(touchY: Float) {
        val vpHeight = state.viewportHeight
        val contentHeight = state.foldingModel.visualLineCount * currentMetrics.lineHeight
        val latestThumb = FastScrollGeometry.computeThumb(
            viewportHeight = vpHeight,
            totalContentHeight = contentHeight,
            scrollY = state.scrollY,
            minThumbHeight = minThumbHeightPx,
        ) ?: return
        state.scrollY = FastScrollGeometry.scrollYForTouch(
            touchY = touchY,
            viewportHeight = vpHeight,
            thumbHeight = latestThumb.height,
            maxScroll = latestThumb.maxScroll,
        )
    }

    Box(modifier = modifier.fillMaxSize()) {
        // Right-edge touch strip for tap-to-jump and vertical drag scrubbing
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .width(28.dp)
                .fillMaxHeight()
                .pointerInput(state) {
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            isDragging = true
                            onFastScrollStart()
                            jumpTo(offset.y)
                        },
                        onDragEnd = { isDragging = false },
                        onDragCancel = { isDragging = false },
                        onVerticalDrag = { change, _ ->
                            change.consume()
                            jumpTo(change.position.y)
                        },
                    )
                }
                .pointerInput(state) {
                    detectTapGestures { offset ->
                        onFastScrollStart()
                        jumpTo(offset.y)
                    }
                },
        )

        // Draw-phase scrollbar thumb (reads state.scrollY only during draw)
        val thumbColor = if (isDragging) {
            theme.gutterActiveText
        } else {
            theme.gutterText.copy(alpha = thumbAlpha)
        }
        Canvas(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 3.dp)
                .width(10.dp)
                .fillMaxHeight(),
        ) {
            val contentHeight = state.foldingModel.visualLineCount * currentMetrics.lineHeight
            val thumb = FastScrollGeometry.computeThumb(
                viewportHeight = size.height,
                totalContentHeight = contentHeight,
                scrollY = state.scrollY,
                minThumbHeight = minThumbHeightPx,
            ) ?: return@Canvas

            val widthPx = thumbWidth.toPx()
            val left = size.width - widthPx
            val radius = widthPx / 2f
            drawRoundRect(
                color = thumbColor,
                topLeft = Offset(left, thumb.top),
                size = Size(widthPx, thumb.height),
                cornerRadius = CornerRadius(radius, radius),
            )
        }

        // Floating line indicator pill shown only while actively dragging
        if (isDragging) {
            val thumb = FastScrollGeometry.computeThumb(
                viewportHeight = viewportHeight,
                totalContentHeight = totalContentHeight,
                scrollY = state.scrollY,
                minThumbHeight = minThumbHeightPx,
            )
            if (thumb != null) {
                var bubbleHeightPx by remember { mutableIntStateOf(0) }
                val bubbleMarginPx = with(density) { 8.dp.toPx() }
                val maxBubbleY = (viewportHeight - bubbleHeightPx - bubbleMarginPx)
                    .coerceAtLeast(bubbleMarginPx)
                val bubbleY = (thumb.top + thumb.height / 2f - bubbleHeightPx / 2f)
                    .coerceIn(bubbleMarginPx, maxBubbleY)

                AnimatedVisibility(
                    visible = true,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset {
                            IntOffset(-with(density) { 34.dp.roundToPx() }, bubbleY.roundToInt())
                        },
                ) {
                    val totalVisual = state.foldingModel.visualLineCount
                    val topVisualLine = if (totalVisual > 0 && metrics.lineHeight > 0f) {
                        (state.scrollY / metrics.lineHeight).toInt().coerceIn(0, totalVisual - 1)
                    } else {
                        0
                    }
                    val physicalLine = state.foldingModel.visualToPhysical(topVisualLine) + 1
                    val lineCount = state.buffer.lineCount.coerceAtLeast(1)

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = theme.gutterBackground,
                        contentColor = theme.text,
                        border = BorderStroke(1.dp, theme.gutterActiveText.copy(alpha = 0.45f)),
                        shadowElevation = 6.dp,
                        modifier = Modifier.onSizeChanged { bubbleHeightPx = it.height },
                    ) {
                        Text(
                            text = "Ln $physicalLine / $lineCount",
                            color = theme.text,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }
    }
}
