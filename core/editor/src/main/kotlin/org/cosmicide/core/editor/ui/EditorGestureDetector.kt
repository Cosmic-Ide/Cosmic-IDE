package org.cosmicide.core.editor.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlin.math.abs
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
 * - 2-finger continuous pinch zoom & pan (with pointer-ID tracking and zoom deadzone)
 */
suspend fun PointerInputScope.detectEditorGestures(
    onDown: () -> Unit = {},
    onTap: (Offset) -> Unit,
    onDoubleTap: (Offset) -> Unit,
    onLongPress: ((Offset) -> Unit)? = null,
    onPan: (Offset) -> Unit,
    onFling: (velocity: Offset) -> Unit,
    onPinchStart: () -> Unit = {},
    onPinchZoom: (zoomFactor: Float, panDelta: Offset, centroid: Offset) -> Unit,
    onPinchEnd: () -> Unit = {},
) {
    var lastTapTime = 0L
    var lastTapPos = Offset.Zero
    val longPressTimeout = viewConfiguration.longPressTimeoutMillis.coerceIn(300L, 500L)
    val zoomSlop = (viewConfiguration.touchSlop * 0.6f).coerceAtLeast(12f)
    val minPinchSpan = 24f

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        onDown()
        val downPos = down.position
        val downTime = System.currentTimeMillis()

        var hadMultiTouch = false
        var isTwoFingerActive = false
        var isPanning = false
        var hasTriggeredLongPress = false
        var lastCentroid = downPos
        var prevDist = 0f
        var initialPinchSpan = 0f
        var isZoomUnlocked = false
        var trackedId1: PointerId? = null
        var trackedId2: PointerId? = null

        val velocityTracker = VelocityTracker()
        velocityTracker.addPosition(down.uptimeMillis, down.position)

        var active: List<PointerInputChange>

        try {
            do {
                val remaining = (longPressTimeout - (System.currentTimeMillis() - downTime)).coerceAtLeast(0L)
                val event = if (!hasTriggeredLongPress && !isPanning && !hadMultiTouch && remaining > 0 && onLongPress != null) {
                    withTimeoutOrNull(remaining) {
                        awaitPointerEvent()
                    }
                } else {
                    awaitPointerEvent()
                }

                if (event == null) {
                    // Long press timeout reached without movement
                    if (!hasTriggeredLongPress && !isPanning && !hadMultiTouch) {
                        hasTriggeredLongPress = true
                        onLongPress?.invoke(downPos)
                    }
                    active = currentEvent.changes.filter { it.pressed }
                    continue
                }

                active = event.changes.filter { it.pressed }

                if (active.size >= 2) {
                    // Two or more fingers: Continuous Pinch-to-zoom & 2-finger pan
                    hadMultiTouch = true
                    isPanning = false

                    val p1Change = trackedId1?.let { id -> active.firstOrNull { it.id == id } }
                    val p2Change = trackedId2?.let { id -> active.firstOrNull { it.id == id } }

                    if (!isTwoFingerActive || p1Change == null || p2Change == null) {
                        // Anchor or re-anchor tracked pointer pair without emitting a jump delta
                        val c1 = active[0]
                        val c2 = active[1]
                        trackedId1 = c1.id
                        trackedId2 = c2.id
                        val dx = c1.position.x - c2.position.x
                        val dy = c1.position.y - c2.position.y
                        val dist = sqrt((dx * dx) + (dy * dy))
                        val centroid = Offset(
                            (c1.position.x + c2.position.x) / 2f,
                            (c1.position.y + c2.position.y) / 2f
                        )
                        prevDist = dist
                        lastCentroid = centroid
                        if (!isTwoFingerActive) {
                            isTwoFingerActive = true
                            initialPinchSpan = dist
                            isZoomUnlocked = false
                            onPinchStart()
                        }
                    } else {
                        val p1 = p1Change.position
                        val p2 = p2Change.position
                        val dx = p1.x - p2.x
                        val dy = p1.y - p2.y
                        val dist = sqrt((dx * dx) + (dy * dy))
                        val centroid = Offset((p1.x + p2.x) / 2f, (p1.y + p2.y) / 2f)
                        val panDelta = centroid - lastCentroid

                        var zoomFactor = 1f
                        if (!isZoomUnlocked) {
                            if (dist >= minPinchSpan &&
                                initialPinchSpan >= minPinchSpan &&
                                abs(dist - initialPinchSpan) >= zoomSlop
                            ) {
                                isZoomUnlocked = true
                                prevDist = dist
                            }
                        } else if (prevDist >= minPinchSpan && dist >= minPinchSpan) {
                            if (abs(dist - prevDist) >= 0.25f) {
                                zoomFactor = (dist / prevDist).coerceIn(0.75f, 1.35f)
                                prevDist = dist
                            }
                        } else {
                            prevDist = dist
                        }

                        if (zoomFactor != 1f || panDelta != Offset.Zero) {
                            onPinchZoom(zoomFactor, panDelta, centroid)
                        }
                        lastCentroid = centroid
                    }

                    active.forEach { it.consume() }
                } else {
                    if (isTwoFingerActive) {
                        isTwoFingerActive = false
                        trackedId1 = null
                        trackedId2 = null
                        isZoomUnlocked = false
                        onPinchEnd()
                    }

                    if (active.size == 1 && !hadMultiTouch) {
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
                }
            } while (active.isNotEmpty())
        } finally {
            if (isTwoFingerActive) {
                isTwoFingerActive = false
                onPinchEnd()
            }
        }

        if (!hadMultiTouch) {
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
