package org.example.swipe

import android.content.Context
import android.content.ContentResolver
import android.content.ContentUris
import android.database.Cursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.Bundle
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import android.util.Size

data class GalleryItem(
    override val key: String, val uri: Uri, override val date: Long, override val isVideo: Boolean,
    val screenshot: Boolean, override val sizeBytes: Long? = null, override val album: String? = null,
    val widthPx: Int? = null, val heightPx: Int? = null,
    val takenAtMillis: Long? = null, val addedAtSeconds: Long = 0L, val durationMillis: Long? = null
) : GallerySortRow

class MediaSource(private val context: Context) {
    private val resolver = context.contentResolver
    private val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
    private val mediaType = MediaStore.Files.FileColumns.MEDIA_TYPE
    private val imageType = MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
    private val videoType = MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
    private val core = arrayOf(MediaColumns._ID, MediaColumns.VOLUME_NAME, MediaColumns.GENERATION_ADDED,
        mediaType, MediaColumns.DATE_ADDED, MediaColumns.RELATIVE_PATH)
    private val metadata = arrayOf(MediaColumns.DATE_TAKEN, MediaColumns.SIZE, MediaColumns.BUCKET_DISPLAY_NAME,
        MediaColumns.WIDTH, MediaColumns.HEIGHT, MediaColumns.DURATION)
    private val validVolume = Regex("[A-Za-z0-9_-]{1,100}")

    fun list(signal: CancellationSignal): List<GalleryItem> {
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "($mediaType=? OR $mediaType=?) AND ${MediaColumns.IS_PENDING}=0")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(imageType.toString(), videoType.toString()))
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaColumns.DATE_ADDED} DESC, ${MediaColumns._ID} DESC")
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_EXCLUDE)
        }
        // Some vendor providers reject an optional Files-projection column. Discover which *named*
        // columns they accept using empty-result queries; never request the all-columns projection.
        val cursor = try {
            resolver.query(files, core + metadata, args, signal)
        } catch (unsupported: IllegalArgumentException) {
            signal.throwIfCanceled()
            val probe = Bundle(args).apply {
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "0")
                remove(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS)
            }
            val supported = metadata.filter { name ->
                signal.throwIfCanceled()
                try {
                    resolver.query(files, arrayOf(name), probe, signal)?.use { it.getColumnIndex(name) >= 0 } == true
                } catch (_: IllegalArgumentException) { false }
            }
            resolver.query(files, core + supported, args, signal)
        }
        return cursor?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaColumns._ID)
            val volumeCol = c.getColumnIndexOrThrow(MediaColumns.VOLUME_NAME)
            val generationCol = c.getColumnIndexOrThrow(MediaColumns.GENERATION_ADDED)
            val typeCol = c.getColumnIndexOrThrow(mediaType)
            val addedCol = c.getColumnIndex(MediaColumns.DATE_ADDED)
            val pathCol = c.getColumnIndex(MediaColumns.RELATIVE_PATH)
            val takenCol = c.getColumnIndex(MediaColumns.DATE_TAKEN)
            val sizeCol = c.getColumnIndex(MediaColumns.SIZE)
            val bucketCol = c.getColumnIndex(MediaColumns.BUCKET_DISPLAY_NAME)
            val widthCol = c.getColumnIndex(MediaColumns.WIDTH)
            val heightCol = c.getColumnIndex(MediaColumns.HEIGHT)
            val durationCol = c.getColumnIndex(MediaColumns.DURATION)
            val versions = mutableMapOf<String, String>()
            buildList {
                while (c.moveToNext()) {
                    signal.throwIfCanceled()
                    val volume = c.optionalString(volumeCol) ?: continue
                    if (!validVolume.matches(volume)) continue
                    val type = c.optionalLong(typeCol)?.toInt() ?: continue
                    if (type != videoType && type != imageType) continue
                    val video = type == videoType
                    val base = if (video) MediaStore.Video.Media.getContentUri(volume) else MediaStore.Images.Media.getContentUri(volume)
                    val uri = ContentUris.withAppendedId(base, c.optionalLong(idCol) ?: continue)
                    val generation = c.optionalLong(generationCol) ?: continue
                    val path = c.optionalString(pathCol)
                    val bucket = catalogAlbum(c.optionalString(bucketCol), path)
                    val screenshot = !video && (path.orEmpty().trimEnd('/').substringAfterLast('/').contains("screenshot", true)
                        || bucket.orEmpty().contains("screenshot", true))
                    val version = versions.getOrPut(volume) { MediaStore.getVersion(context, volume) }
                    val taken = c.optionalLong(takenCol)?.takeIf { it > 0L }
                    val added = c.optionalLong(addedCol)?.takeIf { it > 0L } ?: 0L
                    val duration = if (video) c.optionalLong(durationCol)?.takeIf { it > 0L } else null
                    add(GalleryItem("$uri#$generation#$version", uri, catalogDate(taken, added),
                        video, screenshot, catalogSize(c.optionalLong(sizeCol)), bucket,
                        catalogDimension(c.optionalLong(widthCol)), catalogDimension(c.optionalLong(heightCol)),
                        takenAtMillis = taken, addedAtSeconds = added, durationMillis = duration))

                }
            }
        } ?: emptyList()
    }

    private fun Cursor.optionalString(column: Int): String? =
        if (column < 0 || isNull(column)) null else getString(column)
    private fun Cursor.optionalLong(column: Int): Long? =
        if (column < 0 || isNull(column)) null else when (getType(column)) {
            Cursor.FIELD_TYPE_INTEGER -> getLong(column)
            Cursor.FIELD_TYPE_STRING -> getString(column)?.toLongOrNull()
            else -> null
        }

    fun thumb(item: GalleryItem, size: Int, signal: CancellationSignal) =
        resolver.loadThumbnail(item.uri, Size(size, size), signal)

    fun verifyCurrent(item: GalleryItem, signal: CancellationSignal): Boolean =
        resolver.query(item.uri, arrayOf(MediaColumns.GENERATION_ADDED), null as Bundle?, signal)?.use { c ->
            val volume = item.uri.pathSegments.firstOrNull() ?: return false
            c.moveToFirst() && "${item.uri}#${c.getLong(0)}#${MediaStore.getVersion(context, volume)}" == item.key
        } ?: false
}
