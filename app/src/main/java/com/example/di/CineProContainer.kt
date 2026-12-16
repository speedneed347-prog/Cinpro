package com.example.di

import android.content.Context
import com.example.audio.AudioEngine
import com.example.camerax.CameraSessionController
import com.example.data.CineProDatabase
import com.example.data.SettingsRepository
import com.example.gallery.MediaGalleryRepository
import com.example.hardware.CameraCapabilityManager
import com.example.hardware.DeviceTelemetryMonitor
import com.example.photo.PhotoCaptureEngine
import com.example.video.TimeLapseMuxerEngine
import com.example.video.VideoRecordingEngine

class CineProContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: CineProDatabase by lazy { CineProDatabase.getInstance(appContext) }
    val settingsRepository: SettingsRepository by lazy { SettingsRepository(appContext) }
    val capabilityManager: CameraCapabilityManager by lazy { CameraCapabilityManager(appContext) }
    val telemetryMonitor: DeviceTelemetryMonitor by lazy { DeviceTelemetryMonitor(appContext) }
    val audioEngine: AudioEngine by lazy { AudioEngine(appContext) }
    val photoEngine: PhotoCaptureEngine by lazy { PhotoCaptureEngine(appContext) }
    val videoEngine: VideoRecordingEngine by lazy { VideoRecordingEngine(appContext) }
    val timeLapseEngine: TimeLapseMuxerEngine by lazy { TimeLapseMuxerEngine(appContext) }
    val cameraSessionController: CameraSessionController by lazy {
        CameraSessionController(appContext, videoEngine)
    }
    val galleryRepository: MediaGalleryRepository by lazy {
        MediaGalleryRepository(appContext, database.metadataDao())
    }
}
