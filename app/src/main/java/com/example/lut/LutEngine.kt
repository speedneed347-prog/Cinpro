package com.example.lut

import android.graphics.Bitmap
import android.graphics.Color
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import kotlin.math.pow

data class CubeLut3D(
    val id: String,
    val name: String,
    val category: String,
    val size: Int,
    val data: FloatArray, // size^3 * 3 floats in RGB order (R fastest, then G, then B)
    val isBuiltIn: Boolean = true,
    val fileUri: String? = null
) {
    fun toTiledBitmap(): Bitmap {
        val width = size * size
        val height = size
        val pixels = IntArray(width * height)
        for (b in 0 until size) {
            for (g in 0 until size) {
                for (r in 0 until size) {
                    val idx = (b * size * size + g * size + r) * 3
                    val outR = (data[idx] * 255f).toInt().coerceIn(0, 255)
                    val outG = (data[idx + 1] * 255f).toInt().coerceIn(0, 255)
                    val outB = (data[idx + 2] * 255f).toInt().coerceIn(0, 255)
                    val x = b * size + r
                    pixels[g * width + x] = Color.rgb(outR, outG, outB)
                }
            }
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }
}

object LutEngine {

    private const val LUT_SIZE = 17

    val builtInLuts: List<CubeLut3D> by lazy {
        listOf(
            generateLut("teal_orange", "Cinematic Teal & Orange", "Cinema") { r, g, b ->
                val luma = 0.299f * r + 0.587f * g + 0.114f * b
                val shadowWeight = (1f - luma).pow(1.4f)
                val highWeight = luma.pow(1.3f)
                val nr = (r - 0.12f * shadowWeight + 0.16f * highWeight).coerceIn(0f, 1f)
                val ng = (g + 0.04f * shadowWeight + 0.03f * highWeight).coerceIn(0f, 1f)
                val nb = (b + 0.18f * shadowWeight - 0.14f * highWeight).coerceIn(0f, 1f)
                Triple(sCurve(nr, 1.15f), sCurve(ng, 1.1f), sCurve(nb, 1.15f))
            },
            generateLut("filmic_warm", "Filmic Warm", "Filmic") { r, g, b ->
                Triple(
                    sCurve((r * 1.07f + 0.02f).coerceIn(0f, 1f), 1.12f),
                    sCurve((g * 1.01f).coerceIn(0f, 1f), 1.1f),
                    sCurve((b * 0.90f).coerceIn(0f, 1f), 1.08f)
                )
            },
            generateLut("filmic_cool", "Filmic Cool", "Filmic") { r, g, b ->
                Triple(
                    sCurve((r * 0.91f).coerceIn(0f, 1f), 1.1f),
                    sCurve((g * 1.01f).coerceIn(0f, 1f), 1.1f),
                    sCurve((b * 1.10f + 0.02f).coerceIn(0f, 1f), 1.12f)
                )
            },
            generateLut("kodak_film", "Kodak-Inspired Film", "Film Stock") { r, g, b ->
                val nr = sCurve((r * 1.06f + 0.015f).coerceIn(0f, 1f), 1.22f)
                val ng = sCurve((g * 1.02f + 0.005f).coerceIn(0f, 1f), 1.18f)
                val nb = sCurve((b * 0.93f + 0.02f).coerceIn(0f, 1f), 1.14f)
                Triple(nr, ng, nb)
            },
            generateLut("vintage_film", "Vintage Film", "Film Stock") { r, g, b ->
                val nr = (0.05f + r * 0.90f + 0.04f * g).coerceIn(0f, 1f)
                val ng = (0.04f + g * 0.88f + 0.03f * r).coerceIn(0f, 1f)
                val nb = (0.06f + b * 0.78f).coerceIn(0f, 1f)
                Triple(nr, ng, nb)
            },
            generateLut("natural_skin", "Natural Skin Tone", "Portrait") { r, g, b ->
                val nr = sCurve((r * 1.02f).coerceIn(0f, 1f), 1.05f)
                val ng = sCurve((g * 1.00f).coerceIn(0f, 1f), 1.04f)
                val nb = sCurve((b * 0.98f).coerceIn(0f, 1f), 1.04f)
                Triple(nr, ng, nb)
            },
            generateLut("desat_cinema", "Desaturated Cinema", "Cinema") { r, g, b ->
                val luma = 0.299f * r + 0.587f * g + 0.114f * b
                val sat = 0.62f
                Triple(
                    sCurve((luma + (r - luma) * sat).coerceIn(0f, 1f), 1.18f),
                    sCurve((luma + (g - luma) * sat).coerceIn(0f, 1f), 1.18f),
                    sCurve((luma + (b - luma) * sat).coerceIn(0f, 1f), 1.18f)
                )
            },
            generateLut("black_white", "Black and White", "Monochrome") { r, g, b ->
                val mono = sCurve((0.299f * r + 0.587f * g + 0.114f * b).coerceIn(0f, 1f), 1.25f)
                Triple(mono, mono, mono)
            },
            generateLut("high_contrast", "High Contrast", "Cinema") { r, g, b ->
                Triple(sCurve(r, 1.45f), sCurve(g, 1.45f), sCurve(b, 1.45f))
            },
            generateLut("soft_film", "Soft Film", "Filmic") { r, g, b ->
                Triple(
                    (0.04f + r * 0.92f).coerceIn(0f, 1f),
                    (0.04f + g * 0.92f).coerceIn(0f, 1f),
                    (0.05f + b * 0.90f).coerceIn(0f, 1f)
                )
            }
        )
    }

    private fun sCurve(x: Float, strength: Float): Float {
        val centered = x - 0.5f
        val curved = 0.5f + centered * strength / (1f + (strength - 1f) * kotlin.math.abs(centered) * 1.8f)
        return curved.coerceIn(0f, 1f)
    }

    private inline fun generateLut(
        id: String,
        name: String,
        category: String,
        transform: (Float, Float, Float) -> Triple<Float, Float, Float>
    ): CubeLut3D {
        val data = FloatArray(LUT_SIZE * LUT_SIZE * LUT_SIZE * 3)
        val maxIdx = (LUT_SIZE - 1).toFloat()
        var ptr = 0
        for (b in 0 until LUT_SIZE) {
            val fb = b / maxIdx
            for (g in 0 until LUT_SIZE) {
                val fg = g / maxIdx
                for (r in 0 until LUT_SIZE) {
                    val fr = r / maxIdx
                    val (or, og, ob) = transform(fr, fg, fb)
                    data[ptr++] = or
                    data[ptr++] = og
                    data[ptr++] = ob
                }
            }
        }
        return CubeLut3D(id = id, name = name, category = category, size = LUT_SIZE, data = data, isBuiltIn = true)
    }

    /**
     * Parses an industry-standard .cube 3D LUT file.
     */
    fun parseCubeFile(inputStream: InputStream, fallbackName: String, fileUri: String? = null): Result<CubeLut3D> {
        return runCatching {
            val reader = BufferedReader(InputStreamReader(inputStream))
            var title = fallbackName
            var lutSize = -1
            val floats = ArrayList<Float>(33 * 33 * 33 * 3)

            reader.useLines { lines ->
                lines.forEach { rawLine ->
                    val line = rawLine.trim()
                    if (line.isEmpty() || line.startsWith("#")) return@forEach
                    when {
                        line.startsWith("TITLE", ignoreCase = true) -> {
                            title = line.substringAfter(" ").trim().trim('"').ifBlank { fallbackName }
                        }
                        line.startsWith("LUT_3D_SIZE", ignoreCase = true) -> {
                            lutSize = line.substringAfter(" ").trim().toIntOrNull()
                                ?: error("Invalid LUT_3D_SIZE")
                        }
                        line.startsWith("DOMAIN_MIN", ignoreCase = true) ||
                            line.startsWith("DOMAIN_MAX", ignoreCase = true) ||
                            line.startsWith("LUT_1D_SIZE", ignoreCase = true) -> Unit
                        else -> {
                            val parts = line.split(Regex("\\s+"))
                            if (parts.size >= 3) {
                                val r = parts[0].toFloatOrNull()
                                val g = parts[1].toFloatOrNull()
                                val b = parts[2].toFloatOrNull()
                                if (r != null && g != null && b != null) {
                                    floats.add(r.coerceIn(0f, 1f))
                                    floats.add(g.coerceIn(0f, 1f))
                                    floats.add(b.coerceIn(0f, 1f))
                                }
                            }
                        }
                    }
                }
            }

            require(lutSize in 2..65) { "Unsupported or missing LUT_3D_SIZE ($lutSize)" }
            val expected = lutSize * lutSize * lutSize * 3
            require(floats.size == expected) {
                "Expected $expected RGB values for ${lutSize}x${lutSize}x${lutSize} LUT, found ${floats.size}"
            }

            CubeLut3D(
                id = "custom_${System.currentTimeMillis()}",
                name = title,
                category = "Imported .cube",
                size = lutSize,
                data = floats.toFloatArray(),
                isBuiltIn = false,
                fileUri = fileUri
            )
        }
    }

    fun exportCubeString(lut: CubeLut3D): String {
        val sb = StringBuilder(lut.size * lut.size * lut.size * 24)
        sb.append("# Exported by CinePro Cinema Camera\n")
        sb.append("TITLE \"${lut.name.replace("\"", "'")}\"\n")
        sb.append("LUT_3D_SIZE ${lut.size}\n")
        sb.append("DOMAIN_MIN 0.0 0.0 0.0\n")
        sb.append("DOMAIN_MAX 1.0 1.0 1.0\n\n")
        var idx = 0
        while (idx + 2 < lut.data.size) {
            sb.append(String.format(java.util.Locale.US, "%.6f %.6f %.6f\n", lut.data[idx], lut.data[idx + 1], lut.data[idx + 2]))
            idx += 3
        }
        return sb.toString()
    }

    fun exportCubeFile(lut: CubeLut3D, outputStream: java.io.OutputStream): Result<Unit> = runCatching {
        outputStream.bufferedWriter().use { writer ->
            writer.write(exportCubeString(lut))
        }
    }

    fun buildGradedCubeLut(
        name: String,
        size: Int = 17,
        exposureEv: Float = 0f,
        contrast: Float = 1f,
        saturation: Float = 1f,
        lift: Float = 0f,
        gamma: Float = 1f,
        gain: Float = 1f,
        redGain: Float = 1f,
        greenGain: Float = 1f,
        blueGain: Float = 1f
    ): CubeLut3D {
        val s = size.coerceIn(8, 33)
        val data = FloatArray(s * s * s * 3)
        val maxIdx = (s - 1).toFloat()
        val invGamma = (1f / gamma.coerceIn(0.4f, 2.2f))
        val expMult = 2.0f.pow(exposureEv)
        var ptr = 0
        for (b in 0 until s) {
            val fb = b / maxIdx
            for (g in 0 until s) {
                val fg = g / maxIdx
                for (r in 0 until s) {
                    var cr = (r / maxIdx) * expMult * redGain * gain + lift
                    var cg = fg * expMult * greenGain * gain + lift
                    var cb = fb * expMult * blueGain * gain + lift

                    cr = ((cr.coerceIn(0f, 1f).pow(invGamma) - 0.5f) * contrast + 0.5f).coerceIn(0f, 1f)
                    cg = ((cg.coerceIn(0f, 1f).pow(invGamma) - 0.5f) * contrast + 0.5f).coerceIn(0f, 1f)
                    cb = ((cb.coerceIn(0f, 1f).pow(invGamma) - 0.5f) * contrast + 0.5f).coerceIn(0f, 1f)

                    val luma = 0.299f * cr + 0.587f * cg + 0.114f * cb
                    data[ptr++] = (luma + (cr - luma) * saturation).coerceIn(0f, 1f)
                    data[ptr++] = (luma + (cg - luma) * saturation).coerceIn(0f, 1f)
                    data[ptr++] = (luma + (cb - luma) * saturation).coerceIn(0f, 1f)
                }
            }
        }
        return CubeLut3D(
            id = "grade_${System.currentTimeMillis()}",
            name = name,
            category = "Custom Grade",
            size = s,
            data = data,
            isBuiltIn = false
        )
    }
}
