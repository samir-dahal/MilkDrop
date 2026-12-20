package com.milkdrop.visualizer.ambient

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.milkdrop.visualizer.audio.AudioCaptureManager
import com.milkdrop.visualizer.audio.AudioInput
import com.milkdrop.visualizer.audio.PlaybackAudioAccess
import com.milkdrop.visualizer.render.MilkDropRenderer
import com.milkdrop.visualizer.settings.AppSettings

/** Shares one PCM reader across visible wallpaper previews and screensavers. Main-thread control. */
internal object AmbientAudio {
    private data class Input(val mode: AudioInput, val projection: MediaProjection?)
    private var app: Context? = null
    @Volatile private var renderers = emptyList<MilkDropRenderer>()
    private val foregroundHosts = mutableSetOf<Any>()
    private val visibilityListeners = mutableSetOf<() -> Unit>()
    val visible get() = renderers.isNotEmpty()
    private var manager: AudioCaptureManager? = null
    private var input: Input? = null
    private val projectionChanged = { refresh() }
    private val main = Handler(Looper.getMainLooper())
    private val checkCapture = object : Runnable {
        override fun run() {
            if (input == null) return
            if (manager?.isRunning == true) main.postDelayed(this, CHECK_INTERVAL_MS)
            else refresh(retryStopped = true)
        }
    }

    fun addVisibilityListener(listener: () -> Unit) { visibilityListeners.add(listener) }
    fun removeVisibilityListener(listener: () -> Unit) { visibilityListeners.remove(listener) }

    fun attach(context: Context, renderer: MilkDropRenderer) {
        PlaybackAudioAccess.setHostActive(renderer, true, ambient = true)
        app = context.applicationContext
        val first = !visible
        if (first) PlaybackAudioAccess.addListener(projectionChanged)
        renderers = renderers + renderer
        if (first) visibilityListeners.toList().forEach { it() }
        refresh()
    }

    fun detach(renderer: MilkDropRenderer) {
        renderers = renderers - renderer
        refresh()
        if (renderers.isEmpty()) {
            PlaybackAudioAccess.removeListener(projectionChanged)
            manager = null
            app = null
        }
        PlaybackAudioAccess.setHostActive(renderer, false, ambient = true)
    }

    fun setMainForeground(host: Any, visible: Boolean) {
        if (visible) foregroundHosts.add(host) else foregroundHosts.remove(host)
        refresh()
    }

    fun refresh() = refresh(retryStopped = false)

    private fun refresh(retryStopped: Boolean) {
        val context = app ?: return
        val permitted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val desired = if (renderers.isEmpty() || foregroundHosts.isNotEmpty() || !permitted) null else {
            val settings = AppSettings(context)
            val mode = settings.audioInput
            val projection = PlaybackAudioAccess.projection.takeIf {
                mode != AudioInput.MIC && settings.stereoInternalAudio
            }
            Input(mode, projection)
        }
        if (desired == input && (!retryStopped || desired == null)) return
        main.removeCallbacks(checkCapture)
        input = desired
        if (desired == null) {
            manager?.setPlaybackProjection(null)
            return
        }
        val capture = manager ?: AudioCaptureManager(context) { samples, frames, channels, hz, snapshot ->
            renderers.forEach { it.feedPcm(samples, frames, channels, hz, snapshot) }
        }.also { manager = it }
        capture.setPlaybackProjection(desired.projection)
        when (desired.mode) {
            AudioInput.MIC -> capture.startMic()
            AudioInput.AUTOMATIC -> if (!capture.startAutomatic()) capture.startMic() else Unit
            AudioInput.INTERNAL -> capture.startInternal()
        }
        main.postDelayed(checkCapture, CHECK_INTERVAL_MS)
    }

    private const val CHECK_INTERVAL_MS = 2_000L
}
