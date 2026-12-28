package com.cleanlr.ui.editor

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Mobile Touch Gestures State Machine (PDF Part A Section 3.D):
 * - Canvas Long-Press: While held, shows original photo (Before); on release, returns to edited (After).
 * - Double-Tap on Canvas: Toggles 1:1 Pixel (100%) zoom at tap point; second double-tap fits to screen.
 * - Single-Tap on Canvas: Debounced so double-tap zoom never flashes/toggles clean-screen UI first.
 * - Single-Finger Pan & Multi-Finger Pinch-Zoom: Density-aware touch slop with jump-free finger transitions.
 * - Two-Finger Tap: Instant Undo.
 * - Three-Finger Tap: Instant Redo.
 * - Two-Finger Long-Press: Triggers dedicated 2-finger hold action without being killed by 2nd-finger arrival.
 */
class CanvasGestureStateMachine(
    private val onLongPressChange: (Boolean) -> Unit,
    private val onDoubleTap: (Offset) -> Unit,
    private val onTwoFingerTap: () -> Unit,
    private val onThreeFingerTap: () -> Unit,
    private val onTransform: (centroid: Offset, pan: Offset, zoom: Float) -> Unit,
    private val onSingleTap: () -> Unit = {},
    private val onTwoFingerLongPress: () -> Unit = {},
    private val doubleTapSlop: Float = 48.0f
) {
    var isLongPressActive = false
        private set

    private var lastTapTime = 0L
    private var lastTapPosition = Offset.Zero
    private val doubleTapTimeoutMs = 260L

    fun handleSingleFingerDown(timeMs: Long, pos: Offset) {
        // Managed by long-press coroutine in detectCanvasTouchGestures
    }

    fun isDoubleTapMatch(timeMs: Long, pos: Offset): Boolean {
        return timeMs - lastTapTime <= doubleTapTimeoutMs &&
            (pos - lastTapPosition).getDistance() <= doubleTapSlop
    }

    fun handleSingleFingerTap(timeMs: Long, pos: Offset) {
        if (isDoubleTapMatch(timeMs, pos)) {
            onDoubleTap(pos)
            lastTapTime = 0L
        } else {
            lastTapTime = timeMs
            lastTapPosition = pos
            onSingleTap()
        }
    }

    fun recordFirstTap(timeMs: Long, pos: Offset) {
        lastTapTime = timeMs
        lastTapPosition = pos
    }

    fun triggerDoubleTap(pos: Offset) {
        lastTapTime = 0L
        onDoubleTap(pos)
    }

    fun triggerSingleTap() {
        onSingleTap()
    }

    fun triggerTwoFingerLongPress() {
        onTwoFingerLongPress()
    }

    fun setLongPress(active: Boolean) {
        if (isLongPressActive != active) {
            isLongPressActive = active
            onLongPressChange(active)
        }
    }

    fun triggerTwoFingerTap() {
        if (isLongPressActive) setLongPress(false)
        onTwoFingerTap()
    }

    fun triggerThreeFingerTap() {
        if (isLongPressActive) setLongPress(false)
        onThreeFingerTap()
    }

    fun triggerTransform(centroid: Offset, pan: Offset, zoom: Float) {
        if (isLongPressActive) setLongPress(false)
        onTransform(centroid, pan, zoom)
    }
}

/**
 * Compose PointerInput modifier function to detect all normative darkroom canvas gestures
 * with density-aware slop, debounced single-vs-double tap, single-finger pan, jump-free pinch,
 * and working two-finger long-press.
 */
suspend fun PointerInputScope.detectCanvasTouchGestures(
    onLongPressChange: (Boolean) -> Unit,
    onDoubleTap: (Offset) -> Unit,
    onTwoFingerTap: () -> Unit,
    onThreeFingerTap: () -> Unit,
    onTransform: (centroid: Offset, pan: Offset, zoom: Float) -> Unit,
    onSingleTap: () -> Unit = {},
    onTwoFingerLongPress: () -> Unit = {},
    onGestureActiveChanged: (Boolean) -> Unit = {}
) = coroutineScope {
    val moveSlop = viewConfiguration.touchSlop.coerceAtLeast(18f)
    val doubleTapSlop = (moveSlop * 2.5f).coerceAtLeast(48f)
    val doubleTapTimeoutMs = 260L

    val stateMachine = CanvasGestureStateMachine(
        onLongPressChange = onLongPressChange,
        onDoubleTap = onDoubleTap,
        onTwoFingerTap = onTwoFingerTap,
        onThreeFingerTap = onThreeFingerTap,
        onTransform = onTransform,
        onSingleTap = onSingleTap,
        onTwoFingerLongPress = onTwoFingerLongPress,
        doubleTapSlop = doubleTapSlop
    )

    var pendingSingleTapJob: Job? = null

    awaitEachGesture {
        val firstDown = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
        val downTime = System.currentTimeMillis()
        val downPos = firstDown.position
        var maxPointersSeen = 1
        var hasMovedSignificantly = false
        var isLongPressTriggered = false
        var isTwoFingerLongPressTriggered = false
        var isTransforming = false

        var previousSinglePos = downPos
        var wasMultiFinger = false
        var previousCentroid = downPos
        var previousDistance = 0f
        var twoFingerInitialCentroid = Offset.Zero
        var twoFingerInitialDistance = 0f

        var longPressJob: Job? = launch {
            delay(350L)
            if (!hasMovedSignificantly && maxPointersSeen == 1) {
                pendingSingleTapJob?.cancel()
                pendingSingleTapJob = null
                isLongPressTriggered = true
                stateMachine.setLongPress(true)
            }
        }

        try {
            while (true) {
                val event = awaitPointerEvent(pass = PointerEventPass.Main)
                val activePointers = event.changes.filter { it.pressed }
                val count = activePointers.size

                if (count > maxPointersSeen) {
                    val prevMax = maxPointersSeen
                    maxPointersSeen = count
                    pendingSingleTapJob?.cancel()
                    pendingSingleTapJob = null
                    longPressJob?.cancel()
                    if (isLongPressTriggered) {
                        stateMachine.setLongPress(false)
                        isLongPressTriggered = false
                    }
                    // When transitioning 1 -> 2 fingers without moving, arm 2-finger long-press timer
                    if (prevMax == 1 && count == 2 && !hasMovedSignificantly) {
                        val p1 = activePointers[0].position
                        val p2 = activePointers[1].position
                        twoFingerInitialCentroid = (p1 + p2) / 2f
                        twoFingerInitialDistance = (p1 - p2).getDistance()
                        previousCentroid = twoFingerInitialCentroid
                        previousDistance = twoFingerInitialDistance
                        longPressJob = launch {
                            delay(380L)
                            if (!hasMovedSignificantly && maxPointersSeen == 2) {
                                isTwoFingerLongPressTriggered = true
                                stateMachine.triggerTwoFingerLongPress()
                            }
                        }
                    }
                }

                if (count == 0) {
                    longPressJob?.cancel()
                    val upTime = System.currentTimeMillis()
                    val duration = upTime - downTime

                    if (isLongPressTriggered) {
                        stateMachine.setLongPress(false)
                    } else if (!isTwoFingerLongPressTriggered && !hasMovedSignificantly && duration <= 300L) {
                        when (maxPointersSeen) {
                            1 -> {
                                if (stateMachine.isDoubleTapMatch(upTime, downPos)) {
                                    pendingSingleTapJob?.cancel()
                                    pendingSingleTapJob = null
                                    stateMachine.triggerDoubleTap(downPos)
                                } else {
                                    stateMachine.recordFirstTap(upTime, downPos)
                                    pendingSingleTapJob?.cancel()
                                    pendingSingleTapJob = launch {
                                        delay(doubleTapTimeoutMs)
                                        stateMachine.triggerSingleTap()
                                    }
                                }
                            }
                            2 -> {
                                pendingSingleTapJob?.cancel()
                                pendingSingleTapJob = null
                                stateMachine.triggerTwoFingerTap()
                            }
                            3 -> {
                                pendingSingleTapJob?.cancel()
                                pendingSingleTapJob = null
                                stateMachine.triggerThreeFingerTap()
                            }
                        }
                    }
                    break
                } else if (count == 1) {
                    // Reset multi-finger baseline so re-pinching never causes a scale jump
                    previousDistance = 0f
                    val currentPos = activePointers.first().position

                    if (wasMultiFinger) {
                        // Resync single-finger position smoothly after lifting one finger from a pinch
                        previousSinglePos = currentPos
                        wasMultiFinger = false
                    }

                    if (!hasMovedSignificantly && (currentPos - downPos).getDistance() > moveSlop) {
                        hasMovedSignificantly = true
                        pendingSingleTapJob?.cancel()
                        pendingSingleTapJob = null
                        longPressJob?.cancel()
                        if (isLongPressTriggered) {
                            stateMachine.setLongPress(false)
                            isLongPressTriggered = false
                        }
                    }

                    if (hasMovedSignificantly) {
                        val pan = currentPos - previousSinglePos
                        if (pan != Offset.Zero) {
                            if (!isTransforming) {
                                isTransforming = true
                                onGestureActiveChanged(true)
                            }
                            stateMachine.triggerTransform(currentPos, pan, 1f)
                        }
                    }
                    previousSinglePos = currentPos
                } else if (count >= 2) {
                    wasMultiFinger = true
                    val p1 = activePointers[0].position
                    val p2 = activePointers[1].position
                    val centroid = (p1 + p2) / 2f
                    val distance = (p1 - p2).getDistance()

                    val centroidDrift = if (twoFingerInitialDistance > 0f) {
                        (centroid - twoFingerInitialCentroid).getDistance()
                    } else 0f
                    val pinchDrift = if (twoFingerInitialDistance > 0f) {
                        kotlin.math.abs(distance - twoFingerInitialDistance)
                    } else 0f

                    if (!hasMovedSignificantly && (centroidDrift > moveSlop * 0.55f || pinchDrift > moveSlop * 0.55f)) {
                        hasMovedSignificantly = true
                        longPressJob?.cancel()
                    }

                    if (hasMovedSignificantly && previousDistance > 0f && distance > 0f) {
                        if (!isTransforming) {
                            isTransforming = true
                            onGestureActiveChanged(true)
                        }
                        val zoomRatio = (distance / previousDistance).coerceIn(0.5f, 2.0f)
                        val pan = centroid - previousCentroid
                        stateMachine.triggerTransform(centroid, pan, zoomRatio)
                    }

                    previousCentroid = centroid
                    previousDistance = distance
                }

                event.changes.forEach { it.consume() }
            }
        } finally {
            longPressJob?.cancel()
            if (isTransforming) {
                onGestureActiveChanged(false)
            }
        }
    }
}
