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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TimeLapseMuxerEngine(private val context: Context) {

    private var codec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var outputFile: File? = null
    private var trackIndex = -1
    private var muxerStarted = false
    private var frameCount = 0L
    private var width = 1280
    private var height = 720
    private var outputFps = 24

    fun startSession(targetWidth: Int, targetHeight: Int, fps: Int, bitrateMbps: Int): Boolean {
        stopAndDiscard()
        width = (targetWidth / 16) * 16
        height = (targetHeight / 16) * 16
        outputFps = fps.coerceIn(12, 60)
        frameCount = 0L
        trackIndex = -1
        muxerStarted = false

        return try {
            val file = File(context.cacheDir, "cinepro_tl_${System.currentTimeMillis()}.mp4")
            outputFile = file
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateMbps * 1_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, outputFps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            true
        } catch (_: Exception) {
            stopAndDiscard()
            false
        }
    }

    fun appendBitmapFrame(bitmap: Bitmap) {
        val c = codec ?: return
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
                buf.put(yuv, 0, minOf(yuv.size, buf.remaining()))
                val ptsUs = (frameCount * 1_000_000L) / outputFps
                c.queueInputBuffer(inIdx, 0, yuv.size, ptsUs, 0)
                frameCount++
            }
        }
        drainEncoder(endOfStream = false)
    }

    suspend fun finishAndSaveToMediaStore(prefix: String = "CinePro_TimeLapse"): Uri? =
        withContext(Dispatchers.IO) {
            val c = codec ?: return@withContext null
            try {
                val inIdx = c.dequeueInputBuffer(10_000)
                if (inIdx >= 0) {
                    val ptsUs = (frameCount * 1_000_000L) / outputFps
                    c.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                }
                drainEncoder(endOfStream = true)
            } catch (_: Exception) {
            }

            val file = outputFile
            releaseCodecAndMuxer()
            if (file == null || !file.exists() || frameCount == 0L) {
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

    fun stopAndDiscard() {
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
