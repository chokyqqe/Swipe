package org.example.swipe

/** Only metadata from visible MediaStore entries is needed to order the deck. */
enum class SortMode { DATE, SIZE, TYPE, CATEGORY, RANDOM }

interface GallerySortRow {
    val key: String
    /** Capture date where available, otherwise date added, in seconds; zero means unknown. */
    val date: Long
    val isVideo: Boolean
    val sizeBytes: Long?
    val album: String?
}

/** Null/invalid dates, including values that would overflow UI conversion to milliseconds, sort last. */
internal fun catalogDate(takenMillis: Long?, addedSeconds: Long?): Long =
    takenMillis?.div(1000L)?.takeIf { it > 0 } ?:
        addedSeconds?.takeIf { it in 1..Long.MAX_VALUE / 1000L } ?: 0L

/** A MediaStore bucket (usually a folder), not a proprietary or cloud-only gallery album. */
internal fun catalogAlbum(bucket: String?, relativePath: String?): String? =
    bucket?.trim()?.takeIf(String::isNotEmpty) ?:
        relativePath?.trim()?.trimEnd('/')?.substringAfterLast('/')?.trim()?.takeIf(String::isNotEmpty)

internal fun catalogSize(bytes: Long?): Long? = bytes?.takeIf { it >= 0 }
internal fun catalogDimension(value: Long?): Int? = value?.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()

private fun <V> knownFirst(a: V?, b: V?, ascending: Boolean, ordering: Comparator<V>): Int = when {
    a == null -> if (b == null) 0 else 1
    b == null -> -1
    ascending -> ordering.compare(a, b)
    else -> ordering.compare(b, a)
}

/** A deterministic, non-security-related shuffle priority for each key, independent of other rows. */
private fun shuffleRank(key: String, seed: Long): Long {
    var h = seed xor -3750763034362895579L
    for (ch in key) h = (h xor ch.code.toLong()) * 1099511628211L
    h = (h xor (h ushr 30)) * -4658895280553007687L
    h = (h xor (h ushr 27)) * -7723592293110705685L
    return h xor (h ushr 31)
}

/** Direction applies to the primary field only. Secondary order: newest known date then stable media key. */
fun <T : GallerySortRow> sortGallery(items: List<T>, mode: SortMode, ascending: Boolean, seed: Long): List<T> {
    if (items.size < 2) return items.toList()
    if (mode == SortMode.RANDOM) {
        // Compute each rank once. Swiping, undoing or refreshing does not perturb any other item's rank.
        return items.map { it to shuffleRank(it.key, seed) }
            .sortedWith(compareBy<Pair<T, Long>> { it.second }.thenBy { it.first.key }).map { it.first }
    }
    fun date(a: T, b: T, asc: Boolean): Int =
        knownFirst(a.date.takeIf { it > 0 }, b.date.takeIf { it > 0 }, asc, naturalOrder())
    return items.sortedWith(Comparator { a, b ->
        val primary = when (mode) {
            SortMode.DATE -> date(a, b, ascending)
            SortMode.SIZE -> knownFirst(catalogSize(a.sizeBytes), catalogSize(b.sizeBytes), ascending, naturalOrder())
            SortMode.TYPE -> if (ascending) a.isVideo.compareTo(b.isVideo) else b.isVideo.compareTo(a.isVideo)
            SortMode.CATEGORY -> knownFirst(a.album?.takeIf { it.isNotBlank() }, b.album?.takeIf { it.isNotBlank() },
                ascending, String.CASE_INSENSITIVE_ORDER)
            SortMode.RANDOM -> error("random order is calculated separately")
        }
        if (primary != 0) primary else {
            val secondary = if (mode == SortMode.DATE) 0 else date(a, b, false)
            if (secondary != 0) secondary else a.key.compareTo(b.key)
        }
    })
}
