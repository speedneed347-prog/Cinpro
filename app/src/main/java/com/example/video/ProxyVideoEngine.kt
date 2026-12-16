package com.example.video

import android.content.Context
import android.net.Uri
import androidx.camera.core.ImageProxy

class ProxyVideoEngine(context: Context) {

    private val muxerEngine = TimeLapseMuxerEngine(context)

    @Volatile
    private var active = false
    private var startTimeNs = 0L

    fun startProxySession(fps: Int, vertical: Boolean): Boolean {
        val w = if (vertical) 480 else 854
        val h = if (vertical) 854 else 480
        startTimeNs = System.nanoTime()
        active = muxerEngine.startSession(
            targetWidth = w,
            targetHeight = h,
            fps = fps.coerceIn(15, 30),
            bitrateMbps = 4
        )
        return active
    }

    fun onPreviewFrame(image: ImageProxy) {
        if (!active) return
        val ptsUs = ((System.nanoTime() - startTimeNs) / 1000L).coerceAtLeast(0L)
        muxerEngine.appendYuv420ImageProxy(image, ptsUs)
    }

    suspend fun finishProxySession(): Uri? {
        if (!active) return null
        active = false
        return muxerEngine.finishAndSaveToMediaStore("CinePro_Proxy")
    }

    fun stopAndDiscard() {
        active = false
        muxerEngine.stopAndDiscard()
    }

    companion object {
        const val MIN_REQUIRED_STORAGE_BYTES: Long = 150L * 1024L * 1024L

        fun hasSufficientStorage(availableBytes: Long, minBytes: Long = MIN_REQUIRED_STORAGE_BYTES): Boolean {
            return availableBytes <= 0L || availableBytes >= minBytes
        }
    }
}
