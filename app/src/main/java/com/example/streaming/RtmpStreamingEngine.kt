package com.example.streaming

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import androidx.camera.core.ImageProxy
import com.example.security.KeystoreSecretManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import kotlin.math.min

enum class RtmpStreamStatus {
    IDLE,
    CONNECTING,
    LIVE,
    RECONNECTING,
    ERROR
}

data class RtmpEndpoint(
    val host: String,
    val port: Int,
    val app: String,
    val streamKey: String
)

data class RtmpStreamState(
    val status: RtmpStreamStatus = RtmpStreamStatus.IDLE,
    val targetUrl: String = "",
    val maskedKey: String = "",
    val liveBitrateKbps: Int = 0,
    val framesSent: Long = 0L,
    val droppedFrames: Long = 0L,
    val elapsedMs: Long = 0L,
    val statusMessage: String = "Stream Idle"
)

class RtmpStreamingEngine(private val secretManager: KeystoreSecretManager) {

    private val _state = MutableStateFlow(RtmpStreamState())
    val state: StateFlow<RtmpStreamState> = _state.asStateFlow()

    private var streamJob: Job? = null
    private var codec: MediaCodec? = null
    private var socket: Socket? = null
    private var outStream: BufferedOutputStream? = null

    @Volatile
    private var streamingActive = false
    private var width = 1280
    private var height = 720
    private var fps = 30
    private var startWallMs = 0L
    private var bytesInWindow = 0L
    private var windowStartMs = 0L
    private var spsPpsSent = false

    fun saveEncryptedStreamKey(rawKey: String) {
        secretManager.saveSecret(KEY_RTMP_SECRET, rawKey.trim())
    }

    fun getMaskedSavedKey(): String {
        val raw = secretManager.readSecret(KEY_RTMP_SECRET)
        return KeystoreSecretManager.maskSecretForDisplay(raw)
    }

    fun hasSavedKey(): Boolean = !secretManager.readSecret(KEY_RTMP_SECRET).isNullOrBlank()

    fun startStream(
        scope: CoroutineScope,
        rtmpUrl: String,
        streamKeyOverride: String? = null,
        width: Int = 1280,
        height: Int = 720,
        fps: Int = 30,
        bitrateKbps: Int = 3500
    ) {
        stopStream()
        val effectiveKey = streamKeyOverride?.takeIf { it.isNotBlank() }
            ?: secretManager.readSecret(KEY_RTMP_SECRET)
            ?: ""
        if (effectiveKey.isNotBlank()) {
            saveEncryptedStreamKey(effectiveKey)
        }
        val endpoint = parseRtmpEndpoint(rtmpUrl, effectiveKey)
        if (endpoint == null) {
            _state.value = RtmpStreamState(
                status = RtmpStreamStatus.ERROR,
                targetUrl = rtmpUrl,
                maskedKey = KeystoreSecretManager.maskSecretForDisplay(effectiveKey),
                statusMessage = "Invalid RTMP URL or missing stream key"
            )
            return
        }

        this.width = ((width / 16) * 16).coerceIn(640, 1920)
        this.height = ((height / 16) * 16).coerceIn(360, 1080)
        this.fps = fps.coerceIn(15, 60)

        streamingActive = true
        spsPpsSent = false
        startWallMs = System.currentTimeMillis()
        windowStartMs = startWallMs
        bytesInWindow = 0L

        _state.value = RtmpStreamState(
            status = RtmpStreamStatus.CONNECTING,
            targetUrl = rtmpUrl,
            maskedKey = KeystoreSecretManager.maskSecretForDisplay(effectiveKey),
            statusMessage = "Connecting to ${endpoint.host}:${endpoint.port}/${endpoint.app}..."
        )

        streamJob = scope.launch(Dispatchers.IO) {
            var attempt = 0
            while (isActive && streamingActive) {
                attempt++
                val connected = connectAndHandshake(endpoint)
                if (!connected) {
                    val backoffMs = (attempt * 1500L).coerceAtMost(8000L)
                    _state.value = _state.value.copy(
                        status = if (attempt >= 4) RtmpStreamStatus.ERROR else RtmpStreamStatus.RECONNECTING,
                        statusMessage = "RTMP connection unreachable (${endpoint.host}:${endpoint.port}). Retry in ${backoffMs / 1000}s..."
                    )
                    if (attempt >= 4) break
                    delay(backoffMs)
                    continue
                }

                startEncoder(this@RtmpStreamingEngine.width, this@RtmpStreamingEngine.height, this@RtmpStreamingEngine.fps, bitrateKbps)
                _state.value = _state.value.copy(
                    status = RtmpStreamStatus.LIVE,
                    statusMessage = "LIVE @ ${this@RtmpStreamingEngine.width}x${this@RtmpStreamingEngine.height} ${bitrateKbps}kbps"
                )
                while (isActive && streamingActive && socket?.isConnected == true) {
                    delay(500L)
                    val now = System.currentTimeMillis()
                    val dt = (now - windowStartMs).coerceAtLeast(1L)
                    val kbps = ((bytesInWindow * 8L) / dt).toInt()
                    bytesInWindow = 0L
                    windowStartMs = now
                    _state.value = _state.value.copy(
                        liveBitrateKbps = kbps,
                        elapsedMs = now - startWallMs
                    )
                }
                closeSocketAndCodec()
                if (!streamingActive) break
            }
        }
    }

    fun onPreviewFrame(image: ImageProxy) {
        if (!streamingActive || _state.value.status != RtmpStreamStatus.LIVE) return
        val enc = codec ?: return
        try {
            val yuv = downsampleYuvToNv12(image, width, height)
            val inIdx = enc.dequeueInputBuffer(0)
            if (inIdx >= 0) {
                val buf = enc.getInputBuffer(inIdx) ?: return
                buf.clear()
                val copy = min(yuv.size, buf.remaining())
                buf.put(yuv, 0, copy)
                val ptsUs = (System.currentTimeMillis() - startWallMs) * 1000L
                enc.queueInputBuffer(inIdx, 0, copy, ptsUs, 0)
            } else {
                _state.value = _state.value.copy(droppedFrames = _state.value.droppedFrames + 1)
            }
            drainAndSendVideoPackets(enc)
        } catch (_: Exception) {
            _state.value = _state.value.copy(droppedFrames = _state.value.droppedFrames + 1)
        }
    }

    fun stopStream() {
        streamingActive = false
        streamJob?.cancel()
        streamJob = null
        closeSocketAndCodec()
        _state.value = _state.value.copy(
            status = RtmpStreamStatus.IDLE,
            statusMessage = "Stream Stopped"
        )
    }

    private fun startEncoder(w: Int, h: Int, fpsVal: Int, bitrateKbps: Int) {
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateKbps.coerceIn(500, 15000) * 1000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fpsVal)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }
        codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
            configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            start()
        }
    }

    private fun connectAndHandshake(ep: RtmpEndpoint): Boolean {
        return try {
            val sock = Socket()
            sock.connect(InetSocketAddress(ep.host, ep.port), 4000)
            sock.soTimeout = 4000
            socket = sock
            val out = BufferedOutputStream(sock.getOutputStream())
            val inp = BufferedInputStream(sock.getInputStream())
            outStream = out

            // C0 + C1 (1 + 1536 bytes)
            out.write(0x03)
            val c1 = ByteArray(1536) { idx -> if (idx < 8) 0 else (idx and 0xFF).toByte() }
            out.write(c1)
            out.flush()

            // Expect S0 + S1
            val s0 = inp.read()
            if (s0 != 0x03) return false
            val s1 = ByteArray(1536)
            var total = 0
            while (total < 1536) {
                val r = inp.read(s1, total, 1536 - total)
                if (r <= 0) return false
                total += r
            }
            // C2 echo S1
            out.write(s1)
            out.flush()

            // Send RTMP connect + createStream + publish AMF0 commands
            sendRtmpChunk(out, chunkStreamId = 3, msgType = 20, streamId = 0, payload = buildAmf0ConnectPayload(ep))
            sendRtmpChunk(out, chunkStreamId = 3, msgType = 20, streamId = 0, payload = buildAmf0CreateStreamPayload())
            sendRtmpChunk(out, chunkStreamId = 8, msgType = 20, streamId = 1, payload = buildAmf0PublishPayload(ep.streamKey))
            out.flush()
            true
        } catch (_: Exception) {
            closeSocketAndCodec()
            false
        }
    }

    private fun drainAndSendVideoPackets(enc: MediaCodec) {
        val out = outStream ?: return
        val info = MediaCodec.BufferInfo()
        while (true) {
            val idx = enc.dequeueOutputBuffer(info, 0)
            if (idx >= 0) {
                val buf = enc.getOutputBuffer(idx)
                if (buf != null && info.size > 0) {
                    val data = ByteArray(info.size)
                    buf.position(info.offset)
                    buf.get(data)
                    val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    val isKey = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                    val tsMs = (info.presentationTimeUs / 1000L).toInt().coerceAtLeast(0)
                    val flvTag = if (isConfig && !spsPpsSent) {
                        spsPpsSent = true
                        buildFlvVideoTag(data, isKeyFrame = true, isSequenceHeader = true)
                    } else {
                        buildFlvVideoTag(data, isKeyFrame = isKey, isSequenceHeader = false)
                    }
                    sendRtmpChunk(out, chunkStreamId = 6, msgType = 9, streamId = 1, timestampMs = tsMs, payload = flvTag)
                    out.flush()
                    bytesInWindow += flvTag.size
                    _state.value = _state.value.copy(framesSent = _state.value.framesSent + 1)
                }
                enc.releaseOutputBuffer(idx, false)
            } else break
        }
    }

    private fun closeSocketAndCodec() {
        try {
            codec?.stop()
            codec?.release()
        } catch (_: Exception) {
        }
        try {
            outStream?.close()
            socket?.close()
        } catch (_: Exception) {
        }
        codec = null
        outStream = null
        socket = null
    }

    private fun downsampleYuvToNv12(image: ImageProxy, dstW: Int, dstH: Int): ByteArray {
        val srcW = image.width.coerceAtLeast(1)
        val srcH = image.height.coerceAtLeast(1)
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val out = ByteArray(dstW * dstH * 3 / 2)
        var yOut = 0
        var uvOut = dstW * dstH
        val yLim = yPlane.buffer.limit()
        val uvLim = minOf(uPlane.buffer.limit(), vPlane.buffer.limit())

        for (dy in 0 until dstH) {
            val sy = (dy * srcH) / dstH
            val yRow = sy * yPlane.rowStride
            val uvRow = (sy / 2) * uPlane.rowStride
            for (dx in 0 until dstW) {
                val sx = (dx * srcW) / dstW
                out[yOut++] = yPlane.buffer.get((yRow + sx * yPlane.pixelStride).coerceIn(0, yLim - 1))
                if ((dy and 1) == 0 && (dx and 1) == 0 && uvOut + 1 < out.size) {
                    val uvIdx = (uvRow + (sx / 2) * uPlane.pixelStride).coerceIn(0, uvLim - 1)
                    out[uvOut++] = uPlane.buffer.get(uvIdx)
                    out[uvOut++] = vPlane.buffer.get(uvIdx)
                }
            }
        }
        return out
    }

    companion object {
        const val KEY_RTMP_SECRET = "rtmp_stream_key"

        fun parseRtmpEndpoint(url: String, fallbackKey: String): RtmpEndpoint? {
            val trimmed = url.trim()
            if (!trimmed.startsWith("rtmp://", ignoreCase = true) &&
                !trimmed.startsWith("rtmps://", ignoreCase = true)
            ) return null
            val withoutScheme = trimmed.substringAfter("://")
            val hostPart = withoutScheme.substringBefore("/")
            val host = hostPart.substringBefore(":").trim()
            if (host.isBlank()) return null
            val port = hostPart.substringAfter(":", "").toIntOrNull()
                ?: if (trimmed.startsWith("rtmps://", ignoreCase = true)) 443 else 1935
            val pathParts = withoutScheme.substringAfter("/", "").split("/").filter { it.isNotBlank() }
            val app = pathParts.firstOrNull() ?: "live2"
            val urlKey = if (pathParts.size >= 2) pathParts.drop(1).joinToString("/") else ""
            val key = urlKey.ifBlank { fallbackKey.trim() }
            if (key.isBlank()) return null
            return RtmpEndpoint(host = host, port = port, app = app, streamKey = key)
        }

        fun amf0String(value: String): ByteArray {
            val utf = value.toByteArray(Charsets.UTF_8)
            val bos = ByteArrayOutputStream(3 + utf.size)
            bos.write(0x02)
            bos.write((utf.size shr 8) and 0xFF)
            bos.write(utf.size and 0xFF)
            bos.write(utf)
            return bos.toByteArray()
        }

        fun amf0Number(value: Double): ByteArray {
            val bits = java.lang.Double.doubleToRawLongBits(value)
            val out = ByteArray(9)
            out[0] = 0x00
            for (i in 0 until 8) {
                out[1 + i] = ((bits ushr (56 - i * 8)) and 0xFFL).toByte()
            }
            return out
        }

        fun buildAmf0ConnectPayload(ep: RtmpEndpoint): ByteArray {
            val bos = ByteArrayOutputStream()
            bos.write(amf0String("connect"))
            bos.write(amf0Number(1.0))
            bos.write(0x03) // AMF0 Object start
            writeObjectProp(bos, "app", ep.app)
            writeObjectProp(bos, "tcUrl", "rtmp://${ep.host}:${ep.port}/${ep.app}")
            bos.write(byteArrayOf(0x00, 0x00, 0x09)) // Object end
            return bos.toByteArray()
        }

        fun buildAmf0CreateStreamPayload(): ByteArray {
            val bos = ByteArrayOutputStream()
            bos.write(amf0String("createStream"))
            bos.write(amf0Number(2.0))
            bos.write(0x05) // null
            return bos.toByteArray()
        }

        fun buildAmf0PublishPayload(streamKey: String): ByteArray {
            val bos = ByteArrayOutputStream()
            bos.write(amf0String("publish"))
            bos.write(amf0Number(3.0))
            bos.write(0x05) // null
            bos.write(amf0String(streamKey))
            bos.write(amf0String("live"))
            return bos.toByteArray()
        }

        private fun writeObjectProp(bos: ByteArrayOutputStream, key: String, value: String) {
            val kb = key.toByteArray(Charsets.UTF_8)
            bos.write((kb.size shr 8) and 0xFF)
            bos.write(kb.size and 0xFF)
            bos.write(kb)
            bos.write(amf0String(value))
        }

        fun buildFlvVideoTag(nalPayload: ByteArray, isKeyFrame: Boolean, isSequenceHeader: Boolean): ByteArray {
            val frameAndCodec = ((if (isKeyFrame) 1 else 2) shl 4) or 7 // AVC (codec 7)
            val out = ByteArray(5 + nalPayload.size)
            out[0] = frameAndCodec.toByte()
            out[1] = if (isSequenceHeader) 0x00 else 0x01
            out[2] = 0x00
            out[3] = 0x00
            out[4] = 0x00
            System.arraycopy(nalPayload, 0, out, 5, nalPayload.size)
            return out
        }

        private fun sendRtmpChunk(
            out: BufferedOutputStream,
            chunkStreamId: Int,
            msgType: Int,
            streamId: Int,
            timestampMs: Int = 0,
            payload: ByteArray
        ) {
            // fmt=0 (11-byte message header)
            out.write(chunkStreamId and 0x3F)
            out.write((timestampMs shr 16) and 0xFF)
            out.write((timestampMs shr 8) and 0xFF)
            out.write(timestampMs and 0xFF)
            val len = payload.size
            out.write((len shr 16) and 0xFF)
            out.write((len shr 8) and 0xFF)
            out.write(len and 0xFF)
            out.write(msgType and 0xFF)
            // Stream ID little endian
            out.write(streamId and 0xFF)
            out.write((streamId shr 8) and 0xFF)
            out.write((streamId shr 16) and 0xFF)
            out.write((streamId shr 24) and 0xFF)

            val chunkSize = 128
            var offset = 0
            while (offset < payload.size) {
                val toWrite = min(chunkSize, payload.size - offset)
                if (offset > 0) {
                    out.write(0xC0 or (chunkStreamId and 0x3F)) // fmt=3 continuation header
                }
                out.write(payload, offset, toWrite)
                offset += toWrite
            }
        }
    }
}
