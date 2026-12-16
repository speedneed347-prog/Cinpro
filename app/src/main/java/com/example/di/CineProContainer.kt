package com.example.di

import android.content.Context
import com.example.ai.OnDeviceAiAnalyzer
import com.example.audio.AudioEngine
import com.example.camerax.CameraSessionController
import com.example.cloud.CloudSyncManager
import com.example.data.CineProDatabase
import com.example.data.SettingsRepository
import com.example.gallery.MediaGalleryRepository
import com.example.hardware.CameraCapabilityManager
import com.example.hardware.DeviceTelemetryMonitor
import com.example.hardware.HardwareCapabilityRegistry
import com.example.photo.PhotoCaptureEngine
import com.example.remote.RemoteCameraEngine
import com.example.security.KeystoreSecretManager
import com.example.streaming.RtmpStreamingEngine
import com.example.tracking.SmartObjectTrackerEngine
import com.example.video.ProxyVideoEngine
import com.example.video.TimeLapseMuxerEngine
import com.example.video.VideoRecordingEngine

class CineProContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: CineProDatabase by lazy { CineProDatabase.getInstance(appContext) }
    val settingsRepository: SettingsRepository by lazy { SettingsRepository(appContext) }
    val secretManager: KeystoreSecretManager by lazy { KeystoreSecretManager(appContext) }
    val capabilityManager: CameraCapabilityManager by lazy { CameraCapabilityManager(appContext) }
    val capabilityRegistry: HardwareCapabilityRegistry by lazy {
        HardwareCapabilityRegistry(capabilityManager, database.productionDao())
    }
    val telemetryMonitor: DeviceTelemetryMonitor by lazy { DeviceTelemetryMonitor(appContext) }
    val audioEngine: AudioEngine by lazy { AudioEngine(appContext) }
    val photoEngine: PhotoCaptureEngine by lazy { PhotoCaptureEngine(appContext) }
    val videoEngine: VideoRecordingEngine by lazy { VideoRecordingEngine(appContext) }
    val proxyEngine: ProxyVideoEngine by lazy { ProxyVideoEngine(appContext) }
    val timeLapseEngine: TimeLapseMuxerEngine by lazy { TimeLapseMuxerEngine(appContext) }
    val aiAnalyzer: OnDeviceAiAnalyzer by lazy { OnDeviceAiAnalyzer() }
    val smartTrackerEngine: SmartObjectTrackerEngine by lazy { SmartObjectTrackerEngine() }
    val rtmpEngine: RtmpStreamingEngine by lazy { RtmpStreamingEngine(secretManager) }
    val remoteEngine: RemoteCameraEngine by lazy { RemoteCameraEngine(appContext, database.productionDao()) }
    val cloudSyncManager: CloudSyncManager by lazy {
        CloudSyncManager(appContext, database.productionDao(), secretManager)
    }
    val cameraSessionController: CameraSessionController by lazy {
        CameraSessionController(appContext, videoEngine)
    }
    val galleryRepository: MediaGalleryRepository by lazy {
        MediaGalleryRepository(appContext, database.metadataDao())
    }
}
