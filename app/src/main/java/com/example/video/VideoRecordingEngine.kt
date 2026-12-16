package com.example.video

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import com.example.cameracore.VideoConfig
import com.example.cameracore.VideoResolution
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class VideoRecordingCallbacks(
    val onStarted: (displayName: String) -> Unit,
    val onProgress: (durationMs: Long, bytesWritten: Long, audioAmplitude: Double) -> Unit,
    val onFinalized: (uri: Uri?, errorMessage: String?, shouldAutoSplitNext: Boolean) -> Unit
)

class VideoRecordingEngine(private val context: Context) {

    private var activeRecording: Recording? = null

    fun buildRecorder(config: VideoConfig, useCodecCapabilitiesFallback: Boolean = false): Recorder {
        val quality = when (config.resolution) {
            VideoResolution.SD_480P -> Quality.SD
            VideoResolution.HD_720P -> Quality.HD
            VideoResolution.FHD_1080P -> Quality.FHD
            VideoResolution.QHD_1440P -> Quality.FHD
            VideoResolution.UHD_4K, VideoResolution.UHD_8K -> Quality.UHD
        }
        val selector = QualitySelector.from(
            quality,
            FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)
        )
        val capSource = if (useCodecCapabilitiesFallback) {
            Recorder.VIDEO_CAPABILITIES_SOURCE_CODEC_CAPABILITIES
        } else {
            Recorder.VIDEO_CAPABILITIES_SOURCE_CAMCORDER_PROFILE
        }
        return Recorder.Builder()
            .setVideoCapabilitiesSource(capSource)
            .setQualitySelector(selector)
            .setTargetVideoEncodingBitRate(config.bitrateMbps.coerceIn(4, 200) * 1_000_000)
            .build()
    }

    @SuppressLint("MissingPermission")
    fun startRecording(
        videoCapture: VideoCapture<Recorder>,
        config: VideoConfig,
        audioEnabled: Boolean,
        segmentIndex: Int = 1,
        callbacks: VideoRecordingCallbacks
    ): Boolean {
        if (activeRecording != null) return false

        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val suffix = if (segmentIndex > 1) "_PART$segmentIndex" else ""
        val displayName = "CinePro_${config.resolution.label}_${config.targetFps}fps_${ts}$suffix.mp4"

        val contentValues = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/CinePro")
            }
        }

        val optionsBuilder = MediaStoreOutputOptions.Builder(
            context.contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ).setContentValues(contentValues)

        if (config.autoSplitMb > 0) {
            optionsBuilder.setFileSizeLimit(config.autoSplitMb.toLong() * 1024L * 1024L)
        }

        var pending = videoCapture.output.prepareRecording(context, optionsBuilder.build())
        val hasAudioPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (audioEnabled && hasAudioPerm) {
            pending = pending.withAudioEnabled()
        }

        if (config.backgroundRecording) {
            RecordingForegroundService.start(context, "Recording ${config.resolution.label} @ ${config.targetFps}fps")
        }

        activeRecording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> {
                    callbacks.onStarted(displayName)
                }
                is VideoRecordEvent.Status -> {
                    val stats = event.recordingStats
                    callbacks.onProgress(
                        stats.recordedDurationNanos / 1_000_000L,
                        stats.numBytesRecorded,
                        stats.audioStats.audioAmplitude
                    )
                }
                is VideoRecordEvent.Finalize -> {
                    activeRecording = null
                    if (config.backgroundRecording) {
                        RecordingForegroundService.stop(context)
                    }
                    val splitReached = event.error == VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED
                    val errMsg = if (event.hasError() && !splitReached) {
                        "Recording error (${event.error}): ${event.cause?.message ?: "Interrupted"}"
                    } else null
                    callbacks.onFinalized(
                        event.outputResults.outputUri,
                        errMsg,
                        splitReached
                    )
                }
            }
        }
        return true
    }

    fun stopRecording() {
        activeRecording?.stop()
        activeRecording = null
    }

    fun isRecording(): Boolean = activeRecording != null
}
