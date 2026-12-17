package com.milkdrop.visualizer.ambient

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import com.milkdrop.visualizer.presets.PresetListCache
import com.milkdrop.visualizer.presets.PresetPaths
import com.milkdrop.visualizer.presets.PresetRatingsStore
import com.milkdrop.visualizer.render.MilkDropRenderer
import com.milkdrop.visualizer.render.VisualTouchInput
import com.milkdrop.visualizer.settings.AppSettings
import com.milkdrop.visualizer.settings.FrameRates
import com.milkdrop.visualizer.settings.RenderQuality
import com.milkdrop.visualizer.settings.TouchMode
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** The system wallpaper and dream both use the same preset and interaction settings. */
internal class AmbientVisualization(
    context: Context,
    private val renderer: MilkDropRenderer,
    private val displayFps: () -> Int,
    private val applyDisplay: (fps: Int, scale: Float) -> Unit,
) {
    private val app = context.applicationContext
    private val settings = AppSettings(app)
    private val touch = VisualTouchInput(renderer)
    private val main = Handler(Looper.getMainLooper())
    private val library = Executors.newSingleThreadExecutor()
    private val quality = RenderQuality()
    private var qualityIndex = 0
    private var chosenFps = 0
    private var touchMode = TouchMode.OFF
    private var loadedChoice: String? = null
    private val update = Runnable { if (active) applySettings(first = false) }
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != "last_preset_path") {
            main.removeCallbacks(update)
            main.post(update)
        }
    }
    private var generation = 0
    private var active = false
    private var published = emptyList<String>()
    private var activeSelection: String? = null
    private var scan: Future<*>? = null

    // Both fields are accessed only by the library executor.
    private var scannedPaths = emptyList<String>()
    private var lastScanAt = Long.MIN_VALUE

    fun start() {
        if (active) return
        active = true
        quality.reset()
        settings.addListener(listener)
        AmbientAudio.attach(app, renderer)
        renderer.onFrameRateMeasured = { fps ->
            main.post {
                val target = minOf(60, displayFps().coerceAtLeast(24), chosenFps.takeIf { it > 0 } ?: 60)
                if (active && qualityIndex == 0 && fps > 0 && quality.sample(fps, target)) updateDisplay()
            }
        }
        applySettings(first = true)
    }

    private fun updateDisplay() {
        applyDisplay(chosenFps, RenderQuality.scales[if (qualityIndex == 0) quality.tier else qualityIndex])
    }

    private fun applySettings(first: Boolean) {
        if (qualityIndex != settings.qualityIndex) quality.reset()
        qualityIndex = settings.qualityIndex
        chosenFps = FrameRates.options[settings.fpsIndex]
        updateDisplay()
        renderer.showAmbientFps = settings.showFps
        if (touchMode != settings.touchMode) touch.endGesture()
        touchMode = settings.touchMode
        renderer.screenDependentRendering = settings.screenDependentRendering
        renderer.meshSize = MilkDropRenderer.MeshSize(settings.meshColumns, settings.meshRows)
        renderer.presetDurationSeconds = settings.presetDurationSeconds.toDouble()
        renderer.additionalRandomSeconds = settings.additionalRandomSeconds.toDouble()
        renderer.transitionSeconds = settings.transitionSeconds.toDouble()
        renderer.instantTransitions = settings.transitionSeconds == 0f
        renderer.beatCutsEnabled = settings.beatCutsEnabled
        renderer.audioSensitivity = settings.audioSensitivity
        renderer.fftShaderScaling = settings.fftShaderScaling
        renderer.fftShaderNoiseFloor = settings.fftShaderNoiseFloor
        renderer.shuffleEnabled = settings.shuffleEnabled

        AmbientAudio.refresh()

        val wanted = settings.ambientPresetPath.takeIf { settings.ambientSingleVisual }
        renderer.autoAdvanceEnabled = (if (first) wanted == null else activeSelection == null) && settings.autoAdvanceEnabled
        if (!first && loadedChoice == wanted) return
        loadedChoice = wanted
        loadLibrary(wanted)
    }

    private fun loadLibrary(wanted: String?) {
        scan?.cancel(false)
        val load = ++generation
        renderer.autoAdvanceEnabled = wanted == null && settings.autoAdvanceEnabled
        renderer.refreshTextureSearchPaths()
        renderer.refreshCustomTransitions()
        scan = library.submit {
            fun publish(paths: List<String>, locked: String?) {
                main.post {
                    if (!active || load != generation) return@post
                    renderer.autoAdvanceEnabled = locked == null && settings.autoAdvanceEnabled
                    if (published != paths || activeSelection != locked) {
                        renderer.startPresetPath = locked ?: renderer.startPresetPath ?: settings.lastPresetPath
                        renderer.loadScannedPresets(paths)
                        published = paths
                        activeSelection = locked
                    }
                }
            }

            if (!PresetPaths.hasAccess(app)) {
                publish(emptyList(), null)
                return@submit
            }
            try {
                if (wanted != null && File(wanted).isFile) {
                    publish(listOf(wanted), wanted)
                    return@submit
                }
                val ratings = PresetRatingsStore(
                    PresetPaths.presetsDir, PresetPaths.favouritesFile, PresetPaths.hiddenFile,
                    canAccessFiles = { PresetPaths.hasAccess(app) },
                    writeExecutor = library,
                )
                val hidden = ratings.loadHidden().toHashSet()
                val cached = if (scannedPaths.isEmpty()) {
                    PresetListCache(File(app.filesDir, PresetPaths.CACHE_FILE)).read()
                } else emptyList()
                if (cached.isNotEmpty()) publish(cached.filterNot(hidden::contains), null)
                // A wallpaper can become visible many times during a short launcher session.
                // Use a recent in-memory scan while still re-reading the hidden presets on resume.
                val now = SystemClock.elapsedRealtime()
                if (lastScanAt == Long.MIN_VALUE || now - lastScanAt >= LIBRARY_REFRESH_INTERVAL_MS) {
                    scannedPaths = PresetPaths.scanPresets { first ->
                        if (cached.isEmpty() && scannedPaths.isEmpty() && first !in hidden) publish(listOf(first), null)
                    }
                    lastScanAt = now
                }
                publish(scannedPaths.filterNot(hidden::contains), null)
            } catch (e: IOException) {
                Log.w(TAG, "Could not read the preset library", e)
                publish(emptyList(), null)
            } catch (e: SecurityException) {
                Log.w(TAG, "Preset access was revoked", e)
                publish(emptyList(), null)
            }
        }
    }

    fun onTouch(event: MotionEvent, width: Int, height: Int) {
        if (!active || width <= 0 || height <= 0) return
        touch.onTouch(event, width, height, touchMode)
        when (event.actionMasked) {
            MotionEvent.ACTION_CANCEL -> renderer.clearPointer()
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val index = if (event.actionMasked == MotionEvent.ACTION_POINTER_UP && event.actionIndex == 0) 1 else 0
                val x = event.getX(index) / width
                val y = event.getY(index) / height
                val inside = x in 0f..1f && y in 0f..1f
                renderer.updatePointer(if (inside) x else -1f, if (inside) y else -1f, event.actionMasked != MotionEvent.ACTION_UP)
            }
        }
    }

    fun stop() {
        if (!active) return
        active = false
        generation++
        scan?.cancel(false)
        scan = null
        settings.removeListener(listener)
        main.removeCallbacks(update)
        renderer.onFrameRateMeasured = null
        AmbientAudio.detach(renderer)
        touch.endGesture()
        renderer.clearPointer()
    }

    fun close() {
        stop()
        library.shutdownNow()
    }

    private companion object {
        const val TAG = "AmbientVisualization"
        const val LIBRARY_REFRESH_INTERVAL_MS = 60_000L
    }

}
