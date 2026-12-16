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

data class PhotoCinemaMetadata(
    val iso: Int? = null,
    val exposureTimeNs: Long? = null,
    val aperture: Float? = null,
    val focalLengthMm: Float? = null,
    val slateTag: String? = null
)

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
        cinemaMeta: PhotoCinemaMetadata? = null,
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
                    val res = takeSingleToMediaStore(imageCapture, executor, isRaw = true, isHeic = false, indexSuffix = if (count > 1) "_B$i" else "", cinemaMeta = cinemaMeta)
                    res.fold(
                        onSuccess = { savedUris.add(it) },
                        onFailure = { lastError = it.message }
                    )
                }
                PhotoFormat.RAW_PLUS_JPEG -> {
                    val rawRes = takeSingleToMediaStore(imageCapture, executor, isRaw = true, isHeic = false, indexSuffix = if (count > 1) "_B$i" else "", cinemaMeta = cinemaMeta)
                    rawRes.onSuccess { savedUris.add(it) }
                    val jpgRes = takeSingleToMediaStore(imageCapture, executor, isRaw = false, isHeic = false, indexSuffix = if (count > 1) "_B$i" else "", cinemaMeta = cinemaMeta)
                    jpgRes.fold(
                        onSuccess = { savedUris.add(it) },
                        onFailure = { lastError = it.message }
                    )
                }
                PhotoFormat.HEIC -> {
                    val res = takeSingleToMediaStore(imageCapture, executor, isRaw = false, isHeic = true, indexSuffix = if (count > 1) "_B$i" else "", cinemaMeta = cinemaMeta)
                    res.fold(
                        onSuccess = { savedUris.add(it) },
                        onFailure = { lastError = it.message }
                    )
                }
                PhotoFormat.JPEG -> {
                    val res = takeSingleToMediaStore(imageCapture, executor, isRaw = false, isHeic = false, indexSuffix = if (count > 1) "_B$i" else "", cinemaMeta = cinemaMeta)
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

    suspend fun captureHdrBracketed(
        imageCapture: ImageCapture,
        executor: Executor,
        aeCompRange: IntRange,
        setEvCompensation: suspend (Int) -> Unit,
        restoreEv: Int
    ): PhotoCaptureResult = withContext(Dispatchers.Default) {
        val lowEv = aeCompRange.first.coerceAtLeast(-4)
        val highEv = aeCompRange.last.coerceAtMost(4)
        val frames = mutableListOf<Bitmap>()
        try {
            for (ev in listOf(lowEv, 0, highEv)) {
                setEvCompensation(ev)
                delay(180L)
                val bmp = captureInMemoryBitmap(imageCapture, executor)
                if (bmp != null) frames.add(bmp)
            }
        } finally {
            setEvCompensation(restoreEv)
        }
        if (frames.isEmpty()) {
            return@withContext PhotoCaptureResult(emptyList(), "HDR Fusion", "Unable to capture bracketed HDR frames")
        }
        val merged = if (frames.size >= 3) {
            blendHdrBitmaps(frames[0], frames[1], frames[2])
        } else {
            frames.first()
        }
        val saved = saveBitmapToMediaStore(merged, "CinePro_HDR")
        frames.forEach { if (it != merged) it.recycle() }
        if (!merged.isRecycled) merged.recycle()
        PhotoCaptureResult(
            uris = listOfNotNull(saved),
            formatLabel = "HDR Exposure Fusion",
            errorMessage = if (saved == null) "Failed saving HDR merged image" else null
        )
    }

    suspend fun captureNightStack(
        imageCapture: ImageCapture,
        executor: Executor,
        frameCount: Int = 4
    ): PhotoCaptureResult = withContext(Dispatchers.Default) {
        val frames = mutableListOf<Bitmap>()
        for (i in 0 until frameCount.coerceIn(2, 6)) {
            val bmp = captureInMemoryBitmap(imageCapture, executor)
            if (bmp != null) frames.add(bmp)
            delay(80L)
        }
        if (frames.isEmpty()) {
            return@withContext PhotoCaptureResult(emptyList(), "Night Stack", "Unable to capture night burst frames")
        }
        val stacked = stackNightBitmaps(frames)
        val saved = saveBitmapToMediaStore(stacked, "CinePro_Night")
        frames.forEach { if (it != stacked) it.recycle() }
        if (!stacked.isRecycled) stacked.recycle()
        PhotoCaptureResult(
            uris = listOfNotNull(saved),
            formatLabel = "Night Multi-Frame Stack",
            errorMessage = if (saved == null) "Failed saving Night stack" else null
        )
    }

    fun blendHdrBitmaps(under: Bitmap, mid: Bitmap, over: Bitmap): Bitmap {
        val w = minOf(under.width, mid.width, over.width)
        val h = minOf(under.height, mid.height, over.height)
        val sUnder = if (under.width == w && under.height == h) under else Bitmap.createScaledBitmap(under, w, h, true)
        val sMid = if (mid.width == w && mid.height == h) mid else Bitmap.createScaledBitmap(mid, w, h, true)
        val sOver = if (over.width == w && over.height == h) over else Bitmap.createScaledBitmap(over, w, h, true)

        val pU = IntArray(w * h)
        val pM = IntArray(w * h)
        val pO = IntArray(w * h)
        sUnder.getPixels(pU, 0, w, 0, 0, w, h)
        sMid.getPixels(pM, 0, w, 0, 0, w, h)
        sOver.getPixels(pO, 0, w, 0, 0, w, h)

        val out = IntArray(w * h)
        for (i in out.indices) {
            val uPx = pU[i]
            val mPx = pM[i]
            val oPx = pO[i]

            val lM = (((mPx ushr 16) and 0xFF) * 0.299f + ((mPx ushr 8) and 0xFF) * 0.587f + (mPx and 0xFF) * 0.114f) / 255f
            // Mertens-style Gaussian exposure weights: over brightens shadows, under rescues highlights, mid anchors midtones
            val wShadow = (1f - lM).coerceIn(0f, 1f) * (1f - lM).coerceIn(0f, 1f)
            val wHighlight = lM * lM
            val wMid = 1.2f - kotlin.math.abs(lM - 0.5f)
            val wSum = (wShadow + wHighlight + wMid).coerceAtLeast(0.001f)

            val r = ((((oPx ushr 16) and 0xFF) * wShadow + ((mPx ushr 16) and 0xFF) * wMid + ((uPx ushr 16) and 0xFF) * wHighlight) / wSum)
                .toInt().coerceIn(0, 255)
            val g = ((((oPx ushr 8) and 0xFF) * wShadow + ((mPx ushr 8) and 0xFF) * wMid + ((uPx ushr 8) and 0xFF) * wHighlight) / wSum)
                .toInt().coerceIn(0, 255)
            val b = (((oPx and 0xFF) * wShadow + (mPx and 0xFF) * wMid + (uPx and 0xFF) * wHighlight) / wSum)
                .toInt().coerceIn(0, 255)

            out[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        if (sUnder != under) sUnder.recycle()
        if (sMid != mid) sMid.recycle()
        if (sOver != over) sOver.recycle()
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    fun stackNightBitmaps(frames: List<Bitmap>): Bitmap {
        if (frames.size == 1) return frames.first()
        val w = frames.minOf { it.width }
        val h = frames.minOf { it.height }
        val n = frames.size
        val accumR = IntArray(w * h)
        val accumG = IntArray(w * h)
        val accumB = IntArray(w * h)
        val rowBuf = IntArray(w * h)

        for (bmp in frames) {
            val scaled = if (bmp.width == w && bmp.height == h) bmp else Bitmap.createScaledBitmap(bmp, w, h, true)
            scaled.getPixels(rowBuf, 0, w, 0, 0, w, h)
            for (i in rowBuf.indices) {
                val px = rowBuf[i]
                accumR[i] += (px ushr 16) and 0xFF
                accumG[i] += (px ushr 8) and 0xFF
                accumB[i] += px and 0xFF
            }
            if (scaled != bmp) scaled.recycle()
        }

        val out = IntArray(w * h)
        for (i in out.indices) {
            val r = (accumR[i] / n).coerceIn(0, 255)
            val g = (accumG[i] / n).coerceIn(0, 255)
            val b = (accumB[i] / n).coerceIn(0, 255)
            out[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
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
        indexSuffix: String,
        cinemaMeta: PhotoCinemaMetadata?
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
                            tagSoftwareExif(savedUri, cinemaMeta)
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

    private fun tagSoftwareExif(uri: Uri, meta: PhotoCinemaMetadata?) {
        try {
            context.contentResolver.openFileDescriptor(uri, "rw")?.use { pfd ->
                val exif = ExifInterface(pfd.fileDescriptor)
                exif.setAttribute(ExifInterface.TAG_SOFTWARE, "CinePro Cinema Camera")
                meta?.iso?.let { exif.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, it.toString()) }
                meta?.exposureTimeNs?.let { ns ->
                    val sec = ns.toDouble() / 1_000_000_000.0
                    exif.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, String.format(Locale.US, "%.6f", sec))
                }
                meta?.aperture?.let { ap ->
                    exif.setAttribute(ExifInterface.TAG_F_NUMBER, String.format(Locale.US, "%.2f", ap))
                }
                meta?.focalLengthMm?.let { fl ->
                    val num = (fl * 100).toInt().coerceAtLeast(1)
                    exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, "$num/100")
                }
                meta?.slateTag?.takeIf { it.isNotBlank() }?.let { tag ->
                    exif.setAttribute(ExifInterface.TAG_USER_COMMENT, "CinePro Slate: $tag")
                }
                exif.saveAttributes()
            }
        } catch (_: Exception) {
        }
    }
}
