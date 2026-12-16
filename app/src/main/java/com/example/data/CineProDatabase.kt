package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "camera_presets")
data class CameraPresetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val category: String = "Cinema",
    val isBuiltIn: Boolean = false,
    val shootingMode: String,
    val videoResolution: String,
    val targetFps: Int,
    val codec: String,
    val bitrateMbps: Int,
    val iso: Int? = null,
    val shutterSpeedNs: Long? = null,
    val whiteBalanceMode: String,
    val kelvinTemp: Int,
    val focusMode: String,
    val stabilizationMode: String,
    val lutId: String,
    val lutEnabled: Boolean,
    val lutIntensity: Float,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "custom_luts")
data class CustomLutEntity(
    @PrimaryKey val id: String,
    val name: String,
    val localFilePath: String,
    val lutSize: Int,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "recording_recovery")
data class RecordingRecoveryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val displayName: String,
    val mediaUri: String,
    val resolutionLabel: String,
    val fps: Int,
    val startedAtMs: Long,
    val isCompleted: Boolean = false
)

@Entity(tableName = "capture_metadata")
data class CaptureMetadataEntity(
    @PrimaryKey val mediaUri: String,
    val resolution: String? = null,
    val frameRate: String? = null,
    val shutterSpeed: String? = null,
    val iso: String? = null,
    val aperture: String? = null,
    val focalLength: String? = null,
    val lensInfo: String? = null,
    val whiteBalance: String? = null,
    val exposureComp: String? = null,
    val codec: String? = null,
    val bitrate: String? = null,
    val colorSpace: String? = null,
    val audioFormat: String? = null,
    val timecode: String? = null,
    val proxyUri: String? = null,
    val durationMs: Long? = null,
    val fileSizeBytes: Long? = null,
    val isFavorite: Boolean = false,
    val capturedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val notes: String = "",
    val defaultFps: Int = 24,
    val defaultLutId: String = "teal_orange",
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "recording_sessions")
data class RecordingSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectId: Long = 1L,
    val clipName: String,
    val startTimecode: String,
    val endTimecode: String? = null,
    val primaryUri: String,
    val proxyUri: String? = null,
    val droppedFrames: Int = 0,
    val startedAtMs: Long = System.currentTimeMillis(),
    val durationMs: Long = 0L
)

@Entity(tableName = "media_assets")
data class MediaAssetEntity(
    @PrimaryKey val mediaUri: String,
    val projectId: Long = 1L,
    val assetType: String,
    val displayName: String,
    val sizeBytes: Long = 0L,
    val isProxy: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "remote_devices")
data class RemoteDeviceEntity(
    @PrimaryKey val deviceId: String,
    val name: String,
    val hostAddress: String,
    val port: Int,
    val pairingCode: String,
    val lastClockOffsetMs: Long = 0L,
    val lastSyncAccuracyMs: Long = 0L,
    val lastSeenMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "stream_profiles")
data class StreamProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val platform: String,
    val rtmpUrl: String,
    val width: Int = 1280,
    val height: Int = 720,
    val fps: Int = 30,
    val bitrateKbps: Int = 3500,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "user_preferences")
data class UserPreferenceEntity(
    @PrimaryKey val prefKey: String,
    val prefValue: String,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "capability_snapshots")
data class CapabilitySnapshotEntity(
    @PrimaryKey val cameraId: String,
    val hardwareLevel: String,
    val tierNumber: Int,
    val supportsManualSensor: Boolean,
    val supportsRaw: Boolean,
    val supports10Bit: Boolean,
    val snapshotJson: String,
    val capturedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "upload_tasks")
data class UploadTaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val mediaUri: String,
    val targetEndpoint: String,
    val uploadProxyOnly: Boolean = true,
    val wifiOnly: Boolean = true,
    val status: String = "QUEUED",
    val progressPct: Int = 0,
    val retryCount: Int = 0,
    val lastError: String? = null,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Dao
interface CameraPresetDao {
    @Query("SELECT * FROM camera_presets ORDER BY isBuiltIn DESC, createdAtMs DESC")
    fun observeAll(): Flow<List<CameraPresetEntity>>

    @Query("SELECT COUNT(*) FROM camera_presets")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(preset: CameraPresetEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(presets: List<CameraPresetEntity>)

    @Query("UPDATE camera_presets SET name = :newName WHERE id = :id")
    suspend fun rename(id: Long, newName: String)

    @Query("DELETE FROM camera_presets WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface CustomLutDao {
    @Query("SELECT * FROM custom_luts ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<CustomLutEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(lut: CustomLutEntity)

    @Query("DELETE FROM custom_luts WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface RecordingRecoveryDao {
    @Query("SELECT * FROM recording_recovery WHERE isCompleted = 0 ORDER BY startedAtMs DESC")
    fun observeIncomplete(): Flow<List<RecordingRecoveryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(session: RecordingRecoveryEntity): Long

    @Query("UPDATE recording_recovery SET isCompleted = 1 WHERE id = :id")
    suspend fun markCompleted(id: Long)

    @Query("DELETE FROM recording_recovery WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface CaptureMetadataDao {
    @Query("SELECT * FROM capture_metadata WHERE mediaUri = :uri LIMIT 1")
    suspend fun getByUri(uri: String): CaptureMetadataEntity?

    @Query("SELECT mediaUri FROM capture_metadata WHERE isFavorite = 1")
    fun observeFavoriteUris(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(meta: CaptureMetadataEntity)

    @Query("UPDATE capture_metadata SET isFavorite = :favorite WHERE mediaUri = :uri")
    suspend fun setFavorite(uri: String, favorite: Boolean)

    @Query("DELETE FROM capture_metadata WHERE mediaUri = :uri")
    suspend fun deleteByUri(uri: String)
}

@Dao
interface ProductionEntitiesDao {
    @Query("SELECT * FROM projects ORDER BY createdAtMs DESC")
    fun observeProjects(): Flow<List<ProjectEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProject(project: ProjectEntity): Long

    @Query("SELECT * FROM recording_sessions ORDER BY startedAtMs DESC")
    fun observeSessions(): Flow<List<RecordingSessionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: RecordingSessionEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMediaAsset(asset: MediaAssetEntity)

    @Query("SELECT * FROM remote_devices ORDER BY lastSeenMs DESC")
    fun observeRemoteDevices(): Flow<List<RemoteDeviceEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRemoteDevice(device: RemoteDeviceEntity)

    @Query("DELETE FROM remote_devices WHERE deviceId = :id")
    suspend fun deleteRemoteDevice(id: String)

    @Query("SELECT * FROM stream_profiles ORDER BY createdAtMs DESC")
    fun observeStreamProfiles(): Flow<List<StreamProfileEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStreamProfile(profile: StreamProfileEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCapabilitySnapshot(snapshot: CapabilitySnapshotEntity)

    @Query("SELECT * FROM capability_snapshots")
    suspend fun getCapabilitySnapshots(): List<CapabilitySnapshotEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertUserPreference(pref: UserPreferenceEntity)

    @Query("SELECT * FROM upload_tasks ORDER BY createdAtMs DESC")
    fun observeUploadTasks(): Flow<List<UploadTaskEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertUploadTask(task: UploadTaskEntity): Long

    @Query("DELETE FROM upload_tasks WHERE id = :id")
    suspend fun deleteUploadTask(id: Long)
}

@Database(
    entities = [
        CameraPresetEntity::class,
        CustomLutEntity::class,
        RecordingRecoveryEntity::class,
        CaptureMetadataEntity::class,
        ProjectEntity::class,
        RecordingSessionEntity::class,
        MediaAssetEntity::class,
        RemoteDeviceEntity::class,
        StreamProfileEntity::class,
        UserPreferenceEntity::class,
        CapabilitySnapshotEntity::class,
        UploadTaskEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class CineProDatabase : RoomDatabase() {
    abstract fun presetDao(): CameraPresetDao
    abstract fun customLutDao(): CustomLutDao
    abstract fun recoveryDao(): RecordingRecoveryDao
    abstract fun metadataDao(): CaptureMetadataDao
    abstract fun productionDao(): ProductionEntitiesDao

    companion object {
        @Volatile
        private var INSTANCE: CineProDatabase? = null

        fun getInstance(context: Context): CineProDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    CineProDatabase::class.java,
                    "cinepro_local.db"
                ).fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

object DefaultPresetsSeed {
    val builtInPresets = listOf(
        CameraPresetEntity(
            name = "Cinematic 24 FPS",
            category = "Cinema",
            isBuiltIn = true,
            shootingMode = "CINEMA_VIDEO",
            videoResolution = "UHD_4K",
            targetFps = 24,
            codec = "H265",
            bitrateMbps = 80,
            shutterSpeedNs = 20_833_333L,
            whiteBalanceMode = "DAYLIGHT",
            kelvinTemp = 5500,
            focusMode = "CONTINUOUS_AF",
            stabilizationMode = "HYBRID",
            lutId = "teal_orange",
            lutEnabled = true,
            lutIntensity = 0.8f
        ),
        CameraPresetEntity(
            name = "Cinematic 25 FPS",
            category = "Cinema",
            isBuiltIn = true,
            shootingMode = "CINEMA_VIDEO",
            videoResolution = "UHD_4K",
            targetFps = 25,
            codec = "H265",
            bitrateMbps = 80,
            shutterSpeedNs = 20_000_000L,
            whiteBalanceMode = "DAYLIGHT",
            kelvinTemp = 5500,
            focusMode = "CONTINUOUS_AF",
            stabilizationMode = "HYBRID",
            lutId = "kodak_film",
            lutEnabled = true,
            lutIntensity = 0.75f
        ),
        CameraPresetEntity(
            name = "Cinematic 30 FPS",
            category = "Cinema",
            isBuiltIn = true,
            shootingMode = "PRO_VIDEO",
            videoResolution = "FHD_1080P",
            targetFps = 30,
            codec = "H264",
            bitrateMbps = 50,
            shutterSpeedNs = 16_666_667L,
            whiteBalanceMode = "AUTO",
            kelvinTemp = 5600,
            focusMode = "CONTINUOUS_AF",
            stabilizationMode = "EIS",
            lutId = "filmic_warm",
            lutEnabled = false,
            lutIntensity = 0.7f
        ),
        CameraPresetEntity(
            name = "Documentary",
            category = "Run & Gun",
            isBuiltIn = true,
            shootingMode = "PRO_VIDEO",
            videoResolution = "FHD_1080P",
            targetFps = 24,
            codec = "H264",
            bitrateMbps = 65,
            whiteBalanceMode = "AUTO",
            kelvinTemp = 5600,
            focusMode = "CONTINUOUS_AF",
            stabilizationMode = "HYBRID",
            lutId = "desat_cinema",
            lutEnabled = false,
            lutIntensity = 0.65f
        ),
        CameraPresetEntity(
            name = "Portrait",
            category = "People",
            isBuiltIn = true,
            shootingMode = "PORTRAIT",
            videoResolution = "FHD_1080P",
            targetFps = 24,
            codec = "H264",
            bitrateMbps = 45,
            whiteBalanceMode = "AUTO",
            kelvinTemp = 5400,
            focusMode = "CONTINUOUS_AF",
            stabilizationMode = "OIS",
            lutId = "natural_skin",
            lutEnabled = true,
            lutIntensity = 0.85f
        ),
        CameraPresetEntity(
            name = "Night",
            category = "Low Light",
            isBuiltIn = true,
            shootingMode = "NIGHT",
            videoResolution = "FHD_1080P",
            targetFps = 24,
            codec = "H265",
            bitrateMbps = 60,
            iso = 800,
            shutterSpeedNs = 41_666_667L,
            whiteBalanceMode = "TUNGSTEN",
            kelvinTemp = 3400,
            focusMode = "SINGLE_AF",
            stabilizationMode = "OIS",
            lutId = "filmic_cool",
            lutEnabled = true,
            lutIntensity = 0.7f
        ),
        CameraPresetEntity(
            name = "Outdoor",
            category = "Daylight",
            isBuiltIn = true,
            shootingMode = "PRO_PHOTO",
            videoResolution = "UHD_4K",
            targetFps = 30,
            codec = "H264",
            bitrateMbps = 50,
            iso = 100,
            shutterSpeedNs = 2_000_000L,
            whiteBalanceMode = "DAYLIGHT",
            kelvinTemp = 5500,
            focusMode = "SINGLE_AF",
            stabilizationMode = "OIS",
            lutId = "kodak_film",
            lutEnabled = false,
            lutIntensity = 0.6f
        ),
        CameraPresetEntity(
            name = "Indoor",
            category = "Studio",
            isBuiltIn = true,
            shootingMode = "PRO_PHOTO",
            videoResolution = "FHD_1080P",
            targetFps = 30,
            codec = "H264",
            bitrateMbps = 40,
            iso = 400,
            shutterSpeedNs = 16_666_667L,
            whiteBalanceMode = "TUNGSTEN",
            kelvinTemp = 3200,
            focusMode = "SINGLE_AF",
            stabilizationMode = "OIS",
            lutId = "soft_film",
            lutEnabled = false,
            lutIntensity = 0.5f
        ),
        CameraPresetEntity(
            name = "Slow Motion",
            category = "High Speed",
            isBuiltIn = true,
            shootingMode = "SLOW_MOTION",
            videoResolution = "FHD_1080P",
            targetFps = 120,
            codec = "H264",
            bitrateMbps = 90,
            shutterSpeedNs = 4_000_000L,
            whiteBalanceMode = "AUTO",
            kelvinTemp = 5600,
            focusMode = "CONTINUOUS_AF",
            stabilizationMode = "EIS",
            lutId = "high_contrast",
            lutEnabled = false,
            lutIntensity = 0.6f
        ),
        CameraPresetEntity(
            name = "Professional Photography",
            category = "Stills",
            isBuiltIn = true,
            shootingMode = "PRO_PHOTO",
            videoResolution = "FHD_1080P",
            targetFps = 30,
            codec = "H264",
            bitrateMbps = 50,
            iso = 100,
            shutterSpeedNs = 8_333_333L,
            whiteBalanceMode = "DAYLIGHT",
            kelvinTemp = 5500,
            focusMode = "MANUAL",
            stabilizationMode = "OIS",
            lutId = "natural_skin",
            lutEnabled = false,
            lutIntensity = 0.5f
        ),
        CameraPresetEntity(
            name = "YouTube Recording",
            category = "Creator",
            isBuiltIn = true,
            shootingMode = "PRO_VIDEO",
            videoResolution = "UHD_4K",
            targetFps = 30,
            codec = "H264",
            bitrateMbps = 55,
            shutterSpeedNs = 16_666_667L,
            whiteBalanceMode = "AUTO",
            kelvinTemp = 5600,
            focusMode = "CONTINUOUS_AF",
            stabilizationMode = "EIS",
            lutId = "filmic_warm",
            lutEnabled = true,
            lutIntensity = 0.65f
        ),
        CameraPresetEntity(
            name = "Vertical Social Video",
            category = "Social",
            isBuiltIn = true,
            shootingMode = "PRO_VIDEO",
            videoResolution = "FHD_1080P",
            targetFps = 60,
            codec = "H264",
            bitrateMbps = 45,
            shutterSpeedNs = 8_333_333L,
            whiteBalanceMode = "AUTO",
            kelvinTemp = 5600,
            focusMode = "CONTINUOUS_AF",
            stabilizationMode = "EIS",
            lutId = "teal_orange",
            lutEnabled = true,
            lutIntensity = 0.7f
        )
    )
}
