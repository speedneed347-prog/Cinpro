package com.example.monitoring

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.example.cameracore.DetectedFaceBox
import com.example.cameracore.MonitoringConfig
import com.example.cameracore.PeakingColor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class MonitoringFrameData(
    val width: Int = 0,
    val height: Int = 0,
    val rotationDegrees: Int = 0,
    val lumaHistogram: FloatArray = FloatArray(64),
    val redHistogram: FloatArray = FloatArray(64),
    val greenHistogram: FloatArray = FloatArray(64),
    val blueHistogram: FloatArray = FloatArray(64),
    val waveformColumns: List<IntArray> = emptyList(), // 48 cols x 32 luma rows
    val paradeR: List<IntArray> = emptyList(), // 32 cols x 24 rows
    val paradeG: List<IntArray> = emptyList(),
    val paradeB: List<IntArray> = emptyList(),
    val vectorscopeGrid: IntArray = IntArray(32 * 32),
    val highlightClippedPct: Float = 0f,
    val shadowClippedPct: Float = 0f,
    val averageLumaIre: Float = 50f,
    val spotIre: Float = 50f,
    val spotRedPct: Float = 50f,
    val spotGreenPct: Float = 50f,
    val spotBluePct: Float = 50f,
    val overlayBitmap: Bitmap? = null,
    val portraitBlurBitmap: Bitmap? = null
)

class MonitoringAnalyzer(
    private val configProvider: () -> MonitoringConfig,
    private val portraitBlurProvider: () -> Float,
    private val facesProvider: () -> List<DetectedFaceBox>,
    private val minAnalysisIntervalMsProvider: () -> Long = { 50L },
    private val onDroppedFrame: () -> Unit = {}
) : ImageAnalysis.Analyzer {

    private val _frameData = MutableStateFlow(MonitoringFrameData())
    val frameData: StateFlow<MonitoringFrameData> = _frameData.asStateFlow()

    @Volatile
    var onRawVideoFrame: ((ImageProxy) -> Unit)? = null

    @Volatile
    var onTrackingFrame: ((ImageProxy, List<DetectedFaceBox>) -> Unit)? = null

    @Volatile
    var onTelemetryFrameAnalyzed: ((MonitoringFrameData) -> Unit)? = null

    private var lastFrameTimestampNs: Long = 0L
    private var lastAnalyzedWallMs: Long = 0L

    override fun analyze(image: ImageProxy) {
        try {
            onRawVideoFrame?.invoke(image)
            onTrackingFrame?.invoke(image, facesProvider())
            val timestamp = image.imageInfo.timestamp
            if (lastFrameTimestampNs > 0L) {
                val deltaMs = (timestamp - lastFrameTimestampNs) / 1_000_000L
                if (deltaMs > 120L) {
                    onDroppedFrame()
                }
            }
            lastFrameTimestampNs = timestamp

            val nowMs = android.os.SystemClock.elapsedRealtime()
            if (nowMs - lastAnalyzedWallMs < minAnalysisIntervalMsProvider()) {
                return
            }
            lastAnalyzedWallMs = nowMs

            val cfg = configProvider()
            val blurAmount = portraitBlurProvider()
            val faces = facesProvider()

            val planes = image.planes
            if (planes.size < 3) return

            val yPlane = planes[0]
            val uPlane = planes[1]
            val vPlane = planes[2]

            val yBuf = yPlane.buffer
            val uBuf = uPlane.buffer
            val vBuf = vPlane.buffer

            val srcW = image.width
            val srcH = image.height
            val yRowStride = yPlane.rowStride
            val yPixStride = yPlane.pixelStride
            val uvRowStride = uPlane.rowStride
            val uvPixStride = uPlane.pixelStride

            val sampleW = 72
            val sampleH = 54
            val stepX = (srcW / sampleW).coerceAtLeast(1)
            val stepY = (srcH / sampleH).coerceAtLeast(1)
            val gridW = (srcW + stepX - 1) / stepX
            val gridH = (srcH + stepY - 1) / stepY

            val lumaHist = IntArray(64)
            val rHist = IntArray(64)
            val gHist = IntArray(64)
            val bHist = IntArray(64)

            val wfCols = 48
            val wfRows = 32
            val waveform = List(wfCols) { IntArray(wfRows) }

            val pCols = 32
            val pRows = 24
            val paradeR = List(pCols) { IntArray(pRows) }
            val paradeG = List(pCols) { IntArray(pRows) }
            val paradeB = List(pCols) { IntArray(pRows) }

            val vectorGrid = IntArray(32 * 32)

            val lumaGrid = IntArray(gridW * gridH)
            val rgbGrid = if (blurAmount > 0.02f) IntArray(gridW * gridH) else null

            var totalSamples = 0
            var highClip = 0
            var lowClip = 0
            var lumaSum = 0L
            var spotSamples = 0
            var spotLumaSum = 0L
            var spotRSum = 0L
            var spotGSum = 0L
            var spotBSum = 0L

            val needsOverlay = cfg.zebraEnabled || cfg.falseColorEnabled || cfg.focusPeakingEnabled
            val overlayPixels = if (needsOverlay) IntArray(gridW * gridH) else null

            var gy = 0
            var yPos = 0
            while (yPos < srcH && gy < gridH) {
                val uvY = yPos / 2
                var gx = 0
                var xPos = 0
                while (xPos < srcW && gx < gridW) {
                    val yIdx = yPos * yRowStride + xPos * yPixStride
                    val uvX = xPos / 2
                    val uvIdx = uvY * uvRowStride + uvX * uvPixStride

                    val yVal = (yBuf.get(yIdx).toInt() and 0xFF)
                    val uVal = (uBuf.get(uvIdx).toInt() and 0xFF) - 128
                    val vVal = (vBuf.get(uvIdx).toInt() and 0xFF) - 128

                    val r = (yVal + (1.402f * vVal)).toInt().coerceIn(0, 255)
                    val g = (yVal - (0.344136f * uVal) - (0.714136f * vVal)).toInt().coerceIn(0, 255)
                    val b = (yVal + (1.772f * uVal)).toInt().coerceIn(0, 255)

                    val gridIdx = gy * gridW + gx
                    lumaGrid[gridIdx] = yVal
                    if (rgbGrid != null) {
                        rgbGrid[gridIdx] = Color.rgb(r, g, b)
                    }

                    lumaSum += yVal
                    totalSamples++
                    if (abs(gx - gridW / 2) <= 4 && abs(gy - gridH / 2) <= 4) {
                        spotLumaSum += yVal
                        spotRSum += r
                        spotGSum += g
                        spotBSum += b
                        spotSamples++
                    }
                    if (yVal >= 250) highClip++
                    if (yVal <= 5) lowClip++

                    lumaHist[(yVal shr 2).coerceIn(0, 63)]++
                    rHist[(r shr 2).coerceIn(0, 63)]++
                    gHist[(g shr 2).coerceIn(0, 63)]++
                    bHist[(b shr 2).coerceIn(0, 63)]++

                    if (cfg.showWaveform) {
                        val wfC = (gx * wfCols / gridW).coerceIn(0, wfCols - 1)
                        val wfR = ((255 - yVal) * (wfRows - 1) / 255).coerceIn(0, wfRows - 1)
                        waveform[wfC][wfR]++
                    }

                    if (cfg.showRgbParade) {
                        val pC = (gx * pCols / gridW).coerceIn(0, pCols - 1)
                        paradeR[pC][((255 - r) * (pRows - 1) / 255).coerceIn(0, pRows - 1)]++
                        paradeG[pC][((255 - g) * (pRows - 1) / 255).coerceIn(0, pRows - 1)]++
                        paradeB[pC][((255 - b) * (pRows - 1) / 255).coerceIn(0, pRows - 1)]++
                    }

                    if (cfg.showVectorscope) {
                        val vx = (((uVal + 128) * 31) / 255).coerceIn(0, 31)
                        val vy = (((128 - vVal) * 31) / 255).coerceIn(0, 31)
                        vectorGrid[vy * 32 + vx]++
                    }

                    if (overlayPixels != null) {
                        var pxColor = Color.TRANSPARENT
                        val ire = (yVal * 100f) / 255f
                        if (cfg.falseColorEnabled) {
                            pxColor = ireToFalseColor(ire)
                        } else if (cfg.zebraEnabled && ire >= cfg.zebraThresholdIre) {
                            if (((gx + gy) and 1) == 0) {
                                pxColor = Color.argb(175, 255, 59, 48)
                            }
                        }
                        overlayPixels[gridIdx] = pxColor
                    }

                    gx++
                    xPos += stepX
                }
                gy++
                yPos += stepY
            }

            // Focus peaking edge pass (Sobel-like 3x3 gradient on lumaGrid)
            if (overlayPixels != null && cfg.focusPeakingEnabled) {
                val peakColor = cfg.focusPeakingColor.argb.toInt()
                val threshold = cfg.focusPeakingThreshold.coerceIn(18, 90)
                for (y in 1 until gridH - 1) {
                    for (x in 1 until gridW - 1) {
                        val idx = y * gridW + x
                        val gxGrad = abs(lumaGrid[idx + 1] - lumaGrid[idx - 1])
                        val gyGrad = abs(lumaGrid[idx + gridW] - lumaGrid[idx - gridW])
                        val mag = gxGrad + gyGrad
                        if (mag > threshold) {
                            overlayPixels[idx] = Color.argb(
                                215,
                                Color.red(peakColor),
                                Color.green(peakColor),
                                Color.blue(peakColor)
                            )
                        }
                    }
                }
            }

            val overlayBitmap = if (overlayPixels != null) {
                Bitmap.createBitmap(overlayPixels, gridW, gridH, Bitmap.Config.ARGB_8888)
            } else null

            // Real software portrait background blur when requested (clearly marked in UI)
            val portraitBitmap = if (rgbGrid != null && blurAmount > 0.02f) {
                computeSoftwarePortraitBlur(rgbGrid, gridW, gridH, blurAmount, faces)
            } else null

            val total = totalSamples.coerceAtLeast(1).toFloat()
            val spotDiv = spotSamples.coerceAtLeast(1).toFloat()
            val published = MonitoringFrameData(
                width = gridW,
                height = gridH,
                rotationDegrees = image.imageInfo.rotationDegrees,
                lumaHistogram = normalizeHistogram(lumaHist),
                redHistogram = normalizeHistogram(rHist),
                greenHistogram = normalizeHistogram(gHist),
                blueHistogram = normalizeHistogram(bHist),
                waveformColumns = waveform,
                paradeR = paradeR,
                paradeG = paradeG,
                paradeB = paradeB,
                vectorscopeGrid = vectorGrid,
                highlightClippedPct = (highClip / total) * 100f,
                shadowClippedPct = (lowClip / total) * 100f,
                averageLumaIre = ((lumaSum / total) / 255f) * 100f,
                spotIre = ((spotLumaSum / spotDiv) / 255f) * 100f,
                spotRedPct = ((spotRSum / spotDiv) / 255f) * 100f,
                spotGreenPct = ((spotGSum / spotDiv) / 255f) * 100f,
                spotBluePct = ((spotBSum / spotDiv) / 255f) * 100f,
                overlayBitmap = overlayBitmap,
                portraitBlurBitmap = portraitBitmap
            )
            _frameData.value = published
            onTelemetryFrameAnalyzed?.invoke(published)
        } finally {
            image.close()
        }
    }

    private fun normalizeHistogram(hist: IntArray): FloatArray {
        val maxVal = (hist.maxOrNull() ?: 1).coerceAtLeast(1).toFloat()
        return FloatArray(hist.size) { i -> (hist[i] / maxVal).coerceIn(0f, 1f) }
    }

    private fun ireToFalseColor(ire: Float): Int {
        return when {
            ire < 5f -> Color.argb(175, 110, 0, 180)      // Crushed shadows (Purple)
            ire < 18f -> Color.argb(165, 0, 90, 255)      // Deep shadows (Blue)
            ire < 38f -> Color.argb(145, 0, 200, 210)     // Shadow detail (Cyan)
            ire < 52f -> Color.argb(145, 48, 209, 88)     // Mid-grey / 45 IRE (Green)
            ire < 68f -> Color.argb(150, 255, 150, 185)   // Skin tone key (Pink)
            ire < 88f -> Color.argb(155, 255, 214, 10)    // Highlights (Yellow)
            else -> Color.argb(190, 255, 59, 48)          // Clipping (Red)
        }
    }

    private fun computeSoftwarePortraitBlur(
        src: IntArray,
        w: Int,
        h: Int,
        blurIntensity: Float,
        faces: List<DetectedFaceBox>
    ): Bitmap {
        val radius = (1 + (blurIntensity * 4f).toInt()).coerceIn(1, 5)
        val out = IntArray(w * h)
        val focusRect = faces.firstOrNull()?.normalizedBounds ?: RectF(0.28f, 0.2f, 0.72f, 0.75f)

        for (y in 0 until h) {
            val ny = y.toFloat() / h
            for (x in 0 until w) {
                val nx = x.toFloat() / w
                val insideSubject = nx >= focusRect.left - 0.06f &&
                    nx <= focusRect.right + 0.06f &&
                    ny >= focusRect.top - 0.08f &&
                    ny <= focusRect.bottom + 0.12f

                if (insideSubject) {
                    out[y * w + x] = Color.TRANSPARENT
                } else {
                    var rSum = 0
                    var gSum = 0
                    var bSum = 0
                    var count = 0
                    val y0 = max(0, y - radius)
                    val y1 = min(h - 1, y + radius)
                    val x0 = max(0, x - radius)
                    val x1 = min(w - 1, x + radius)
                    for (ky in y0..y1) {
                        for (kx in x0..x1) {
                            val c = src[ky * w + kx]
                            rSum += Color.red(c)
                            gSum += Color.green(c)
                            bSum += Color.blue(c)
                            count++
                        }
                    }
                    val alpha = (blurIntensity * 225f).toInt().coerceIn(0, 225)
                    out[y * w + x] = Color.argb(alpha, rSum / count, gSum / count, bSum / count)
                }
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }
}
