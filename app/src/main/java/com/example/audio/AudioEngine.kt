package com.example.audio

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.media.audiofx.NoiseSuppressor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.cameracore.AudioConfig
import com.example.cameracore.AudioDeviceInfoUi
import com.example.cameracore.AudioFormatType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10
import kotlin.math.sqrt

data class AudioMeterState(
    val leftDb: Float = -60f,
    val rightDb: Float = -60f,
    val vuDb: Float = -60f,
    val ppmDb: Float = -60f,
    val peakDb: Float = -60f,
    val isMonitoring: Boolean = false,
    val isRecordingAudioOnly: Boolean = false,
    val activeDeviceName: String = "Internal Mic",
    val isBluetooth: Boolean = false
)

class AudioEngine(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val _availableInputs = MutableStateFlow<List<AudioDeviceInfoUi>>(emptyList())
    val availableInputs: StateFlow<List<AudioDeviceInfoUi>> = _availableInputs.asStateFlow()

    private val _meterState = MutableStateFlow(AudioMeterState())
    val meterState: StateFlow<AudioMeterState> = _meterState.asStateFlow()

    private val _headphoneConnected = MutableStateFlow(false)
    val headphoneConnected: StateFlow<Boolean> = _headphoneConnected.asStateFlow()

    private var monitorJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var audioTrack: AudioTrack? = null

    private var isRecordingOnly = false
    private var wavTempFile: File? = null
    private var wavOutStream: FileOutputStream? = null
    private var wavBytesWritten: Long = 0L

    private var aacCodec: MediaCodec? = null
    private var aacMuxer: MediaMuxer? = null
    private var aacTrackIndex = -1
    private var aacTempFile: File? = null

    fun detectSupportedSampleRates(): List<Int> {
        val candidates = listOf(44100, 48000, 96000)
        return candidates.filter { rate ->
            AudioRecord.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ) > 0
        }.ifEmpty { listOf(48000) }
    }

    fun refreshAudioDevices() {
        val devices = audioManager?.getDevices(AudioManager.GET_DEVICES_INPUTS)?.toList().orEmpty()
        val mapped = devices.map { dev ->
            val isBt = dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            val typeLabel = when (dev.type) {
                AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Internal Mic"
                AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired Mic"
                AudioDeviceInfo.TYPE_USB_DEVICE,
                AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB Audio"
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth Mic"
                AudioDeviceInfo.TYPE_BLE_HEADSET -> "BLE Audio"
                else -> "Audio Input"
            }
            val isExt = dev.type != AudioDeviceInfo.TYPE_BUILTIN_MIC
            val channels = dev.channelCounts.maxOrNull() ?: 1
            AudioDeviceInfoUi(
                id = dev.id,
                name = dev.productName?.toString()?.takeIf { it.isNotBlank() } ?: typeLabel,
                typeLabel = typeLabel,
                isExternal = isExt,
                isBluetooth = isBt,
                supportsStereo = channels >= 2
            )
        }.distinctBy { "${it.typeLabel}_${it.name}" }
        _availableInputs.value = mapped

        val outputs = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.toList().orEmpty()
        _headphoneConnected.value = outputs.any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }
    }

    @SuppressLint("MissingPermission")
    fun startMonitoring(scope: CoroutineScope, config: AudioConfig) {
        stopMonitoring()
        refreshAudioDevices()

        val channelConfig = if (config.stereoEnabled) {
            AudioFormat.CHANNEL_IN_STEREO
        } else {
            AudioFormat.CHANNEL_IN_MONO
        }
        val sampleRate = config.sampleRate
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelConfig, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.CAMCORDER,
                sampleRate,
                channelConfig,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        } catch (_: Exception) {
            null
        } ?: return

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return
        }

        // Route preferred input device if selected
        val selectedDev = audioManager?.getDevices(AudioManager.GET_DEVICES_INPUTS)
            ?.firstOrNull { it.id == config.selectedDeviceId }
        if (selectedDev != null) {
            record.preferredDevice = selectedDev
        }

        if (config.noiseSuppression && NoiseSuppressor.isAvailable()) {
            noiseSuppressor = try {
                NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true }
            } catch (_: Exception) {
                null
            }
        }

        if (config.headphoneMonitoring && _headphoneConnected.value) {
            val outChan = if (config.stereoEnabled) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
            val outBuf = AudioTrack.getMinBufferSize(sampleRate, outChan, AudioFormat.ENCODING_PCM_16BIT)
            if (outBuf > 0) {
                audioTrack = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(outChan)
                            .build()
                    )
                    .setBufferSizeInBytes(outBuf * 2)
                    .build()
                    .apply { play() }
            }
        }

        audioRecord = record
        val isBtSelected = selectedDev?.let {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        } ?: false
        val devLabel = selectedDev?.let {
            it.productName?.toString()?.takeIf { s -> s.isNotBlank() } ?: "External Audio"
        } ?: "Internal Mic"

        record.startRecording()

        monitorJob = scope.launch(Dispatchers.IO) {
            val shorts = ShortArray(minBuf / 2)
            val bytes = ByteArray(minBuf)
            var prevInL = 0f
            var prevOutL = 0f
            var prevInR = 0f
            var prevOutR = 0f
            var peakHold = -60f
            var vuDb = -60f
            var ppmDb = -60f

            while (isActive && record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                val read = record.read(shorts, 0, shorts.size)
                if (read <= 0) continue

                val isStereo = config.stereoEnabled
                var sumL = 0.0
                var sumR = 0.0
                var countL = 0
                var countR = 0

                val gain = config.gainMultiplier.coerceIn(0.25f, 3.0f)
                val applyWind = config.windNoiseReduction && config.highPassCutoffHz > 0
                val hpfAlpha = when (config.highPassCutoffHz) {
                    in 1..90 -> 0.96f
                    in 91..110 -> 0.94f
                    else -> 0.91f
                }

                for (i in 0 until read) {
                    var s = shorts[i].toFloat() * gain
                    if (applyWind) {
                        if (!isStereo || i % 2 == 0) {
                            val hp = hpfAlpha * (prevOutL + s - prevInL)
                            prevInL = s
                            prevOutL = hp
                            s = hp
                        } else {
                            val hp = hpfAlpha * (prevOutR + s - prevInR)
                            prevInR = s
                            prevOutR = hp
                            s = hp
                        }
                    }
                    if (config.softClipLimiterEnabled) {
                        s = applySoftLimiter(s)
                    }
                    val clamped = s.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    shorts[i] = clamped
                    bytes[i * 2] = (clamped.toInt() and 0xFF).toByte()
                    bytes[i * 2 + 1] = ((clamped.toInt() shr 8) and 0xFF).toByte()

                    val norm = clamped.toDouble() / 32768.0
                    if (!isStereo || i % 2 == 0) {
                        sumL += norm * norm
                        countL++
                    } else {
                        sumR += norm * norm
                        countR++
                    }
                }

                val rmsL = if (countL > 0) sqrt(sumL / countL) else 0.0
                val rmsR = if (countR > 0) sqrt(sumR / countR) else rmsL
                val dbL = if (rmsL > 1e-6) (20.0 * log10(rmsL)).toFloat().coerceIn(-60f, 0f) else -60f
                val dbR = if (rmsR > 1e-6) (20.0 * log10(rmsR)).toFloat().coerceIn(-60f, 0f) else -60f
                val frameAvg = (dbL + dbR) * 0.5f
                val framePeak = maxOf(dbL, dbR)

                // VU meter ~300ms ballistic averaging
                vuDb = (vuDb * 0.82f + frameAvg * 0.18f).coerceIn(-60f, 0f)
                // PPM meter fast attack (5-10ms), slow 1.5s falloff (~0.6dB per buffer)
                ppmDb = if (framePeak >= ppmDb) framePeak else (ppmDb - 0.65f).coerceAtLeast(-60f)
                peakHold = if (framePeak > peakHold) framePeak else (peakHold - 0.35f).coerceAtLeast(-60f)

                _meterState.value = AudioMeterState(
                    leftDb = dbL,
                    rightDb = dbR,
                    vuDb = vuDb,
                    ppmDb = ppmDb,
                    peakDb = peakHold,
                    isMonitoring = true,
                    isRecordingAudioOnly = isRecordingOnly,
                    activeDeviceName = devLabel,
                    isBluetooth = isBtSelected
                )

                audioTrack?.write(shorts, 0, read)

                if (isRecordingOnly) {
                    writeAudioSamples(bytes, read * 2, config)
                }
            }
        }
    }

    fun startAudioOnlyRecording(scope: CoroutineScope, config: AudioConfig) {
        if (isRecordingOnly) return
        val channels = if (config.stereoEnabled) 2 else 1
        if (config.format == AudioFormatType.PCM_WAV) {
            val tmp = File(context.cacheDir, "cinepro_audio_${System.currentTimeMillis()}.wav")
            wavTempFile = tmp
            wavBytesWritten = 0L
            wavOutStream = FileOutputStream(tmp).apply {
                write(ByteArray(44)) // reserve WAV header
            }
        } else {
            val tmp = File(context.cacheDir, "cinepro_audio_${System.currentTimeMillis()}.m4a")
            aacTempFile = tmp
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, config.sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, config.bitrateKbps * 1000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            aacCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            aacMuxer = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            aacTrackIndex = -1
        }
        isRecordingOnly = true
        if (audioRecord == null) {
            startMonitoring(scope, config)
        } else {
            _meterState.value = _meterState.value.copy(isRecordingAudioOnly = true)
        }
    }

    fun stopAudioOnlyRecording(config: AudioConfig): Uri? {
        if (!isRecordingOnly) return null
        isRecordingOnly = false
        _meterState.value = _meterState.value.copy(isRecordingAudioOnly = false)

        val channels = if (config.stereoEnabled) 2 else 1
        if (config.format == AudioFormatType.PCM_WAV) {
            val tmp = wavTempFile ?: return null
            wavOutStream?.flush()
            wavOutStream?.close()
            wavOutStream = null
            writeWavHeader(tmp, config.sampleRate, channels, wavBytesWritten)
            val saved = saveAudioToMediaStore(tmp, "audio/wav", "wav")
            tmp.delete()
            wavTempFile = null
            return saved
        } else {
            val tmp = aacTempFile
            try {
                aacCodec?.let { drainAacEncoder(it, endOfStream = true) }
                aacCodec?.stop()
                aacCodec?.release()
                if (aacTrackIndex >= 0) {
                    aacMuxer?.stop()
                }
                aacMuxer?.release()
            } catch (_: Exception) {
            } finally {
                aacCodec = null
                aacMuxer = null
                aacTrackIndex = -1
                aacTempFile = null
            }
            if (tmp != null && tmp.exists()) {
                val saved = saveAudioToMediaStore(tmp, "audio/mp4", "m4a")
                tmp.delete()
                return saved
            }
            return null
        }
    }

    private fun writeAudioSamples(bytes: ByteArray, length: Int, config: AudioConfig) {
        if (config.format == AudioFormatType.PCM_WAV) {
            wavOutStream?.write(bytes, 0, length)
            wavBytesWritten += length
        } else {
            val codec = aacCodec ?: return
            val inIdx = codec.dequeueInputBuffer(5000)
            if (inIdx >= 0) {
                val buf = codec.getInputBuffer(inIdx) ?: return
                buf.clear()
                val toWrite = minOf(length, buf.remaining())
                buf.put(bytes, 0, toWrite)
                codec.queueInputBuffer(inIdx, 0, toWrite, System.nanoTime() / 1000L, 0)
            }
            drainAacEncoder(codec, endOfStream = false)
        }
    }

    private fun drainAacEncoder(codec: MediaCodec, endOfStream: Boolean) {
        if (endOfStream) {
            val inIdx = codec.dequeueInputBuffer(5000)
            if (inIdx >= 0) {
                codec.queueInputBuffer(inIdx, 0, 0, System.nanoTime() / 1000L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
        }
        val info = MediaCodec.BufferInfo()
        while (true) {
            val outIdx = codec.dequeueOutputBuffer(info, 2000)
            if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (aacTrackIndex < 0) {
                    aacTrackIndex = aacMuxer?.addTrack(codec.outputFormat) ?: -1
                    if (aacTrackIndex >= 0) aacMuxer?.start()
                }
            } else if (outIdx >= 0) {
                val outBuf = codec.getOutputBuffer(outIdx)
                if (outBuf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && aacTrackIndex >= 0) {
                    outBuf.position(info.offset)
                    outBuf.limit(info.offset + info.size)
                    aacMuxer?.writeSampleData(aacTrackIndex, outBuf, info)
                }
                codec.releaseOutputBuffer(outIdx, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
            } else {
                break
            }
        }
    }

    private fun writeWavHeader(file: File, sampleRate: Int, channels: Int, pcmDataLength: Long) {
        val totalDataLen = pcmDataLength + 36
        val byteRate = sampleRate * channels * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(totalDataLen.toInt())
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16) // PCM chunk size
            putShort(1) // PCM format
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort((channels * 2).toShort())
            putShort(16)
            put("data".toByteArray())
            putInt(pcmDataLength.toInt())
        }.array()

        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.write(header)
        }
    }

    private fun saveAudioToMediaStore(file: File, mimeType: String, ext: String): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "CinePro_Audio_${System.currentTimeMillis()}.$ext")
            put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/CinePro")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        context.contentResolver.openOutputStream(uri)?.use { out ->
            file.inputStream().use { it.copyTo(out) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Audio.Media.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
        }
        return uri
    }

    fun stopMonitoring() {
        monitorJob?.cancel()
        monitorJob = null
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        audioRecord?.release()
        audioRecord = null
        noiseSuppressor?.release()
        noiseSuppressor = null
        try {
            audioTrack?.stop()
        } catch (_: Exception) {
        }
        audioTrack?.release()
        audioTrack = null
        _meterState.value = _meterState.value.copy(isMonitoring = false, leftDb = -60f, rightDb = -60f, peakDb = -60f)
    }

    fun playCalibrationTone1Khz(durationMs: Int = 1400) {
        Thread {
            runCatching {
                val sr = 48000
                val samples = (sr * durationMs) / 1000
                val pcm = ShortArray(samples)
                val amp = (32767.0 * 0.251) // -12 dBFS calibration reference level
                for (i in 0 until samples) {
                    val angle = 2.0 * Math.PI * 1000.0 * i / sr
                    pcm[i] = (Math.sin(angle) * amp).toInt().toShort()
                }
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sr)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep(durationMs.toLong() + 80L)
                track.stop()
                track.release()
            }
        }.start()
    }

    companion object {
        /**
         * Broadcast soft-knee peak limiter above -3 dBFS (0.707 full-scale) to prevent harsh digital clipping.
         */
        fun applySoftLimiter(sample: Float): Float {
            val maxAmp = 32767f
            val knee = maxAmp * 0.707f
            val absVal = kotlin.math.abs(sample)
            if (absVal <= knee) return sample
            val excess = (absVal - knee) / (maxAmp - knee)
            val compressed = knee + (maxAmp - knee) * kotlin.math.tanh(excess.toDouble()).toFloat()
            return if (sample >= 0f) compressed else -compressed
        }
    }
}
