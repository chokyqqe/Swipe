package org.example.swipe

import kotlin.math.abs

/** A tap is stationary for its entire lifetime. A cancelled swipe is never a tap. */
internal class CardGesture {
    enum class Release { TAP, LEFT, RIGHT, NONE }
    val dragging: Boolean get() = direction == 1
    private var direction = 0 // pending=0, horizontal=1, other=-1
    private var slop = 0f

    fun begin(touchSlop: Float) {
        slop = touchSlop.coerceAtLeast(1f)
        direction = 0
    }

    fun move(dx: Float, dy: Float) {
        if (direction != 0) return
        val ax = abs(dx)
        val ay = abs(dy)
        if (ax > slop && ax > ay * 1.22f) direction = 1
        else if (ay > slop || ax * ax + ay * ay > slop * slop) direction = -1
    }

    fun cancel() { direction = -1 }

    fun release(dx: Float, dy: Float, actionDistance: Float): Release {
        move(dx, dy)
        val result = when {
            direction == 0 -> Release.TAP
            direction != 1 || abs(dx) < actionDistance || abs(dx) < abs(dy) * 1.22f -> Release.NONE
            dx < 0 -> Release.LEFT
            else -> Release.RIGHT
        }
        cancel()
        return result
    }
}
