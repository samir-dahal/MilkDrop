package com.milkdrop.visualizer.ambient

import android.opengl.EGL14
import android.opengl.EGL14.EGL_DEFAULT_DISPLAY
import android.opengl.EGL14.EGL_NO_CONTEXT
import android.opengl.EGL14.EGL_NO_DISPLAY
import android.opengl.EGL14.EGL_NO_SURFACE
import android.opengl.EGLConfig
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import com.milkdrop.visualizer.render.MilkDropRenderer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Owns the EGL context for a system wallpaper Surface, which does not belong to a View. */
internal class WallpaperSurface(private val renderer: MilkDropRenderer) {
    private val thread = HandlerThread("milkdrop-wallpaper-gl").apply { start() }
    private val handler = Handler(thread.looper)
    private var display = EGL_NO_DISPLAY
    private var context = EGL_NO_CONTEXT
    private var eglSurface = EGL_NO_SURFACE
    private var initialized = false
    private var window: Surface? = null
    private var width = 0
    private var height = 0
    private var visible = false
    private var rendererStarted = false
    private var frameInterval = 0L
    private var nextFrame = 0L
    private val retryFrame = Runnable { scheduleFrames() }

    private val frames = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!visible || window == null) return
            if (frameInterval == 0L || frameTimeNanos >= nextFrame - VSYNC_SLACK_NANOS) {
                if (!drawFrame()) {
                    if (window?.isValid == true) handler.postDelayed(retryFrame, 250L)
                    return
                }
                nextFrame = if (frameTimeNanos - nextFrame > frameInterval) frameTimeNanos + frameInterval
                    else nextFrame + frameInterval
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun setFrameRate(fps: Int) {
        handler.post {
            val interval = if (fps <= 0) 0L else 1_000_000_000L / fps
            if (interval != frameInterval) {
                frameInterval = interval
                nextFrame = 0L
                scheduleFrames()
            }
        }
    }

    fun resize(surface: Surface, width: Int, height: Int) {
        handler.post {
            if (window !== surface) releaseEgl()
            window = surface
            this.width = width
            this.height = height
            if (rendererStarted) renderer.onSurfaceChanged(null, width, height)
            scheduleFrames()
        }
    }

    fun setVisible(visible: Boolean) {
        handler.post {
            this.visible = visible
            nextFrame = 0
            scheduleFrames()
        }
    }

    fun redraw() {
        handler.post {
            if (visible) scheduleFrames() else drawFrame()
        }
    }

    private fun scheduleFrames() {
        handler.removeCallbacks(retryFrame)
        val vsync = Choreographer.getInstance()
        vsync.removeFrameCallback(frames)
        if (visible && window != null) vsync.postFrameCallback(frames)
    }

    private fun drawFrame(): Boolean {
        val surface = window ?: return false
        if (!surface.isValid || width <= 0 || height <= 0) return false
        return try {
            if (eglSurface == EGL_NO_SURFACE && !initializeEgl(surface)) {
                releaseEgl()
                false
            } else {
                renderer.onDrawFrame(null)
                if (EGL14.eglSwapBuffers(display, eglSurface)) true else {
                    Log.w(TAG, "EGL wallpaper swap failed with ${EGL14.eglGetError()}")
                    releaseEgl()
                    false
                }
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Wallpaper GL rendering stopped", e)
            releaseEgl()
            false
        }
    }

    private fun initializeEgl(surface: Surface): Boolean {
        display = EGL14.eglGetDisplay(EGL_DEFAULT_DISPLAY)
        if (display == EGL_NO_DISPLAY) return false
        initialized = EGL14.eglInitialize(display, IntArray(1), 0, IntArray(1), 0)
        if (!initialized) return false
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val attributes = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, 0x40, // EGL_OPENGL_ES3_BIT_KHR
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_NONE,
        )
        if (!EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) || count[0] == 0) return false
        val config = configs[0] ?: return false
        context = EGL14.eglCreateContext(display, config, EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        if (context == EGL_NO_CONTEXT) return false
        eglSurface = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        if (eglSurface == EGL_NO_SURFACE || !EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) return false
        rendererStarted = true
        renderer.onSurfaceCreated(null, null)
        renderer.onSurfaceChanged(null, width, height)
        return renderer.handle != 0L
    }

    fun destroySurface() {
        val released = CountDownLatch(1)
        if (handler.post {
                try {
                    Choreographer.getInstance().removeFrameCallback(frames)
                    handler.removeCallbacks(retryFrame)
                    window = null
                    releaseEgl()
                } finally {
                    released.countDown()
                }
            }) {
            released.await(SURFACE_RELEASE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        }
    }

    fun close() {
        destroySurface()
        thread.quitSafely()
    }

    private fun releaseEgl() {
        if (rendererStarted) {
            rendererStarted = false
            renderer.release()
        }
        if (initialized) {
            EGL14.eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT)
            if (eglSurface != EGL_NO_SURFACE) EGL14.eglDestroySurface(display, eglSurface)
            if (context != EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
            EGL14.eglReleaseThread()
        }
        eglSurface = EGL_NO_SURFACE
        context = EGL_NO_CONTEXT
        display = EGL_NO_DISPLAY
        initialized = false
    }

    private companion object {
        const val TAG = "WallpaperSurface"
        const val VSYNC_SLACK_NANOS = 2_000_000L
        const val SURFACE_RELEASE_TIMEOUT_MS = 1_000L
    }
}
