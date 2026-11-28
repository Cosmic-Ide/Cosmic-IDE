package org.cosmicide.core.editor.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlin.math.sqrt

/**
 * High-performance, low-latency multi-touch gesture detector for code editors.
 *
 * Coordinates:
 * - Touch down: cancels any in-flight fling animation
 * - 1-finger tap & double tap (cursor placement and word selection)
 * - 1-finger long press (symbol actions and contextual code actions)
 * - 1-finger drag (smooth 2D panning/scrolling with velocity tracking)
 * - 1-finger fling with inertial momentum scrolling
 * - 2-finger continuous pinch zoom (adjusts font size smoothly on the go)
 */
suspend fun PointerInputScope.detectEditorGestures(
    onDown: () -> Unit = {},
    onTap: (Offset) -> Unit,
    onDoubleTap: (Offset) -> Unit,
    onLongPress: ((Offset) -> Unit)? = null,
    onPan: (Offset) -> Unit,
    onFling: (velocity: Offset) -> Unit,
    onPinchZoom: (zoomFactor: Float, centroid: Offset) -> Unit,
) {
    var lastTapTime = 0L
    var lastTapPos = Offset.Zero
    val longPressTimeout = viewConfiguration.longPressTimeoutMillis.coerceIn(300L, 500L)

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        onDown()
        val downPos = down.position
        val downTime = System.currentTimeMillis()

        var isZooming = false
        var isPanning = false
        var hasTriggeredLongPress = false
        var lastCentroid = downPos
        var prevDist = 0f

        val velocityTracker = VelocityTracker()
        velocityTracker.addPosition(down.uptimeMillis, down.position)

        var active: List<androidx.compose.ui.input.pointer.PointerInputChange>

        do {
            val remaining = (longPressTimeout - (System.currentTimeMillis() - downTime)).coerceAtLeast(0L)
            val event = if (!hasTriggeredLongPress && !isPanning && !isZooming && remaining > 0 && onLongPress != null) {
                withTimeoutOrNull(remaining) {
                    awaitPointerEvent()
                }
            } else {
                awaitPointerEvent()
            }

            if (event == null) {
                // Long press timeout reached without movement
                if (!hasTriggeredLongPress && !isPanning && !isZooming) {
                    hasTriggeredLongPress = true
                    onLongPress?.invoke(downPos)
                }
                active = currentEvent.changes.filter { it.pressed }
                continue
            }

            active = event.changes.filter { it.pressed }

            if (active.size >= 2) {
                // Two or more fingers: Continuous Pinch-to-zoom & 2-finger pan
                isPanning = false
                val p1 = active[0].position
                val p2 = active[1].position
                val dx = p1.x - p2.x
                val dy = p1.y - p2.y
                val dist = sqrt((dx * dx) + (dy * dy))
                val centroid = Offset((p1.x + p2.x) / 2f, (p1.y + p2.y) / 2f)

                if (!isZooming) {
                    isZooming = true
                    prevDist = dist
                    lastCentroid = centroid
                } else {
                    if ((prevDist > 10f) && (dist > 10f)) {
                        val zoomFactor = dist / prevDist
                        val panDelta = centroid - lastCentroid
                        onPinchZoom(zoomFactor, centroid)
                        onPan(panDelta)
                        prevDist = dist
                        lastCentroid = centroid
                    }
                }

                active.forEach { it.consume() }
            } else if (active.size == 1 && !isZooming) {
                // Single finger: Pan/Scroll with velocity tracking
                val change = active[0]
                velocityTracker.addPosition(change.uptimeMillis, change.position)
                val totalDist = (change.position - downPos).getDistance()
                lastCentroid = change.position

                val slop = viewConfiguration.touchSlop * 0.45f
                if (!isPanning && (totalDist > slop || (totalDist > 8f && (change.uptimeMillis - downTime) < 250L))) {
                    isPanning = true
                }

                if (isPanning) {
                    val panDelta = change.positionChange()
                    onPan(panDelta)
                    change.consume()
                }
            }
        } while (active.isNotEmpty())

        if (!isZooming) {
            val velocity = velocityTracker.calculateVelocity()
            val speed = sqrt(velocity.x * velocity.x + velocity.y * velocity.y)

            // Relaxed fling requirements: trigger whenever panning ended with velocity,
            // or on quick flick strokes even if touch slop wasn't fully traversed
            if (isPanning && speed >= 35f) {
                onFling(Offset(velocity.x, velocity.y))
            } else if (!isPanning && speed >= 120f && (downPos - lastCentroid).getDistance() > 8f) {
                onFling(Offset(velocity.x, velocity.y))
            } else if (!isPanning && !hasTriggeredLongPress) {
                val now = System.currentTimeMillis()
                val elapsed = now - downTime
                val distFromLastTap = (downPos - lastTapPos).getDistance()

                if (elapsed >= longPressTimeout && onLongPress != null) {
                    onLongPress.invoke(downPos)
                } else if (elapsed < 300L) {
                    if (now - lastTapTime < 350L && distFromLastTap < 40f) {
                        onDoubleTap(downPos)
                        lastTapTime = 0L
                    } else {
                        onTap(downPos)
                        lastTapTime = now
                        lastTapPos = downPos
                    }
                }
            }
        }
    }
}
