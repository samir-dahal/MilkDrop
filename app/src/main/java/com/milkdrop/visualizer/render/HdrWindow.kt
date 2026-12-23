package com.milkdrop.visualizer.render

import android.opengl.GLSurfaceView
import android.view.Display
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.egl.EGLSurface

/** Negotiates HDR10 for the renderer surface only. Presets continue to render in their usual color space. */
internal class HdrWindow(
    @Volatile var requested: Boolean,
    private val onState: (Boolean, Boolean) -> Unit,
) : GLSurfaceView.EGLConfigChooser, GLSurfaceView.EGLWindowSurfaceFactory {
    private var hdrConfig = false

    override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
        fun choose(bits: Int, alpha: Int): EGLConfig? {
            val attributes = intArrayOf(
                EGL10.EGL_RENDERABLE_TYPE, 0x40, // EGL_OPENGL_ES3_BIT_KHR
                EGL10.EGL_SURFACE_TYPE, EGL10.EGL_WINDOW_BIT,
                EGL10.EGL_RED_SIZE, bits, EGL10.EGL_GREEN_SIZE, bits,
                EGL10.EGL_BLUE_SIZE, bits, EGL10.EGL_ALPHA_SIZE, alpha, EGL10.EGL_NONE,
            )
            val count = IntArray(1)
            if (!egl.eglChooseConfig(display, attributes, null, 0, count) || count[0] == 0) return null
            val configs = arrayOfNulls<EGLConfig>(count[0])
            if (!egl.eglChooseConfig(display, attributes, configs, configs.size, count)) return null
            val size = IntArray(1)
            return configs.take(count[0]).filterNotNull().firstOrNull {
                egl.eglGetConfigAttrib(display, it, EGL10.EGL_RED_SIZE, size) && size[0] == bits &&
                    egl.eglGetConfigAttrib(display, it, EGL10.EGL_GREEN_SIZE, size) && size[0] == bits &&
                    egl.eglGetConfigAttrib(display, it, EGL10.EGL_BLUE_SIZE, size) && size[0] == bits
            }
        }

        val extensions = egl.eglQueryString(display, EGL10.EGL_EXTENSIONS).orEmpty().split(' ')
        val hdr = if ("EGL_EXT_gl_colorspace_bt2020_pq" in extensions) choose(10, 2) else null
        hdrConfig = hdr != null
        return hdr ?: requireNotNull(choose(8, 0)) { "No GLES 3 window configuration" }
    }

    override fun createWindowSurface(egl: EGL10, display: EGLDisplay, config: EGLConfig, window: Any): EGLSurface? {
        val request = requested
        if (request && hdrConfig) {
            val surface = egl.eglCreateWindowSurface(display, config, window,
                intArrayOf(0x309d, 0x3340, EGL10.EGL_NONE)) // EGL_GL_COLORSPACE_KHR, BT2020_PQ_EXT
            if (surface != null && surface != EGL10.EGL_NO_SURFACE) {
                onState(request, true)
                return surface
            }
            egl.eglGetError()
        }
        onState(request, false)
        return egl.eglCreateWindowSurface(display, config, window, null)
    }

    override fun destroySurface(egl: EGL10, display: EGLDisplay, surface: EGLSurface) {
        egl.eglDestroySurface(display, surface)
    }
}

internal fun Display?.supportsMilkDropHdr(): Boolean =
    android.os.Build.VERSION.SDK_INT >= 26 &&
        this?.hdrCapabilities?.supportedHdrTypes?.contains(Display.HdrCapabilities.HDR_TYPE_HDR10) == true

internal data class HdrCalibration(val paperWhite: Int = 200, val peak: Int = 800, val compression: Float = 1f)
