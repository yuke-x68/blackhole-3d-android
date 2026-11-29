package com.example.core

import android.content.Context
import android.opengl.GLES30
import android.util.Log
import androidx.annotation.RawRes
import java.nio.ByteBuffer
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Utility helpers for OpenGL ES 3.0 shader compilation, program linking,
 * pre-baked LUT/noise/skybox GPU textures, and HDR HalfFloat / fallback RGBA8 FBOs.
 */
object GlUtils {
    private const val TAG = "GlUtils"

    data class FramebufferTarget(
        val fboId: Int,
        val textureId: Int,
        val width: Int,
        val height: Int,
        val isHalfFloat: Boolean,
    )

    fun loadRawShader(context: Context, @RawRes resId: Int): String {
        return context.resources.openRawResource(resId).bufferedReader().use { it.readText() }
    }

    /**
     * Inserts preprocessor `#define` flags immediately after `#version ...` so the GPU compiler
     * completely strips inactive preset code paths, eliminating register spilling on mobile GPUs.
     */
    fun injectDefines(source: String, vararg defines: String): String {
        if (defines.isEmpty()) return source
        val defineBlock = defines.joinToString(separator = "\n") { "#define $it" }
        val versionIdx = source.indexOf("#version")
        if (versionIdx >= 0) {
            val lineEnd = source.indexOf('\n', versionIdx)
            if (lineEnd >= 0) {
                return source.substring(0, lineEnd + 1) + defineBlock + "\n" + source.substring(lineEnd + 1)
            }
        }
        return "$defineBlock\n$source"
    }

    fun buildProgram(vertexSource: String, fragmentSource: String): Int {
        val vertexShader = compileShader(GLES30.GL_VERTEX_SHADER, vertexSource)
        if (vertexShader == 0) return 0

        val fragmentShader = compileShader(GLES30.GL_FRAGMENT_SHADER, fragmentSource)
        if (fragmentShader == 0) {
            GLES30.glDeleteShader(vertexShader)
            return 0
        }

        val program = GLES30.glCreateProgram()
        if (program == 0) {
            GLES30.glDeleteShader(vertexShader)
            GLES30.glDeleteShader(fragmentShader)
            return 0
        }

        GLES30.glAttachShader(program, vertexShader)
        GLES30.glAttachShader(program, fragmentShader)
        GLES30.glLinkProgram(program)

        val linkStatus = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] == 0) {
            Log.e(TAG, "Program link failed: ${GLES30.glGetProgramInfoLog(program)}")
            GLES30.glDeleteProgram(program)
            GLES30.glDeleteShader(vertexShader)
            GLES30.glDeleteShader(fragmentShader)
            return 0
        }

        GLES30.glDeleteShader(vertexShader)
        GLES30.glDeleteShader(fragmentShader)
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        if (shader == 0) return 0

        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)

        val compiled = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val kind = if (type == GLES30.GL_VERTEX_SHADER) "VERTEX" else "FRAGMENT"
            Log.e(TAG, "$kind shader compile error:\n${GLES30.glGetShaderInfoLog(shader)}")
            GLES30.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    /**
     * Generates a compact, L2-cache-friendly tileable 32x32x32 3D value-noise texture (GL_RG8, 64 KB).
     * Hardware trilinear filtering replaces 8x hash13 + 7x mix ALU ops per octave with 1 texture fetch.
     */
    fun createNoise3DTexture(size: Int = 32): Int {
        val texIds = IntArray(1)
        GLES30.glGenTextures(1, texIds, 0)
        val texId = texIds[0]
        if (texId == 0) return 0

        val totalVoxels = size * size * size
        val base = ByteArray(totalVoxels)
        for (z in 0 until size) {
            for (y in 0 until size) {
                val rowBase = (z * size + y) * size
                for (x in 0 until size) {
                    var h = x * 374761393 + y * 668265263 + z * 2147483647
                    h = (h xor (h ushr 13)) * 1274126177
                    h = h xor (h ushr 16)
                    base[rowBase + x] = (h and 0xFF).toByte()
                }
            }
        }

        val buf = ByteBuffer.allocateDirect(totalVoxels * 2)
        val mask = size - 1
        for (z in 0 until size) {
            val z2 = (z + 23) and mask
            for (y in 0 until size) {
                val y2 = (y + 11) and mask
                val row1 = (z * size + y) * size
                val row2 = (z2 * size + y2) * size
                for (x in 0 until size) {
                    val x2 = (x + 17) and mask
                    buf.put(base[row1 + x])
                    buf.put(base[row2 + x2])
                }
            }
        }
        buf.flip()

        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, texId)
        GLES30.glTexImage3D(
            GLES30.GL_TEXTURE_3D,
            0,
            GLES30.GL_RG8,
            size,
            size,
            size,
            0,
            GLES30.GL_RG,
            GLES30.GL_UNSIGNED_BYTE,
            buf,
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_REPEAT)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, 0)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
        return texId
    }

    /**
     * Computes physical Planck-approximated linear RGB [0..1] for [kelvin] in [900K..22000K].
     */
    fun computeBlackbodyRgb(kelvin: Float): Triple<Float, Float, Float> {
        val clampedK = kelvin.coerceIn(900f, 22000f)
        val t = clampedK / 100.0
        val r: Double
        val g: Double
        val b: Double

        if (t <= 66.0) {
            r = 1.0
            g = (0.390081578769 * ln(max(t, 1.0)) - 0.631841443788).coerceIn(0.0, 1.0)
            b = if (t <= 19.0) {
                0.0
            } else {
                (0.543206789110 * ln(max(t - 10.0, 1.0)) - 1.19625408914).coerceIn(0.0, 1.0)
            }
        } else {
            val tOff = max(t - 60.0, 0.1)
            r = (1.292936186062 * tOff.pow(-0.1332047592)).coerceIn(0.0, 1.0)
            g = (1.129890860895 * tOff.pow(-0.0755148492)).coerceIn(0.0, 1.0)
            b = 1.0
        }

        val coolT = ((clampedK - 850f) / (2150f - 850f)).coerceIn(0f, 1f)
        val coolSmooth = coolT * coolT * (3f - 2f * coolT)
        val fade = 0.24f + 0.76f * coolSmooth

        val linR = (max(r, 1e-5).pow(2.2).toFloat() * fade).coerceIn(0f, 1f)
        val linG = (max(g, 1e-5).pow(2.2).toFloat() * fade).coerceIn(0f, 1f)
        val linB = (max(b, 1e-5).pow(2.2).toFloat() * fade).coerceIn(0f, 1f)
        return Triple(linR, linG, linB)
    }

    /**
     * Generates a 256x1 GL_RGBA8 Blackbody Spectrum LUT (sqrt-encoded linear RGB for precision).
     * Replaces branching + log() + 5x pow() inside raymarch loops with 1 L1-cached texture lookup.
     */
    fun createBlackbodyLutTexture(width: Int = 256): Int {
        val texIds = IntArray(1)
        GLES30.glGenTextures(1, texIds, 0)
        val texId = texIds[0]
        if (texId == 0) return 0

        val buf = ByteBuffer.allocateDirect(width * 4)
        val invDenom = 1f / (width - 1).coerceAtLeast(1)
        for (i in 0 until width) {
            val u = i * invDenom
            val kelvin = 900f + u * 21100f
            val (r, g, b) = computeBlackbodyRgb(kelvin)
            buf.put((sqrt(r).coerceIn(0f, 1f) * 255f).roundToInt().toByte())
            buf.put((sqrt(g).coerceIn(0f, 1f) * 255f).roundToInt().toByte())
            buf.put((sqrt(b).coerceIn(0f, 1f) * 255f).roundToInt().toByte())
            buf.put(255.toByte())
        }
        buf.flip()

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            GLES30.GL_RGBA8,
            width,
            1,
            0,
            GLES30.GL_RGBA,
            GLES30.GL_UNSIGNED_BYTE,
            buf,
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return texId
    }

    /**
     * Pre-bakes the static procedural Milky Way, dark dust lanes, and starfield once onto a
     * mipmapped GL_RGBA8 cubemap (sqrt-encoded HDR [0..4]), turning ~80 hashes/pixel into 1 fetch.
     */
    fun bakeSkyCubemap(
        bakeProgram: Int,
        emptyVaoId: Int,
        faceSize: Int = 512,
        skyVariant: Int = 0,
    ): Int {
        if (bakeProgram == 0 || emptyVaoId == 0) return 0

        val texIds = IntArray(1)
        GLES30.glGenTextures(1, texIds, 0)
        val cubeTexId = texIds[0]
        if (cubeTexId == 0) return 0

        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, cubeTexId)
        for (face in 0 until 6) {
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face,
                0,
                GLES30.GL_RGBA8,
                faceSize,
                faceSize,
                0,
                GLES30.GL_RGBA,
                GLES30.GL_UNSIGNED_BYTE,
                null,
            )
        }
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)

        val fboIds = IntArray(1)
        GLES30.glGenFramebuffers(1, fboIds, 0)
        val tempFbo = fboIds[0]

        val uFaceIndex = GLES30.glGetUniformLocation(bakeProgram, "uFaceIndex")
        val uSkyVariant = GLES30.glGetUniformLocation(bakeProgram, "uSkyVariant")

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, tempFbo)
        GLES30.glViewport(0, 0, faceSize, faceSize)
        GLES30.glUseProgram(bakeProgram)
        GLES30.glBindVertexArray(emptyVaoId)
        GLES30.glUniform1i(uSkyVariant, skyVariant)

        var ok = true
        for (face in 0 until 6) {
            GLES30.glFramebufferTexture2D(
                GLES30.GL_FRAMEBUFFER,
                GLES30.GL_COLOR_ATTACHMENT0,
                GLES30.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face,
                cubeTexId,
                0,
            )
            if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) {
                ok = false
                break
            }
            GLES30.glUniform1i(uFaceIndex, face)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        }

        GLES30.glBindVertexArray(0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glDeleteFramebuffers(1, fboIds, 0)

        if (!ok) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, 0)
            GLES30.glDeleteTextures(1, texIds, 0)
            Log.e(TAG, "Failed to bake sky cubemap variant=$skyVariant")
            return 0
        }

        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, 0)
        return cubeTexId
    }

    fun deleteTexture(texId: Int) {
        if (texId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(texId), 0)
        }
    }

    /**
     * Attempts to allocate a GL_RGBA16F HDR framebuffer target if [preferHalfFloat] is true,
     * automatically falling back to GL_RGBA8 if the device GPU does not support floating-point
     * render targets (e.g., missing EXT_color_buffer_float/half_float).
     */
    fun createFramebuffer(
        width: Int,
        height: Int,
        preferHalfFloat: Boolean,
    ): FramebufferTarget? {
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)

        if (preferHalfFloat) {
            val halfFloatTarget = tryCreateFramebuffer(
                width = safeW,
                height = safeH,
                internalFormat = GLES30.GL_RGBA16F,
                format = GLES30.GL_RGBA,
                type = GLES30.GL_HALF_FLOAT,
                isHalfFloat = true,
            )
            if (halfFloatTarget != null) return halfFloatTarget
            Log.w(TAG, "GL_RGBA16F FBO unsupported on this GPU; falling back to GL_RGBA8.")
        }

        return tryCreateFramebuffer(
            width = safeW,
            height = safeH,
            internalFormat = GLES30.GL_RGBA8,
            format = GLES30.GL_RGBA,
            type = GLES30.GL_UNSIGNED_BYTE,
            isHalfFloat = false,
        )
    }

    private fun tryCreateFramebuffer(
        width: Int,
        height: Int,
        internalFormat: Int,
        format: Int,
        type: Int,
        isHalfFloat: Boolean,
    ): FramebufferTarget? {
        val fboIds = IntArray(1)
        val texIds = IntArray(1)
        GLES30.glGenFramebuffers(1, fboIds, 0)
        GLES30.glGenTextures(1, texIds, 0)

        val fboId = fboIds[0]
        val texId = texIds[0]

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            internalFormat,
            width,
            height,
            0,
            format,
            type,
            null,
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fboId)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER,
            GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D,
            texId,
            0,
        )

        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)

        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            GLES30.glDeleteFramebuffers(1, fboIds, 0)
            GLES30.glDeleteTextures(1, texIds, 0)
            return null
        }

        return FramebufferTarget(
            fboId = fboId,
            textureId = texId,
            width = width,
            height = height,
            isHalfFloat = isHalfFloat,
        )
    }

    fun deleteFramebuffer(target: FramebufferTarget?) {
        if (target == null) return
        GLES30.glDeleteFramebuffers(1, intArrayOf(target.fboId), 0)
        GLES30.glDeleteTextures(1, intArrayOf(target.textureId), 0)
    }
}
