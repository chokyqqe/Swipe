package org.example.swipe

/** Only viewport class changes recreate the viewport; card identity is deliberately absent. */
internal data class FixedGallerySpec(val sideRail: Boolean, val compact: Boolean, val maxWidthDp: Int, val shortDock: Boolean = false, val twoLineDate: Boolean = false) {
    companion object {
        fun from(width: Int, height: Int, fontScale: Float): FixedGallerySpec {
            val w = width.coerceAtLeast(1)
            val h = height.coerceAtLeast(1)
            val side = (w >= 470 && w > h * 1.30f) || (w >= 820 && fontScale < 1.55f)
            val compact = h < 560 || w < 350 || fontScale >= 1.25f
            val shortDock = h < 294 && fontScale >= 1.35f
            val dateSp = if (shortDock) 19 else if (compact) 22 else 28
            val dateWidth = if (side) (w - 18) * .59f else (w - 102).toFloat()
            // Reserve a second line on small/large-type windows so changing cards does not resize the media.
            val twoLineDate = dateWidth < dateSp * fontScale * 8.7f
            return FixedGallerySpec(side, compact, if (side) 1080 else 692, shortDock, twoLineDate)
        }
    }
}
