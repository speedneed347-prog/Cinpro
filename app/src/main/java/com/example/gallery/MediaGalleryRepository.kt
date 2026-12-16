package com.example.gallery

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.exifinterface.media.ExifInterface
import com.example.data.CaptureMetadataDao
import com.example.data.CaptureMetadataEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class MediaItemType(val label: String) {
    PHOTO("Photo"),
    RAW_DNG("RAW DNG"),
    VIDEO("Video"),
    AUDIO("Audio")
}

enum class MediaFilter(val label: String) {
    ALL("All"),
    PHOTOS("Photos"),
    VIDEOS("Videos"),
    RAW("RAW"),
    AUDIO("Audio"),
    FAVORITES("Favorites")
}

enum class MediaSortOrder(val label: String) {
    DATE_DESC("Newest First"),
    DATE_ASC("Oldest First"),
    SIZE_DESC("Largest First"),
    NAME_ASC("Name A-Z")
}

data class MediaGalleryItem(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val type: MediaItemType,
    val sizeBytes: Long,
    val dateAddedSec: Long,
    val durationMs: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val isFavorite: Boolean = false
)

data class MediaDetailedInfo(
    val item: MediaGalleryItem,
    val resolution: String?,
    val frameRate: String?,
    val shutterSpeed: String?,
    val iso: String?,
    val aperture: String?,
    val focalLength: String?,
    val lensInfo: String?,
    val whiteBalance: String?,
    val exposureComp: String?,
    val codec: String?,
    val bitrate: String?,
    val colorSpace: String?,
    val audioFormat: String?,
    val durationMs: Long?,
    val fileSizeBytes: Long
)

class MediaGalleryRepository(
    private val context: Context,
    private val metadataDao: CaptureMetadataDao
) {

    suspend fun loadCineProMedia(favoriteUris: Set<String>): List<MediaGalleryItem> =
        withContext(Dispatchers.IO) {
            val items = mutableListOf<MediaGalleryItem>()
            queryImages(items, favoriteUris)
            queryVideos(items, favoriteUris)
            queryAudio(items, favoriteUris)
            items.sortedByDescending { it.dateAddedSec }
        }

    private fun queryImages(out: MutableList<MediaGalleryItem>, favoriteUris: Set<String>) {
        val projection = mutableListOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT
        )
        val selection = "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?"
        val selectionArgs = arrayOf("CinePro%")

        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection.toTypedArray(),
            selection,
            selectionArgs,
            "${MediaStore.Images.Media.DATE_ADDED} DESC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            val wCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
            val hCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val name = cursor.getString(nameCol) ?: "CinePro_Image"
                val mime = cursor.getString(mimeCol) ?: "image/jpeg"
                val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                val isRaw = mime.contains("dng", ignoreCase = true) || name.endsWith(".dng", ignoreCase = true)
                out.add(
                    MediaGalleryItem(
                        id = id,
                        uri = uri,
                        displayName = name,
                        mimeType = mime,
                        type = if (isRaw) MediaItemType.RAW_DNG else MediaItemType.PHOTO,
                        sizeBytes = cursor.getLong(sizeCol),
                        dateAddedSec = cursor.getLong(dateCol),
                        width = cursor.getInt(wCol),
                        height = cursor.getInt(hCol),
                        isFavorite = favoriteUris.contains(uri.toString())
                    )
                )
            }
        }
    }

    private fun queryVideos(out: MutableList<MediaGalleryItem>, favoriteUris: Set<String>) {
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT
        )
        val selection = "${MediaStore.Video.Media.DISPLAY_NAME} LIKE ?"
        val selectionArgs = arrayOf("CinePro%")

        context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            "${MediaStore.Video.Media.DATE_ADDED} DESC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
            val durCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
            val wCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
            val hCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val name = cursor.getString(nameCol) ?: "CinePro_Video"
                val mime = cursor.getString(mimeCol) ?: "video/mp4"
                val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                out.add(
                    MediaGalleryItem(
                        id = id,
                        uri = uri,
                        displayName = name,
                        mimeType = mime,
                        type = MediaItemType.VIDEO,
                        sizeBytes = cursor.getLong(sizeCol),
                        dateAddedSec = cursor.getLong(dateCol),
                        durationMs = cursor.getLong(durCol),
                        width = cursor.getInt(wCol),
                        height = cursor.getInt(hCol),
                        isFavorite = favoriteUris.contains(uri.toString())
                    )
                )
            }
        }
    }

    private fun queryAudio(out: MutableList<MediaGalleryItem>, favoriteUris: Set<String>) {
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.DURATION
        )
        val selection = "${MediaStore.Audio.Media.DISPLAY_NAME} LIKE ?"
        val selectionArgs = arrayOf("CinePro%")

        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            "${MediaStore.Audio.Media.DATE_ADDED} DESC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val name = cursor.getString(nameCol) ?: "CinePro_Audio"
                val mime = cursor.getString(mimeCol) ?: "audio/wav"
                val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                out.add(
                    MediaGalleryItem(
                        id = id,
                        uri = uri,
                        displayName = name,
                        mimeType = mime,
                        type = MediaItemType.AUDIO,
                        sizeBytes = cursor.getLong(sizeCol),
                        dateAddedSec = cursor.getLong(dateCol),
                        durationMs = cursor.getLong(durCol),
                        isFavorite = favoriteUris.contains(uri.toString())
                    )
                )
            }
        }
    }

    suspend fun loadThumbnail(item: MediaGalleryItem): Bitmap? = withContext(Dispatchers.IO) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.loadThumbnail(item.uri, Size(360, 360), null)
            } else if (item.type == MediaItemType.VIDEO) {
                MediaMetadataRetriever().use { mmr ->
                    mmr.setDataSource(context, item.uri)
                    mmr.frameAtTime
                }
            } else null
        } catch (_: Exception) {
            null
        }
    }

    suspend fun inspectDetailedMetadata(item: MediaGalleryItem): MediaDetailedInfo =
        withContext(Dispatchers.IO) {
            val saved = metadataDao.getByUri(item.uri.toString())
            var resolution = saved?.resolution ?: if (item.width > 0 && item.height > 0) "${item.width}x${item.height}" else null
            var frameRate = saved?.frameRate
            var shutter = saved?.shutterSpeed
            var iso = saved?.iso
            var aperture = saved?.aperture
            var focalLength = saved?.focalLength
            var wb = saved?.whiteBalance
            var exposureComp = saved?.exposureComp
            var codec = saved?.codec
            var bitrate = saved?.bitrate
            var colorSpace = saved?.colorSpace
            var audioFormat = saved?.audioFormat
            var durationMs = saved?.durationMs ?: item.durationMs.takeIf { it > 0L }

            if (item.type == MediaItemType.PHOTO || item.type == MediaItemType.RAW_DNG) {
                try {
                    context.contentResolver.openInputStream(item.uri)?.use { stream ->
                        val exif = ExifInterface(stream)
                        val w = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, item.width)
                        val h = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, item.height)
                        if (w > 0 && h > 0) resolution = "${w}x${h}"
                        exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.let { et ->
                            val sec = et.toDoubleOrNull()
                            if (sec != null && sec > 0) {
                                shutter = if (sec < 1.0) "1/${(1.0 / sec).toInt()}s" else "${sec}s"
                            }
                        }
                        exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.let { iso = "ISO $it" }
                        exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0).takeIf { it > 0 }?.let {
                            aperture = "f/$it"
                        }
                        exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0).takeIf { it > 0 }?.let {
                            focalLength = String.format("%.1f mm", it)
                        }
                        exif.getAttribute(ExifInterface.TAG_WHITE_BALANCE)?.let {
                            wb = if (it == "0") "Auto" else "Manual"
                        }
                        exif.getAttribute(ExifInterface.TAG_EXPOSURE_BIAS_VALUE)?.let {
                            exposureComp = "$it EV"
                        }
                        exif.getAttribute(ExifInterface.TAG_COLOR_SPACE)?.let {
                            colorSpace = if (it == "1") "sRGB" else "Wide / Uncalibrated"
                        }
                    }
                } catch (_: Exception) {
                }
            } else if (item.type == MediaItemType.VIDEO || item.type == MediaItemType.AUDIO) {
                try {
                    MediaMetadataRetriever().use { mmr ->
                        mmr.setDataSource(context, item.uri)
                        val vw = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        val vh = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        if (vw != null && vh != null) resolution = "${vw}x${vh}"
                        mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.let {
                            frameRate = "$it fps"
                        }
                        mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.let { br ->
                            val mbps = (br.toLongOrNull() ?: 0L) / 1_000_000.0
                            if (mbps > 0) bitrate = String.format("%.1f Mbps", mbps)
                        }
                        mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let {
                            durationMs = it
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_STANDARD)?.let {
                                colorSpace = when (it) {
                                    "1" -> "BT.709 (Rec.709)"
                                    "6" -> "BT.2020 (HDR)"
                                    else -> "Standard ($it)"
                                }
                            }
                        }
                        mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)?.let {
                            if (codec == null) codec = it
                        }
                    }
                } catch (_: Exception) {
                }
            }

            MediaDetailedInfo(
                item = item,
                resolution = resolution,
                frameRate = frameRate,
                shutterSpeed = shutter,
                iso = iso,
                aperture = aperture,
                focalLength = focalLength,
                lensInfo = saved?.lensInfo,
                whiteBalance = wb,
                exposureComp = exposureComp,
                codec = codec,
                bitrate = bitrate,
                colorSpace = colorSpace,
                audioFormat = audioFormat,
                durationMs = durationMs,
                fileSizeBytes = item.sizeBytes
            )
        }

    suspend fun recordMetadata(meta: CaptureMetadataEntity) {
        metadataDao.upsert(meta)
    }

    suspend fun toggleFavorite(item: MediaGalleryItem) {
        val existing = metadataDao.getByUri(item.uri.toString())
        if (existing != null) {
            metadataDao.setFavorite(item.uri.toString(), !item.isFavorite)
        } else {
            metadataDao.upsert(
                CaptureMetadataEntity(
                    mediaUri = item.uri.toString(),
                    fileSizeBytes = item.sizeBytes,
                    isFavorite = !item.isFavorite
                )
            )
        }
    }

    suspend fun renameMedia(item: MediaGalleryItem, newName: String): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, newName)
                }
                context.contentResolver.update(item.uri, values, null, null) > 0
            } catch (_: Exception) {
                false
            }
        }

    suspend fun deleteMedia(item: MediaGalleryItem): Boolean = withContext(Dispatchers.IO) {
        try {
            val rows = context.contentResolver.delete(item.uri, null, null)
            if (rows > 0) {
                metadataDao.deleteByUri(item.uri.toString())
                true
            } else false
        } catch (_: Exception) {
            false
        }
    }

    suspend fun exportMediaToUri(sourceUri: Uri, targetUri: Uri): Boolean =
        withContext(Dispatchers.IO) {
            try {
                context.contentResolver.openInputStream(sourceUri)?.use { input ->
                    context.contentResolver.openOutputStream(targetUri)?.use { output ->
                        input.copyTo(output)
                    }
                }
                true
            } catch (_: Exception) {
                false
            }
        }
}
