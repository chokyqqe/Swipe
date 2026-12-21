package org.example.swipe

/** Calculates native layout from usable bounds after every system inset and font change. */
internal data class SwipeLayoutMetrics(
    val split: Boolean,
    val stackActions: Boolean,
    val twoDecisionRows: Boolean,
    val cardHeight: Int,
    val maxContentWidth: Int,
) {
    companion object {
        fun measure(usableWidth: Int, usableHeight: Int, fontScale: Float) = run {
            val w = usableWidth.coerceAtLeast(1)
            val h = usableHeight.coerceAtLeast(1)
            val scale = fontScale.coerceIn(0.7f, 3f)
            val split = w >= 664 && (h <= 620 || w >= 880) && scale < 1.45f
            val controlsWidth = if (split) (w / 2).coerceAtLeast(244) else w
            val stack = controlsWidth < 265 || scale >= 1.8f
            val twoRows = !stack && (controlsWidth < 380 || scale >= 1.3f || split)
            val card = if (split) (h - 43).coerceIn(165, 575)
                else (h - if (scale >= 1.3f) 324 else if (twoRows) 280 else 242).coerceIn(174, 640)
            SwipeLayoutMetrics(split, stack, twoRows, card, if (split) 1080 else 690)
        }
    }
}
