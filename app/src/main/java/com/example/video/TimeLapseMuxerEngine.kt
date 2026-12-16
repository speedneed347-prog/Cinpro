package com.example.video

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.camera.core.ImageProxy
import com.example.cameracore.VideoCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TimeLapseMuxerEngine(private val context: Context) {

    private val lock = Any()
    private var codec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var outputFile: File? = null
    private var trackIndex = -1
    private var muxerStarted = false
    private var frameCount = 0L
    private var width = 1280
    private var height = 720
    private var outputFps = 24
    private var lastPtsUs = -1L

    fun startSession(
        targetWidth: Int,
        targetHeight: Int,
        fps: Int,
        bitrateMbps: Int,
        codecType: VideoCodec = VideoCodec.H264
    ): Boolean = synchronized(lock) {
        stopAndDiscard()
        width = ((targetWidth / 16) * 16).coerceAtLeast(320)
        height = ((targetHeight / 16) * 16).coerceAtLeast(240)
        outputFps = fps.coerceIn(12, 60)
        frameCount = 0L
        lastPtsUs = -1L
        trackIndex = -1
        muxerStarted = false

        val requestedMime = codecType.mimeType
        return@synchronized try {
            val file = File(context.cacheDir, "cinepro_tl_${System.currentTimeMillis()}.mp4")
            outputFile = file
            val configured = tryConfigureEncoder(requestedMime, bitrateMbps)
                ?: tryConfigureEncoder(MediaFormat.MIMETYPE_VIDEO_AVC, bitrateMbps)
            if (configured == null) {
                stopAndDiscard()
                return@synchronized false
            }
            codec = configured
            muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            true
        } catch (_: Exception) {
            stopAndDiscard()
            false
        }
    }

    private fun tryConfigureEncoder(mime: String, bitrateMbps: Int): MediaCodec? {
        return try {
            val format = MediaFormat.createVideoFormat(mime, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateMbps.coerceIn(2, 50) * 1_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, outputFps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            MediaCodec.createEncoderByType(mime).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
        } catch (_: Exception) {
            null
        }
    }

    fun appendBitmapFrame(bitmap: Bitmap) = synchronized(lock) {
        val c = codec ?: return@synchronized
        val scaled = if (bitmap.width != width || bitmap.height != height) {
            Bitmap.createScaledBitmap(bitmap, width, height, true)
        } else bitmap

        val yuv = bitmapToNv12(scaled, width, height)
        if (scaled != bitmap) scaled.recycle()

        val inIdx = c.dequeueInputBuffer(10_000)
        if (inIdx >= 0) {
            val buf = c.getInputBuffer(inIdx)
            if (buf != null) {
                buf.clear()
                val copyLen = minOf(yuv.size, buf.remaining())
                buf.put(yuv, 0, copyLen)
                val ptsUs = (frameCount * 1_000_000L) / outputFps
                lastPtsUs = ptsUs
                c.queueInputBuffer(inIdx, 0, copyLen, ptsUs, 0)
                frameCount++
            }
        }
        drainEncoder(endOfStream = false)
    }

    fun appendYuv420ImageProxy(image: ImageProxy, ptsUs: Long) = synchronized(lock) {
        val c = codec ?: return@synchronized
        val planes = image.planes
        if (planes.size < 3) return@synchronized
        val safePtsUs = if (ptsUs > lastPtsUs) ptsUs else lastPtsUs + (1_000_000L / outputFps.coerceAtLeast(1))
        val yuv = yuv420ProxyToScaledNv12(image, width, height)
        val inIdx = c.dequeueInputBuffer(5_000)
        if (inIdx >= 0) {
            val buf = c.getInputBuffer(inIdx)
            if (buf != null) {
                buf.clear()
                val copyLen = minOf(yuv.size, buf.remaining())
                buf.put(yuv, 0, copyLen)
                lastPtsUs = safePtsUs
                c.queueInputBuffer(inIdx, 0, copyLen, safePtsUs, 0)
                frameCount++
            }
        }
        drainEncoder(endOfStream = false)
    }

    suspend fun finishAndSaveToMediaStore(prefix: String = "CinePro_TimeLapse"): Uri? =
        withContext(Dispatchers.IO) {
            val file: File?
            val capturedCount: Long
            synchronized(lock) {
                val c = codec ?: return@withContext null
                try {
                    val inIdx = c.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val ptsUs = (lastPtsUs.coerceAtLeast(0L)) + (1_000_000L / outputFps.coerceAtLeast(1))
                        c.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    }
                    drainEncoder(endOfStream = true)
                } catch (_: Exception) {
                }
                file = outputFile
                capturedCount = frameCount
                releaseCodecAndMuxer()
            }
            if (file == null || !file.exists() || capturedCount == 0L) {
                file?.delete()
                return@withContext null
            }

            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "${prefix}_$ts.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/CinePro")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
            }
            val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    file.inputStream().use { it.copyTo(out) }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.Video.Media.IS_PENDING, 0)
                    context.contentResolver.update(uri, values, null, null)
                }
            }
            file.delete()
            uri
        }

    fun stopAndDiscard() = synchronized(lock) {
        releaseCodecAndMuxer()
        outputFile?.delete()
        outputFile = null
    }

    private fun releaseCodecAndMuxer() {
        try {
            codec?.stop()
            codec?.release()
        } catch (_: Exception) {
        }
        try {
            if (muxerStarted) muxer?.stop()
            muxer?.release()
        } catch (_: Exception) {
        }
        codec = null
        muxer = null
        muxerStarted = false
        trackIndex = -1
    }

    private fun drainEncoder(endOfStream: Boolean) {
        val c = codec ?: return
        val m = muxer ?: return
        val info = MediaCodec.BufferInfo()
        while (true) {
            val outIdx = c.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 2_000)
            if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (!muxerStarted) {
                    trackIndex = m.addTrack(c.outputFormat)
                    m.start()
                    muxerStarted = true
                }
            } else if (outIdx >= 0) {
                val encodedData = c.getOutputBuffer(outIdx)
                if (encodedData != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && muxerStarted) {
                    encodedData.position(info.offset)
                    encodedData.limit(info.offset + info.size)
                    m.writeSampleData(trackIndex, encodedData, info)
                }
                c.releaseOutputBuffer(outIdx, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
            } else {
                break
            }
        }
    }

    private fun yuv420ProxyToScaledNv12(image: ImageProxy, dstW: Int, dstH: Int): ByteArray {
        val srcW = image.width.coerceAtLeast(1)
        val srcH = image.height.coerceAtLeast(1)
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val yRowStride = yPlane.rowStride
        val yPixStride = yPlane.pixelStride
        val uvRowStride = uPlane.rowStride
        val uvPixStride = uPlane.pixelStride

        val out = ByteArray(dstW * dstH * 3 / 2)
        var yOutIdx = 0
        var uvOutIdx = dstW * dstH
        val yCap = yBuf.limit()
        val uCap = uBuf.limit()
        val vCap = vBuf.limit()

        for (dy in 0 until dstH) {
            val sy = (dy * srcH) / dstH
            val yRowBase = sy * yRowStride
            val uvRowBase = (sy / 2) * uvRowStride
            for (dx in 0 until dstW) {
                val sx = (dx * srcW) / dstW
                val yIdx = (yRowBase + sx * yPixStride).coerceIn(0, yCap - 1)
                out[yOutIdx++] = yBuf.get(yIdx)
                if ((dy and 1) == 0 && (dx and 1) == 0 && uvOutIdx + 1 < out.size) {
                    val uvIdx = (uvRowBase + (sx / 2) * uvPixStride).coerceIn(0, minOf(uCap, vCap) - 1)
                    out[uvOutIdx++] = uBuf.get(uvIdx)
                    out[uvOutIdx++] = vBuf.get(uvIdx)
                }
            }
        }
        return out
    }

    private fun bitmapToNv12(bitmap: Bitmap, w: Int, h: Int): ByteArray {
        val argb = IntArray(w * h)
        bitmap.getPixels(argb, 0, w, 0, 0, w, h)
        val yuv = ByteArray(w * h * 3 / 2)
        var yIndex = 0
        var uvIndex = w * h
        for (j in 0 until h) {
            for (i in 0 until w) {
                val px = argb[j * w + i]
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                yuv[yIndex++] = y.coerceIn(0, 255).toByte()
                if (j % 2 == 0 && i % 2 == 0 && uvIndex + 1 < yuv.size) {
                    val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                    val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                    yuv[uvIndex++] = u.coerceIn(0, 255).toByte()
                    yuv[uvIndex++] = v.coerceIn(0, 255).toByte()
                }
            }
        }
        return yuv
    }
}
