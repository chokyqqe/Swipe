package org.example.swipe

private data class Row(
    override val key: String, override val date: Long = 0, override val isVideo: Boolean = false,
    override val sizeBytes: Long? = null, override val album: String? = null
) : GallerySortRow

fun main() {
    val input = listOf(
        Row("u", -1, false, -1, "   "), Row("c", 30, true, 0, "снимки"), Row("b", 20, false, 200, "камера"),
        Row("a", 20, true, Long.MAX_VALUE, "Камера"), Row("d", 40, false, 0, null)
    )
    fun assertOrder(mode: SortMode, ascending: Boolean, expected: String) {
        check(sortGallery(input, mode, ascending, 22).joinToString("") { it.key } == expected) { "$mode $ascending" }
        check(sortGallery(input.reversed(), mode, ascending, 22).joinToString("") { it.key } == expected) { "$mode ties" }
    }
    assertOrder(SortMode.DATE, true, "abcdu")
    assertOrder(SortMode.DATE, false, "dcabu")
    assertOrder(SortMode.SIZE, true, "dcbau")
    assertOrder(SortMode.SIZE, false, "abdcu")
    // Photos first ascending, videos first descending. Newest first inside each group.
    assertOrder(SortMode.TYPE, true, "dbuca")
    assertOrder(SortMode.TYPE, false, "cadbu")
    // Album label grouping ignores case. Unknown/blank albums always come after known ones.
    assertOrder(SortMode.CATEGORY, true, "abcdu")
    assertOrder(SortMode.CATEGORY, false, "cabdu")

    check(catalogDate(1700000000123, 42) == 1700000000L)
    check(catalogDate(null, 42) == 42L && catalogDate(-1, null) == 0L && catalogDate(0, 2) == 2L)
    check(catalogDate(1100, Long.MAX_VALUE) == 1L && catalogDate(null, Long.MAX_VALUE) == 0L)
    check(catalogAlbum("  Снимки  ", "Pictures/Screenshots/") == "Снимки")
    check(catalogAlbum("", "Pictures/Screenshots///") == "Screenshots")
    check(catalogAlbum(null, "DCIM/Camera/") == "Camera")
    check(catalogAlbum(null, "/") == null && catalogAlbum("  ", null) == null)
    check(catalogSize(-1) == null && catalogSize(0) == 0L && catalogSize(null) == null)
    check(catalogDimension(0) == null && catalogDimension(Int.MAX_VALUE.toLong() + 1) == null && catalogDimension(2) == 2)

    val many = (0 until 2000).map { Row("content://volume/media/$it#2#1", (it % 12).toLong(), it % 2 == 1) } +
        listOf(Row("Aa"), Row("BB")) // A pair with the exact same JVM String.hashCode.
    val seed = 4294967297L
    val shuffled = sortGallery(many, SortMode.RANDOM, true, seed)
    check(shuffled.size == many.size && shuffled.toSet() == many.toSet())
    check(shuffled == sortGallery(many.reversed(), SortMode.RANDOM, false, seed))
    check(shuffled != sortGallery(many, SortMode.RANDOM, true, seed + 1))
    val retained = many.filterIndexed { i, _ -> i % 4 == 1 }.toSet()
    check(shuffled.filter(retained::contains) == sortGallery(retained.toList(), SortMode.RANDOM, true, seed))
    val appended = many + Row("new-item")
    check(sortGallery(appended, SortMode.RANDOM, true, seed).filterNot { it.key == "new-item" } == shuffled)
    for (mode in SortMode.entries) {
        check(sortGallery(emptyList<Row>(), mode, true, 0).isEmpty())
        check(sortGallery(listOf(many.first()), mode, false, -1).single() == many.first())
    }
    check(input.first().key == "u")
    println("Gallery ordering: all checks passed (five modes, both directions, date/album/dimension fallbacks, unknowns, stable/permutation-independent shuffle and subset invariance).")
}
