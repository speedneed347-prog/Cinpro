package com.example.lut

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import androidx.camera.core.CameraEffect
import androidx.camera.core.SurfaceOutput
import androidx.camera.core.SurfaceProcessor
import androidx.camera.core.SurfaceRequest
import com.example.cameracore.ColorGradingConfig
import com.example.cameracore.VirtualFramingTransform
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executor

class GpuLutSurfaceProcessor(
    private val gradingProvider: () -> ColorGradingConfig,
    private val lutProvider: () -> CubeLut3D?,
    private val framingProvider: () -> VirtualFramingTransform = { VirtualFramingTransform() }
) : SurfaceProcessor {

    private val glThread = HandlerThread("CineProGLProcessor").apply { start() }
    private val glHandler = Handler(glThread.looper)
    val glExecutor: Executor = Executor { runnable -> glHandler.post(runnable) }

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var pbufferSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var program = 0
    private var oesTexId = 0
    private var lutTexId = 0
    private var loadedLutId: String? = null
    private var loadedLutSize: Float = 17f

    private var uTexMatrixLoc = -1
    private var uOesTexLoc = -1
    private var uLutTexLoc = -1
    private var uLutEnabledLoc = -1
    private var uLutSizeLoc = -1
    private var uLutIntensityLoc = -1
    private var uExposureLoc = -1
    private var uContrastLoc = -1
    private var uSaturationLoc = -1
    private var uTempLoc = -1
    private var uTintLoc = -1
    private var uHighlightsLoc = -1
    private var uShadowsLoc = -1
    private var uLiftLoc = -1
    private var uGammaLoc = -1
    private var uGainLoc = -1
    private var uRgbGainLoc = -1
    private var uSharpnessLoc = -1
    private var uFlipLoc = -1
    private var uFrameTransformLoc = -1
    private var uVignetteLoc = -1
    private var uFilmGrainLoc = -1
    private var uHalationLoc = -1
    private var uFrameSeedLoc = -1
    private var frameCounter = 0f

    private val outputSurfaces = mutableMapOf<SurfaceOutput, Pair<Surface, EGLSurface>>()
    private val texMatrix = FloatArray(16)
    private val surfaceTransformMatrix = FloatArray(16)

    private val quadVertices: FloatBuffer = ByteBuffer.allocateDirect(16 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .put(
            floatArrayOf(
                -1f, -1f, 0f, 0f,
                1f, -1f, 1f, 0f,
                -1f, 1f, 0f, 1f,
                1f, 1f, 1f, 1f
            )
        ).apply { position(0) }

    init {
        glHandler.post { initGl() }
    }

    fun createCameraEffect(targets: Int): CameraEffect {
        return object : CameraEffect(
            targets,
            glExecutor,
            this,
            { /* error logged safely */ }
        ) {}
    }

    override fun onInputSurface(request: SurfaceRequest) {
        glHandler.post {
            val res = request.resolution
            val st = SurfaceTexture(oesTexId).apply {
                setDefaultBufferSize(res.width, res.height)
            }
            val inputSurface = Surface(st)
            st.setOnFrameAvailableListener({ texture ->
                renderFrame(texture)
            }, glHandler)

            request.provideSurface(inputSurface, glExecutor) {
                st.setOnFrameAvailableListener(null)
                st.release()
                inputSurface.release()
            }
        }
    }

    override fun onOutputSurface(surfaceOutput: SurfaceOutput) {
        glHandler.post {
            val surface = surfaceOutput.getSurface(glExecutor) {
                glHandler.post {
                    outputSurfaces.remove(surfaceOutput)?.let { (_, eglSurf) ->
                        if (eglSurf != EGL14.EGL_NO_SURFACE) {
                            EGL14.eglDestroySurface(eglDisplay, eglSurf)
                        }
                    }
                    surfaceOutput.close()
                }
            }
            val eglSurf = EGL14.eglCreateWindowSurface(
                eglDisplay,
                eglConfig,
                surface,
                intArrayOf(EGL14.EGL_NONE),
                0
            )
            outputSurfaces[surfaceOutput] = surface to eglSurf
        }
    }

    private fun renderFrame(st: SurfaceTexture) {
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) return
        EGL14.eglMakeCurrent(eglDisplay, pbufferSurface, pbufferSurface, eglContext)
        st.updateTexImage()
        st.getTransformMatrix(texMatrix)

        val grading = gradingProvider()
        val framing = framingProvider()
        val lut = if (grading.lutEnabled) lutProvider() else null
        if (lut != null && lut.id != loadedLutId) {
            uploadLutTexture(lut)
        }

        for ((surfaceOut, pair) in outputSurfaces) {
            val eglSurf = pair.second
            if (eglSurf == EGL14.EGL_NO_SURFACE) continue
            EGL14.eglMakeCurrent(eglDisplay, eglSurf, eglSurf, eglContext)

            surfaceOut.updateTransformMatrix(surfaceTransformMatrix, texMatrix)
            val size = surfaceOut.size
            GLES20.glViewport(0, 0, size.width, size.height)
            GLES20.glUseProgram(program)

            GLES20.glUniformMatrix4fv(uTexMatrixLoc, 1, false, surfaceTransformMatrix, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
            GLES20.glUniform1i(uOesTexLoc, 0)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTexId)
            GLES20.glUniform1i(uLutTexLoc, 1)

            GLES20.glUniform1f(uLutEnabledLoc, if (lut != null) 1f else 0f)
            GLES20.glUniform1f(uLutSizeLoc, loadedLutSize)
            GLES20.glUniform1f(uLutIntensityLoc, grading.lutIntensity.coerceIn(0f, 1f))
            GLES20.glUniform1f(uExposureLoc, grading.exposureEv)
            GLES20.glUniform1f(uContrastLoc, grading.contrast)
            GLES20.glUniform1f(uSaturationLoc, grading.saturation)
            GLES20.glUniform1f(uTempLoc, grading.temperature)
            GLES20.glUniform1f(uTintLoc, grading.tint)
            GLES20.glUniform1f(uHighlightsLoc, grading.highlights)
            GLES20.glUniform1f(uShadowsLoc, grading.shadows)
            GLES20.glUniform1f(uLiftLoc, grading.lift)
            GLES20.glUniform1f(uGammaLoc, grading.gamma.coerceIn(0.4f, 2.2f))
            GLES20.glUniform1f(uGainLoc, grading.gain.coerceIn(0.5f, 1.8f))
            GLES20.glUniform3f(uRgbGainLoc, grading.redGain, grading.greenGain, grading.blueGain)
            GLES20.glUniform1f(uSharpnessLoc, grading.sharpness.coerceIn(0f, 1f))
            GLES20.glUniform2f(
                uFlipLoc,
                if (grading.flipHorizontal) 1f else 0f,
                if (grading.flipVertical) 1f else 0f
            )
            if (framing.active) {
                GLES20.glUniform4f(
                    uFrameTransformLoc,
                    framing.panX,
                    framing.panY,
                    framing.cropScale.coerceIn(1.0f, 1.6f),
                    framing.rollCorrectionRad
                )
            } else {
                GLES20.glUniform4f(uFrameTransformLoc, 0f, 0f, 1f, 0f)
            }
            frameCounter = (frameCounter + 1f) % 1000f
            GLES20.glUniform1f(uVignetteLoc, grading.vignetteIntensity.coerceIn(0f, 1f))
            GLES20.glUniform1f(uFilmGrainLoc, grading.filmGrainIntensity.coerceIn(0f, 1f))
            GLES20.glUniform1f(uHalationLoc, grading.halationIntensity.coerceIn(0f, 1f))
            GLES20.glUniform1f(uFrameSeedLoc, frameCounter * 0.137f)

            quadVertices.position(0)
            GLES20.glEnableVertexAttribArray(0)
            GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 16, quadVertices)
            quadVertices.position(2)
            GLES20.glEnableVertexAttribArray(1)
            GLES20.glVertexAttribPointer(1, 2, GLES20.GL_FLOAT, false, 16, quadVertices)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            EGL14.eglSwapBuffers(eglDisplay, eglSurf)
        }
    }

    private fun uploadLutTexture(lut: CubeLut3D) {
        val bmp = lut.toTiledBitmap()
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTexId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        bmp.recycle()
        loadedLutId = lut.id
        loadedLutSize = lut.size.toFloat()
    }

    private fun initGl() {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) return
        val version = IntArray(2)
        if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
            eglDisplay = EGL14.EGL_NO_DISPLAY
            return
        }

        val configAttribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] == 0) {
            return
        }
        eglConfig = configs[0] ?: return

        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, eglConfig, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        if (eglContext == EGL14.EGL_NO_CONTEXT) return

        val pbufAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        pbufferSurface = EGL14.eglCreatePbufferSurface(eglDisplay, eglConfig, pbufAttribs, 0)
        if (pbufferSurface == EGL14.EGL_NO_SURFACE) return
        EGL14.eglMakeCurrent(eglDisplay, pbufferSurface, pbufferSurface, eglContext)

        val texIds = IntArray(2)
        GLES20.glGenTextures(2, texIds, 0)
        oesTexId = texIds[0]
        lutTexId = texIds[1]

        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)

        program = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        uTexMatrixLoc = GLES20.glGetUniformLocation(program, "uTexMatrix")
        uOesTexLoc = GLES20.glGetUniformLocation(program, "uOesTex")
        uLutTexLoc = GLES20.glGetUniformLocation(program, "uLutTex")
        uLutEnabledLoc = GLES20.glGetUniformLocation(program, "uLutEnabled")
        uLutSizeLoc = GLES20.glGetUniformLocation(program, "uLutSize")
        uLutIntensityLoc = GLES20.glGetUniformLocation(program, "uLutIntensity")
        uExposureLoc = GLES20.glGetUniformLocation(program, "uExposure")
        uContrastLoc = GLES20.glGetUniformLocation(program, "uContrast")
        uSaturationLoc = GLES20.glGetUniformLocation(program, "uSaturation")
        uTempLoc = GLES20.glGetUniformLocation(program, "uTemp")
        uTintLoc = GLES20.glGetUniformLocation(program, "uTint")
        uHighlightsLoc = GLES20.glGetUniformLocation(program, "uHighlights")
        uShadowsLoc = GLES20.glGetUniformLocation(program, "uShadows")
        uLiftLoc = GLES20.glGetUniformLocation(program, "uLift")
        uGammaLoc = GLES20.glGetUniformLocation(program, "uGamma")
        uGainLoc = GLES20.glGetUniformLocation(program, "uGain")
        uRgbGainLoc = GLES20.glGetUniformLocation(program, "uRgbGain")
        uSharpnessLoc = GLES20.glGetUniformLocation(program, "uSharpness")
        uFlipLoc = GLES20.glGetUniformLocation(program, "uFlip")
        uFrameTransformLoc = GLES20.glGetUniformLocation(program, "uFrameTransform")
        uVignetteLoc = GLES20.glGetUniformLocation(program, "uVignette")
        uFilmGrainLoc = GLES20.glGetUniformLocation(program, "uFilmGrain")
        uHalationLoc = GLES20.glGetUniformLocation(program, "uHalation")
        uFrameSeedLoc = GLES20.glGetUniformLocation(program, "uFrameSeed")
    }

    private fun buildProgram(vsSource: String, fsSource: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsSource)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsSource)
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glBindAttribLocation(prog, 0, "aPosition")
        GLES20.glBindAttribLocation(prog, 1, "aTexCoord")
        GLES20.glLinkProgram(prog)
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        return shader
    }

    fun release() {
        glHandler.post {
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(
                    eglDisplay,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT
                )
            }
            outputSurfaces.values.forEach { (_, eglSurf) ->
                if (eglSurf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurf)
            }
            outputSurfaces.clear()
            if (pbufferSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, pbufferSurface)
            if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglReleaseThread()
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) EGL14.eglTerminate(eglDisplay)
            pbufferSurface = EGL14.EGL_NO_SURFACE
            eglContext = EGL14.EGL_NO_CONTEXT
            eglDisplay = EGL14.EGL_NO_DISPLAY
            glThread.quitSafely()
        }
    }

    companion object {
        private const val VERTEX_SHADER = """
            attribute vec2 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vScreenCoord;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vScreenCoord = aTexCoord;
            }
        """

        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vScreenCoord;
            uniform mat4 uTexMatrix;
            uniform samplerExternalOES uOesTex;
            uniform sampler2D uLutTex;
            uniform float uLutEnabled;
            uniform float uLutSize;
            uniform float uLutIntensity;
            uniform float uExposure;
            uniform float uContrast;
            uniform float uSaturation;
            uniform float uTemp;
            uniform float uTint;
            uniform float uHighlights;
            uniform float uShadows;
            uniform float uLift;
            uniform float uGamma;
            uniform float uGain;
            uniform vec3 uRgbGain;
            uniform float uSharpness;
            uniform vec2 uFlip;
            uniform vec4 uFrameTransform;
            uniform float uVignette;
            uniform float uFilmGrain;
            uniform float uHalation;
            uniform float uFrameSeed;

            vec3 sampleLut3D(vec3 color, float size) {
                float slice = color.b * (size - 1.0);
                float slice0 = floor(slice);
                float slice1 = min(size - 1.0, slice0 + 1.0);
                float frac = slice - slice0;

                float width = size * size;
                float u0 = (slice0 * size + 0.5 + color.r * (size - 1.0)) / width;
                float u1 = (slice1 * size + 0.5 + color.r * (size - 1.0)) / width;
                float v = (0.5 + color.g * (size - 1.0)) / size;

                vec3 c0 = texture2D(uLutTex, vec2(u0, v)).rgb;
                vec3 c1 = texture2D(uLutTex, vec2(u1, v)).rgb;
                return mix(c0, c1, frac);
            }

            void main() {
                vec2 screenUv = vScreenCoord;
                if (uFrameTransform.z > 1.001 || abs(uFrameTransform.x) > 0.0005 || abs(uFrameTransform.y) > 0.0005 || abs(uFrameTransform.w) > 0.0005) {
                    vec2 centered = screenUv - vec2(0.5, 0.5);
                    if (abs(uFrameTransform.w) > 0.0005) {
                        float cR = cos(uFrameTransform.w);
                        float sR = sin(uFrameTransform.w);
                        centered = vec2(centered.x * cR - centered.y * sR, centered.x * sR + centered.y * cR);
                    }
                    screenUv = vec2(0.5, 0.5) + (centered / max(uFrameTransform.z, 1.0)) + vec2(uFrameTransform.x, -uFrameTransform.y);
                    screenUv = clamp(screenUv, 0.001, 0.999);
                }

                vec2 uv = (uTexMatrix * vec4(screenUv, 0.0, 1.0)).xy;
                if (uFlip.x > 0.5) uv.x = 1.0 - uv.x;
                if (uFlip.y > 0.5) uv.y = 1.0 - uv.y;
                vec4 tex = texture2D(uOesTex, uv);
                vec3 c = tex.rgb;

                // Subtle GPU edge sharpness boost when enabled
                if (uSharpness > 0.01) {
                    vec2 step = vec2(0.0015, 0.0015);
                    vec3 blur = (
                        texture2D(uOesTex, uv + vec2(step.x, 0.0)).rgb +
                        texture2D(uOesTex, uv - vec2(step.x, 0.0)).rgb +
                        texture2D(uOesTex, uv + vec2(0.0, step.y)).rgb +
                        texture2D(uOesTex, uv - vec2(0.0, step.y)).rgb
                    ) * 0.25;
                    c = clamp(c + (c - blur) * (uSharpness * 1.4), 0.0, 1.0);
                }

                // Exposure & RGB channel balance
                c *= pow(2.0, uExposure);
                c *= uRgbGain;

                // Temperature & Tint
                c.r += uTemp * 0.12;
                c.b -= uTemp * 0.12;
                c.g += uTint * 0.10;

                // Highlights & Shadows
                float luma = dot(c, vec3(0.299, 0.587, 0.114));
                c += uShadows * 0.25 * (1.0 - smoothstep(0.0, 0.5, luma));
                c += uHighlights * 0.25 * smoothstep(0.5, 1.0, luma);

                // Lift / Gamma / Gain
                c = clamp(c * uGain + vec3(uLift), 0.0001, 1.0);
                c = pow(c, vec3(1.0 / max(uGamma, 0.4)));

                // Contrast
                c = (c - 0.5) * uContrast + 0.5;

                // Saturation
                float g = dot(c, vec3(0.299, 0.587, 0.114));
                c = mix(vec3(g), c, uSaturation);
                c = clamp(c, 0.0, 1.0);

                // 3D LUT Lookup
                if (uLutEnabled > 0.5) {
                    vec3 lutColor = sampleLut3D(c, uLutSize);
                    c = mix(c, lutColor, uLutIntensity);
                }

                // Warm cinema halation highlight rolloff
                if (uHalation > 0.01) {
                    float hiLuma = smoothstep(0.72, 1.0, dot(c, vec3(0.299, 0.587, 0.114)));
                    c += vec3(0.22, 0.07, 0.02) * hiLuma * uHalation;
                }

                // Optical lens vignette
                if (uVignette > 0.01) {
                    float d = distance(vScreenCoord, vec2(0.5, 0.5));
                    float vig = smoothstep(0.35, 0.85, d);
                    c *= (1.0 - vig * uVignette * 0.72);
                }

                // Subtle organic 35mm film grain
                if (uFilmGrain > 0.01) {
                    float noise = fract(sin(dot(vScreenCoord * (120.0 + uFrameSeed), vec2(12.9898, 78.233))) * 43758.5453);
                    c += (noise - 0.5) * (uFilmGrain * 0.09);
                }

                gl_FragColor = vec4(clamp(c, 0.0, 1.0), tex.a);
            }
        """
    }
}
