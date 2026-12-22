@file:Suppress("DEPRECATION") // Movie provides animated GIF decoding on Android 5.

package com.milkdrop.visualizer.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Movie
import android.graphics.PorterDuff
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES11Ext.GL_TEXTURE_BINDING_EXTERNAL_OES
import android.opengl.GLES30.*
import android.opengl.GLUtils
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.Keep
import com.milkdrop.visualizer.settings.AppSettings
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** GL resources belong to the preset renderer. LibVLC's surface attachment runs on the main thread. */
@Keep
internal class AnimatedPresetTexture private constructor(
    private val file: File,
    private val movie: Movie?,
    private val webp: WebpTexture?,
    @JvmField val width: Int,
    @JvmField val height: Int,
) {
    @JvmField val textureId = newTexture(GL_TEXTURE_2D)
    private val isVideo = movie == null && webp == null
    private var oesTexture = 0
    private var framebuffer = 0
    private var program = 0
    private var transformLocation = -1
    private var source: SurfaceTexture? = null
    private var playback: VideoTexturePlayback? = null // Main thread only.
    private var requestedDecoder: VideoTextureDecoder? = null // GL thread only.
    private var bitmap: Bitmap? = null
    private val transform = FloatArray(16)
    private val framePending = AtomicBoolean()
    private val closed = AtomicBoolean()
    private var failed = false
    private val startedAt = SystemClock.uptimeMillis()
    private var lastGifTime = -1
    @Volatile private var lastUse = SystemClock.uptimeMillis()
    private fun initialize() {
        check(textureId != 0)
        val oldTexture = intValue(GL_TEXTURE_BINDING_2D)
        try {
            glBindTexture(GL_TEXTURE_2D, textureId)
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE,
                ByteBuffer.allocateDirect(width * height * 4))
            glGenerateMipmap(GL_TEXTURE_2D)
        } finally {
            glBindTexture(GL_TEXTURE_2D, oldTexture)
        }
        if (!isVideo) {
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            update()
            return
        }

        oesTexture = newTexture(GL_TEXTURE_EXTERNAL_OES)
        check(oesTexture != 0)
        program = videoProgram()
        transformLocation = glGetUniformLocation(program, "transform")
        framebuffer = IntArray(1).also { glGenFramebuffers(1, it, 0) }[0]
        check(framebuffer != 0)
        val previous = intValue(GL_DRAW_FRAMEBUFFER_BINDING)
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer)
        try {
            glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, textureId, 0)
            check(glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE)
        } finally {
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, previous)
        }
        source = SurfaceTexture(oesTexture).apply {
            setDefaultBufferSize(width, height)
            setOnFrameAvailableListener({
                framePending.set(true)
                playback?.onFrame()
            }, main)
        }
        refreshDecoder()
    }

    private fun refreshDecoder() {
        val decoder = preferredDecoder
        if (requestedDecoder == decoder) return
        requestedDecoder = decoder
        main.post {
            val video = source
            if (closed.get() || video == null || decoder != preferredDecoder) return@post
            val current = playback ?: VideoTexturePlayback(checkNotNull(appContext), file, video, width) {
                SystemClock.uptimeMillis() - lastUse < 1500
            }.also { playback = it }
            current.restart(decoder)
        }
    }

    fun update() {
        if (closed.get() || failed) return
        if (isVideo) {
            lastUse = SystemClock.uptimeMillis()
            refreshDecoder()
        }
        try {
            val frame = bitmap
            if (frame != null) {
                val elapsed = SystemClock.uptimeMillis() - startedAt
                val gif = movie
                if (gif != null) {
                    val time = (elapsed % gif.duration().coerceAtLeast(1)).toInt()
                    if (lastGifTime >= 0 && time >= lastGifTime && time - lastGifTime < 16) return
                    lastGifTime = time
                    val canvas = Canvas(frame)
                    canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                    canvas.scale(width.toFloat() / gif.width(), height.toFloat() / gif.height())
                    gif.setTime(time)
                    gif.draw(canvas, 0f, 0f)
                } else if (webp?.draw(frame, elapsed) != true) return
                val previous = intValue(GL_TEXTURE_BINDING_2D)
                glBindTexture(GL_TEXTURE_2D, textureId)
                try {
                    GLUtils.texSubImage2D(GL_TEXTURE_2D, 0, 0, 0, frame)
                    glGenerateMipmap(GL_TEXTURE_2D)
                }
                finally { glBindTexture(GL_TEXTURE_2D, previous) }
            } else if (framePending.getAndSet(false)) {
                val video = source ?: return
                blitVideo(video)
            }
        } catch (e: RuntimeException) {
            failed = true
            Log.w(TAG, "Texture frame update failed", e)
            if (isVideo) main.post(::closePlayback)
        }
    }

    private fun blitVideo(video: SurfaceTexture) {
        val active = intValue(GL_ACTIVE_TEXTURE)
        glActiveTexture(GL_TEXTURE0)
        val previousTexture = intValue(GL_TEXTURE_BINDING_EXTERNAL_OES)
        val previous2dTexture = intValue(GL_TEXTURE_BINDING_2D)
        val previousSampler = intValue(GL_SAMPLER_BINDING)
        val previousProgram = intValue(GL_CURRENT_PROGRAM)
        val previousFramebuffer = intValue(GL_DRAW_FRAMEBUFFER_BINDING)
        val viewport = IntArray(4).also { glGetIntegerv(GL_VIEWPORT, it, 0) }
        val colorMask = BooleanArray(4).also { glGetBooleanv(GL_COLOR_WRITEMASK, it, 0) }
        val enabled = rasterTests.filter(::glIsEnabled)
        try {
            video.updateTexImage()
            video.getTransformMatrix(transform)
            enabled.forEach(::glDisable)
            glColorMask(true, true, true, true)
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer)
            glViewport(0, 0, width, height)
            glUseProgram(program)
            glBindSampler(0, 0)
            glBindTexture(GL_TEXTURE_EXTERNAL_OES, oesTexture)
            glUniformMatrix4fv(transformLocation, 1, false, transform, 0)
            glDrawArrays(GL_TRIANGLES, 0, 3)
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, previousFramebuffer)
            glBindTexture(GL_TEXTURE_2D, textureId)
            glGenerateMipmap(GL_TEXTURE_2D)
        } finally {
            glBindTexture(GL_TEXTURE_2D, previous2dTexture)
            glBindTexture(GL_TEXTURE_EXTERNAL_OES, previousTexture)
            glBindSampler(0, previousSampler)
            glActiveTexture(active)
            glUseProgram(previousProgram)
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, previousFramebuffer)
            glViewport(viewport[0], viewport[1], viewport[2], viewport[3])
            glColorMask(colorMask[0], colorMask[1], colorMask[2], colorMask[3])
            enabled.forEach(::glEnable)
        }
    }

    private fun closePlayback() {
        playback?.close()
        playback = null
    }

    fun close(deleteGl: Boolean) {
        if (!closed.compareAndSet(false, true)) return
        bitmap?.recycle()
        bitmap = null
        if (isVideo) {
            main.post {
                try { closePlayback() }
                finally {
                    source?.release()
                    source = null
                    streams.decrementAndGet()
                }
            }
        }
        if (!deleteGl) return
        if (textureId != 0) glDeleteTextures(1, intArrayOf(textureId), 0)
        if (oesTexture != 0) glDeleteTextures(1, intArrayOf(oesTexture), 0)
        if (program != 0) glDeleteProgram(program)
        if (framebuffer != 0) glDeleteFramebuffers(1, intArrayOf(framebuffer), 0)
    }

    companion object {
        private const val TAG = "AnimatedPresetTexture"
        private const val VIDEO_SIZE = 512
        private const val MAX_VIDEO_STREAMS = 4
        private val streams = AtomicInteger()
        private val main = Handler(Looper.getMainLooper())
        private val rasterTests = intArrayOf(GL_BLEND, GL_SCISSOR_TEST, GL_CULL_FACE, GL_DEPTH_TEST,
            GL_STENCIL_TEST, GL_RASTERIZER_DISCARD)
        @Volatile private var appContext: Context? = null
        @Volatile var preferredDecoder = VideoTextureDecoder.AUTOMATIC

        fun initialize(context: Context) {
            appContext = context.applicationContext
            preferredDecoder = AppSettings(context).videoTextureDecoder
        }

        private fun decodeGif(file: File): Movie? {
            if (file.length() !in 1..(16L * 1024 * 1024)) return null
            return runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                if (bounds.outWidth in 1..2048 && bounds.outHeight in 1..2048)
                    file.inputStream().use(Movie::decodeStream)?.takeIf { it.width() > 0 && it.height() > 0 }
                else null
            }.getOrNull()
        }

        @JvmStatic fun open(path: String): AnimatedPresetTexture? {
            val file = File(path)
            val movie = if (file.extension.equals("gif", true)) {
                decodeGif(file) ?: file.siblings { it.extension.equals("gif", true) }
                    .shuffled().take(2).firstNotNullOfOrNull(::decodeGif) ?: return null
            } else null
            val webp = if (file.extension.equals("webp", true)) WebpTexture.open(file) ?: return null else null
            if (movie == null && webp == null && streams.incrementAndGet() > MAX_VIDEO_STREAMS) {
                streams.decrementAndGet()
                return null
            }
            val scale = if (movie == null) 1f else minOf(1f, 1024f / maxOf(movie.width(), movie.height()))
            val texture = AnimatedPresetTexture(file, movie, webp,
                movie?.let { (it.width() * scale).toInt().coerceAtLeast(1) } ?: webp?.width ?: VIDEO_SIZE,
                movie?.let { (it.height() * scale).toInt().coerceAtLeast(1) } ?: webp?.height ?: VIDEO_SIZE)
            return try {
                texture.initialize()
                texture
            } catch (e: RuntimeException) {
                texture.close(true)
                Log.w(TAG, "Unable to initialize texture ${file.name}", e)
                null
            }
        }

        private fun intValue(name: Int) = IntArray(1).also { glGetIntegerv(name, it, 0) }[0]

        private fun newTexture(target: Int): Int {
            val binding = if (target == GL_TEXTURE_2D) GL_TEXTURE_BINDING_2D else GL_TEXTURE_BINDING_EXTERNAL_OES
            val old = intValue(binding)
            val id = IntArray(1).also { glGenTextures(1, it, 0) }[0]
            glBindTexture(target, id)
            glTexParameteri(target, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
            glTexParameteri(target, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexParameteri(target, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
            glTexParameteri(target, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
            glBindTexture(target, old)
            return id
        }

        private fun videoProgram(): Int {
            val program = glCreateProgram()
            try {
                val stages = listOf(
                    GL_VERTEX_SHADER to """#version 300 es
                        out highp vec2 uv;
                        uniform mat4 transform;
                        void main() {
                            vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                            uv = (transform * vec4(p.x, 1.0 - p.y, 0.0, 1.0)).xy;
                            gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
                        }
                    """.trimIndent(),
                    GL_FRAGMENT_SHADER to """#version 300 es
                        #extension GL_OES_EGL_image_external_essl3 : require
                        precision mediump float;
                        uniform samplerExternalOES image;
                        in highp vec2 uv;
                        out vec4 color;
                        void main() { color = texture(image, uv); }
                    """.trimIndent(),
                )
                for ((type, code) in stages) {
                    val shader = glCreateShader(type)
                    try {
                        glShaderSource(shader, code)
                        glCompileShader(shader)
                        val ok = IntArray(1)
                        glGetShaderiv(shader, GL_COMPILE_STATUS, ok, 0)
                        check(ok[0] != 0) { glGetShaderInfoLog(shader) }
                        glAttachShader(program, shader)
                    } finally { glDeleteShader(shader) }
                }
                glLinkProgram(program)
                val ok = IntArray(1)
                glGetProgramiv(program, GL_LINK_STATUS, ok, 0)
                check(ok[0] != 0) { glGetProgramInfoLog(program) }
                return program
            } catch (e: RuntimeException) {
                glDeleteProgram(program)
                throw e
            }
        }
    }
}
