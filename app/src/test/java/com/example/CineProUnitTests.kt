package com.example

import com.example.ai.OnDeviceAiAnalyzer
import com.example.audio.AudioEngine
import com.example.camera2.Camera2ControlApplier
import com.example.cameracore.*
import com.example.data.DefaultPresetsSeed
import com.example.hardware.DeviceTelemetryMonitor
import com.example.hardware.HardwareCapabilityRegistry
import com.example.hardware.MotionSensorSnapshot
import com.example.lut.LutEngine
import com.example.monitoring.MonitoringFrameData
import com.example.remote.RemoteCameraEngine
import com.example.security.KeystoreSecretManager
import com.example.streaming.RtmpStreamingEngine
import com.example.tracking.SmartObjectTrackerEngine
import com.example.tracking.VisionCandidate
import com.example.video.ProxyVideoEngine
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import kotlin.math.abs

class CineProUnitTests {

    @Test
    fun `builtin LUTs are valid 17x17x17 3D cubes`() {
        assertEquals(10, LutEngine.builtInLuts.size)
        LutEngine.builtInLuts.forEach { lut ->
            assertEquals(17, lut.size)
            assertEquals(17 * 17 * 17 * 3, lut.data.size)
            assertTrue(lut.isBuiltIn)
        }
    }

    @Test
    fun `parseCubeFile and exportCubeString round-trip accurately`() {
        val validCube = """
            TITLE "Test Cinema LUT"
            LUT_3D_SIZE 2
            0.0 0.0 0.0
            1.0 0.0 0.0
            0.0 1.0 0.0
            1.0 1.0 0.0
            0.0 0.0 1.0
            1.0 0.0 1.0
            0.0 1.0 1.0
            1.0 1.0 1.0
        """.trimIndent()

        val parsed = LutEngine.parseCubeFile(
            ByteArrayInputStream(validCube.toByteArray()),
            "Fallback"
        ).getOrThrow()
        assertEquals("Test Cinema LUT", parsed.name)
        assertEquals(2, parsed.size)
        assertEquals(24, parsed.data.size)
        assertFalse(parsed.isBuiltIn)

        val exported = LutEngine.exportCubeString(parsed)
        assertTrue(exported.contains("LUT_3D_SIZE 2"))
        val reParsed = LutEngine.parseCubeFile(
            ByteArrayInputStream(exported.toByteArray()),
            "ReParsed"
        ).getOrThrow()
        assertEquals(2, reParsed.size)
        assertEquals(24, reParsed.data.size)

        val gradedLut = LutEngine.buildGradedCubeLut(name = "Custom Grade", size = 8, contrast = 1.2f)
        assertEquals(8 * 8 * 8 * 3, gradedLut.data.size)

        val brokenCube = "LUT_3D_SIZE 4\n0.0 0.0 0.0\n"
        val failed = LutEngine.parseCubeFile(
            ByteArrayInputStream(brokenCube.toByteArray()),
            "Broken"
        )
        assertTrue(failed.isFailure)
    }

    @Test
    fun `kelvinTintToGains produces physically consistent RGB channel gains`() {
        val (warmR, warmG, warmB) = Camera2ControlApplier.kelvinTintToGains(3200, 0)
        val (coolR, _, coolB) = Camera2ControlApplier.kelvinTintToGains(7500, 10)
        assertTrue(warmB > warmR)
        assertTrue(coolR > coolB)
        assertTrue(warmG > 0f)
    }

    @Test
    fun `shutter presets, angles, and timecode format accurately`() {
        assertEquals("AUTO", ShutterPresets.formatShutter(null))
        assertEquals("1/48", ShutterPresets.formatShutter(20_833_333L))
        assertEquals("1/1000", ShutterPresets.formatShutter(1_000_000L))
        assertEquals("2.0s", ShutterPresets.formatShutter(2_000_000_000L))

        val cinema180 = ShutterPresets.shutterNsFromAngle(180f, 24)
        assertTrue(cinema180 in 20_800_000L..20_900_000L)
        assertEquals("00:01:05:12", ShutterPresets.formatTimecode(65_500L, 24))
    }

    @Test
    fun `default cinema presets contain 12 built-in configurations`() {
        val presets = DefaultPresetsSeed.builtInPresets
        assertEquals(12, presets.size)
        assertTrue(presets.any { it.name == "Cinematic 24 FPS" && it.targetFps == 24 })
        assertTrue(presets.any { it.name == "Slow Motion" && it.targetFps == 120 })
        assertTrue(presets.any { it.name == "Vertical Social Video" })
    }

    @Test
    fun `secret masking redacts stream keys and tokens safely`() {
        assertEquals("Not configured", KeystoreSecretManager.maskSecretForDisplay(null))
        assertEquals("Not configured", KeystoreSecretManager.maskSecretForDisplay("   "))
        assertEquals("••••", KeystoreSecretManager.maskSecretForDisplay("1234"))
        assertEquals("•••••••••••abcd", KeystoreSecretManager.maskSecretForDisplay("secret-key-abcd"))
    }

    @Test
    fun `RTMP endpoint parser and AMF0 FLV packetizer validate correctly`() {
        val ep = RtmpStreamingEngine.parseRtmpEndpoint(
            url = "rtmp://a.rtmp.youtube.com/live2",
            fallbackKey = "abcd-1234-efgh"
        )
        assertNotNull(ep)
        assertEquals("a.rtmp.youtube.com", ep!!.host)
        assertEquals(1935, ep.port)
        assertEquals("live2", ep.app)
        assertEquals("abcd-1234-efgh", ep.streamKey)

        assertNull(RtmpStreamingEngine.parseRtmpEndpoint("https://example.com/live", "key"))
        assertNull(RtmpStreamingEngine.parseRtmpEndpoint("rtmp://live.twitch.tv/app", ""))

        val amf = RtmpStreamingEngine.amf0String("live")
        assertEquals(0x02.toByte(), amf[0])
        assertEquals(7, amf.size)

        val flvTag = RtmpStreamingEngine.buildFlvVideoTag(byteArrayOf(0x00, 0x01), isKeyFrame = true, isSequenceHeader = true)
        assertEquals(0x17.toByte(), flvTag[0])
        assertEquals(0x00.toByte(), flvTag[1])
        assertEquals(7, flvTag.size)
    }

    @Test
    fun `RemoteCameraEngine computes NTP offset and pairing QR matrix deterministically`() {
        // Peer clock is +200ms ahead of controller with 20ms symmetric RTT
        val (offset, accuracy) = RemoteCameraEngine.computeClockOffset(
            t1 = 1000L,
            t2 = 1210L,
            t3 = 1212L,
            t4 = 1022L
        )
        assertEquals(200L, offset)
        assertEquals(10L, accuracy)

        val qr1 = RemoteCameraEngine.generatePairingQrMatrix("cinepro://pair?ip=192.168.1.50&port=8765&pin=123456", 25)
        val qr2 = RemoteCameraEngine.generatePairingQrMatrix("cinepro://pair?ip=192.168.1.50&port=8765&pin=123456", 25)
        assertEquals(25 * 25, qr1.size)
        assertArrayEquals(qr1, qr2)
        // Top-left finder corner must be filled
        assertTrue(qr1[0])
    }

    @Test
    fun `OnDeviceAiAnalyzer detects low-light and horizon tilt deterministically`() {
        val analyzer = OnDeviceAiAnalyzer()
        val lowLightInsight = analyzer.analyze(
            frameData = MonitoringFrameData(averageLumaIre = 18f, shadowClippedPct = 15f),
            faces = emptyList(),
            rollDegrees = 4.5f
        )
        assertTrue(lowLightInsight.lowLightDetected)
        assertTrue(lowLightInsight.horizonTilted)
        assertEquals(1.0f, lowLightInsight.suggestedEvDelta, 0.01f)

        val balanced = analyzer.analyze(
            frameData = MonitoringFrameData(averageLumaIre = 48f),
            faces = emptyList(),
            rollDegrees = 0.4f
        )
        assertFalse(balanced.lowLightDetected)
        assertFalse(balanced.horizonTilted)
        assertEquals(0f, balanced.suggestedEvDelta, 0.01f)
    }

    @Test
    fun `storage floor guard and hardware verification report behave honestly`() {
        assertFalse(ProxyVideoEngine.hasSufficientStorage(50L * 1024L * 1024L))
        assertTrue(ProxyVideoEngine.hasSufficientStorage(300L * 1024L * 1024L))

        val pendingReport = HardwareCapabilityRegistry.generateVerificationReport(
            profile = null,
            audioInputs = emptyList(),
            cloudConfigured = false
        )
        assertEquals(1, pendingReport.size)
        assertEquals(VerificationStatus.NOT_TESTED, pendingReport.first().status)

        val sampleProfile = CameraHardwareProfile(
            lens = CameraLensInfo("0", null, LensType.MAIN, false, 4.7f, 24, 1.8f, "1x", 5.0f),
            hardwareLevelName = "LIMITED",
            compatibilityTier = CompatibilityTier.LEVEL_2_ADVANCED,
            supportsManualSensor = true,
            supportsManualPostProcessing = true,
            supportsRawDng = false,
            supportsOis = true,
            supportsEis = true,
            supportsAutofocus = true,
            supportsManualFocus = true,
            minimumFocusDistanceDiopters = 5.0f,
            hyperfocalDistanceDiopters = 0.5f,
            availableApertures = listOf(1.8f),
            isFixedAperture = true,
            availableFocalLengths = listOf(4.7f),
            isoRange = 100..3200,
            exposureTimeRangeNs = 100_000L..1_000_000_000L,
            aeCompensationRange = -6..6,
            aeCompensationStepEv = 0.33f,
            zoomRange = 1.0f..8.0f,
            hasFlash = true,
            supportedPhotoResolutions = listOf(ResolutionOption(4000, 3000, "4000x3000")),
            supportsHeic = false,
            supportedVideoResolutions = listOf(VideoResolution.FHD_1080P),
            supportedFpsByResolution = mapOf(VideoResolution.FHD_1080P to listOf(24, 30)),
            highSpeedFpsRanges = emptyList(),
            supportedVideoCodecs = listOf(VideoCodec.H264, VideoCodec.H265),
            supports10Bit = false,
            supportsHdr = false,
            supportsLogProfile = false,
            supportsFaceDetection = true,
            supportsNightExtension = false,
            supportsHdrExtension = false,
            supportsBokehExtension = false,
            sensorWidthMm = 6.4f,
            sensorHeightMm = 4.8f,
            maxFaces = 10,
            unsupportedReasons = mapOf("RAW DNG" to "No RAW capability on sensor")
        )
        val report = HardwareCapabilityRegistry.generateVerificationReport(
            profile = sampleProfile,
            audioInputs = listOf(AudioDeviceInfoUi(1, "Internal Mic", "Built-in", isExternal = false, supportsStereo = true)),
            cloudConfigured = false
        )
        assertTrue(report.any { it.feature.contains("Variable Physical Aperture") && it.status == VerificationStatus.UNSUPPORTED })
        assertTrue(report.any { it.feature.contains("Manual ISO") && it.status == VerificationStatus.SUPPORTED })
        assertTrue(report.any { it.feature.contains("Optional Team Cloud Sync") && it.status == VerificationStatus.NOT_TESTED })
        assertTrue(report.any { it.feature.contains("Smart Object Lock") && it.detail.contains("no mechanical gimbal") })
        assertTrue(report.any { it.category == "Sensor & ISP" && it.feature.contains("Hardware Noise Reduction") })
    }

    @Test
    fun `SmartObjectTrackerEngine predictive framing suppresses dead-zone jitter and clamps inside UV safe bounds`() {
        val disabled = SmartObjectTrackerEngine.computePredictiveFraming(
            targetCenter = NormalizedPoint(0.8f, 0.8f),
            velocity = 0.2f to 0.1f,
            currentFraming = VirtualFramingTransform(cropScale = 1.2f, panX = 0.05f, active = true),
            config = SmartTrackingConfig(enabled = false),
            motion = MotionSensorSnapshot()
        )
        assertFalse(disabled.active)
        assertEquals(1.0f, disabled.cropScale, 0.001f)
        assertEquals(0f, disabled.panX, 0.001f)

        // Subject inside dead-zone stays stable without panning
        val inDeadZone = SmartObjectTrackerEngine.computePredictiveFraming(
            targetCenter = NormalizedPoint(0.51f, 0.49f),
            velocity = 0f to 0f,
            currentFraming = VirtualFramingTransform(cropScale = 1.22f, panX = 0f, panY = 0f, active = true),
            config = SmartTrackingConfig(enabled = true, centerLockEnabled = true, deadZoneRadius = 0.06f),
            motion = MotionSensorSnapshot()
        )
        assertTrue(inDeadZone.active)
        assertEquals(0f, inDeadZone.panX, 0.001f)
        assertEquals(0f, inDeadZone.panY, 0.001f)

        // Extreme off-center subject pans smoothly right/down while remaining strictly within crop safe envelope
        var framing = VirtualFramingTransform(cropScale = 1.22f, active = true)
        repeat(15) {
            framing = SmartObjectTrackerEngine.computePredictiveFraming(
                targetCenter = NormalizedPoint(0.95f, 0.90f),
                velocity = 0.4f to 0.3f,
                currentFraming = framing,
                config = SmartTrackingConfig(
                    enabled = true,
                    centerLockEnabled = true,
                    trackingSpeed = TrackingSpeed.FAST,
                    stabilizationLevel = StabilizationLevel.HIGH
                ),
                motion = MotionSensorSnapshot(hasHardwareGyro = true, shakeDeltaX = 0.02f, shakeDeltaY = -0.01f, shakeRollRad = 0.02f)
            )
        }
        assertTrue(framing.panX > 0.05f)
        assertTrue(framing.panY > 0.05f)
        val maxAllowedPan = 0.5f * (1f - 1f / framing.cropScale)
        assertTrue(abs(framing.panX) <= maxAllowedPan)
        assertTrue(abs(framing.panY) <= maxAllowedPan)
    }

    @Test
    fun `SmartObjectTrackerEngine unprojectScreenToRaw and mapRawBoxToDisplay round-trip accurately`() {
        val framing = VirtualFramingTransform(
            cropScale = 1.30f,
            panX = 0.06f,
            panY = -0.04f,
            rollCorrectionRad = 0.03f,
            active = true
        )
        val rawPt = NormalizedPoint(0.58f, 0.44f)
        val screenPt = SmartObjectTrackerEngine.mapRawPointToDisplay(rawPt, framing)
        val roundTrip = SmartObjectTrackerEngine.unprojectScreenToRaw(screenPt.x, screenPt.y, framing)
        assertEquals(rawPt.x, roundTrip.x, 0.003f)
        assertEquals(rawPt.y, roundTrip.y, 0.003f)

        val mappedBox = SmartObjectTrackerEngine.mapRawBoxToDisplay(
            NormalizedBox(0.45f, 0.35f, 0.65f, 0.60f),
            framing
        )
        assertTrue(mappedBox.width > 0.1f)
        assertTrue(mappedBox.height > 0.1f)
    }

    @Test
    fun `SmartObjectTrackerEngine candidate selection locks onto tapped subject and computes IoU`() {
        val person = VisionCandidate(1, "PERSON", "Person", NormalizedBox(0.10f, 0.20f, 0.35f, 0.85f))
        val cup = VisionCandidate(2, "OBJECT", "Mug", NormalizedBox(0.65f, 0.50f, 0.80f, 0.70f))
        val tappedCup = SmartObjectTrackerEngine.selectBestCandidateForPoint(
            point = NormalizedPoint(0.72f, 0.60f),
            candidates = listOf(person, cup),
            mode = TrackingMode.CENTER_LOCK
        )
        assertNotNull(tappedCup)
        assertEquals(2, tappedCup?.id)

        val iouSame = SmartObjectTrackerEngine.computeIoU(cup.box, cup.box)
        assertEquals(1.0f, iouSame, 0.001f)
        val iouDisjoint = SmartObjectTrackerEngine.computeIoU(person.box, cup.box)
        assertEquals(0f, iouDisjoint, 0.001f)
    }

    @Test
    fun `DeviceTelemetryMonitor stepGyroHighPass dampens shake and respects bounds`() {
        val (x1, y1, r1) = DeviceTelemetryMonitor.stepGyroHighPass(
            curX = 0f,
            curY = 0f,
            curRoll = 0f,
            gyroPitchRadSec = 2.0f,
            gyroYawRadSec = -2.0f,
            gyroRollRadSec = 1.5f,
            dtSec = 0.02f
        )
        assertTrue(x1 > 0f)
        assertTrue(y1 > 0f)
        assertTrue(r1 < 0f)
        assertTrue(abs(x1) <= 0.08f)
        assertTrue(abs(y1) <= 0.08f)
        assertTrue(abs(r1) <= 0.10f)

        // When angular velocity stops, high-pass integrator decays toward 0
        val (x2, _, _) = DeviceTelemetryMonitor.stepGyroHighPass(x1, y1, r1, 0f, 0f, 0f, 0.02f)
        assertTrue(abs(x2) < abs(x1))
    }

    @Test
    fun `ShutterPresets calculates shutter angle, remaining storage time, and slate formatting`() {
        val angle180 = ShutterPresets.calculateShutterAngleDeg(20_833_333L, 24)
        assertNotNull(angle180)
        assertEquals(180f, angle180!!, 1.5f)
        assertNull(ShutterPresets.calculateShutterAngleDeg(null, 24))

        val twoGb = 2L * 1024L * 1024L * 1024L
        val remSec = ShutterPresets.estimateRemainingRecordSeconds(twoGb, bitrateMbps = 80)
        assertTrue(remSec > 180L)
        assertTrue(ShutterPresets.formatRemainingTime(remSec).contains("m"))
        assertEquals("0m", ShutterPresets.formatRemainingTime(0L))
        assertEquals("1h 05m", ShutterPresets.formatRemainingTime(3900L))

        val slate = SlateConfig(cameraId = "B-CAM", scene = "14C", take = 3)
        assertEquals("B-CAM • SC 14C • TK 03", slate.formattedTag)
    }

    @Test
    fun `ShutterPresets generateToneMapCurvePairs produces monotonic curves in 0 to 1 range`() {
        HardwareToneCurveMode.entries.forEach { mode ->
            val pts = ShutterPresets.generateToneMapCurvePairs(mode, pointCount = 16)
            assertEquals(32, pts.size)
            assertEquals(0f, pts[0], 0.001f)
            assertEquals(1f, pts[pts.size - 2], 0.001f)
            assertEquals(1f, pts[pts.size - 1], 0.001f)
            var prevOut = -1f
            var i = 0
            while (i + 1 < pts.size) {
                val x = pts[i]
                val y = pts[i + 1]
                assertTrue(x in 0f..1f)
                assertTrue(y in 0f..1f)
                assertTrue("Output decreased for $mode at idx=$i", y >= prevOut)
                prevOut = y
                i += 2
            }
        }
        val logPts = ShutterPresets.generateToneMapCurvePairs(HardwareToneCurveMode.LOG_C, 16)
        assertTrue(logPts[1] > 0.04f) // Lifted black pedestal for Log curve
    }

    @Test
    fun `AudioEngine applySoftLimiter preserves quiet signal and prevents digital clipping`() {
        val clean = 10_000f
        assertEquals(clean, AudioEngine.applySoftLimiter(clean), 0.01f)
        assertEquals(-clean, AudioEngine.applySoftLimiter(-clean), 0.01f)

        val hotPeak = 45_000f
        val limitedPos = AudioEngine.applySoftLimiter(hotPeak)
        assertTrue(limitedPos < 32_767f)
        assertTrue(limitedPos > 23_000f)

        val limitedNeg = AudioEngine.applySoftLimiter(-hotPeak)
        assertTrue(limitedNeg > -32_767f)
        assertTrue(limitedNeg < -23_000f)
    }
}
