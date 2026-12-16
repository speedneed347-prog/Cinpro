package com.example.ai

import com.example.cameracore.AiSceneInsight
import com.example.cameracore.DetectedFaceBox
import com.example.monitoring.MonitoringFrameData
import kotlin.math.abs

class OnDeviceAiAnalyzer {

    fun analyze(
        frameData: MonitoringFrameData,
        faces: List<DetectedFaceBox>,
        rollDegrees: Float
    ): AiSceneInsight {
        val avgIre = frameData.averageLumaIre
        val hiClip = frameData.highlightClippedPct
        val shClip = frameData.shadowClippedPct
        val hasFaces = faces.isNotEmpty()
        val horizonTilted = abs(rollDegrees) > 2.2f

        val lowLight = avgIre < 26f || shClip > 12f
        val backlit = hasFaces && hiClip > 3.5f && avgIre < 44f
        val overexposed = hiClip > 5.0f && avgIre > 68f

        val sceneLabel = when {
            backlit -> "Backlit Portrait"
            lowLight && hasFaces -> "Low-Light Portrait"
            lowLight -> "Low-Light Cinema"
            overexposed -> "Bright Highlight Scene"
            hasFaces -> "Portrait / Subject"
            avgIre > 62f -> "Bright Daylight Exterior"
            else -> "Balanced Scene"
        }

        val suggestedEvDelta = when {
            overexposed -> -0.7f
            backlit -> +0.7f
            lowLight -> +1.0f
            avgIre < 36f -> +0.3f
            avgIre > 60f -> -0.3f
            else -> 0f
        }

        // Estimate warm vs cool cast from RGB histograms mean centroid
        val rCentroid = histCentroid(frameData.redHistogram)
        val bCentroid = histCentroid(frameData.blueHistogram)
        val warmRatio = rCentroid - bCentroid
        val suggestedKelvin = when {
            warmRatio > 0.08f -> 4400
            warmRatio < -0.08f -> 6400
            lowLight -> 4000
            else -> 5500
        }

        val compositionNote = when {
            horizonTilted -> "Tilt ${String.format("%+.1f", rollDegrees)}° — level horizon"
            hasFaces -> {
                val f = faces.first().normalizedBounds
                val cx = (f.left + f.right) * 0.5f
                val cy = (f.top + f.bottom) * 0.5f
                val onThirdsX = abs(cx - 0.333f) < 0.08f || abs(cx - 0.666f) < 0.08f
                when {
                    cx < 0.15f || cx > 0.85f -> "Re-frame subject inward"
                    onThirdsX && cy in 0.2f..0.6f -> "Rule-of-thirds locked"
                    else -> "Subject tracked (${faces.size})"
                }
            }
            hiClip > 3.0f -> "Protect highlights (-EV)"
            else -> "Framing balanced"
        }

        return AiSceneInsight(
            sceneLabel = sceneLabel,
            suggestedEvDelta = suggestedEvDelta,
            suggestedKelvin = suggestedKelvin,
            compositionNote = compositionNote,
            horizonTilted = horizonTilted,
            trackingSubjectLocked = hasFaces,
            lowLightDetected = lowLight,
            backlitDetected = backlit
        )
    }

    private fun histCentroid(hist: FloatArray): Float {
        if (hist.isEmpty()) return 0.5f
        var num = 0f
        var den = 0f
        for (i in hist.indices) {
            val w = hist[i]
            num += w * (i.toFloat() / (hist.size - 1).coerceAtLeast(1))
            den += w
        }
        return if (den > 0.0001f) (num / den) else 0.5f
    }
}
