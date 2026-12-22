package com.milkdrop.visualizer.render

import android.content.Context
import android.opengl.GLSurfaceView
import android.view.Choreographer
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class MilkDropSurfaceView(
    context: Context,
    texturesDir: File,
    transitionsDir: File,
    supportsHdr: Boolean = false,
    requestHdr: Boolean = false,
    private val onHdrState: (Boolean) -> Unit = {},
) : GLSurfaceView(context) {

    private val performanceHints = RenderPerformanceHints(context)

    val milkDropRenderer = MilkDropRenderer(texturesDir, transitionsDir, performanceHints)

    /** 0 means uncapped (render on every vsync). */
    var targetFps: Int = 0
        set(value) {
            field = value
            frameIntervalNanos = if (value <= 0) 0L else 1_000_000_000L / value
            nextRenderNanos = 0L
            val displayHz = display?.refreshRate?.takeIf { it > 0f } ?: DEFAULT_REFRESH_HZ
            performanceHints.setTargetFrameNanos(
                if (effectiveFrameInterval() > 0L) effectiveFrameInterval() else (1_000_000_000L / displayHz).toLong()
            )
        }

    private var frameIntervalNanos = 0L
    private var nextRenderNanos = 0L
    private var pacing = false
    private var resolutionScale = 1f
    private var castSize: Pair<Int, Int>? = null
    private var castFrameRateLimit = 0

    /** Keep the render buffer landscape while the phone displays its casting controls. */
    fun setCastSize(size: Pair<Int, Int>?, frameRateLimit: Int = 0) {
        castSize = size
        castFrameRateLimit = if (size == null) 0 else frameRateLimit.coerceAtLeast(0)
        nextRenderNanos = 0L
        val displayHz = display?.refreshRate?.takeIf { it > 0f } ?: DEFAULT_REFRESH_HZ
        performanceHints.setTargetFrameNanos(effectiveFrameInterval().takeIf { it > 0L }
            ?: (1_000_000_000L / displayHz).toLong())
        post { applyResolutionScale() }
    }

    private fun effectiveFrameInterval() = if (castFrameRateLimit > 0)
        maxOf(frameIntervalNanos, 1_000_000_000L / castFrameRateLimit) else frameIntervalNanos

    /**
     * Frame pacing is driven by vsync instead of sleeping on the GL thread. Sleeping after each
     * frame drifted out of phase with the display: on this 90 Hz panel a 45 fps cap came out as an
     * uneven mix of 2- and 3-vsync frames (~21–34 ms), which reads as stutter even at a decent
     * average fps. Requesting renders on whole vsyncs keeps frame times even.
     */
    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!pacing) return
            val interval = effectiveFrameInterval()
            if (interval == 0L) {
                requestFrame()
            } else if (frameTimeNanos >= nextRenderNanos - VSYNC_SLACK_NANOS) {
                requestFrame()
                // Advance on a fixed schedule so rates that don't divide the refresh rate still
                // average out right, but resync after a long stall instead of bursting to catch up.
                nextRenderNanos = if (frameTimeNanos - nextRenderNanos > interval) {
                    frameTimeNanos + interval
                } else {
                    nextRenderNanos + interval
                }
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun requestFrame() {
        performanceHints.onRenderRequested(System.nanoTime())
        requestRender()
    }

    private val hdrWindow = if (supportsHdr) HdrWindow(requestHdr, ::onWindowColorMode) else null

    private fun onWindowColorMode(requested: Boolean, active: Boolean) {
        milkDropRenderer.hdrOutput = active
        post {
            if (hdrWindow?.requested == requested && milkDropRenderer.hdrOutput == active) {
                onHdrState(active)
            }
        }
    }

    /** Replace the window surface while the GL thread retains its context and preset state. */
    internal fun setHdrOutput(enabled: Boolean) {
        val window = hdrWindow ?: return
        if (window.requested == enabled) return
        window.requested = enabled
        if (visibility == VISIBLE && holder.surface.isValid) {
            visibility = INVISIBLE
            visibility = VISIBLE
        }
    }

    init {
        setEGLContextClientVersion(3)
        // projectM draws 2D into its own targets. Do not require the default chooser's
        // 16-bit depth buffer; use the same RGB requirements as the startup graphics probe.
        if (hdrWindow != null) {
            setEGLConfigChooser(hdrWindow)
            setEGLWindowSurfaceFactory(hdrWindow)
        } else setEGLConfigChooser(8, 8, 8, 0, 0, 0)
        // Keeps projectM's GL objects (and the loaded playlist) alive across pause/resume, e.g.
        // behind the permission and screen-capture dialogs, instead of rebuilding it every time.
        preserveEGLContextOnPause = true
        setRenderer(milkDropRenderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    override fun onResume() {
        super.onResume()
        if (!pacing) {
            pacing = true
            nextRenderNanos = 0L
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    override fun onPause() {
        pacing = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        super.onPause()
    }

    /**
     * Frees projectM on the GL thread before GLSurfaceView shuts that thread down. The previous
     * `queueEvent` from Activity.onDestroy wasn't reliable: GLSurfaceView's GL thread checks for
     * exit before draining its event queue, so the release could be skipped and the native
     * instance leaked each time the activity was destroyed (e.g. backing out of the app).
     */
    override fun onDetachedFromWindow() {
        val released = CountDownLatch(1)
        queueEvent {
            milkDropRenderer.release()
            released.countDown()
        }
        released.await(RELEASE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        super.onDetachedFromWindow()
    }

    /**
     * Renders into a smaller native buffer that the compositor upscales to fill the view —
     * cuts per-frame fragment shader cost for heavy presets without any FBO/blit code of our own.
     * Must run after layout, since it needs the view's actual on-screen size.
     */
    fun setResolutionScale(scale: Float) {
        if (resolutionScale == scale) return
        resolutionScale = scale
        post { applyResolutionScale() }
    }

    /** Rotation resizes the view without recreating it; the fixed buffer size must follow. */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        post { applyResolutionScale() }
    }

    private fun applyResolutionScale() {
        if (width > 0 && height > 0) {
            // Cast dimensions describe the destination, just as the view dimensions
            // describe the phone. Apply the same quality to either render target;
            // the output compositor/encoder still fills its negotiated surface.
            val scaledWidth = ((castSize?.first ?: width) * resolutionScale).toInt().coerceAtLeast(1)
            val scaledHeight = ((castSize?.second ?: height) * resolutionScale).toInt().coerceAtLeast(1)
            holder.setFixedSize(scaledWidth, scaledHeight)
        }
    }

    private companion object {
        /** Tolerance for vsync timestamp jitter, so a render due "right about now" isn't pushed a whole vsync late. */
        const val VSYNC_SLACK_NANOS = 4_000_000L
        const val DEFAULT_REFRESH_HZ = 60f
        const val RELEASE_TIMEOUT_MS = 1000L
    }
}
