package com.milkdrop.visualizer.render

import android.content.Context
import android.graphics.SurfaceTexture
import java.io.File

/** The compact build omits VideoLAN's decoder binary. */
@Suppress("UNUSED_PARAMETER")
internal class VlcVideoTexture(context: Context) {
    fun prepare(path: File, texture: SurfaceTexture, size: Int, playing: () -> Boolean, retry: () -> Unit) {
        error("LibVLC is unavailable in this build")
    }

    fun setPlaying(active: Boolean) = Unit
    fun close() = Unit

    companion object {
        const val available = false
    }
}
