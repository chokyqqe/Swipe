package org.example.swipe

fun main() {
    val g = CardGesture()
    fun horizontal(x: Float, y: Float) = g.release(x, y, 48f)
    g.begin(8f); g.move(3f, 2f); check(horizontal(5f, 3f) == CardGesture.Release.TAP)
    g.begin(8f); check(horizontal(0f, 0f) == CardGesture.Release.TAP)
    g.begin(8f); g.move(-19f, 4f); check(g.dragging); check(horizontal(-52f, 6f) == CardGesture.Release.LEFT)
    g.begin(8f); check(horizontal(62f, 6f) == CardGesture.Release.RIGHT)
    g.begin(8f); g.move(35f, 1f); check(horizontal(25f, 1f) == CardGesture.Release.NONE)
    g.begin(8f); g.move(18f, 1f); check(horizontal(1f, 1f) == CardGesture.Release.NONE)
    g.begin(8f); g.move(2f, 35f); check(horizontal(2f, 1f) == CardGesture.Release.NONE)
    g.begin(8f); g.move(2f, 35f); check(horizontal(85f, 10f) == CardGesture.Release.NONE)
    g.begin(8f); g.move(30f, 4f); g.cancel(); check(horizontal(51f, 6f) == CardGesture.Release.NONE)
    g.begin(8f); g.move(7f, 7f); check(horizontal(0f, 0f) == CardGesture.Release.NONE)
    g.begin(8f); g.move(14f, 1f); check(horizontal(60f, 65f) == CardGesture.Release.NONE)
    println("CardGesture: 11 tap, swipe, cancellation and off-axis cases passed")
}
