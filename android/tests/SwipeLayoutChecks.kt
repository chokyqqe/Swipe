package org.example.swipe

fun main() {
    val phone = SwipeLayoutMetrics.measure(340, 750, 1f)
    check(!phone.split && phone.twoDecisionRows && !phone.stackActions && phone.cardHeight in 430..510)
    val tiny = SwipeLayoutMetrics.measure(226, 334, 2f)
    check(!tiny.split && tiny.stackActions && tiny.cardHeight == 174)
    val landscape = SwipeLayoutMetrics.measure(728, 315, 1f)
    check(landscape.split && landscape.twoDecisionRows && landscape.cardHeight == 272)
    val accessible = SwipeLayoutMetrics.measure(750, 330, 1.65f)
    check(!accessible.split && accessible.twoDecisionRows)
    val tablet = SwipeLayoutMetrics.measure(1024, 750, 1f)
    check(tablet.split && tablet.maxContentWidth == 1080 && tablet.cardHeight == 575)
    check(SwipeLayoutMetrics.measure(-5, 0, 2f).stackActions)
    println("Swipe responsive geometry: six cases passed")
}
