package org.example.swipe

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Image-fit geometry in local view pixels; both media renderers use the same model. */
internal class PreviewViewport {
    private var width = 0f
    private var height = 0f
    private var mediaWidth = 0f
    private var mediaHeight = 0f
    var zoom = 1f; private set
    var x = 0f; private set
    var y = 0f; private set

    val fitScale: Float
        get() = if (width > 0 && height > 0 && mediaWidth > 0 && mediaHeight > 0)
            min(width / mediaWidth, height / mediaHeight) else 0f
    val fittedWidth get() = mediaWidth * fitScale
    val fittedHeight get() = mediaHeight * fitScale
    val magnified get() = zoom > 1.005f

    fun setBounds(w: Float, h: Float, mw: Float, mh: Float) {
        width = w.takeIf { it.isFinite() && it > 0f } ?: 0f
        height = h.takeIf { it.isFinite() && it > 0f } ?: 0f
        mediaWidth = mw.takeIf { it.isFinite() && it > 0f } ?: 0f
        mediaHeight = mh.takeIf { it.isFinite() && it > 0f } ?: 0f
        contain()
    }

    fun reset() { zoom = 1f; x = 0f; y = 0f }

    fun pinch(factor: Float, fx: Float, fy: Float) {
        if (fitScale <= 0f || !factor.isFinite() || factor <= 0f || !fx.isFinite() || !fy.isFinite()) return
        val next = (zoom * factor).coerceIn(1f, 4f)
        val ratio = next / zoom
        val atX = fx - width / 2
        val atY = fy - height / 2
        x = atX - (atX - x) * ratio
        y = atY - (atY - y) * ratio
        zoom = next
        contain()
    }

    fun pan(dx: Float, dy: Float) {
        if (fitScale <= 0f || !dx.isFinite() || !dy.isFinite()) return
        x += dx
        y += dy
        contain()
    }

    private fun contain() {
        val edgeX = max(0f, (fittedWidth * zoom - width) / 2)
        val edgeY = max(0f, (fittedHeight * zoom - height) / 2)
        x = x.coerceIn(-edgeX, edgeX)
        y = y.coerceIn(-edgeY, edgeY)
    }
}

/** Once motion or another finger rules out tap/dismiss, later motion cannot re-arm it. */
internal class PreviewTapGate(private val slop: Float) {
    private var initialX = 0f
    private var initialY = 0f
    private var allowDown = false
    var moved = false; private set

    fun down(x: Float, y: Float, canDismiss: Boolean = false) {
        initialX = x
        initialY = y
        moved = false
        allowDown = canDismiss
    }

    fun move(x: Float, y: Float) {
        val dx = abs(x - initialX)
        val dy = y - initialY
        if (dx > slop || abs(dy) > slop) moved = true
        // A drag that starts sideways or upwards should not turn into dismissal.
        if (dy < -slop || (dx > slop && dx > max(dy, 0f))) allowDown = false
    }

    fun downTravel(x: Float, y: Float): Float {
        move(x, y)
        val dx = abs(x - initialX)
        val dy = y - initialY
        return if (allowDown && dy > slop && dy > 1.35f * dx) dy else 0f
    }
    fun dismiss(x: Float, y: Float, threshold: Float): Boolean =
        downTravel(x, y) >= max(threshold, 2f * slop)
    fun multitouch() { moved = true; allowDown = false }
    fun cancel() { moved = true; allowDown = false }
    fun up(x: Float, y: Float): Boolean { move(x, y); return !moved }
}

/** Shared progress scale with monotonic fractions and safe large-duration multiplication. */
internal object PreviewTimeline {
    const val STEPS = 10000

    fun progress(positionMs: Int, durationMs: Int): Int = if (durationMs <= 0) 0
        else ((positionMs.coerceIn(0, durationMs).toLong() * STEPS + durationMs / 2) / durationMs).toInt()

    fun position(progress: Int, durationMs: Int): Int = if (durationMs <= 0) 0
        else ((progress.coerceIn(0, STEPS).toLong() * durationMs + STEPS / 2) / STEPS).toInt()

    fun labels(positionMs: Int, durationMs: Int): Pair<String, String> {
        val p = if (durationMs > 0) positionMs.coerceIn(0, durationMs) else positionMs.coerceAtLeast(0)
        val left = format(p / 1000)
        // Round remaining upwards so the last part of a second is not shown as zero.
        val right = if (durationMs <= 0) "—:—" else "−" + format(((durationMs.toLong() - p + 999) / 1000).toInt())
        return left to right
    }

    private fun format(seconds: Int): String {
        val sec = (seconds % 60).toString().padStart(2, '0')
        val mins = seconds / 60
        return if (mins < 60) "$mins:$sec" else "${mins / 60}:${(mins % 60).toString().padStart(2, '0')}:$sec"
    }
}
