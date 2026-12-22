package com.milkdrop.visualizer.render

import android.graphics.Bitmap
import android.opengl.GLES30.*
import android.opengl.GLUtils
import android.util.Log
import kotlin.math.roundToInt

/** Uses the same final framebuffer for the screen and encoder. Owned by the render thread. */
internal class VisualPresentation {
    private var program = 0
    private var programFailed = false
    private var extentUniform = -1
    private var sampleTransformUniform = -1
    private var opacityUniform = -1
    private var hdrUniform = -1
    private var patternUniform = -1
    val renderWidth get() = windowWidth
    val renderHeight get() = windowHeight
    private var offsetUniform = -1
    private var sceneTexture = 0
    private var sceneFramebuffer = 0
    private var sceneWidth = 0
    private var sceneHeight = 0
    private var sceneFailed = false
    private var sceneHdr = false
    private var hdrFeedbackBits = 0
    private var castFramebuffer = 0
    private var castTexture = 0
    private val sampleTransform = FloatArray(4)
    private val windowDrawBuffer = intArrayOf(GL_BACK)

    private var trackTexture = 0
    private var trackAspect = 1f
    private var trackStartedAt = 0L
    private var windowWidth = 0
    private var windowHeight = 0

    fun setTrack(bitmap: Bitmap?, now: Long) {
        clearTrack()
        if (bitmap == null) return
        try {
            if (!prepareProgram()) return
            trackAspect = bitmap.width.toFloat() / bitmap.height
            trackTexture = newTexture()
            GLUtils.texImage2D(GL_TEXTURE_2D, 0, bitmap, 0)
            trackStartedAt = now
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not upload the track overlay", e)
            clearTrack()
        } finally {
            glBindTexture(GL_TEXTURE_2D, 0)
            bitmap.recycle()
        }
    }

    fun prepareFrame(handle: Long, width: Int, height: Int, resolutionScale: Float, hdr: Boolean): Int {
        val scaledWidth = (width * resolutionScale).roundToInt().coerceAtLeast(1)
        val scaledHeight = (height * resolutionScale).roundToInt().coerceAtLeast(1)
        val target = if ((hdr || scaledWidth != width || scaledHeight != height) && prepareProgram()) {
            ensureScene(scaledWidth, scaledHeight, hdr)
        } else 0
        val renderWidth = if (target == 0) width else scaledWidth
        val renderHeight = if (target == 0) height else scaledHeight
        if (renderWidth != windowWidth || renderHeight != windowHeight) {
            ProjectMBridge.nativeSetWindowSize(handle, renderWidth, renderHeight)
            windowWidth = renderWidth
            windowHeight = renderHeight
        }
        return target
    }

    fun render(handle: Long, width: Int, height: Int, target: Int, now: Long,
               hdr: HdrCalibration?, pattern: Boolean) {
        ProjectMBridge.nativeRenderFrame(handle, target, if (target != 0) hdrFeedbackBits else 0)
        if (trackTexture != 0) drawTrack(handle, target, windowWidth, windowHeight, now)
        if (target != 0) drawScene(width, height, hdr, pattern)
    }

    private fun drawTrack(handle: Long, target: Int, width: Int, height: Int, now: Long) {
        val elapsed = (now - trackStartedAt) / 1_000_000_000f
        val progress = ((elapsed - 0.4f) / (TRACK_SECONDS - 0.4f)).coerceIn(0f, 1f)
        val eased = progress * progress * (3f - 2f * progress)
        val scale = 1f - 0.36f * eased
        val pixelWidth = minOf(width * 0.82f, height * 0.56f * trackAspect, height * 1.03f) * scale
        val pixelHeight = pixelWidth / trackAspect
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, target)
        glViewport(0, 0, width, height)
        glEnable(GL_BLEND)
        glBlendEquation(GL_FUNC_ADD)
        glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA) // Android bitmaps use premultiplied alpha.
        // Android bitmap rows begin at the top. Flip only the sampled coordinates.
        setSampleTransform(1f, 0f, 0f, -1f)
        drawQuad(trackTexture, pixelWidth / width, pixelHeight / height, (elapsed / 0.42f).coerceIn(0f, 1f))
        if (elapsed >= TRACK_SECONDS) {
            // Write the last position into the feedback textures of both presets during a blend.
            ProjectMBridge.nativeBurnTexture(handle, trackTexture,
                pixelWidth.roundToInt().coerceAtLeast(1), -pixelHeight.roundToInt().coerceAtLeast(1))
            clearTrack()
        }
        glDisable(GL_BLEND)
    }

    private fun drawScene(width: Int, height: Int, hdr: HdrCalibration?, pattern: Boolean) {
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glDrawBuffers(1, windowDrawBuffer, 0)
        glViewport(0, 0, width, height)
        glDisable(GL_BLEND)
        setSampleTransform(1f, 0f, 0f, 1f)
        drawQuad(sceneTexture, 1f, 1f, 1f, hdr = hdr, pattern = pattern)
    }

    private fun setSampleTransform(xx: Float, yx: Float, xy: Float, yy: Float) {
        sampleTransform[0] = xx
        sampleTransform[1] = yx
        sampleTransform[2] = xy
        sampleTransform[3] = yy
    }

    private fun drawQuad(texture: Int, halfWidth: Float, halfHeight: Float, opacity: Float,
                         offsetX: Float = 0f, offsetY: Float = 0f, hdr: HdrCalibration? = null, pattern: Boolean = false) {
        glDisable(GL_SCISSOR_TEST)
        glDisable(GL_CULL_FACE)
        glDisable(GL_DEPTH_TEST)
        glColorMask(true, true, true, true)
        glUseProgram(program)
        glActiveTexture(GL_TEXTURE0)
        glBindSampler(0, 0)
        glBindTexture(GL_TEXTURE_2D, texture)
        glBindVertexArray(0)
        glUniform2f(extentUniform, halfWidth, halfHeight)
        glUniform2f(offsetUniform, offsetX, offsetY)
        glUniformMatrix2fv(sampleTransformUniform, 1, false, sampleTransform, 0)
        glUniform1f(opacityUniform, opacity)
        glUniform3f(hdrUniform, hdr?.paperWhite?.toFloat() ?: 0f, hdr?.peak?.toFloat() ?: 0f,
            hdr?.compression ?: 1f)
        glUniform1i(patternUniform, if (pattern && hdr != null) 1 else 0)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
        glBindTexture(GL_TEXTURE_2D, 0)
        glUseProgram(0)
    }

    private fun ensureScene(width: Int, height: Int, hdr: Boolean): Int {
        if (sceneWidth == width && sceneHeight == height && sceneHdr == hdr) {
            return if (sceneFailed) 0 else sceneFramebuffer
        }
        releaseScene()
        sceneWidth = width
        sceneHeight = height
        sceneHdr = hdr
        val ids = IntArray(1)
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0)
        glGetFramebufferAttachmentParameteriv(GL_DRAW_FRAMEBUFFER, GL_BACK, GL_FRAMEBUFFER_ATTACHMENT_RED_SIZE, ids, 0)
        val windowBits = if (ids[0] > 8) 10 else 8
        sceneTexture = newTexture()
        glGenFramebuffers(1, ids, 0)
        sceneFramebuffer = ids[0]
        if (hdr && attachSceneColor(sceneTexture, sceneFramebuffer, GL_RGBA16F, GL_HALF_FLOAT)) {
            hdrFeedbackBits = windowBits
            return sceneFramebuffer
        }
        val wideColor = windowBits == 10
        val format = if (wideColor) GL_RGB10_A2 else GL_RGBA8
        val type = if (wideColor) GL_UNSIGNED_INT_2_10_10_10_REV else GL_UNSIGNED_BYTE
        sceneFailed = !attachSceneColor(sceneTexture, sceneFramebuffer, format, type)
        if (!sceneFailed) return sceneFramebuffer
        Log.w(TAG, "Could not create the presentation framebuffer")
        releaseScene()
        return 0
    }

    private fun attachSceneColor(texture: Int, framebuffer: Int, format: Int, type: Int): Boolean {
        if (texture == 0 || framebuffer == 0) return false
        glBindTexture(GL_TEXTURE_2D, texture)
        glTexImage2D(GL_TEXTURE_2D, 0, format, sceneWidth, sceneHeight, 0, GL_RGBA, type, null)
        glBindFramebuffer(GL_FRAMEBUFFER, framebuffer)
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0)
        val complete = glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glBindTexture(GL_TEXTURE_2D, 0)
        return complete
    }

    /** The encoder expects a normalized SDR framebuffer, even when the local scene is float. */
    fun sdrCastFramebuffer(): Int {
        if (hdrFeedbackBits == 0) return sceneFramebuffer
        if (castFramebuffer == 0) {
            castTexture = newTexture()
            castFramebuffer = IntArray(1).also { glGenFramebuffers(1, it, 0) }[0]
            if (!attachSceneColor(castTexture, castFramebuffer, GL_RGBA8, GL_UNSIGNED_BYTE)) {
                releaseCast()
                return 0
            }
        }
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, castFramebuffer)
        glViewport(0, 0, sceneWidth, sceneHeight)
        setSampleTransform(1f, 0f, 0f, 1f)
        drawQuad(sceneTexture, 1f, 1f, 1f)
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0)
        return castFramebuffer
    }

    fun releaseCast() {
        if (castFramebuffer != 0) glDeleteFramebuffers(1, intArrayOf(castFramebuffer), 0)
        if (castTexture != 0) glDeleteTextures(1, intArrayOf(castTexture), 0)
        castFramebuffer = 0
        castTexture = 0
    }

    private fun newTexture(): Int {
        val ids = IntArray(1)
        glGenTextures(1, ids, 0)
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D, ids[0])
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        return ids[0]
    }

    private fun prepareProgram(): Boolean {
        if (program != 0) return true
        if (programFailed) return false
        val vertex = compileShader(GL_VERTEX_SHADER, VERTEX_SHADER)
        val fragment = compileShader(GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        if (vertex != 0 && fragment != 0) {
            program = glCreateProgram()
            glAttachShader(program, vertex)
            glAttachShader(program, fragment)
            glLinkProgram(program)
            val linked = IntArray(1)
            glGetProgramiv(program, GL_LINK_STATUS, linked, 0)
            if (linked[0] == 0) {
                Log.w(TAG, glGetProgramInfoLog(program))
                glDeleteProgram(program)
                program = 0
            } else {
                extentUniform = glGetUniformLocation(program, "extent")
                offsetUniform = glGetUniformLocation(program, "offset")
                sampleTransformUniform = glGetUniformLocation(program, "sampleTransform")
                opacityUniform = glGetUniformLocation(program, "opacity")
                hdrUniform = glGetUniformLocation(program, "hdr")
                patternUniform = glGetUniformLocation(program, "calibrationPattern")
            }
        }
        if (vertex != 0) glDeleteShader(vertex)
        if (fragment != 0) glDeleteShader(fragment)
        programFailed = program == 0
        return !programFailed
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = glCreateShader(type)
        glShaderSource(shader, source)
        glCompileShader(shader)
        val compiled = IntArray(1)
        glGetShaderiv(shader, GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] != 0) return shader
        Log.w(TAG, glGetShaderInfoLog(shader))
        glDeleteShader(shader)
        return 0
    }

    private fun clearTrack() {
        if (trackTexture != 0) glDeleteTextures(1, intArrayOf(trackTexture), 0)
        trackTexture = 0
    }

    private fun releaseScene() {
        releaseCast()
        hdrFeedbackBits = 0
        if (sceneFramebuffer != 0) glDeleteFramebuffers(1, intArrayOf(sceneFramebuffer), 0)
        if (sceneTexture != 0) glDeleteTextures(1, intArrayOf(sceneTexture), 0)
        sceneFramebuffer = 0
        sceneTexture = 0
    }

    fun release() {
        clearTrack()
        windowWidth = 0
        windowHeight = 0
        releaseScene()
        if (program != 0) glDeleteProgram(program)
        program = 0
        programFailed = false
        sceneFailed = false
        sceneWidth = 0
        sceneHeight = 0
    }

    private companion object {
        const val TAG = "VisualPresentation"
        const val TRACK_SECONDS = 4f
        val VERTEX_SHADER = """
            #version 300 es
            uniform vec2 extent;
            uniform vec2 offset;
            out vec2 centered;
            void main() {
                vec2 corner = vec2(float(gl_VertexID % 2), float(gl_VertexID / 2));
                centered = corner - 0.5;
                gl_Position = vec4(2.0 * centered * extent + offset, 0.0, 1.0);
            }
        """.trimIndent()
        val FRAGMENT_SHADER = """
            #version 300 es
            precision highp float;
            in vec2 centered;
            out vec4 color;
            uniform mat2 sampleTransform;
            uniform highp sampler2D image;
            uniform float opacity;
            uniform vec3 hdr;
            uniform bool calibrationPattern;

            vec3 pq(vec3 nits) {
                vec3 p = pow(clamp(nits / 10000.0, 0.0, 1.0), vec3(0.1593017578125));
                return pow((0.8359375 + 18.8515625 * p) / (1.0 + 18.6875 * p), vec3(78.84375));
            }

            vec3 hdrColor(vec3 rgb) {
                // Decode sRGB normally, then extend its tangent above white. The bounded
                // extension keeps large preset outputs from dominating the display curve.
                rgb = mix(clamp(rgb, 0.0, 65504.0), vec3(0.0), isnan(rgb));
                vec3 base = min(rgb, 1.0);
                vec3 linear = mix(base / 12.92, pow((base + 0.055) / 1.055, vec3(2.4)),
                    step(vec3(0.04045), base)) + 2.274882 * max(rgb - 1.0, 0.0);
                float luma = dot(linear, vec3(0.2126, 0.7152, 0.0722));
                float boost = 1.0 + 0.6 * smoothstep(0.5, 1.0, luma);
                vec3 nits = linear * (hdr.x * boost);
                float level = max(max(nits.r, nits.g), nits.b);
                float knee = 0.5 * hdr.x;
                float headroom = max(hdr.y - knee, 1.0);
                float over = max(level - knee, 0.0) / headroom;
                float shape = 1.0 / hdr.z;
                float compressed = knee + headroom * over / pow(1.0 + pow(over, shape), 1.0 / shape);
                // A common gain keeps hue and saturation through the shoulder.
                nits *= min(1.0, compressed / max(level, 0.0001));
                vec3 bt2020 = mat3(
                    0.627404, 0.069097, 0.016391,
                    0.329283, 0.919540, 0.088013,
                    0.043313, 0.011362, 0.895595) * nits;
                return pq(bt2020);
            }

            void main() {
                vec2 uv = sampleTransform * centered + 0.5;
                if (any(lessThan(uv, vec2(0.0))) || any(greaterThan(uv, vec2(1.0)))) {
                    color = vec4(0.0, 0.0, 0.0, 1.0);
                } else {
                    color = texture(image, uv) * opacity;
                    if (hdr.x > 0.0) {
                        color.rgb = hdrColor(color.rgb);
                        if (calibrationPattern) {
                            float band = floor(clamp((uv.x - 0.1) / 0.8, 0.0, 0.999) * 5.0);
                            float nits = band < 3.0 ? hdr.x * (0.18 + band * 0.41)
                                : mix(hdr.x, hdr.y, (band - 2.0) / 2.0);
                            bool inside = uv.x > 0.1 && uv.x < 0.9 && uv.y > 0.55 && uv.y < 0.86;
                            color.rgb = pq(vec3(inside ? nits : hdr.x * 0.04));
                        }
                    }
                }
            }
        """.trimIndent()
    }
}
