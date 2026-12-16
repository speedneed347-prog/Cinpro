package com.example.photo

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.exifinterface.media.ExifInterface
import com.example.cameracore.PhotoConfig
import com.example.cameracore.PhotoFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executor
import kotlin.coroutines.resume

data class PhotoCaptureResult(
    val uris: List<Uri>,
    val formatLabel: String,
    val errorMessage: String? = null
)

class PhotoCaptureEngine(private val context: Context) {

    suspend fun capturePhoto(
        imageCapture: ImageCapture,
        executor: Executor,
        config: PhotoConfig,
        rawSupported: Boolean,
        heicSupported: Boolean,
        onCountdownTick: (Int) -> Unit = {},
        onBurstProgress: (Int, Int) -> Unit = { _, _ -> }
    ): PhotoCaptureResult {
        if (config.selfTimerSeconds > 0) {
            for (sec in config.selfTimerSeconds downTo 1) {
                onCountdownTick(sec)
                delay(1000L)
            }
            onCountdownTick(0)
        }

        val count = config.burstCount.coerceIn(1, 20)
        val savedUris = mutableListOf<Uri>()
        var lastError: String? = null

        val effectiveFormat = when (config.format) {
            PhotoFormat.RAW_DNG -> if (rawSupported) PhotoFormat.RAW_DNG else PhotoFormat.JPEG
            PhotoFormat.RAW_PLUS_JPEG -> if (rawSupported) PhotoFormat.RAW_PLUS_JPEG else PhotoFormat.JPEG
            PhotoFormat.HEIC -> if (heicSupported) PhotoFormat.HEIC else PhotoFormat.JPEG
            PhotoFormat.JPEG -> PhotoFormat.JPEG
        }

        for (i in 1..count) {
            if (count > 1) onBurstProgress(i, count)
            when (effectiveFormat) {
                PhotoFormat.RAW_DNG -> {
                    val res = takeSingleToMediaStore(imageCapture, executor, isRaw = true, isHeic = false, indexSuffix = if (count > 1) "_B$i" else "")
                    res.fold(
                        onSuccess = { savedUris.add(it) },
                        onFailure = { lastError = it.message }
                    )
                }
                PhotoFormat.RAW_PLUS_JPEG -> {
                    val rawRes = takeSingleToMediaStore(imageCapture, executor, isRaw = true, isHeic = false, indexSuffix = if (count > 1) "_B$i" else "")
                    rawRes.onSuccess { savedUris.add(it) }
                    val jpgRes = takeSingleToMediaStore(imageCapture, executor, isRaw = false, isHeic = false, indexSuffix = if (count > 1) "_B$i" else "")
                    jpgRes.fold(
                        onSuccess = { savedUris.add(it) },
                        onFailure = { lastError = it.message }
                    )
                }
                PhotoFormat.HEIC -> {
                    val res = takeSingleToMediaStore(imageCapture, executor, isRaw = false, isHeic = true, indexSuffix = if (count > 1) "_B$i" else "")
                    res.fold(
                        onSuccess = { savedUris.add(it) },
                        onFailure = { lastError = it.message }
                    )
                }
                PhotoFormat.JPEG -> {
                    val res = takeSingleToMediaStore(imageCapture, executor, isRaw = false, isHeic = false, indexSuffix = if (count > 1) "_B$i" else "")
                    res.fold(
                        onSuccess = { savedUris.add(it) },
                        onFailure = { lastError = it.message }
                    )
                }
            }
            if (i < count) delay(120L)
        }

        return PhotoCaptureResult(
            uris = savedUris,
            formatLabel = effectiveFormat.label,
            errorMessage = if (savedUris.isEmpty()) lastError ?: "Capture failed" else null
        )
    }

    suspend fun captureInMemoryBitmap(
        imageCapture: ImageCapture,
        executor: Executor
    ): Bitmap? = suspendCancellableCoroutine { cont ->
        imageCapture.takePicture(
            executor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val bmp = try {
                        val buffer = image.planes[0].buffer
                        val bytes = ByteArray(buffer.remaining())
                        buffer.get(bytes)
                        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        val rot = image.imageInfo.rotationDegrees
                        if (raw != null && rot != 0) {
                            val m = Matrix().apply { postRotate(rot.toFloat()) }
                            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also {
                                if (it != raw) raw.recycle()
                            }
                        } else {
                            raw
                        }
                    } finally {
                        image.close()
                    }
                    if (cont.isActive) cont.resume(bmp)
                }

                override fun onError(exception: ImageCaptureException) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        )
    }

    suspend fun stitchAndSavePanorama(frames: List<Bitmap>): Uri? = withContext(Dispatchers.IO) {
        if (frames.isEmpty()) return@withContext null
        if (frames.size == 1) return@withContext saveBitmapToMediaStore(frames.first(), "CinePro_PANO")

        val targetH = frames.minOf { it.height }.coerceAtMost(1440)
        val scaled = frames.map { bmp ->
            val ratio = targetH.toFloat() / bmp.height.coerceAtLeast(1)
            val w = (bmp.width * ratio).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bmp, w, targetH, true)
        }

        // Overlap blend of 25% between adjacent frames for seamless panorama stitch
        val overlapFraction = 0.25f
        val totalWidth = scaled.first().width + scaled.drop(1).sumOf {
            (it.width * (1f - overlapFraction)).toInt().coerceAtLeast(1)
        }
        val stitched = Bitmap.createBitmap(totalWidth, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(stitched)
        var xCursor = 0
        scaled.forEachIndexed { idx, bmp ->
            canvas.drawBitmap(bmp, xCursor.toFloat(), 0f, null)
            xCursor += if (idx == 0) {
                (bmp.width * (1f - overlapFraction)).toInt()
            } else {
                (bmp.width * (1f - overlapFraction)).toInt()
            }
            if (bmp != frames[idx]) bmp.recycle()
        }

        val uri = saveBitmapToMediaStore(stitched, "CinePro_PANO")
        stitched.recycle()
        uri
    }

    fun saveBitmapToMediaStore(bitmap: Bitmap, prefix: String = "CinePro"): Uri? {
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "${prefix}_$ts.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/CinePro")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        context.contentResolver.openOutputStream(uri)?.use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
        }
        return uri
    }

    private suspend fun takeSingleToMediaStore(
        imageCapture: ImageCapture,
        executor: Executor,
        isRaw: Boolean,
        isHeic: Boolean,
        indexSuffix: String
    ): Result<Uri> = suspendCancellableCoroutine { cont ->
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val (ext, mime) = when {
            isRaw -> "dng" to "image/x-adobe-dng"
            isHeic -> "heic" to "image/heic"
            else -> "jpg" to "image/jpeg"
        }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "CinePro_${ts}${indexSuffix}.$ext")
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/CinePro")
            }
        }
        val outputOptions = ImageCapture.OutputFileOptions.Builder(
            context.contentResolver,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            values
        ).build()

        imageCapture.takePicture(
            outputOptions,
            executor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    val savedUri = outputFileResults.savedUri
                    if (savedUri != null) {
                        if (!isRaw) {
                            tagSoftwareExif(savedUri)
                        }
                        if (cont.isActive) cont.resume(Result.success(savedUri))
                    } else {
                        if (cont.isActive) cont.resume(Result.failure(IllegalStateException("Null savedUri")))
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    if (cont.isActive) cont.resume(Result.failure(exception))
                }
            }
        )
    }

    private fun tagSoftwareExif(uri: Uri) {
        try {
            context.contentResolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                val exif = ExifInterface(pfd.fileDescriptor)
                exif.setAttribute(ExifInterface.TAG_SOFTWARE, "CinePro Cinema Camera")
                exif.saveAttributes()
            }
        } catch (_: Exception) {
        }
    }
}
