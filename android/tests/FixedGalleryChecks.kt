package org.example.swipe
fun main() {
    check(FixedGallerySpec.from(342, 748, 1f) == FixedGallerySpec(false, true, 692))
    check(FixedGallerySpec.from(377, 766, 1f) == FixedGallerySpec(false, false, 692))
    check(FixedGallerySpec.from(247, 350, 1.8f).compact)
    check(FixedGallerySpec.from(655, 274, 1.55f).let { it.sideRail && it.shortDock })
    check(FixedGallerySpec.from(900, 690, 1f).sideRail)
    check(!FixedGallerySpec.from(735, 760, 1.7f).sideRail)
    check(FixedGallerySpec.from(247, 450, 1.8f).twoLineDate)
    check(!FixedGallerySpec.from(377, 710, 1f).twoLineDate)
    println("FixedGallery geometry: eight viewport/type-size/date-line cases passed")
}
