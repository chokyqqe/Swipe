package org.example.swipe

import kotlin.math.abs

private fun near(a: Float, b: Float) = check(abs(a - b) < .01f) { "$a != $b" }

fun main() {
    val v = PreviewViewport()
    v.setBounds(300f, 600f, 1920f, 1080f)
    near(v.fittedWidth, 300f); near(v.fittedHeight, 168.75f)
    v.pinch(2f, 225f, 320f)
    near(v.zoom, 2f); near(v.x, -75f); near(v.y, 0f)
    v.pan(1000f, 1000f)
    near(v.x, 150f); near(v.y, 0f)
    v.pinch(2f, 150f, 300f)
    near(v.zoom, 4f)
    v.pan(-1000f, 1000f)
    near(v.x, -450f); near(v.y, 37.5f)
    v.pinch(Float.NaN, 0f, 0f)
    near(v.zoom, 4f)
    v.setBounds(600f, 300f, 1920f, 1080f)
    check(v.x.isFinite() && v.y.isFinite() && v.magnified)
    v.pinch(.001f, 0f, 0f)
    near(v.zoom, 1f); near(v.x, 0f); near(v.y, 0f)
    v.pan(300f, 400f)
    near(v.x, 0f); near(v.y, 0f)
    v.pinch(3f, 300f, 150f); check(v.magnified)
    v.reset(); near(v.zoom, 1f); near(v.x, 0f); near(v.y, 0f)

    val gate = PreviewTapGate(10f)
    gate.down(100f, 200f); check(gate.up(108f, 201f))
    gate.down(100f, 200f); gate.move(120f, 200f); check(!gate.up(100f, 200f))
    gate.down(100f, 200f); gate.multitouch(); check(!gate.up(100f, 200f))
    gate.down(100f, 200f); gate.cancel(); check(!gate.up(100f, 200f))
    gate.down(100f, 200f); check(!gate.up(111f, 200f))
    gate.down(100f, 100f, canDismiss = true)
    check(gate.downTravel(108f, 124f) == 24f)
    check(!gate.dismiss(108f, 149f, 50f))
    check(gate.dismiss(108f, 151f, 50f))
    gate.down(100f, 100f, canDismiss = false); check(!gate.dismiss(100f, 190f, 50f)) // while zoomed
    gate.down(100f, 100f, canDismiss = true); gate.multitouch(); check(!gate.dismiss(100f, 190f, 50f))
    gate.down(100f, 100f, canDismiss = true); gate.cancel(); check(!gate.dismiss(100f, 190f, 50f))
    gate.down(100f, 100f, canDismiss = true); gate.move(132f, 110f); check(!gate.dismiss(130f, 190f, 50f))
    gate.down(100f, 100f, canDismiss = true); gate.move(100f, 80f); check(!gate.dismiss(100f, 190f, 50f))
    gate.down(100f, 100f, canDismiss = true); check(!gate.dismiss(142f, 151f, 50f))

    val timeline = PreviewTimeline
    check(timeline.labels(0, 0) == ("0:00" to "—:—"))
    check(timeline.labels(60_200, 63_100) == ("1:00" to "−0:03"))
    check(timeline.labels(3_601_000, 7_261_000) == ("1:00:01" to "−1:01:00"))
    check(timeline.labels(15_000, 3_200) == ("0:03" to "−0:00"))
    check(timeline.progress(2_500, 10_000) == 2500)
    check(timeline.position(2500, 10_000) == 2500)
    check(timeline.position(12_000, Int.MAX_VALUE) == Int.MAX_VALUE)
    check(timeline.progress(Int.MAX_VALUE, Int.MAX_VALUE) == timeline.STEPS)
    check(timeline.progress(10, 10_000) < timeline.progress(9_999, 10_000)) // a loop may return to zero
    println("PreviewViewport: zoom, tap, dismissal gates and timeline checks passed.")
}
