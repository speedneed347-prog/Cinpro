package com.example

import com.example.camera2.Camera2ControlApplier
import com.example.cameracore.ShutterPresets
import com.example.data.DefaultPresetsSeed
import com.example.lut.LutEngine
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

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
    fun `parseCubeFile parses valid 2x2x2 cube LUT and rejects malformed files`() {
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
    fun `shutter presets format accurately`() {
        assertEquals("AUTO", ShutterPresets.formatShutter(null))
        assertEquals("1/48", ShutterPresets.formatShutter(20_833_333L))
        assertEquals("1/1000", ShutterPresets.formatShutter(1_000_000L))
        assertEquals("2.0s", ShutterPresets.formatShutter(2_000_000_000L))
    }

    @Test
    fun `default cinema presets contain 9 built-in configurations`() {
        val presets = DefaultPresetsSeed.builtInPresets
        assertEquals(9, presets.size)
        assertTrue(presets.any { it.name == "Cinematic 24 FPS" && it.targetFps == 24 })
        assertTrue(presets.any { it.name == "Slow Motion" && it.targetFps == 120 })
    }
}
