package com.example.tracking

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.camera.core.ImageProxy
import com.example.cameracore.*
import com.example.hardware.MotionSensorSnapshot
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class VisionCandidate(
    val id: Int?,
    val category: String, // "FACE", "PERSON", "OBJECT"
    val label: String,
    val box: NormalizedBox,
    val eyePoints: List<NormalizedPoint> = emptyList(),
    val confidence: Float = 0.8f
)

class SmartObjectTrackerEngine {

    private val _state = MutableStateFlow(TrackedSubjectState())
    val state: StateFlow<TrackedSubjectState> = _state.asStateFlow()

    @Volatile
    private var config: SmartTrackingConfig = SmartTrackingConfig()

    @Volatile
    private var motionSnapshot: MotionSensorSnapshot = MotionSensorSnapshot()

    @Volatile
    private var thermalOrMemConstrained: Boolean = false

    @Volatile
    private var latestCandidates: List<VisionCandidate> = emptyList()

    @Volatile
    private var pendingTapNormalized: NormalizedPoint? = null

    @Volatile
    private var lockedTemplatePatch: FloatArray? = null

    @Volatile
    private var lockedBoxSize: Pair<Float, Float> = 0.18f to 0.24f

    private var lockedCandidateId: Int? = null
    private var lockedCategory: String = ""
    private var lockedLabel: String = ""
    private var lastRawBox: NormalizedBox? = null
    private var estCenterX = 0.5f
    private var estCenterY = 0.5f
    private var velX = 0f
    private var velY = 0f
    private var occludedFrames = 0
    private var lastFrameWallMs = 0L
    private var lastVisionDispatchMs = 0L
    private var lastAiLatencyMs = 0L
    private var currentAiScale = 1.0f

    private var currentFraming = VirtualFramingTransform()

    private val visionExecutor = Executors.newSingleThreadExecutor()
    private val visionBusy = AtomicBoolean(false)

    private val objectDetector by lazy {
        val opts = ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableMultipleObjects()
            .enableClassification()
            .build()
        ObjectDetection.getClient(opts)
    }

    private val faceDetector by lazy {
        val opts = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .enableTracking()
            .build()
        FaceDetection.getClient(opts)
    }

    fun updateConfig(newConfig: SmartTrackingConfig) {
        config = newConfig
        if (!newConfig.enabled) {
            resetTrackingInternal()
        } else {
            // Update framing margin even before user taps a subject if stabilization is Medium/High
            val nextFraming = computePredictiveFraming(
                targetCenter = if (lastRawBox != null) NormalizedPoint(estCenterX, estCenterY) else null,
                velocity = velX to velY,
                currentFraming = currentFraming,
                config = newConfig,
                motion = motionSnapshot
            )
            currentFraming = nextFraming
            _state.value = _state.value.copy(
                framing = nextFraming,
                displayBox = lastRawBox?.let { mapRawBoxToDisplay(it, nextFraming) }
            )
        }
    }

    fun updateMotion(motion: MotionSensorSnapshot) {
        motionSnapshot = motion
    }

    fun updateDevicePressure(constrained: Boolean) {
        thermalOrMemConstrained = constrained
    }

    fun getCurrentFraming(): VirtualFramingTransform = currentFraming

    /**
     * Converts a normalized screen tap [0..1, 0..1] back into sensor frame space,
     * finds the best matching AI detection or initializes a manual visual template box.
     */
    fun lockSubjectAtScreenPoint(screenNormX: Float, screenNormY: Float) {
        val rawTap = unprojectScreenToRaw(
            screenX = screenNormX.coerceIn(0f, 1f),
            screenY = screenNormY.coerceIn(0f, 1f),
            framing = currentFraming
        )
        pendingTapNormalized = rawTap
        occludedFrames = 0
        velX = 0f
        velY = 0f

        val match = selectBestCandidateForPoint(rawTap, latestCandidates, config.mode)
        if (match != null) {
            lockedCandidateId = match.id
            lockedCategory = match.category
            lockedLabel = match.label
            lastRawBox = match.box
            lockedBoxSize = match.box.width.coerceIn(0.08f, 0.7f) to match.box.height.coerceIn(0.08f, 0.7f)
            estCenterX = match.box.centerX
            estCenterY = match.box.centerY
            pendingTapNormalized = null
            publishState(TrackingStatus.LOCKED, match.eyePoints, match.confidence)
        } else {
            // Will extract template patch from the very next YUV frame at rawTap
            val hw = 0.10f
            val hh = 0.13f
            val fallbackBox = NormalizedBox(
                left = (rawTap.x - hw).coerceIn(0f, 0.85f),
                top = (rawTap.y - hh).coerceIn(0f, 0.85f),
                right = (rawTap.x + hw).coerceIn(0.15f, 1f),
                bottom = (rawTap.y + hh).coerceIn(0.15f, 1f)
            )
            lockedCandidateId = null
            lockedCategory = "OBJECT"
            lockedLabel = if (config.mode == TrackingMode.MANUAL) "Manual Target" else "Tracked Object"
            lastRawBox = fallbackBox
            lockedBoxSize = fallbackBox.width to fallbackBox.height
            estCenterX = fallbackBox.centerX
            estCenterY = fallbackBox.centerY
            publishState(TrackingStatus.LOCKED, emptyList(), 0.75f)
        }
    }

    fun resetFraming() {
        currentFraming = VirtualFramingTransform(
            cropScale = if (config.enabled) config.stabilizationLevel.cropMarginZoom else 1.0f,
            panX = 0f,
            panY = 0f,
            rollCorrectionRad = 0f,
            active = config.enabled
        )
        _state.value = _state.value.copy(
            framing = currentFraming,
            displayBox = lastRawBox?.let { mapRawBoxToDisplay(it, currentFraming) }
        )
    }

    fun unlockSubject() {
        resetTrackingInternal()
    }

    private fun resetTrackingInternal() {
        lockedCandidateId = null
        lockedCategory = ""
        lockedLabel = ""
        lockedTemplatePatch = null
        pendingTapNormalized = null
        lastRawBox = null
        occludedFrames = 0
        velX = 0f
        velY = 0f
        currentFraming = VirtualFramingTransform()
        _state.value = TrackedSubjectState()
    }

    /**
     * Called on ImageAnalysis background thread. Never blocks camera capture thread.
     * Runs high-speed template tracking every frame and dispatches ML Kit asynchronously.
     */
    fun processAnalysisFrame(
        image: ImageProxy,
        camera2Faces: List<DetectedFaceBox>
    ) {
        val cfg = config
        if (!cfg.enabled) return

        val now = System.currentTimeMillis()
        val dtSec = if (lastFrameWallMs > 0L) ((now - lastFrameWallMs) / 1000f).coerceIn(0.01f, 0.2f) else 0.033f
        lastFrameWallMs = now

        val srcW = image.width.coerceAtLeast(1)
        val srcH = image.height.coerceAtLeast(1)
        val rot = image.imageInfo.rotationDegrees

        // 1. If user just tapped without ML Kit candidate box, extract 16x16 YUV luminance template immediately
        val pendingTap = pendingTapNormalized
        if (pendingTap != null) {
            val bw = lockedBoxSize.first
            val bh = lockedBoxSize.second
            val box = NormalizedBox(
                left = (pendingTap.x - bw * 0.5f).coerceIn(0f, 1f - bw),
                top = (pendingTap.y - bh * 0.5f).coerceIn(0f, 1f - bh),
                right = (pendingTap.x + bw * 0.5f).coerceIn(bw, 1f),
                bottom = (pendingTap.y + bh * 0.5f).coerceIn(bh, 1f)
            )
            lockedTemplatePatch = extractYuvLumaPatch16(image, box, rot)
            lastRawBox = box
            pendingTapNormalized = null
        }

        // 2. Determine adaptive AI scale factor based on thermal/memory/latency
        currentAiScale = when {
            thermalOrMemConstrained || lastAiLatencyMs > 95L -> 0.50f
            lastAiLatencyMs > 55L -> 0.75f
            else -> 1.0f
        }

        // 3. Dispatch ML Kit Object + Face detection non-blocking at controlled interval
        val minVisionIntervalMs = if (thermalOrMemConstrained) 150L else 85L
        if (now - lastVisionDispatchMs >= minVisionIntervalMs && visionBusy.compareAndSet(false, true)) {
            lastVisionDispatchMs = now
            val analysisBmp = yuvToScaledRgbBitmap(image, rot, currentAiScale)
            if (analysisBmp != null) {
                dispatchMlKitVision(analysisBmp, cfg.mode)
            } else {
                visionBusy.set(false)
            }
        }

        // 4. Fuse Camera2 faces + ML Kit candidates + YUV template matching for locked subject
        val combinedCandidates = mergeCamera2Faces(latestCandidates, camera2Faces)
        stepLockedSubjectTracker(image, rot, combinedCandidates, dtSec, cfg)
    }

    private fun dispatchMlKitVision(bitmap: Bitmap, mode: TrackingMode) {
        val startMs = System.currentTimeMillis()
        val input = InputImage.fromBitmap(bitmap, 0)
        val w = bitmap.width.coerceAtLeast(1).toFloat()
        val h = bitmap.height.coerceAtLeast(1).toFloat()

        val wantsFaceOrEye = mode == TrackingMode.FACE || mode == TrackingMode.EYE || mode == TrackingMode.CENTER_LOCK
        val wantsObject = mode != TrackingMode.MANUAL

        val results = mutableListOf<VisionCandidate>()

        val finishTask: () -> Unit = {
            lastAiLatencyMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
            latestCandidates = results.toList()
            bitmap.recycle()
            visionBusy.set(false)
        }

        if (wantsObject) {
            objectDetector.process(input)
                .addOnSuccessListener { objs ->
                    objs.forEach { obj ->
                        val b = obj.boundingBox
                        val topLbl = obj.labels.firstOrNull()?.text ?: "Object"
                        val isPerson = topLbl.contains("Person", ignoreCase = true) ||
                            topLbl.contains("Fashion", ignoreCase = true)
                        results.add(
                            VisionCandidate(
                                id = obj.trackingId,
                                category = if (isPerson) "PERSON" else "OBJECT",
                                label = topLbl,
                                box = rectToNormalizedBox(b, w, h),
                                confidence = obj.labels.firstOrNull()?.confidence ?: 0.78f
                            )
                        )
                    }
                    if (wantsFaceOrEye) {
                        faceDetector.process(input)
                            .addOnSuccessListener { faces ->
                                faces.forEach { f ->
                                    val eyes = listOfNotNull(
                                        f.getLandmark(FaceLandmark.LEFT_EYE)?.position,
                                        f.getLandmark(FaceLandmark.RIGHT_EYE)?.position
                                    ).map { pt ->
                                        NormalizedPoint((pt.x / w).coerceIn(0f, 1f), (pt.y / h).coerceIn(0f, 1f))
                                    }
                                    results.add(
                                        VisionCandidate(
                                            id = f.trackingId?.let { 10_000 + it },
                                            category = "FACE",
                                            label = if (eyes.isNotEmpty()) "Face + Eyes" else "Face",
                                            box = rectToNormalizedBox(f.boundingBox, w, h),
                                            eyePoints = eyes,
                                            confidence = 0.92f
                                        )
                                    )
                                }
                                finishTask()
                            }
                            .addOnFailureListener { finishTask() }
                    } else {
                        finishTask()
                    }
                }
                .addOnFailureListener { finishTask() }
        } else if (wantsFaceOrEye) {
            faceDetector.process(input)
                .addOnSuccessListener { faces ->
                    faces.forEach { f ->
                        val eyes = listOfNotNull(
                            f.getLandmark(FaceLandmark.LEFT_EYE)?.position,
                            f.getLandmark(FaceLandmark.RIGHT_EYE)?.position
                        ).map { pt ->
                            NormalizedPoint((pt.x / w).coerceIn(0f, 1f), (pt.y / h).coerceIn(0f, 1f))
                        }
                        results.add(
                            VisionCandidate(
                                id = f.trackingId?.let { 10_000 + it },
                                category = "FACE",
                                label = "Face",
                                box = rectToNormalizedBox(f.boundingBox, w, h),
                                eyePoints = eyes,
                                confidence = 0.92f
                            )
                        )
                    }
                    finishTask()
                }
                .addOnFailureListener { finishTask() }
        } else {
            finishTask()
        }
    }

    private fun stepLockedSubjectTracker(
        image: ImageProxy,
        rotDeg: Int,
        candidates: List<VisionCandidate>,
        dtSec: Float,
        cfg: SmartTrackingConfig
    ) {
        val currentBox = lastRawBox
        if (currentBox == null) {
            // Even when no subject locked yet, still apply stabilization if enabled
            val nextFraming = computePredictiveFraming(
                targetCenter = null,
                velocity = 0f to 0f,
                currentFraming = currentFraming,
                config = cfg,
                motion = motionSnapshot
            )
            currentFraming = nextFraming
            _state.value = _state.value.copy(
                status = TrackingStatus.IDLE,
                aiLatencyMs = lastAiLatencyMs,
                aiScaleFactor = currentAiScale,
                framing = nextFraming
            )
            return
        }

        // Priority 1: Exact ID match from ML Kit or Camera2
        var matched: VisionCandidate? = lockedCandidateId?.let { tid ->
            candidates.firstOrNull { it.id == tid }
        }

        // Priority 2: Spatial + category + reacquisition match if ID was reassigned after brief occlusion
        if (matched == null && cfg.mode != TrackingMode.MANUAL) {
            val predCenter = NormalizedPoint(
                (estCenterX + velX * 0.08f).coerceIn(0.05f, 0.95f),
                (estCenterY + velY * 0.08f).coerceIn(0.05f, 0.95f)
            )
            matched = candidates
                .filter { cand ->
                    when (cfg.mode) {
                        TrackingMode.FACE, TrackingMode.EYE -> cand.category == "FACE"
                        TrackingMode.PERSON -> cand.category == "PERSON" || cand.category == "FACE"
                        else -> true
                    }
                }
                .minByOrNull { cand ->
                    val dx = cand.box.centerX - predCenter.x
                    val dy = cand.box.centerY - predCenter.y
                    val dist = sqrt(dx * dx + dy * dy)
                    val iouPenalty = (1f - computeIoU(cand.box, currentBox)) * 0.15f
                    dist + iouPenalty
                }
                ?.takeIf { cand ->
                    val dx = cand.box.centerX - predCenter.x
                    val dy = cand.box.centerY - predCenter.y
                    sqrt(dx * dx + dy * dy) < if (occludedFrames > 0) 0.28f else 0.16f
                }
        }

        var nextBox: NormalizedBox? = null
        var eyes: List<NormalizedPoint> = emptyList()
        var conf = 0f

        if (matched != null) {
            lockedCandidateId = matched.id ?: lockedCandidateId
            lockedLabel = matched.label
            nextBox = matched.box
            eyes = matched.eyePoints
            conf = matched.confidence
            lockedTemplatePatch = extractYuvLumaPatch16(image, matched.box, rotDeg)
            occludedFrames = 0
        } else {
            // Priority 3: Fast high-frequency YUV Normalized Cross-Correlation template search around predicted center
            val tpl = lockedTemplatePatch
            if (tpl != null) {
                val (bestBox, ncc) = searchYuvTemplateLocal(
                    image = image,
                    rotDeg = rotDeg,
                    template = tpl,
                    predictedCenter = NormalizedPoint(
                        (estCenterX + velX * dtSec).coerceIn(0.08f, 0.92f),
                        (estCenterY + velY * dtSec).coerceIn(0.08f, 0.92f)
                    ),
                    boxW = lockedBoxSize.first,
                    boxH = lockedBoxSize.second
                )
                if (bestBox != null && ncc >= 0.56f) {
                    nextBox = bestBox
                    conf = ncc
                    occludedFrames = 0
                }
            }
        }

        val status: TrackingStatus
        if (nextBox != null) {
            val anchor = if (cfg.mode == TrackingMode.EYE && eyes.isNotEmpty()) {
                val avgX = eyes.map { it.x }.average().toFloat()
                val avgY = eyes.map { it.y }.average().toFloat()
                NormalizedPoint(avgX, avgY)
            } else {
                NormalizedPoint(nextBox.centerX, nextBox.centerY)
            }

            val rawVx = ((anchor.x - estCenterX) / dtSec).coerceIn(-2.0f, 2.0f)
            val rawVy = ((anchor.y - estCenterY) / dtSec).coerceIn(-2.0f, 2.0f)
            velX = velX * 0.65f + rawVx * 0.35f
            velY = velY * 0.65f + rawVy * 0.35f
            estCenterX = anchor.x
            estCenterY = anchor.y
            lastRawBox = nextBox
            lockedBoxSize = nextBox.width.coerceIn(0.08f, 0.7f) to nextBox.height.coerceIn(0.08f, 0.7f)
            status = if (cfg.mode == TrackingMode.MANUAL) TrackingStatus.MANUAL_HOLD else TrackingStatus.LOCKED
        } else {
            occludedFrames++
            if (occludedFrames <= 22) {
                // Constant-velocity damped prediction during temporary occlusion
                velX *= 0.85f
                velY *= 0.85f
                estCenterX = (estCenterX + velX * dtSec).coerceIn(0.08f, 0.92f)
                estCenterY = (estCenterY + velY * dtSec).coerceIn(0.08f, 0.92f)
                val bw = lockedBoxSize.first
                val bh = lockedBoxSize.second
                lastRawBox = NormalizedBox(
                    (estCenterX - bw * 0.5f).coerceIn(0f, 1f - bw),
                    (estCenterY - bh * 0.5f).coerceIn(0f, 1f - bh),
                    (estCenterX + bw * 0.5f).coerceIn(bw, 1f),
                    (estCenterY + bh * 0.5f).coerceIn(bh, 1f)
                )
                status = TrackingStatus.OCCLUDED
            } else {
                velX = 0f
                velY = 0f
                status = TrackingStatus.LOST
            }
        }

        publishState(status, eyes, conf)
    }

    private fun publishState(status: TrackingStatus, eyes: List<NormalizedPoint>, confidence: Float) {
        val cfg = config
        val target = if (status == TrackingStatus.LOCKED || status == TrackingStatus.MANUAL_HOLD || status == TrackingStatus.OCCLUDED) {
            NormalizedPoint(estCenterX, estCenterY)
        } else null

        val nextFraming = computePredictiveFraming(
            targetCenter = target,
            velocity = velX to velY,
            currentFraming = currentFraming,
            config = cfg,
            motion = motionSnapshot
        )
        currentFraming = nextFraming

        val rawB = lastRawBox
        val dispB = rawB?.let { mapRawBoxToDisplay(it, nextFraming) }
        val dispEyes = eyes.map { mapRawPointToDisplay(it, nextFraming) }

        _state.value = TrackedSubjectState(
            status = status,
            trackingId = lockedCandidateId,
            label = lockedLabel.ifBlank { cfg.mode.label },
            rawBox = rawB,
            displayBox = dispB,
            eyePointsNormalized = dispEyes,
            confidence = confidence,
            velocityX = velX,
            velocityY = velY,
            occludedFrames = occludedFrames,
            lostAlertActive = status == TrackingStatus.LOST,
            aiLatencyMs = lastAiLatencyMs,
            aiScaleFactor = currentAiScale,
            engineBackend = if (motionSnapshot.hasHardwareGyro) "Digital AI + GPU Crop + Gyro EIS" else "Digital AI + GPU Crop",
            framing = nextFraming
        )
    }

    private fun mergeCamera2Faces(mlKit: List<VisionCandidate>, c2Faces: List<DetectedFaceBox>): List<VisionCandidate> {
        if (mlKit.any { it.category == "FACE" } || c2Faces.isEmpty()) return mlKit
        val extra = c2Faces.map { f ->
            val b = f.normalizedBounds
            VisionCandidate(
                id = if (f.trackingId >= 0) 20_000 + f.trackingId else null,
                category = "FACE",
                label = if (f.hasEyesDetected) "Face + Eyes" else "Face",
                box = NormalizedBox(b.left, b.top, b.right, b.bottom),
                confidence = 0.85f
            )
        }
        return mlKit + extra
    }

    private fun rectToNormalizedBox(rect: Rect, w: Float, h: Float): NormalizedBox {
        return NormalizedBox(
            left = (rect.left / w).coerceIn(0f, 1f),
            top = (rect.top / h).coerceIn(0f, 1f),
            right = (rect.right / w).coerceIn(0f, 1f),
            bottom = (rect.bottom / h).coerceIn(0f, 1f)
        )
    }

    private fun extractYuvLumaPatch16(image: ImageProxy, box: NormalizedBox, rotDeg: Int): FloatArray? {
        return try {
            val yPlane = image.planes[0]
            val buf = yPlane.buffer
            val w = image.width.coerceAtLeast(1)
            val h = image.height.coerceAtLeast(1)
            val patch = FloatArray(256)
            var sum = 0f
            for (py in 0 until 16) {
                val ny = box.top + (py + 0.5f) / 16f * box.height
                for (px in 0 until 16) {
                    val nx = box.left + (px + 0.5f) / 16f * box.width
                    val (sx, sy) = mapNormalizedToSensorPixel(nx, ny, w, h, rotDeg)
                    val idx = (sy * yPlane.rowStride + sx * yPlane.pixelStride).coerceIn(0, buf.limit() - 1)
                    val v = (buf.get(idx).toInt() and 0xFF) / 255f
                    patch[py * 16 + px] = v
                    sum += v
                }
            }
            val mean = sum / 256f
            for (i in 0 until 256) patch[i] -= mean
            patch
        } catch (_: Exception) {
            null
        }
    }

    private fun searchYuvTemplateLocal(
        image: ImageProxy,
        rotDeg: Int,
        template: FloatArray,
        predictedCenter: NormalizedPoint,
        boxW: Float,
        boxH: Float
    ): Pair<NormalizedBox?, Float> {
        var bestScore = -1f
        var bestBox: NormalizedBox? = null
        val offsets = floatArrayOf(-0.07f, -0.035f, 0f, 0.035f, 0.07f)
        val tplNorm = sqrt(template.fold(0f) { acc, v -> acc + v * v }).coerceAtLeast(1e-4f)

        for (dy in offsets) {
            val cy = (predictedCenter.y + dy).coerceIn(boxH * 0.5f, 1f - boxH * 0.5f)
            for (dx in offsets) {
                val cx = (predictedCenter.x + dx).coerceIn(boxW * 0.5f, 1f - boxW * 0.5f)
                val candBox = NormalizedBox(
                    left = (cx - boxW * 0.5f).coerceIn(0f, 1f - boxW),
                    top = (cy - boxH * 0.5f).coerceIn(0f, 1f - boxH),
                    right = (cx + boxW * 0.5f).coerceIn(boxW, 1f),
                    bottom = (cy + boxH * 0.5f).coerceIn(boxH, 1f)
                )
                val patch = extractYuvLumaPatch16(image, candBox, rotDeg) ?: continue
                var dot = 0f
                var pNormSq = 0f
                for (i in 0 until 256) {
                    dot += patch[i] * template[i]
                    pNormSq += patch[i] * patch[i]
                }
                val ncc = dot / (tplNorm * sqrt(pNormSq).coerceAtLeast(1e-4f))
                if (ncc > bestScore) {
                    bestScore = ncc
                    bestBox = candBox
                }
            }
        }
        return bestBox to bestScore
    }

    private fun mapNormalizedToSensorPixel(nx: Float, ny: Float, srcW: Int, srcH: Int, rotDeg: Int): Pair<Int, Int> {
        val (u, v) = when (rotDeg) {
            90 -> ny to (1f - nx)
            180 -> (1f - nx) to (1f - ny)
            270 -> (1f - ny) to nx
            else -> nx to ny
        }
        return (u * (srcW - 1)).toInt().coerceIn(0, srcW - 1) to (v * (srcH - 1)).toInt().coerceIn(0, srcH - 1)
    }

    private fun yuvToScaledRgbBitmap(image: ImageProxy, rotDeg: Int, aiScale: Float): Bitmap? {
        return try {
            val baseMax = (320f * aiScale).toInt().coerceIn(144, 320)
            val srcW = image.width.coerceAtLeast(1)
            val srcH = image.height.coerceAtLeast(1)
            val rotated = rotDeg == 90 || rotDeg == 270
            val outW = if (rotated) baseMax * srcH / max(srcW, srcH) else baseMax * srcW / max(srcW, srcH)
            val outH = if (rotated) baseMax * srcW / max(srcW, srcH) else baseMax * srcH / max(srcW, srcH)
            val dstW = outW.coerceAtLeast(96)
            val dstH = outH.coerceAtLeast(96)

            val yPlane = image.planes[0]
            val uPlane = image.planes[1]
            val vPlane = image.planes[2]
            val yLim = yPlane.buffer.limit()
            val uvLim = min(uPlane.buffer.limit(), vPlane.buffer.limit())
            val pixels = IntArray(dstW * dstH)

            for (y in 0 until dstH) {
                val ny = y.toFloat() / dstH
                for (x in 0 until dstW) {
                    val nx = x.toFloat() / dstW
                    val (sx, sy) = mapNormalizedToSensorPixel(nx, ny, srcW, srcH, rotDeg)
                    val yVal = (yPlane.buffer.get((sy * yPlane.rowStride + sx * yPlane.pixelStride).coerceIn(0, yLim - 1)).toInt() and 0xFF)
                    val uvIdx = ((sy / 2) * uPlane.rowStride + (sx / 2) * uPlane.pixelStride).coerceIn(0, uvLim - 1)
                    val u = (uPlane.buffer.get(uvIdx).toInt() and 0xFF) - 128
                    val v = (vPlane.buffer.get(uvIdx).toInt() and 0xFF) - 128
                    val r = (yVal + (1.370705f * v)).toInt().coerceIn(0, 255)
                    val g = (yVal - (0.337633f * u) - (0.698001f * v)).toInt().coerceIn(0, 255)
                    val b = (yVal + (1.732446f * u)).toInt().coerceIn(0, 255)
                    pixels[y * dstW + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            Bitmap.createBitmap(pixels, dstW, dstH, Bitmap.Config.ARGB_8888)
        } catch (_: Exception) {
            null
        }
    }

    fun release() {
        runCatching { objectDetector.close() }
        runCatching { faceDetector.close() }
        visionExecutor.shutdown()
    }

    companion object {
        fun selectBestCandidateForPoint(
            point: NormalizedPoint,
            candidates: List<VisionCandidate>,
            mode: TrackingMode
        ): VisionCandidate? {
            if (candidates.isEmpty()) return null
            val preferred = candidates.filter { cand ->
                when (mode) {
                    TrackingMode.FACE, TrackingMode.EYE -> cand.category == "FACE"
                    TrackingMode.PERSON -> cand.category == "PERSON" || cand.category == "FACE"
                    TrackingMode.GENERAL_OBJECT -> cand.category == "OBJECT" || cand.category == "PERSON"
                    else -> true
                }
            }.ifEmpty { candidates }

            // Direct containment first, then nearest center within tolerance
            val containing = preferred.filter { c ->
                point.x in c.box.left..c.box.right && point.y in c.box.top..c.box.bottom
            }
            if (containing.isNotEmpty()) {
                return containing.minByOrNull { c ->
                    val dx = c.box.centerX - point.x
                    val dy = c.box.centerY - point.y
                    dx * dx + dy * dy
                }
            }
            return preferred.minByOrNull { c ->
                val dx = c.box.centerX - point.x
                val dy = c.box.centerY - point.y
                sqrt(dx * dx + dy * dy)
            }?.takeIf { c ->
                val dx = c.box.centerX - point.x
                val dy = c.box.centerY - point.y
                sqrt(dx * dx + dy * dy) <= 0.16f
            }
        }

        fun computeIoU(a: NormalizedBox, b: NormalizedBox): Float {
            val interLeft = max(a.left, b.left)
            val interTop = max(a.top, b.top)
            val interRight = min(a.right, b.right)
            val interBottom = min(a.bottom, b.bottom)
            val interArea = (interRight - interLeft).coerceAtLeast(0f) * (interBottom - interTop).coerceAtLeast(0f)
            val unionArea = (a.width * a.height + b.width * b.height - interArea).coerceAtLeast(1e-5f)
            return (interArea / unionArea).coerceIn(0f, 1f)
        }

        /**
         * Predictive Center Lock + Gyroscope High-Pass Stabilization transform computation.
         * Ensures zero black borders by adapting crop scale to cover the required pan + roll envelope.
         */
        fun computePredictiveFraming(
            targetCenter: NormalizedPoint?,
            velocity: Pair<Float, Float>,
            currentFraming: VirtualFramingTransform,
            config: SmartTrackingConfig,
            motion: MotionSensorSnapshot
        ): VirtualFramingTransform {
            if (!config.enabled) {
                return VirtualFramingTransform(cropScale = 1.0f, panX = 0f, panY = 0f, rollCorrectionRad = 0f, active = false)
            }

            val baseMarginZoom = config.stabilizationLevel.cropMarginZoom
            val speed = config.trackingSpeed
            val followGain = if (config.mode == TrackingMode.SMOOTH_FOLLOW) speed.followGain * 0.72f else speed.followGain
            val gain = (followGain * config.sensitivity.coerceIn(0.2f, 1.0f)).coerceIn(0.05f, 0.75f)

            var desiredPanX = currentFraming.panX
            var desiredPanY = currentFraming.panY

            if (config.centerLockEnabled && targetCenter != null) {
                val predX = (targetCenter.x + velocity.first * speed.predictionHorizonSec).coerceIn(0.05f, 0.95f)
                val predY = (targetCenter.y + velocity.second * speed.predictionHorizonSec).coerceIn(0.05f, 0.95f)
                val errX = predX - 0.5f
                val errY = predY - 0.5f
                val radialErr = sqrt(errX * errX + errY * errY)
                if (radialErr > config.deadZoneRadius) {
                    // Gently pull target toward center with dead-zone edge subtraction to prevent jitter
                    val scale = ((radialErr - config.deadZoneRadius) / radialErr).coerceIn(0f, 1f)
                    desiredPanX = errX * scale
                    desiredPanY = errY * scale
                }
            } else if (!config.centerLockEnabled) {
                desiredPanX = 0f
                desiredPanY = 0f
            }

            // Smooth interpolation (critically-damped exponential approach)
            val interpPanX = currentFraming.panX + (desiredPanX - currentFraming.panX) * gain
            val interpPanY = currentFraming.panY + (desiredPanY - currentFraming.panY) * gain

            // Add high-pass gyro stabilization counter-shift
            val gyroWeight = config.stabilizationLevel.gyroWeight
            val stabPanX = interpPanX + motion.shakeDeltaX * gyroWeight
            val stabPanY = interpPanY + motion.shakeDeltaY * gyroWeight
            val rollRad = (motion.shakeRollRad * gyroWeight).coerceIn(-0.08f, 0.08f)

            // Adaptive crop zoom: guarantees pan + roll never exits [0, 1] UV range
            val maxPanReq = max(abs(stabPanX), abs(stabPanY))
            val rollMargin = abs(sin(rollRad.toDouble())).toFloat() * 0.5f + 0.02f
            val requiredZoomForPan = (1f / (1f - 2f * maxPanReq - rollMargin).coerceAtLeast(0.58f)).coerceIn(1.0f, 1.55f)
            val centerHeadroom = if (config.centerLockEnabled && targetCenter != null) 1.22f else 1.0f
            val targetZoom = maxOf(baseMarginZoom, centerHeadroom, requiredZoomForPan).coerceIn(1.0f, 1.55f)
            val smoothZoom = currentFraming.cropScale + (targetZoom - currentFraming.cropScale) * 0.25f

            val safeLimit = (0.5f * (1f - 1f / smoothZoom) - 0.005f).coerceAtLeast(0f)
            val finalPanX = stabPanX.coerceIn(-safeLimit, safeLimit)
            val finalPanY = stabPanY.coerceIn(-safeLimit, safeLimit)

            return VirtualFramingTransform(
                cropScale = smoothZoom,
                panX = finalPanX,
                panY = finalPanY,
                rollCorrectionRad = rollRad,
                active = true
            )
        }

        fun unprojectScreenToRaw(screenX: Float, screenY: Float, framing: VirtualFramingTransform): NormalizedPoint {
            if (!framing.active || framing.cropScale <= 1.001f) return NormalizedPoint(screenX, screenY)
            val cx = (screenX - 0.5f) / framing.cropScale
            val cy = (screenY - 0.5f) / framing.cropScale
            val r = framing.rollCorrectionRad
            val rx = if (abs(r) > 0.0005f) cx * cos(r) - cy * sin(r) else cx
            val ry = if (abs(r) > 0.0005f) cx * sin(r) + cy * cos(r) else cy
            return NormalizedPoint(
                x = (0.5f + rx + framing.panX).coerceIn(0f, 1f),
                y = (0.5f + ry + framing.panY).coerceIn(0f, 1f)
            )
        }

        fun mapRawPointToDisplay(raw: NormalizedPoint, framing: VirtualFramingTransform): NormalizedPoint {
            if (!framing.active || framing.cropScale <= 1.001f) return raw
            val dx = raw.x - 0.5f - framing.panX
            val dy = raw.y - 0.5f - framing.panY
            val r = -framing.rollCorrectionRad
            val rx = if (abs(r) > 0.0005f) dx * cos(r) - dy * sin(r) else dx
            val ry = if (abs(r) > 0.0005f) dx * sin(r) + dy * cos(r) else dy
            return NormalizedPoint(
                x = (0.5f + rx * framing.cropScale).coerceIn(0f, 1f),
                y = (0.5f + ry * framing.cropScale).coerceIn(0f, 1f)
            )
        }

        fun mapRawBoxToDisplay(raw: NormalizedBox, framing: VirtualFramingTransform): NormalizedBox {
            if (!framing.active || framing.cropScale <= 1.001f) return raw
            val tl = mapRawPointToDisplay(NormalizedPoint(raw.left, raw.top), framing)
            val br = mapRawPointToDisplay(NormalizedPoint(raw.right, raw.bottom), framing)
            return NormalizedBox(
                left = min(tl.x, br.x),
                top = min(tl.y, br.y),
                right = max(tl.x, br.x),
                bottom = max(tl.y, br.y)
            )
        }
    }
}
