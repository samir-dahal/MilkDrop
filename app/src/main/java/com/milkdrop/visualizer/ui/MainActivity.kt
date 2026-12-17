package com.milkdrop.visualizer.ui

import android.Manifest
import android.app.WallpaperManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Animatable
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.InputDevice
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import com.milkdrop.visualizer.R
import com.milkdrop.visualizer.BuildConfig
import com.milkdrop.visualizer.audio.AudioDeviceInformation
import com.milkdrop.visualizer.audio.AudioCaptureManager
import com.milkdrop.visualizer.audio.AudioInput
import com.milkdrop.visualizer.audio.NowPlaying
import com.milkdrop.visualizer.audio.NowPlayingMonitor
import com.milkdrop.visualizer.audio.PlaybackAudioAccess
import com.milkdrop.visualizer.ambient.AmbientAudio
import com.milkdrop.visualizer.ambient.MilkDropWallpaperService
import com.milkdrop.visualizer.cast.CastingController
import com.milkdrop.visualizer.cast.DirectCastReceiver
import com.milkdrop.visualizer.cast.WirelessDisplaySettings
import com.milkdrop.visualizer.databinding.ActivityMainBinding
import com.milkdrop.visualizer.presets.PresetListCache
import com.milkdrop.visualizer.presets.PresetPaths
import com.milkdrop.visualizer.presets.PresetRatings
import com.milkdrop.visualizer.presets.PresetRatingsStore
import com.milkdrop.visualizer.render.MilkDropRenderer.MeshSize
import com.milkdrop.visualizer.render.MilkDropRenderer.Navigation
import com.milkdrop.visualizer.render.MilkDropSurfaceView
import com.milkdrop.visualizer.render.GraphicsSupport
import com.milkdrop.visualizer.render.TrackOverlay
import com.milkdrop.visualizer.render.VisualTouchInput
import com.milkdrop.visualizer.settings.AppSettings
import com.milkdrop.visualizer.settings.AudioTuning
import com.milkdrop.visualizer.settings.PresetTiming
import com.milkdrop.visualizer.settings.ProcessorNames
import com.milkdrop.visualizer.settings.FrameRates
import com.milkdrop.visualizer.settings.RenderQuality
import com.milkdrop.visualizer.settings.TouchMode
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.math.roundToInt

open class MainActivity : AppCompatActivity() {

    protected open val launchedFromAmbientPicker = false

    private lateinit var binding: ActivityMainBinding
    private lateinit var surfaceView: MilkDropSurfaceView
    private lateinit var touchInput: VisualTouchInput
    private lateinit var audioCaptureManager: AudioCaptureManager
    private lateinit var presetAdapter: PresetListAdapter
    private lateinit var settings: AppSettings
    private var castingController: CastingController? = null
    private var castState = CastingController.State(false)
    private var castButtonIconResource = 0
    private var tvReceiver: DirectCastReceiver? = null
    private var receivingLive = false
    private val audioDeviceInformation by lazy { AudioDeviceInformation(this) }
    private val nowPlayingMonitor by lazy { NowPlayingMonitor(this, ::onTrackChanged) }
    private var nowPlaying: NowPlaying? = null
    private var trackOverlayPending = false
    private var trackOverlayAllowed = false
    private var selectingAmbientPreset = false
    private var proposedAmbientPreset: String? = null
    private var ambientSelectionReturnView: View? = null
    private var foreground = false
    private val refreshSettingsInfo = object : Runnable {
        override fun run() {
            if (!foreground || !binding.settingsSheet.isVisible) return
            val fps = surfaceView.milkDropRenderer.currentFramesPerSecond()
            val measured = fps?.let { getString(R.string.engine_fps_value, it) }
                ?: getString(R.string.engine_fps_measuring)
            binding.engineLiveInfo.text = getString(R.string.engine_live_info, measured,
                BuildConfig.PROJECTM_VERSION, BuildConfig.PROJECTM_EVAL_VERSION)
            val graphics = surfaceView.milkDropRenderer.graphicsInfo
            val unavailable = getString(R.string.engine_info_unavailable)
            val displaySize = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(displaySize)
            binding.engineGraphicsInfo.text = getString(R.string.engine_graphics_info,
                displaySize.widthPixels, displaySize.heightPixels,
                surfaceView.display?.refreshRate ?: windowManager.defaultDisplay.refreshRate,
                processorInfo(),
                graphics?.gpu?.takeIf { it.isNotBlank() } ?: unavailable,
                graphics?.version?.takeIf { it.isNotBlank() } ?: unavailable)
            val captureFormat = surfaceView.milkDropRenderer.currentCaptureFormat()
            binding.engineAudioInfo.text = captureFormat?.let {
                getString(R.string.engine_capture_format, it.bitrateKbps, it.sampleRateHz, it.bitsPerSample, it.channels)
            } ?: getString(R.string.engine_capture_inactive)
            binding.engineAudioDeviceInfo.text = audioDeviceInformation.text()
            binding.engineLiveInfo.postDelayed(this, 1_000)
        }
    }
    private var resumeAudioAfterReceiver = false
    private val stopReceiverOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() { tvReceiver?.stopStream() }
    }

    private var autoAdvanceEnabled = true
    private var shuffleEnabled = true
    private var presetDurationIndex = 1
    private var additionalRandomIndex = 0
    private var transitionTimeIndex = 3
    private var beatCutsEnabled = false
    private lateinit var ratings: PresetRatings
    private lateinit var ratingsStore: PresetRatingsStore
    private var hadStorageAccess = false
    private var presetScanGeneration = 0

    /** Every scanned preset, hidden ones included; the playlist is this minus the hidden ones. */
    private var allPresetPaths: List<String> = emptyList()
    private var presetEntries: List<PresetEntry> = emptyList()
    private var currentPresetPath: String? = null
    private var favouritesOnly = false
    private val searchExecutor = Executors.newSingleThreadExecutor()
    private val ratingsWriter = Executors.newSingleThreadExecutor()
    private var pendingSearch = Runnable {}
    private var searchGeneration = 0
    private var fpsIndex = 0
    private var qualityIndex = QUALITY_AUTO
    private val renderQuality = RenderQuality()
    private var graphicsBlocked = false
    private var remoteNavigation = false
    private var restoreControlsAfterPlaylist = false
    private var restoreControlsAfterSettings = false
    private val consumedRemoteKeys = mutableSetOf<Int>()
    private var activeTouchPointer = -1
    private val pointerWindowOrigin = IntArray(2)

    /** Set while code (not the user) changes a setting's selection, so its listener ignores it. */
    private var updatingControls = false

    /** Loading/error message for the top label; while set, it shows instead of the preset name. */
    @StringRes
    private var statusMessage: Int? = R.string.presets_loading
    private var visualizationFailed = false
    private var currentPresetName: String? = null
    private val hidePresetName = Runnable { updateTopLabel() }
    private var presetNameShownUntil = 0L

    /** Back closes the open panel (preset list or settings) instead of exiting the app. */
    private val closePanelOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            when {
                binding.playlistPanel.isVisible -> closePlaylistPanel()
                binding.settingsSheet.isVisible -> closeSettingsSheet()
                else -> {
                    hideRemoteControls()
                }
            }
        }
    }

    private val permissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            requestStorageAccessThenStartAudio()
        }

    private val storageAccessLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            startPersistedAudioSource()
        }

    private var playbackConsentRequested = false
    private var playbackConsentPending = false
    private var audioConfigured = false
    private var resumeAudioCapture = false
    private var capturedInput: AudioInput? = null
    private var capturedProjection: android.media.projection.MediaProjection? = null
    private val playbackAccessChanged = {
        if (PlaybackAudioAccess.projection != null) refreshAudioCapture()
    }
    private val playbackAccessEnded = {
        if (!launchedFromAmbientPicker) {
            disableStereoInternalAudio()
            refreshAudioCapture()
        }
    }
    private val ambientAudioStarted = {
        if (!foreground && audioConfigured) pauseAudioCapture()
    }
    private val playbackConsentLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            playbackConsentPending = false
            if (result.resultCode != RESULT_OK || result.data == null) {
                disableStereoInternalAudio()
                PlaybackAudioAccess.close()
            }
            if (isDestroyed || receivingLive || settings.audioInput == AudioInput.MIC) return@registerForActivityResult
            val grant = result.data
            if (settings.stereoInternalAudio && result.resultCode == RESULT_OK && grant != null && Build.VERSION.SDK_INT >= 29) {
                PlaybackAudioAccess.open(this, result.resultCode, grant)
            } else {
                // Consent is optional; retain the Android 9-compatible mono path.
                startPersistedAudioSource()
            }
        }

    private val castNamePermissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            castingController?.refreshReceiverName()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setImmersiveFullscreen()

        val graphics = GraphicsSupport.check(this)
        if (!graphics.supported) {
            graphicsBlocked = true
            setContentView(R.layout.activity_unsupported_graphics)
            findViewById<TextView>(R.id.graphicsUnsupportedMessage).text =
                getString(R.string.graphics_unsupported_message, graphics.version)
            findViewById<View>(R.id.btnLiveReceiverUnsupported).setOnClickListener {
                startActivity(Intent(this, LiveReceiverActivity::class.java))
                finish()
            }
            findViewById<View>(R.id.btnExitUnsupported).apply {
                setOnClickListener { finish() }
                requestFocus()
            }
            return
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        settings = AppSettings(this)
        // Recover the older fallback state: stereo requested, but Mic persisted instead.
        if (Build.VERSION.SDK_INT >= 29 && settings.stereoInternalAudio && settings.audioInput == AudioInput.MIC) {
            settings.audioInput = AudioInput.INTERNAL
        }
        if (!isTelevision()) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        // Two small files, read once here; writes go to the background executor.
        hadStorageAccess = hasAllFilesAccess()
        ratingsStore = PresetRatingsStore(
            PresetPaths.presetsDir, PresetPaths.favouritesFile, PresetPaths.hiddenFile,
            canAccessFiles = ::hasAllFilesAccess,
            onFileError = { file, error -> Log.w(TAG, "Unable to access ${file.name}", error) },
            writeExecutor = ratingsWriter,
        )
        ratings = PresetRatings(ratingsStore.loadFavourites(), ratingsStore.loadHidden(), ratingsStore::save)
        autoAdvanceEnabled = settings.autoAdvanceEnabled
        shuffleEnabled = settings.shuffleEnabled
        presetDurationIndex = PresetTiming.durations.indexOf(settings.presetDurationSeconds)
        additionalRandomIndex = PresetTiming.additionalRandom.indexOf(settings.additionalRandomSeconds)
        transitionTimeIndex = PresetTiming.transitions.indexOfFirst { it == settings.transitionSeconds }
        beatCutsEnabled = settings.beatCutsEnabled
        fpsIndex = settings.fpsIndex
        qualityIndex = settings.qualityIndex
        restoreControlStates()

        surfaceView = MilkDropSurfaceView(this, PresetPaths.texturesDir, PresetPaths.transitionsDir)
        touchInput = VisualTouchInput(surfaceView.milkDropRenderer)
        surfaceView.milkDropRenderer.onInitializationFailed = {
            runOnUiThread {
                visualizationFailed = true
                setStatusMessage(R.string.visualization_initialization_failed)
            }
        }
        surfaceView.milkDropRenderer.onFrameRateMeasured = { fps ->
            runOnUiThread {
                if (!isDestroyed) {
                    if (binding.fpsBadge.isVisible) updateFpsReading()
                    onMeasuredRenderFps(fps)
                }
            }
        }
        binding.surfaceContainer.addView(surfaceView)
        if (launchedFromAmbientPicker) binding.surfaceContainer.isVisible = false
        applyRestoredRenderSettings()

        audioCaptureManager = AudioCaptureManager(this) { samples, frameCount, channels, sampleRateHz, snapshot ->
            surfaceView.milkDropRenderer.feedPcm(samples, frameCount, channels, sampleRateHz, snapshot)
        }
        if (!launchedFromAmbientPicker) {
            PlaybackAudioAccess.addListener(playbackAccessChanged)
            PlaybackAudioAccess.addEndedListener(playbackAccessEnded)
            AmbientAudio.addVisibilityListener(ambientAudioStarted)
        }
        audioCaptureManager.onAutomaticSourceChanged = {
            runOnUiThread {
                if (!isDestroyed && settings.audioInput == AudioInput.AUTOMATIC) {
                    val description = when (audioCaptureManager.automaticInput) {
                        AudioInput.INTERNAL -> R.string.audio_source_automatic_internal
                        AudioInput.MIC -> R.string.audio_source_automatic_mic
                        else -> R.string.audio_source_automatic_unavailable
                    }
                    binding.audioSourceDescription.setText(description)
                }
            }
        }

        setupGestures()
        if (!launchedFromAmbientPicker) castingController = CastingController(this, surfaceView, onState = { state ->
            val wasCasting = castingFrameRateLimited()
            castState = state
            if (wasCasting != castingFrameRateLimited()) {
                updateFrameRateOptions()
                applyFrameRate()
            }
            updateCastButton()
            binding.castStatus.isVisible = state.casting && !receivingLive
            binding.castDeviceName.text = state.device
            binding.castControlMessage.setText(when {
                state.disconnecting && !state.connecting -> R.string.cast_finish_disconnect
                state.buffered -> R.string.cast_control_message_buffered
                else -> R.string.cast_control_message
            })
            binding.btnWirelessDisplay.setText(if (state.wireless) R.string.cast_wireless_disconnect else R.string.cast_wireless_settings)
        }, onError = { Toast.makeText(this, R.string.cast_failed, Toast.LENGTH_LONG).show() },
            onNamePermissionNeeded = { permissions ->
                Toast.makeText(this, R.string.cast_name_permission, Toast.LENGTH_LONG).show()
                castNamePermissionsLauncher.launch(permissions)
            })
        binding.btnCast.setOnClickListener { castingController?.chooseOrStop() }
        setupControlBar()
        setupSettingsSheet()
        setupPlaylistPanel()
        onBackPressedDispatcher.addCallback(this, closePanelOnBack)
        onBackPressedDispatcher.addCallback(this, stopReceiverOnBack)
        applyOrientation(resources.configuration.orientation)
        applySystemBarInsets()
        if (isTelevision() && !launchedFromAmbientPicker) {
            setupTvReceiver()
            remoteNavigation = true
            showRemoteControls()
        }
        if (launchedFromAmbientPicker || savedInstanceState?.getBoolean(STATE_SETTINGS) == true) {
            if (isTelevision()) remoteNavigation = true
            openSettingsSheet()
            if (savedInstanceState?.getBoolean(STATE_AMBIENT_PICKER) == true) {
                openAmbientPresetSelection(binding.switchSingleVisual, savedInstanceState.getString(STATE_PROPOSED_PRESET))
            }
        }
        if (!launchedFromAmbientPicker) {
            if (settings.welcomeCompleted) requestPermissionsThenStartAudio() else showWelcome()
        }
        loadPresetsInBackground()
    }

    private fun showWelcome() {
        AlertDialog.Builder(this)
            .setTitle(R.string.welcome_title)
            .setCancelable(false)
            .setMessage(if (isTelevision()) R.string.welcome_remote else R.string.welcome_touch)
            .setPositiveButton(R.string.welcome_open) { _, _ ->
                settings.welcomeCompleted = true
                Toast.makeText(this, if (isTelevision()) R.string.welcome_hint_remote else R.string.welcome_hint_touch,
                    Toast.LENGTH_SHORT).show()
                requestPermissionsThenStartAudio()
            }
            .show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::binding.isInitialized) {
            outState.putBoolean(STATE_SETTINGS, binding.settingsSheet.isVisible)
            outState.putBoolean(STATE_AMBIENT_PICKER, selectingAmbientPreset)
            outState.putString(STATE_PROPOSED_PRESET, proposedAmbientPreset)
        }
        super.onSaveInstanceState(outState)
    }

    /** The layout shows defaults; set every control to match what was restored. */
    private fun restoreControlStates() {
        updateShuffleButton()
        updatingControls = true
        binding.switchAutoAdvance.isChecked = autoAdvanceEnabled
        binding.switchBeatCuts.isChecked = beatCutsEnabled
        binding.switchPresetNameDuringTransitions.isChecked = settings.showPresetNameDuringTransitions
        binding.switchSwipeGestures.isChecked = settings.swipeGesturesEnabled
        binding.switchScreenDependentRendering.isChecked = settings.screenDependentRendering
        binding.switchShowFps.isChecked = settings.showFps
        binding.switchTrackInfo.isChecked = settings.showTrackInfo
        binding.switchAlbumArt.isChecked = settings.showAlbumArt
        binding.switchAlbumArt.isEnabled = settings.showTrackInfo
        configureTimingSpinner(binding.spinnerTouchMode, R.array.touch_mode_options, settings.touchMode.ordinal)
        configureTimingSpinner(binding.spinnerPresetDuration, R.array.preset_duration_options, presetDurationIndex)
        configureTimingSpinner(binding.spinnerAdditionalRandom, R.array.additional_random_options, additionalRandomIndex)
        configureTimingSpinner(binding.spinnerTransitionTime, R.array.transition_time_options, transitionTimeIndex)
        updateFrameRateOptions()
        configureTimingSpinner(binding.spinnerQuality, R.array.quality_options, qualityIndex)
        binding.sliderMeshSizeX.progress = settings.meshColumns - MESH_SIZE_MIN
        binding.sliderMeshSizeY.progress = settings.meshRows - MESH_SIZE_MIN
        binding.inputMeshSizeX.setText(settings.meshColumns.toString())
        binding.inputMeshSizeY.setText(settings.meshRows.toString())
        binding.groupAudioSource.check(AUDIO_INPUT_BUTTON_IDS.getValue(settings.audioInput))
        binding.switchStereoInternalAudio.isChecked = settings.stereoInternalAudio
        binding.switchStereoInternalAudio.isEnabled = Build.VERSION.SDK_INT >= 29
        binding.sliderAudioSensitivity.max = (AudioTuning.SENSITIVITY_MAX * 10).roundToInt()
        binding.sliderAudioSensitivity.progress = (settings.audioSensitivity * 10).roundToInt()
        binding.sliderFftShaderScaling.max = (AudioTuning.FFT_SCALING_MAX * 100).roundToInt()
        binding.sliderFftShaderScaling.progress = (settings.fftShaderScaling * 100).roundToInt()
        binding.sliderFftShaderNoiseFloor.max = (AudioTuning.FFT_NOISE_FLOOR_MAX * 100).roundToInt()
        binding.sliderFftShaderNoiseFloor.progress = (settings.fftShaderNoiseFloor * 100).roundToInt()
        updateAudioTuningLabels()
        updatingControls = false
        binding.audioSourceDescription.setText(AUDIO_INPUT_DESCRIPTIONS.getValue(settings.audioInput))
    }

    /**
     * Restored control states are cosmetic only — actually apply the settings. The renderer picks
     * up this state itself once its GL surface exists (see MilkDropRenderer's class doc).
     */
    private fun applyRestoredRenderSettings() {
        surfaceView.milkDropRenderer.shuffleEnabled = shuffleEnabled
        surfaceView.milkDropRenderer.autoAdvanceEnabled = autoAdvanceEnabled
        surfaceView.milkDropRenderer.instantTransitions = settings.transitionSeconds == 0f
        surfaceView.milkDropRenderer.presetDurationSeconds = settings.presetDurationSeconds.toDouble()
        surfaceView.milkDropRenderer.additionalRandomSeconds = settings.additionalRandomSeconds.toDouble()
        surfaceView.milkDropRenderer.transitionSeconds = settings.transitionSeconds.toDouble()
        surfaceView.milkDropRenderer.beatCutsEnabled = beatCutsEnabled
        surfaceView.milkDropRenderer.screenDependentRendering = settings.screenDependentRendering
        surfaceView.milkDropRenderer.audioSensitivity = settings.audioSensitivity
        surfaceView.milkDropRenderer.fftShaderScaling = settings.fftShaderScaling
        surfaceView.milkDropRenderer.fftShaderNoiseFloor = settings.fftShaderNoiseFloor
        surfaceView.milkDropRenderer.meshSize = MeshSize(settings.meshColumns, settings.meshRows)
        applyFrameRate()
        applyQuality()
    }

    private fun applyQuality(resetAutomaticLevel: Boolean = true) {
        if (qualityIndex == QUALITY_AUTO && resetAutomaticLevel) renderQuality.reset()
        surfaceView.setResolutionScale(QUALITY_SCALES[effectiveQualityIndex()])
        updateQualityDescription()
    }

    private fun effectiveQualityIndex(): Int =
        if (qualityIndex == QUALITY_AUTO) renderQuality.tier else qualityIndex

    private fun updateQualityDescription() {
        val effective = effectiveQualityIndex()
        val qualityName = getString(QUALITY_NAME_IDS[effective])
        val percent = (QUALITY_SCALES[effective] * 100).roundToInt()
        binding.qualityDescription.text = if (qualityIndex == QUALITY_AUTO) {
            getString(R.string.quality_auto_description, qualityName, percent)
        } else {
            getString(R.string.quality_fixed_description, qualityName, percent)
        }
    }

    private fun onMeasuredRenderFps(fps: Int) {
        if (qualityIndex != QUALITY_AUTO || fps <= 0 || isDestroyed) return
        if (renderQuality.sample(fps, expectedRenderFps())) applyQuality(resetAutomaticLevel = false)
    }


    private fun expectedRenderFps(): Int {
        val displayRate = (surfaceView.display?.refreshRate ?: 60f).roundToInt().coerceAtLeast(24)
        val selectedFps = FrameRates.effective(FrameRates.options[fpsIndex], castingFrameRateLimited())
        return minOf(60, displayRate, if (selectedFps == 0) Int.MAX_VALUE else selectedFps)
    }

    /**
     * Scanning the presets directory takes seconds, so a launch starts from the list cached by the
     * previous run (and resumes the last preset) almost immediately, then rescans in the background
     * and swaps in the new list only if the folder changed. Without a cache, the first discovered
     * preset starts while the rest of the tree is scanned. Folder setup happens on this worker too.
     */
    private fun loadPresetsInBackground() {
        val generation = ++presetScanGeneration
        val renderer = surfaceView.milkDropRenderer
        renderer.startPresetPath = settings.lastPresetPath
        renderer.onPresetChanged = if (launchedFromAmbientPicker) null else { path ->
            settings.lastPresetPath = path
            runOnUiThread {
                currentPresetPath = path
                if (::presetAdapter.isInitialized && !selectingAmbientPreset) presetAdapter.updateCurrent(path)
                updateFavouriteButton()
                showPresetName(File(path).nameWithoutExtension)
            }
        }
        renderer.onPresetsReady = { runOnUiThread { setStatusMessage(null) } }
        if (!hasAllFilesAccess()) {
            setStatusMessage(R.string.presets_need_access)
            return
        }
        setStatusMessage(R.string.presets_loading)

        val cache = PresetListCache(File(filesDir, PresetPaths.CACHE_FILE))
        fun publish(action: () -> Unit) {
            runOnUiThread {
                if (generation == presetScanGeneration && !isDestroyed) action()
            }
        }
        Thread({
            try {
                PresetPaths.ensureDirsExist()
                publish {
                    renderer.refreshTextureSearchPaths()
                    renderer.refreshCustomTransitions()
                }
                val cached = cache.read()
                if (cached.isNotEmpty()) {
                    publish { setAllPresets(cached) }
                }

                val startMs = SystemClock.elapsedRealtime()
                val scanned = PresetPaths.scanPresets { first ->
                    if (cached.isEmpty()) publish { setAllPresets(listOf(first)) }
                }
                Log.d(TAG, "Scanned ${scanned.size} presets in ${SystemClock.elapsedRealtime() - startMs} ms")
                // Only publish/cache a completed scan while storage access is still available.
                if (!hasAllFilesAccess()) {
                    publish { setStatusMessage(R.string.presets_need_access) }
                    return@Thread
                }
                if (scanned != cached) {
                    cache.write(scanned)
                    publish { setAllPresets(scanned) }
                }
                if (scanned.isEmpty()) {
                    publish { setStatusMessage(R.string.presets_none_found) }
                }
            } catch (e: IOException) {
                Log.w(TAG, "Unable to prepare preset folders", e)
                publish { setStatusMessage(R.string.presets_storage_unavailable) }
            } catch (e: SecurityException) {
                Log.w(TAG, "Unable to access preset folders", e)
                publish { setStatusMessage(R.string.presets_need_access) }
            }
        }, "milkdrop-preset-scan").start()
    }

    private fun setAllPresets(paths: List<String>) {
        allPresetPaths = paths
        applyPlaylist()
    }

    /**
     * Hands projectM the playlist without hidden presets (so Next, Shuffle and Auto-advance skip
     * them), and rebuilds the List entries with each preset's index in that playlist.
     */
    private fun applyPlaylist() {
        val playable = ratings.playable(allPresetPaths)
        if (!launchedFromAmbientPicker) surfaceView.milkDropRenderer.loadScannedPresets(playable)
        val indexByPath = HashMap<String, Int>(playable.size * 2)
        playable.forEachIndexed { index, path -> indexByPath[path] = index }
        presetEntries = allPresetPaths.map { PresetEntry(it, indexByPath[it]) }
        if (selectingAmbientPreset) updateAmbientSelection()
        if (binding.playlistPanel.isVisible) scheduleSearch()
    }

    private fun hasAllFilesAccess() = PresetPaths.hasAccess(this)

    private fun setStatusMessage(@StringRes message: Int?) {
        statusMessage = if (visualizationFailed) R.string.visualization_initialization_failed else message
        updateTopLabel()
    }

    /** Keep the sidebar name current; optionally flash it when a preset changes. */
    private fun showPresetName(name: String) {
        currentPresetName = name
        binding.presetStatus.removeCallbacks(hidePresetName)
        presetNameShownUntil = if (settings.showPresetNameDuringTransitions) {
            SystemClock.uptimeMillis() + PRESET_NAME_FLASH_MS
        } else 0L
        if (settings.showPresetNameDuringTransitions) {
            binding.presetStatus.postDelayed(hidePresetName, PRESET_NAME_FLASH_MS)
        }
        updateTopLabel()
    }

    private fun updateTopLabel() {
        updateCastButton()
        updateScreenOverlays()
        if (receivingLive || launchedFromAmbientPicker) { binding.presetStatus.isVisible = false; return }
        val label = binding.presetStatus
        val message = statusMessage
        if (message != null) {
            label.setText(message)
            label.isVisible = true
            return
        }
        // Not with the settings sheet open: in landscape the sheet reaches the top, under the name.
        val name = currentPresetName
        val shown = binding.controlBar.isVisible ||
            (settings.showPresetNameDuringTransitions && !binding.settingsSheet.isVisible &&
                SystemClock.uptimeMillis() < presetNameShownUntil)
        label.text = name
        label.isVisible = name != null && shown
    }

    private fun updateFpsReading() {
        binding.fpsBadge.text = surfaceView.milkDropRenderer.currentFramesPerSecond()
            ?.let { getString(R.string.engine_fps_value, it) } ?: getString(R.string.engine_fps_measuring)
    }

    private fun updateScreenOverlays() {
        val visualShowing = foreground && !receivingLive && !launchedFromAmbientPicker &&
            !binding.settingsSheet.isVisible && !binding.playlistPanel.isVisible && !visualizationFailed
        val fpsShowing = visualShowing && settings.showFps
        if (binding.fpsBadge.isVisible != fpsShowing) {
            binding.fpsBadge.isVisible = fpsShowing
            if (fpsShowing) updateFpsReading()
            ViewCompat.requestApplyInsets(binding.root)
        }

        val allowTrack = visualShowing && settings.showTrackInfo
        if (!allowTrack && trackOverlayAllowed) surfaceView.milkDropRenderer.setTrackOverlay(null)
        trackOverlayAllowed = allowTrack
        if (allowTrack && trackOverlayPending) {
            trackOverlayPending = false
            nowPlaying?.let {
                val bitmap = runCatching { TrackOverlay.create(it) }.getOrElse { e ->
                    Log.w(TAG, "Unable to draw the track overlay", e)
                    null
                }
                surfaceView.milkDropRenderer.setTrackOverlay(bitmap)
            }
        }
    }

    private fun onTrackChanged(track: NowPlaying?) {
        if (track == null && nowPlaying == null || track != null && nowPlaying?.matches(track) == true) return
        nowPlaying = track
        trackOverlayPending = track != null
        if (track == null) surfaceView.milkDropRenderer.setTrackOverlay(null)
        binding.trackInfo.isVisible = track != null && settings.showTrackInfo
        binding.trackTitle.text = track?.title
        binding.trackTitle.isVisible = track?.title != null
        binding.trackArtist.text = track?.artist
        binding.trackArtist.isVisible = track?.artist != null
        binding.trackArtwork.setImageBitmap(track?.artwork)
        binding.trackArtwork.isVisible = track?.artwork != null
        updateScreenOverlays()
    }

    private fun updateCastButton() {
        val state = castState
        val visible = binding.controlBar.isVisible && !receivingLive &&
            !binding.settingsSheet.isVisible && !binding.playlistPanel.isVisible &&
            (state.available || state.device != null)
        if (binding.btnCast.isVisible != visible) {
            binding.btnCast.isVisible = visible
            ViewCompat.requestApplyInsets(binding.root)
        }
        val label = when {
            state.disconnecting && state.connecting -> R.string.cast_disconnecting
            state.connecting -> R.string.cast_connecting
            state.device != null -> R.string.cast_stop
            else -> R.string.cast_start
        }
        binding.castButtonText.setText(label)
        binding.btnCast.contentDescription = getString(label)
        val icon = when {
            state.connecting -> R.drawable.ic_cast_pending
            state.device != null -> R.drawable.ic_cast_off
            else -> R.drawable.ic_cast
        }
        if (castButtonIconResource != icon) {
            (binding.castButtonIcon.drawable as? Animatable)?.stop()
            binding.castButtonIcon.setImageResource(icon)
            castButtonIconResource = icon
        }
        (binding.castButtonIcon.drawable as? Animatable)?.let { animation ->
            if (visible && foreground && state.connecting) {
                if (!animation.isRunning) animation.start()
            } else animation.stop()
        }
    }

    private fun setupTvReceiver() {
        binding.receiverVideo.setZOrderMediaOverlay(true)
        binding.receiverVideo.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) { tvReceiver?.offerSurface(holder.surface) }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                tvReceiver?.offerSurface(holder.surface)
            }
            override fun surfaceDestroyed(holder: SurfaceHolder) { tvReceiver?.stopStream() }
        })
        tvReceiver = DirectCastReceiver(this, onIncoming = { sender ->
            receivingLive = true
            if (binding.playlistPanel.isVisible) closePlaylistPanel()
            resumeAudioAfterReceiver = true
            castingController?.pause()
            audioCaptureManager.stopAll()
            touchInput.endGesture()
            surfaceView.onPause()
            binding.settingsSheet.isVisible = false
            binding.playlistPanel.isVisible = false
            binding.controlBar.isVisible = false
            closePanelOnBack.isEnabled = false
            stopReceiverOnBack.isEnabled = true
            binding.receiverWaiting.text = getString(R.string.cast_receiving_from, sender)
            binding.receiverWaiting.isVisible = true
            binding.receiverPanel.isVisible = true
            binding.castStatus.isVisible = false
            tvReceiver?.offerSurface(binding.receiverVideo.holder.surface)
            updateTopLabel()
        }, onPresented = { binding.receiverWaiting.isVisible = false }, onStopped = {
            if (receivingLive) {
                receivingLive = false
                stopReceiverOnBack.isEnabled = false
                binding.receiverPanel.isVisible = false
                if (foreground) {
                    surfaceView.onResume()
                    castingController?.start()
                    resumeAudioAfterReceiver = false
                    startPersistedAudioSource()
                }
                updateTopLabel()
            }
        }, onError = { Toast.makeText(this, R.string.cast_failed, Toast.LENGTH_LONG).show() })
    }

    /**
     * Keeps the controls clear of the system bars even though they're hidden: in immersive mode
     * the bars reappear transiently over the app, and the bottom row of buttons sat right under
     * the navigation bar's Home button. In landscape the navigation bar and cutout sit at a side.
     */
    private fun applySystemBarInsets() {
        val barPadding = Padding.of(binding.controlBar)
        val sheetPadding = Padding.of(binding.settingsSheet)
        val panelPadding = Padding.of(binding.playlistPanel)
        val statusTopMargin = (binding.presetStatus.layoutParams as ViewGroup.MarginLayoutParams).topMargin
        val castLayout = binding.btnCast.layoutParams as ViewGroup.MarginLayoutParams
        val castMargin = castLayout.topMargin
        val castHeight = castLayout.height
        val fpsMargin = (binding.fpsBadge.layoutParams as ViewGroup.MarginLayoutParams).topMargin
        binding.fpsBadge.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) ViewCompat.requestApplyInsets(binding.root)
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            binding.controlBar.updatePadding(
                left = barPadding.left + bars.left, right = barPadding.right + bars.right,
                bottom = barPadding.bottom + bars.bottom,
            )
            // A centered sheet may be entirely clear of the screen's side bars and cutouts.
            val sheetWidth = binding.settingsSheet.layoutParams.width.takeIf { it > 0 } ?: binding.root.width
            val sideGap = ((binding.root.width - sheetWidth) / 2).coerceAtLeast(0)
            binding.settingsSheet.updatePadding(
                left = sheetPadding.left + (bars.left - sideGap).coerceAtLeast(0),
                top = sheetPadding.top + bars.top,
                right = sheetPadding.right + (bars.right - sideGap).coerceAtLeast(0),
                bottom = sheetPadding.bottom + bars.bottom,
            )
            binding.playlistPanel.updatePadding(
                left = panelPadding.left + bars.left, top = panelPadding.top + bars.top,
                right = panelPadding.right + bars.right, bottom = panelPadding.bottom + bars.bottom,
            )
            binding.presetStatus.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                val castSpace = if (binding.btnCast.isVisible) castMargin + castHeight else 0
                val fpsSpace = if (binding.fpsBadge.isVisible) fpsMargin + binding.fpsBadge.height else 0
                val gap = (STATUS_TOP_GAP_DP * resources.displayMetrics.density).roundToInt()
                topMargin = statusTopMargin + bars.top + castSpace + fpsSpace + gap
            }
            binding.btnCast.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = castMargin + bars.top
                marginEnd = castMargin + if (resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) bars.left else bars.right
            }
            binding.fpsBadge.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = bars.top + if (binding.btnCast.isVisible) castMargin + castHeight + fpsMargin else fpsMargin
                marginEnd = fpsMargin + if (resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) bars.left else bars.right
            }
            insets
        }
    }

    private data class Padding(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        companion object {
            fun of(view: View) = Padding(view.paddingLeft, view.paddingTop, view.paddingRight, view.paddingBottom)
        }
    }

    /** Rotation doesn't recreate the activity (see the manifest), so the control layout switches here. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (graphicsBlocked) return
        applyOrientation(newConfig.orientation)
    }

    /**
     * Portrait: preset controls, a divider, then the media keys below. Landscape: a single row —
     * preset controls (Settings last), a vertical divider, then the media keys.
     */
    private fun applyOrientation(orientation: Int) {
        val landscape = orientation == Configuration.ORIENTATION_LANDSCAPE
        val density = resources.displayMetrics.density
        binding.controlRows.orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        binding.presetControls.updateLayoutParams<LinearLayout.LayoutParams> {
            width = if (landscape) 0 else ViewGroup.LayoutParams.MATCH_PARENT
            weight = if (landscape) 1f else 0f
        }
        binding.controlDivider.updateLayoutParams<LinearLayout.LayoutParams> {
            val gap = (DIVIDER_GAP_DP * density).toInt()
            if (landscape) {
                width = density.toInt().coerceAtLeast(1)
                height = (LANDSCAPE_DIVIDER_HEIGHT_DP * density).toInt()
                setMargins(gap, 0, gap, 0)
            } else {
                width = ViewGroup.LayoutParams.MATCH_PARENT
                height = density.toInt().coerceAtLeast(1)
                setMargins(0, gap, 0, gap)
            }
        }
        binding.settingsSheet.updateLayoutParams<FrameLayout.LayoutParams> {
            width = if (landscape) minOf((LANDSCAPE_SHEET_WIDTH_DP * density).toInt(),
                resources.displayMetrics.widthPixels) else ViewGroup.LayoutParams.MATCH_PARENT
            height = if (landscape) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
        }
        binding.settingsScroll.updateLayoutParams<LinearLayout.LayoutParams> {
            height = if (landscape) 0 else ViewGroup.LayoutParams.WRAP_CONTENT
            weight = if (landscape) 1f else 0f
        }
        ViewCompat.requestApplyInsets(binding.root)
    }

    override fun onResume() {
        super.onResume()
        if (graphicsBlocked) return
        foreground = true
        if (!launchedFromAmbientPicker) AmbientAudio.setMainForeground(this, true)
        val mode = settings.touchMode
        if (binding.spinnerTouchMode.selectedItemPosition != mode.ordinal) {
            touchInput.endGesture()
            binding.spinnerTouchMode.setSelection(mode.ordinal)
        }
        updatingControls = true
        binding.switchShowFps.isChecked = settings.showFps
        updatingControls = false
        updateWallpaperSettings()
        syncTrackInfoSettings()
        updateScreenOverlays()
        binding.engineLiveInfo.removeCallbacks(refreshSettingsInfo)
        if (binding.settingsSheet.isVisible) refreshSettingsInfo.run()
        if (!launchedFromAmbientPicker) surfaceView.onResume()
        castingController?.start()
        tvReceiver?.start()
        if (resumeAudioAfterReceiver) {
            resumeAudioAfterReceiver = false
            startPersistedAudioSource()
        } else if (resumeAudioCapture || (audioConfigured &&
                (capturedInput != settings.audioInput || capturedProjection != selectedPlaybackProjection()))) {
            refreshAudioCapture()
        }
        val storageAccess = hasAllFilesAccess()
        if (storageAccess && !hadStorageAccess) {
            ratings = PresetRatings(ratingsStore.loadFavourites(), ratingsStore.loadHidden(), ratingsStore::save)
            updateFavouriteButton()
            loadPresetsInBackground()
        }
        if (storageAccess) surfaceView.milkDropRenderer.refreshCustomTransitions()
        hadStorageAccess = storageAccess
    }

    /** Observe at the Activity boundary so buttons, sliders and the preset list still feed touches. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (::surfaceView.isInitialized) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    activeTouchPointer = event.getPointerId(event.actionIndex)
                    sendPointer(event, event.actionIndex, true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val index = event.findPointerIndex(activeTouchPointer)
                    if (index >= 0) sendPointer(event, index, true)
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    if (event.getPointerId(event.actionIndex) == activeTouchPointer) {
                        val next = (0 until event.pointerCount).firstOrNull { it != event.actionIndex }
                        if (next != null) {
                            activeTouchPointer = event.getPointerId(next)
                            sendPointer(event, next, true)
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    sendPointer(event, event.actionIndex, false)
                    activeTouchPointer = -1
                }
                MotionEvent.ACTION_CANCEL -> {
                    activeTouchPointer = -1
                    surfaceView.milkDropRenderer.clearPointer()
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (::surfaceView.isInitialized && event.isFromSource(InputDevice.SOURCE_MOUSE)) {
            when (event.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE,
                MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_BUTTON_RELEASE -> {
                    val down = event.buttonState and (MotionEvent.BUTTON_PRIMARY or MotionEvent.BUTTON_SECONDARY) != 0
                    val pressed = Build.VERSION.SDK_INT >= 23 &&
                        event.actionMasked == MotionEvent.ACTION_BUTTON_PRESS &&
                        event.actionButton and (MotionEvent.BUTTON_PRIMARY or MotionEvent.BUTTON_SECONDARY) != 0
                    sendPointer(event, 0, down, pressed)
                }
                MotionEvent.ACTION_HOVER_EXIT -> surfaceView.milkDropRenderer.clearPointer()
            }
        }
        return super.dispatchGenericMotionEvent(event)
    }

    private fun sendPointer(event: MotionEvent, index: Int, down: Boolean, pressed: Boolean = false) {
        val viewport = binding.surfaceContainer
        if (viewport.width <= 0 || viewport.height <= 0) return
        viewport.getLocationInWindow(pointerWindowOrigin)
        val x = (event.getX(index) - pointerWindowOrigin[0]) / viewport.width
        val y = (event.getY(index) - pointerWindowOrigin[1]) / viewport.height
        val inside = x in 0.0f..1.0f && y in 0.0f..1.0f
        surfaceView.milkDropRenderer.updatePointer(
            if (inside) x else -1.0f, if (inside) y else -1.0f, down, pressed,
        )
    }

    private fun updateVisualTouch(view: View, event: MotionEvent) {
        val mode = if (binding.settingsSheet.isVisible || binding.playlistPanel.isVisible) TouchMode.OFF else settings.touchMode
        touchInput.onTouch(event, view.width, view.height, mode)
    }

    override fun onPause() {
        super.onPause()
        if (graphicsBlocked) return
        foreground = false
        if (BuildConfig.HAS_NOTIFICATION_ACCESS) nowPlayingMonitor.stop()
        updateScreenOverlays()
        binding.engineLiveInfo.removeCallbacks(refreshSettingsInfo)
        (binding.castButtonIcon.drawable as? Animatable)?.stop()
        tvReceiver?.stop()
        castingController?.pause()
        consumedRemoteKeys.clear()
        // Keep explicit capture running through brief pauses, as before. Yield when a wallpaper
        // or dream is visible so the two visualizers do not open competing readers.
        if (!launchedFromAmbientPicker && (settings.audioInput == AudioInput.AUTOMATIC || AmbientAudio.visible)) {
            pauseAudioCapture()
        }
        AmbientAudio.setMainForeground(this, false)
        activeTouchPointer = -1
        surfaceView.milkDropRenderer.clearPointer()
        touchInput.endGesture()
        if (!launchedFromAmbientPicker) surfaceView.onPause()
    }

    override fun onDestroy() {
        if (::surfaceView.isInitialized) surfaceView.milkDropRenderer.onFrameRateMeasured = null
        tvReceiver?.close(); tvReceiver = null
        castingController?.close()
        castingController = null
        super.onDestroy()
        searchGeneration++
        if (::audioCaptureManager.isInitialized) {
            audioCaptureManager.onAutomaticSourceChanged = null
            audioCaptureManager.setPlaybackProjection(null)
        }
        PlaybackAudioAccess.removeListener(playbackAccessChanged)
        PlaybackAudioAccess.removeEndedListener(playbackAccessEnded)
        AmbientAudio.removeVisibilityListener(ambientAudioStarted)
        if (::binding.isInitialized) {
            binding.engineLiveInfo.removeCallbacks(refreshSettingsInfo)
            binding.playlistSearch.removeCallbacks(pendingSearch)
            binding.presetStatus.removeCallbacks(hidePresetName)
        }
        searchExecutor.shutdownNow()
        ratingsWriter.shutdown() // lets a pending save finish
    }

    private fun setImmersiveFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    /**
     * Taps toggle controls; surface swipes provide preset/list/shuffle shortcuts.
     * Overlay views keep their own touch handling, and taps outside settings still close it.
     */
    private fun setupGestures() {
        surfaceView.isFocusable = false // Remote focus belongs to the overlay controls.
        surfaceView.isSoundEffectsEnabled = false
        surfaceView.setOnClickListener {
            if (binding.playlistPanel.isVisible) return@setOnClickListener
            if (binding.settingsSheet.isVisible) closeSettingsSheet() else toggleControlBar()
        }
        for (target in listOf<View>(surfaceView, binding.castStatus)) {
            target.isFocusable = false
            target.isSoundEffectsEnabled = false
            if (target !== surfaceView) target.setOnClickListener { surfaceView.performClick() }
            target.setOnTouchListener(VisualizationTouchListener(this,
                canSwipe = {
                    settings.swipeGesturesEnabled && !(target === surfaceView && settings.touchMode == TouchMode.DRAW) &&
                        !binding.settingsSheet.isVisible && !binding.playlistPanel.isVisible
                },
                onFingerTouch = if (target === surfaceView) ::updateVisualTouch else null,
                onSwipe = { swipe ->
                    when (swipe) {
                        VisualizationTouchListener.Swipe.LEFT -> surfaceView.milkDropRenderer.requestNavigation(Navigation.Next)
                        VisualizationTouchListener.Swipe.RIGHT -> surfaceView.milkDropRenderer.requestNavigation(Navigation.Previous)
                        VisualizationTouchListener.Swipe.UP -> {
                            remoteNavigation = false
                            openPlaylistPanel(restoreControls = false)
                        }
                        VisualizationTouchListener.Swipe.DOWN -> toggleShuffleWithFeedback()
                    }
                },
            ))
        }
    }

    private fun toggleShuffleWithFeedback() {
        toggleShuffle()
        Toast.makeText(this, if (shuffleEnabled) R.string.shuffle_enabled else
            R.string.shuffle_disabled, Toast.LENGTH_SHORT).show()
    }

    private fun toggleShuffle() {
        shuffleEnabled = !shuffleEnabled
        settings.shuffleEnabled = shuffleEnabled
        updateShuffleButton()
        surfaceView.milkDropRenderer.shuffleEnabled = shuffleEnabled
    }

    private fun setupControlBar() {
        listOf(binding.btnPrevious, binding.btnNext, binding.btnShuffle, binding.btnFavourite,
            binding.btnPlaylist, binding.btnSettings, binding.btnMediaPrevious,
            binding.btnMediaPlayPause, binding.btnMediaNext).forEach {
            it.setBackgroundResource(R.drawable.sidebar_button_background)
        }
        binding.btnNext.setOnClickListener {
            surfaceView.milkDropRenderer.requestNavigation(Navigation.Next)
        }
        binding.btnPrevious.setOnClickListener {
            surfaceView.milkDropRenderer.requestNavigation(Navigation.Previous)
        }
        binding.btnShuffle.setOnClickListener { toggleShuffle() }
        binding.btnPlaylist.setOnClickListener { openPlaylistPanel() }
        binding.btnSettings.setOnClickListener { openSettingsSheet() }
        binding.btnFavourite.setOnClickListener {
            val path = currentPresetPath ?: return@setOnClickListener
            ratings.toggleFavourite(path)
            presetAdapter.refreshRatings(path)
            if (favouritesOnly) scheduleSearch()
            updateFavouriteButton()
        }
        binding.btnMediaPrevious.setOnClickListener { dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
        binding.btnMediaPlayPause.setOnClickListener { dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
        binding.btnMediaNext.setOnClickListener { dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT) }
    }

    private fun updateFavouriteButton() {
        val favourite = currentPresetPath?.let { ratings.isFavourite(it) } == true
        binding.btnFavourite.isActivated = favourite
        ViewCompat.setStateDescription(
            binding.btnFavourite,
            getString(if (favourite) R.string.state_on else R.string.state_off),
        )
    }

    private fun updateShuffleButton() {
        binding.btnShuffle.isActivated = shuffleEnabled
        ViewCompat.setStateDescription(
            binding.btnShuffle,
            getString(if (shuffleEnabled) R.string.state_on else R.string.state_off),
        )
    }

    private fun setupSettingsSheet() {
        binding.btnWirelessDisplay.isVisible = WirelessDisplaySettings.available(this)
        binding.wirelessDisplayDescription.isVisible = binding.btnWirelessDisplay.isVisible
        binding.btnWirelessDisplay.setOnClickListener {
            if (!(castingController?.openWirelessDisplaySettings() ?: WirelessDisplaySettings.open(this))) {
                Toast.makeText(this, R.string.cast_wireless_unavailable, Toast.LENGTH_LONG).show()
            }
        }
        listOf(binding.switchAutoAdvance, binding.switchBeatCuts, binding.switchPresetNameDuringTransitions,
            binding.switchScreenDependentRendering, binding.switchShowFps, binding.switchStereoInternalAudio,
            binding.switchTrackInfo, binding.switchAlbumArt, binding.switchSingleVisual,
            binding.switchSwipeGestures, binding.resetAudioSensitivity,
            binding.sliderMeshSizeX, binding.sliderMeshSizeY, binding.inputMeshSizeX, binding.inputMeshSizeY,
            binding.sliderAudioSensitivity, binding.sliderFftShaderScaling, binding.sliderFftShaderNoiseFloor).forEach {
            it.setBackgroundResource(R.drawable.remote_focus_background)
        }
        setupSliderCompanion(binding.sliderMeshSizeX, binding.inputMeshSizeX)
        setupSliderCompanion(binding.sliderMeshSizeY, binding.inputMeshSizeY)
        setupSliderCompanion(binding.sliderAudioSensitivity, binding.resetAudioSensitivity)
        binding.sliderMeshSizeX.nextFocusDownId = R.id.sliderMeshSizeY
        binding.inputMeshSizeX.nextFocusDownId = R.id.inputMeshSizeY
        binding.sliderMeshSizeY.nextFocusUpId = R.id.sliderMeshSizeX
        binding.inputMeshSizeY.nextFocusUpId = R.id.inputMeshSizeX
        binding.inputMeshSizeY.nextFocusDownId = R.id.spinnerQuality
        binding.resetAudioSensitivity.nextFocusDownId = R.id.sliderFftShaderScaling
        binding.resetAudioSensitivity.nextFocusUpId = R.id.sliderAudioSensitivity
        binding.btnCloseSettings.setOnClickListener { closeSettingsSheet() }
        binding.switchPresetNameDuringTransitions.setOnCheckedChangeListener { _, checked ->
            if (updatingControls) return@setOnCheckedChangeListener
            settings.showPresetNameDuringTransitions = checked
            if (!checked) {
                presetNameShownUntil = 0L
                binding.presetStatus.removeCallbacks(hidePresetName)
            }
            updateTopLabel()
        }
        binding.switchScreenDependentRendering.setOnCheckedChangeListener { _, checked ->
            if (updatingControls) return@setOnCheckedChangeListener
            settings.screenDependentRendering = checked
            surfaceView.milkDropRenderer.screenDependentRendering = checked
        }
        binding.switchShowFps.setOnCheckedChangeListener { _, checked ->
            if (updatingControls) return@setOnCheckedChangeListener
            settings.showFps = checked
            updateScreenOverlays()
        }
        binding.spinnerTouchMode.onUserSelection { index ->
            val mode = TouchMode.entries[index]
            if (mode != settings.touchMode) {
                settings.touchMode = mode
                touchInput.endGesture()
            }
        }
        setupTrackInfoSettings()
        setupWallpaperSettings()
        binding.switchAutoAdvance.setOnCheckedChangeListener { _, checked ->
            if (updatingControls) return@setOnCheckedChangeListener
            autoAdvanceEnabled = checked
            settings.autoAdvanceEnabled = checked
            surfaceView.milkDropRenderer.autoAdvanceEnabled = checked
        }
        binding.switchBeatCuts.setOnCheckedChangeListener { _, checked ->
            if (updatingControls) return@setOnCheckedChangeListener
            beatCutsEnabled = checked
            settings.beatCutsEnabled = checked
            surfaceView.milkDropRenderer.beatCutsEnabled = checked
        }
        binding.spinnerPresetDuration.onUserSelection { index ->
            if (index != presetDurationIndex) {
                presetDurationIndex = index
                settings.presetDurationSeconds = PresetTiming.durations[index]
                surfaceView.milkDropRenderer.presetDurationSeconds = settings.presetDurationSeconds.toDouble()
            }
        }
        binding.spinnerAdditionalRandom.onUserSelection { index ->
            if (index != additionalRandomIndex) {
                additionalRandomIndex = index
                settings.additionalRandomSeconds = PresetTiming.additionalRandom[index]
                surfaceView.milkDropRenderer.additionalRandomSeconds = settings.additionalRandomSeconds.toDouble()
            }
        }
        binding.spinnerTransitionTime.onUserSelection { index ->
            if (index != transitionTimeIndex) {
                transitionTimeIndex = index
                settings.transitionSeconds = PresetTiming.transitions[index]
                surfaceView.milkDropRenderer.instantTransitions = settings.transitionSeconds == 0f
                surfaceView.milkDropRenderer.transitionSeconds = settings.transitionSeconds.toDouble()
            }
        }
        updateFrameRateOptions()
        binding.spinnerQuality.onUserSelection { index ->
            if (index == qualityIndex) return@onUserSelection
            qualityIndex = index
            settings.qualityIndex = qualityIndex
            applyQuality()
        }
        binding.sliderMeshSizeX.onUserProgress { columns ->
            applyMeshSize(columns = columns + MESH_SIZE_MIN)
        }
        binding.sliderMeshSizeY.onUserProgress { rows ->
            applyMeshSize(rows = rows + MESH_SIZE_MIN)
        }
        setupMeshSizeInput(binding.inputMeshSizeX) { columns -> applyMeshSize(columns = columns) }
        setupMeshSizeInput(binding.inputMeshSizeY) { rows -> applyMeshSize(rows = rows) }
        binding.switchStereoInternalAudio.setOnCheckedChangeListener { _, checked ->
            if (updatingControls) return@setOnCheckedChangeListener
            settings.stereoInternalAudio = checked
            playbackConsentRequested = false
            if (!checked) PlaybackAudioAccess.close()
            if (checked && settings.audioInput == AudioInput.MIC) startAudioInput(AudioInput.INTERNAL)
            else startPersistedAudioSource()
        }
        binding.groupAudioSource.onUserSelection { id ->
            audioCaptureManager.stopAll()
            startAudioInput(AUDIO_INPUT_BUTTON_IDS.entries.first { it.value == id }.key)
        }
        binding.switchSwipeGestures.setOnCheckedChangeListener { _, checked ->
            settings.swipeGesturesEnabled = checked
        }
        binding.resetAudioSensitivity.setOnClickListener {
            settings.audioSensitivity = AudioTuning.SENSITIVITY_DEFAULT
            binding.sliderAudioSensitivity.progress = (AudioTuning.SENSITIVITY_DEFAULT * 10).roundToInt()
            surfaceView.milkDropRenderer.audioSensitivity = settings.audioSensitivity
            updateAudioTuningLabels()
        }
        binding.sliderAudioSensitivity.onUserProgress { progress ->
            settings.audioSensitivity = progress / 10.0f
            surfaceView.milkDropRenderer.audioSensitivity = settings.audioSensitivity
            updateAudioTuningLabels()
        }
        binding.sliderFftShaderScaling.onUserProgress { progress ->
            settings.fftShaderScaling = progress / 100.0f
            surfaceView.milkDropRenderer.fftShaderScaling = settings.fftShaderScaling
            updateAudioTuningLabels()
        }
        binding.sliderFftShaderNoiseFloor.onUserProgress { progress ->
            settings.fftShaderNoiseFloor = progress / 100.0f
            surfaceView.milkDropRenderer.fftShaderNoiseFloor = settings.fftShaderNoiseFloor
            updateAudioTuningLabels()
        }
    }

    private fun setupTrackInfoSettings() {
        if (!BuildConfig.HAS_NOTIFICATION_ACCESS) {
            binding.trackInfoSettingsHeading.isVisible = false
            binding.switchTrackInfo.isVisible = false
            binding.switchAlbumArt.isVisible = false
            return
        }
        binding.switchTrackInfo.setOnCheckedChangeListener { _, checked ->
            if (updatingControls) return@setOnCheckedChangeListener
            settings.showTrackInfo = checked
            syncTrackInfoSettings()
            if (checked && !nowPlayingMonitor.hasAccess()) {
                AlertDialog.Builder(this).setTitle(R.string.media_access_title)
                    .setMessage(R.string.media_access_message)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.media_access_open_settings) { _, _ -> openMediaAccessSettings() }
                    .show()
            }
        }
        binding.switchAlbumArt.setOnCheckedChangeListener { _, checked ->
            if (updatingControls) return@setOnCheckedChangeListener
            settings.showAlbumArt = checked
            syncTrackInfoSettings()
        }
        binding.btnMediaAccess.setOnClickListener { openMediaAccessSettings() }
    }

    private fun syncTrackInfoSettings() {
        if (!BuildConfig.HAS_NOTIFICATION_ACCESS) return
        updatingControls = true
        binding.switchTrackInfo.isChecked = settings.showTrackInfo
        binding.switchAlbumArt.isChecked = settings.showAlbumArt
        binding.switchAlbumArt.isEnabled = settings.showTrackInfo
        updatingControls = false
        binding.btnMediaAccess.isVisible = settings.showTrackInfo && !nowPlayingMonitor.hasAccess()
        if (settings.showTrackInfo && foreground && !launchedFromAmbientPicker) {
            nowPlayingMonitor.start(settings.showAlbumArt)
        } else {
            nowPlayingMonitor.stop()
            onTrackChanged(null)
        }
    }

    private fun openMediaAccessSettings() {
        // The listener settings action was present on Android 5.0 before it was a public constant.
        if (!tryOpenSystemSettings(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))) {
            Toast.makeText(this, R.string.media_access_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    private fun setupWallpaperSettings() {
        ViewCompat.setAccessibilityHeading(binding.wallpaperSection, true)
        binding.btnSetWallpaper.setOnClickListener {
            val preview = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(
                WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, ComponentName(this, MilkDropWallpaperService::class.java))
            if (!tryOpenSystemSettings(preview) &&
                !tryOpenSystemSettings(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
            ) {
                Toast.makeText(this, R.string.setting_wallpaper_unavailable, Toast.LENGTH_SHORT).show()
            }
        }
        binding.btnScreensaverSettings.setOnClickListener {
            if (!tryOpenSystemSettings(Intent("android.settings.DREAM_SETTINGS"))) {
                Toast.makeText(this, R.string.setting_screensaver_unavailable, Toast.LENGTH_SHORT).show()
            }
        }
        binding.switchSingleVisual.setOnCheckedChangeListener { _, checked ->
            if (updatingControls) return@setOnCheckedChangeListener
            if (checked) {
                updateWallpaperSettings()
                openAmbientPresetSelection(binding.switchSingleVisual)
            } else {
                settings.ambientSingleVisual = false
                updateWallpaperSettings()
            }
        }
        binding.btnSelectedVisual.setOnClickListener { openAmbientPresetSelection(it) }
        updateWallpaperSettings()
    }

    private fun tryOpenSystemSettings(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private fun updateWallpaperSettings() {
        val previousUpdate = updatingControls
        updatingControls = true
        binding.switchSingleVisual.isChecked = settings.ambientSingleVisual
        updatingControls = previousUpdate
        binding.btnSelectedVisual.isVisible = settings.ambientSingleVisual
        binding.btnSelectedVisual.text = settings.ambientPresetPath?.let {
            getString(R.string.setting_selected_visual, File(it).nameWithoutExtension)
        }
    }

    private fun openAmbientPresetSelection(
        returnView: View,
        preselected: String? = settings.ambientPresetPath ?: currentPresetPath ?: settings.lastPresetPath,
    ) {
        selectingAmbientPreset = true
        proposedAmbientPreset = preselected
        ambientSelectionReturnView = returnView
        binding.wallpaperSelectionBar.isVisible = true
        binding.btnClosePlaylist.isVisible = false
        binding.playlistSearch.nextFocusUpId = R.id.btnCancelVisualSelection
        binding.btnFavouritesOnly.nextFocusRightId = R.id.btnUseVisualSelection
        updateAmbientSelection()
        openPlaylistPanel(restoreControls = false)
    }

    private fun updateAmbientSelection() {
        val path = proposedAmbientPreset
        binding.wallpaperSelectionName.text = path?.let {
            getString(R.string.setting_selected_visual, File(it).nameWithoutExtension)
        } ?: getString(R.string.wallpaper_selection_prompt)
        binding.btnUseVisualSelection.isEnabled = path != null &&
            presetEntries.any { it.path == path && it.playlistIndex != null }
    }

    private fun updateAudioTuningLabels() {
        binding.audioSensitivityLabel.text = getString(R.string.audio_sensitivity_value, settings.audioSensitivity)
        binding.fftShaderScalingLabel.text = getString(R.string.fft_shader_scaling_value, settings.fftShaderScaling)
        binding.fftShaderNoiseFloorLabel.text = getString(R.string.fft_shader_noise_floor_value, settings.fftShaderNoiseFloor)
    }

    private fun applyMeshSize(
        columns: Int = settings.meshColumns,
        rows: Int = settings.meshRows,
    ) {
        val boundedColumns = columns.coerceIn(MESH_SIZE_MIN, MESH_SIZE_MAX)
        val boundedRows = rows.coerceIn(MESH_SIZE_MIN, MESH_SIZE_MAX)
        settings.meshColumns = boundedColumns
        settings.meshRows = boundedRows
        surfaceView.milkDropRenderer.meshSize = MeshSize(boundedColumns, boundedRows)
        syncMeshSizeControls(boundedColumns, boundedRows)
    }

    /** Keeps sliders and editable values together without disrupting an in-progress numeric edit. */
    private fun syncMeshSizeControls(columns: Int, rows: Int) {
        val wasUpdating = updatingControls
        updatingControls = true
        binding.sliderMeshSizeX.progress = columns - MESH_SIZE_MIN
        binding.sliderMeshSizeY.progress = rows - MESH_SIZE_MIN
        if (!binding.inputMeshSizeX.hasFocus()) binding.inputMeshSizeX.setText(columns.toString())
        if (!binding.inputMeshSizeY.hasFocus()) binding.inputMeshSizeY.setText(rows.toString())
        updatingControls = wasUpdating
    }

    /** OK leaves slider adjustment for its adjacent value/reset control. */
    private fun setupSliderCompanion(slider: SeekBar, companion: View) {
        slider.nextFocusRightId = companion.id
        companion.nextFocusLeftId = slider.id
        slider.setOnKeyListener { _, key, event ->
            if (key in setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    consumedRemoteKeys.add(key)
                    companion.requestFocus()
                }
                true
            } else false
        }
    }

    private fun setupMeshSizeInput(input: EditText, apply: (Int) -> Unit) {
        fun commit() {
            val value = input.text.toString().toIntOrNull()?.coerceIn(MESH_SIZE_MIN, MESH_SIZE_MAX)
            apply(value ?: if (input === binding.inputMeshSizeX) settings.meshColumns else settings.meshRows)
        }
        input.setOnFocusChangeListener { _, hasFocus -> if (!hasFocus) commit() }
        // Numeric entry remains available through OK/the on-screen keyboard.
        // Arrows move between the field and slider instead of trapping focus.
        input.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    commit()
                    (if (input === binding.inputMeshSizeX) binding.sliderMeshSizeX else binding.sliderMeshSizeY).requestFocus()
                }
                true
            } else false
        }
        input.setOnEditorActionListener { _, actionId, event ->
            val imeKey = event?.takeIf {
                it.flags and (KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_EDITOR_ACTION) != 0
            }
            when {
                imeKey != null -> {
                    // A keyboard can send Enter as a key pair. Submit once, on release.
                    if (imeKey.action != KeyEvent.ACTION_UP || imeKey.isCanceled) {
                        return@setOnEditorActionListener true
                    }
                }
                event != null && actionId != EditorInfo.IME_ACTION_DONE ->
                    return@setOnEditorActionListener false
                event == null && actionId != EditorInfo.IME_ACTION_DONE &&
                    actionId != EditorInfo.IME_ACTION_GO && actionId != EditorInfo.IME_NULL ->
                    return@setOnEditorActionListener false
            }
            if (event == null || imeKey != null) {
                WindowCompat.getInsetsController(window, input).hide(WindowInsetsCompat.Type.ime())
            }
            commit()
            input.clearFocus()
            true
        }
    }

    private fun SeekBar.onUserProgress(action: (Int) -> Unit) {
        keyProgressIncrement = 1
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && !updatingControls) action(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
    }

    private fun configureTimingSpinner(spinner: Spinner, labels: Int, index: Int) {
        spinner.adapter = ArrayAdapter.createFromResource(this, labels, android.R.layout.simple_spinner_item).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spinner.setSelection(index)
    }

    private fun processorInfo(): String = ProcessorNames.displayName(
        manufacturer = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER else "",
        model = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else "",
        hardware = Build.HARDWARE,
        unavailable = getString(R.string.engine_info_unavailable),
    )

    private fun castingFrameRateLimited() = castState.casting || castState.connecting || castState.disconnecting

    private fun updateFrameRateOptions() {
        val values = FrameRates.available(castingFrameRateLimited())
        val selected = FrameRates.effective(FrameRates.options[fpsIndex], castingFrameRateLimited())
        binding.spinnerFrameRate.onItemSelectedListener = null
        binding.spinnerFrameRate.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item,
            values.map { if (it == 0) getString(R.string.fps_max) else "$it FPS" }).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        binding.spinnerFrameRate.setSelection(values.indexOf(selected).coerceAtLeast(0))
        // Adapter changes can deliver a delayed selection event; ignore unchanged selections.
        binding.spinnerFrameRate.onUserSelection { index ->
            val value = values.getOrNull(index) ?: return@onUserSelection
            if (value != FrameRates.effective(FrameRates.options[fpsIndex], castingFrameRateLimited())) {
                fpsIndex = FrameRates.indexFor(value)
                settings.fpsIndex = fpsIndex
                applyFrameRate()
            }
        }
    }

    @Suppress("DEPRECATION") // The window display API is needed on Android 9.
    private fun applyFrameRate() {
        val fps = FrameRates.effective(FrameRates.options[fpsIndex], castingFrameRateLimited())
        surfaceView.targetFps = fps
        val display = surfaceView.display ?: windowManager.defaultDisplay
        val highest = if (Build.VERSION.SDK_INT >= 23) {
            val mode = display.mode
            display.supportedModes.filter {
                it.physicalWidth == mode.physicalWidth && it.physicalHeight == mode.physicalHeight
            }.maxOfOrNull { it.refreshRate } ?: mode.refreshRate
        } else display.refreshRate
        window.attributes = window.attributes.apply {
            // Ask for high-refresh modes without changing screen resolution or slowing UI
            // to 24/30 Hz. Android still makes the final choice based on device policy.
            preferredRefreshRate = if (fps == 0) highest else if (fps > 60) fps.toFloat() else 0f
        }
        // Discard samples measured under the previous cap without resetting resolution.
        renderQuality.resetSamples()
    }

    private fun Spinner.onUserSelection(action: (Int) -> Unit) {
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!updatingControls && position >= 0) action(position)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    /** Runs [action] when the user picks a different option, not when code changes the selection. */
    private fun RadioGroup.onUserSelection(action: (checkedId: Int) -> Unit) {
        setOnCheckedChangeListener { _, checkedId ->
            if (!updatingControls && checkedId != View.NO_ID) action(checkedId)
        }
    }

    private fun openSettingsSheet() {
        if (!binding.settingsSheet.isVisible) restoreControlsAfterSettings = binding.controlBar.isVisible
        binding.controlBar.isVisible = false
        binding.settingsSheet.isVisible = true
        binding.engineAppVersion.text = getString(R.string.engine_app_version, BuildConfig.VERSION_NAME)
        binding.engineUpstreamInfo.text = getString(R.string.engine_upstream_info,
            BuildConfig.PROJECTM_VERSION, BuildConfig.PROJECTM_COMMIT)
        binding.engineLiveInfo.removeCallbacks(refreshSettingsInfo)
        refreshSettingsInfo.run()
        binding.settingsScroll.scrollTo(0, 0)
        closePanelOnBack.isEnabled = true
        if (remoteNavigation) binding.switchAutoAdvance.requestFocus()
        updateTopLabel()
    }

    private fun closeSettingsSheet() {
        if (launchedFromAmbientPicker) {
            finish()
            return
        }
        val showControls = restoreControlsAfterSettings
        binding.engineLiveInfo.removeCallbacks(refreshSettingsInfo)
        binding.settingsSheet.isVisible = false
        binding.controlBar.isVisible = showControls
        closePanelOnBack.isEnabled = showControls || binding.playlistPanel.isVisible
        if (remoteNavigation && showControls) binding.btnSettings.requestFocus()
        updateTopLabel()
    }

    private fun setupPlaylistPanel() {
        binding.playlistRecyclerView.layoutManager = LinearLayoutManager(this)
        presetAdapter = PresetListAdapter(
            ratings = { ratings },
            onHeaderFocus = { search ->
                when {
                    search -> binding.playlistSearch.requestFocus()
                    selectingAmbientPreset -> binding.btnCancelVisualSelection.requestFocus()
                    else -> binding.btnClosePlaylist.requestFocus()
                }
            },
            onPresetClick = { entry ->
                if (!ratings.isHidden(entry.path)) {
                    if (selectingAmbientPreset) {
                        proposedAmbientPreset = entry.path
                        presetAdapter.updateCurrent(entry.path)
                        updateAmbientSelection()
                    } else {
                        surfaceView.milkDropRenderer.requestNavigation(Navigation.JumpTo(entry.path))
                    }
                }
            },
            onFavouriteToggled = { entry ->
                ratings.toggleFavourite(entry.path)
                if (entry.path == currentPresetPath) updateFavouriteButton()
                if (favouritesOnly) scheduleSearch()
            },
            onHiddenToggled = { entry ->
                ratings.toggleHidden(entry.path)
                applyPlaylist()
            },
        )
        binding.playlistRecyclerView.adapter = presetAdapter

        binding.btnClosePlaylist.setOnClickListener { closePlaylistPanel() }
        binding.btnCancelVisualSelection.setOnClickListener { closePlaylistPanel() }
        binding.btnUseVisualSelection.setOnClickListener {
            if (!selectingAmbientPreset) return@setOnClickListener
            val path = proposedAmbientPreset ?: return@setOnClickListener
            settings.useAmbientPreset(path)
            closePlaylistPanel()
        }
        binding.btnFavouritesOnly.setOnClickListener {
            favouritesOnly = !favouritesOnly
            updateFavouritesOnlyButton()
            scheduleSearch()
        }
        updateFavouritesOnlyButton()
        binding.playlistSearch.doAfterTextChanged { scheduleSearch() }
        binding.btnClosePlaylist.setOnKeyListener { _, key, event ->
            if (key == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    presetAdapter.focusLastRow(binding.playlistRecyclerView, 0)
                    consumedRemoteKeys.add(key)
                }
                true
            } else false
        }
        binding.playlistSearch.setOnKeyListener { _, key, event ->
            val keyboardVisible = ViewCompat.getRootWindowInsets(binding.playlistSearch)
                ?.isVisible(WindowInsetsCompat.Type.ime()) == true
            if (remoteNavigation && !keyboardVisible && event.action == KeyEvent.ACTION_DOWN &&
                (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                // EditText otherwise consumes these arrows for its cursor, trapping header focus.
                if (key == KeyEvent.KEYCODE_DPAD_RIGHT) binding.btnFavouritesOnly.requestFocus()
                else presetAdapter.focusLastRow(binding.playlistRecyclerView, 2)
                consumedRemoteKeys.add(key)
                true
            } else false
        }
    }

    private fun updateFavouritesOnlyButton() {
        binding.btnFavouritesOnly.isActivated = favouritesOnly
        val description = getString(if (favouritesOnly) R.string.state_on else R.string.state_off)
        ViewCompat.setStateDescription(binding.btnFavouritesOnly, description)
    }

    private fun openPlaylistPanel(restoreControls: Boolean = binding.controlBar.isVisible) {
        restoreControlsAfterPlaylist = restoreControls
        binding.controlBar.isVisible = false
        binding.playlistSearch.setText("")
        binding.playlistPanel.isVisible = true
        closePanelOnBack.isEnabled = true
        updateTopLabel()

        val entries = visibleEntries()
        showSearchResults(entries, "")
        val highlight = if (selectingAmbientPreset) proposedAmbientPreset else currentPresetPath
        val current = entries.indexOfFirst { it.path == highlight }
        if (current >= 0) binding.playlistRecyclerView.scrollToPosition(current)
        if (remoteNavigation) {
            if (selectingAmbientPreset) binding.btnCancelVisualSelection.requestFocus()
            else binding.btnClosePlaylist.requestFocus()
            binding.playlistRecyclerView.post {
                if (binding.playlistPanel.isVisible) {
                    binding.playlistRecyclerView.layoutManager?.findViewByPosition(current.coerceAtLeast(0))?.requestFocus()
                }
            }
        }
    }

    /** The List before the search query: all presets, or only favourites. */
    private fun visibleEntries(): List<PresetEntry> =
        if (favouritesOnly) presetEntries.filter { ratings.isFavourite(it.path) } else presetEntries

    private fun closePlaylistPanel() {
        val returnView = ambientSelectionReturnView
        if (selectingAmbientPreset) {
            selectingAmbientPreset = false
            proposedAmbientPreset = null
            ambientSelectionReturnView = null
            binding.wallpaperSelectionBar.isVisible = false
            binding.btnClosePlaylist.isVisible = true
            binding.playlistSearch.nextFocusUpId = View.NO_ID
            binding.btnFavouritesOnly.nextFocusRightId = R.id.btnClosePlaylist
            updateWallpaperSettings()
        }
        searchGeneration++
        binding.playlistSearch.removeCallbacks(pendingSearch)
        // The search box's keyboard otherwise stays up after picking a preset, covering (and
        // swallowing taps meant for) the controls.
        binding.playlistSearch.clearFocus()
        WindowCompat.getInsetsController(window, binding.playlistSearch).hide(WindowInsetsCompat.Type.ime())
        binding.playlistPanel.isVisible = false
        binding.controlBar.isVisible = restoreControlsAfterPlaylist
        closePanelOnBack.isEnabled = restoreControlsAfterPlaylist || binding.settingsSheet.isVisible
        if (remoteNavigation && restoreControlsAfterPlaylist) binding.btnPlaylist.requestFocus()
        if (remoteNavigation && returnView?.isVisible == true) returnView.requestFocus()
        updateTopLabel()
    }

    /**
     * Waits for a pause in typing, then filters ~15k paths off the main thread, so each keystroke
     * doesn't re-filter and rebind the whole list. Results from an older query are dropped.
     */
    private fun scheduleSearch() {
        binding.playlistSearch.removeCallbacks(pendingSearch)
        val generation = ++searchGeneration
        pendingSearch = Runnable {
            val query = binding.playlistSearch.text?.toString().orEmpty()
            val entries = visibleEntries()
            searchExecutor.execute {
                val filtered = PresetSearch.filter(entries, query)
                runOnUiThread {
                    if (!isDestroyed && binding.playlistPanel.isVisible && generation == searchGeneration) {
                        showSearchResults(filtered, query)
                    }
                }
            }
        }
        binding.playlistSearch.postDelayed(pendingSearch, SEARCH_DEBOUNCE_MS)
    }

    private fun showSearchResults(entries: List<PresetEntry>, query: String) {
        presetAdapter.submit(entries, if (selectingAmbientPreset) proposedAmbientPreset else currentPresetPath)
        binding.playlistResultsStatus.apply {
            text = when {
                entries.isNotEmpty() -> resources.getQuantityString(R.plurals.playlist_result_count, entries.size, entries.size)
                query.isNotBlank() && favouritesOnly -> getString(R.string.playlist_no_favourite_results)
                query.isNotBlank() -> getString(R.string.playlist_no_results)
                favouritesOnly -> getString(R.string.playlist_no_favourites)
                else -> getString(R.string.playlist_empty)
            }
            isVisible = true
        }
    }

    private fun toggleControlBar() {
        binding.controlBar.isVisible = !binding.controlBar.isVisible
        closePanelOnBack.isEnabled = binding.controlBar.isVisible
        if (remoteNavigation && binding.controlBar.isVisible) binding.btnNext.requestFocus()
        updateTopLabel()
    }

    private fun isTelevision(): Boolean =
        resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

    private fun showRemoteControls() {
        binding.controlBar.isVisible = true
        closePanelOnBack.isEnabled = true
        binding.btnNext.requestFocus()
        updateTopLabel()
    }

    private fun hideRemoteControls() {
        // A held OK may have pressed a button before it became a hide gesture.
        currentFocus?.apply {
            isPressed = false
            cancelPendingInputEvents()
            clearFocus()
        }
        binding.controlBar.isVisible = false
        closePanelOnBack.isEnabled = false
        updateTopLabel()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (graphicsBlocked || !::binding.isInitialized) return super.dispatchKeyEvent(event)
        val key = event.keyCode
        if (receivingLive) {
            if (key in intArrayOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER,
                    KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_MENU)) return true
            return super.dispatchKeyEvent(event) // Back stops receiving; volume/system keys keep working.
        }
        // Keep repeats and key-up away from whichever panel a shortcut just opened.
        if (key in consumedRemoteKeys) {
            if (event.action == KeyEvent.ACTION_UP) consumedRemoteKeys.remove(key)
            return true
        }
        val confirmKey = key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER ||
            key == KeyEvent.KEYCODE_NUMPAD_ENTER
        val navigationKey = key in intArrayOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)
        if (navigationKey && event.action == KeyEvent.ACTION_DOWN) {
            remoteNavigation = true
            if (!binding.settingsSheet.isVisible && !binding.playlistPanel.isVisible) {
                if (!binding.controlBar.isVisible) {
                    consumedRemoteKeys.add(key)
                    if (event.repeatCount == 0) {
                        when (key) {
                            KeyEvent.KEYCODE_DPAD_LEFT -> binding.btnPrevious.performClick()
                            KeyEvent.KEYCODE_DPAD_RIGHT -> binding.btnNext.performClick()
                            KeyEvent.KEYCODE_DPAD_DOWN -> toggleShuffleWithFeedback()
                            KeyEvent.KEYCODE_DPAD_UP -> openPlaylistPanel()
                            else -> showRemoteControls()
                        }
                    }
                    return true
                }
                if (confirmKey && event.isLongPress) {
                    consumedRemoteKeys.add(key)
                    hideRemoteControls()
                    return true
                }
                if (key == KeyEvent.KEYCODE_DPAD_UP && binding.btnCast.isVisible &&
                    currentFocus != binding.btnCast) {
                    consumedRemoteKeys.add(key)
                    binding.btnCast.requestFocus()
                    return true
                }
                if (key == KeyEvent.KEYCODE_DPAD_DOWN && currentFocus == binding.btnCast) {
                    consumedRemoteKeys.add(key)
                    binding.btnSettings.requestFocus()
                    return true
                }
                if (currentFocus == null) {
                    showRemoteControls()
                    consumedRemoteKeys.add(key)
                    return true
                }
            }
        }
        // Ordinary D-pad/OK/Back navigation is sufficient; Menu is an optional shortcut.
        if (key == KeyEvent.KEYCODE_MENU) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                remoteNavigation = true
                if (binding.playlistPanel.isVisible) closePlaylistPanel()
                if (binding.settingsSheet.isVisible) closeSettingsSheet() else openSettingsSheet()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** Sends a media key to whichever app is playing, as headset buttons would. */
    private fun dispatchMediaKey(keyCode: Int) {
        val audioManager = requireNotNull(ContextCompat.getSystemService(this, AudioManager::class.java))
        val eventTime = SystemClock.uptimeMillis()
        audioManager.dispatchMediaKeyEvent(KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, keyCode, 0))
        audioManager.dispatchMediaKeyEvent(KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, keyCode, 0))
    }

    private fun requestPermissionsThenStartAudio() {
        // Android 5 grants these manifest permissions at install time.
        if (Build.VERSION.SDK_INT < 23) {
            requestStorageAccessThenStartAudio()
            return
        }
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.RECORD_AUDIO
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            for (permission in arrayOf(
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            )) {
                if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
                    needed += permission
                }
            }
        }

        if (needed.isNotEmpty()) {
            permissionsLauncher.launch(needed.toTypedArray())
        } else {
            requestStorageAccessThenStartAudio()
        }
    }

    private fun requestStorageAccessThenStartAudio() {
        if (isDestroyed) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !hasAllFilesAccess()) {
            // TV firmware may omit one or both special-access screens. Never let
            // that abort startup or launch it on top of a runtime permission dialog.
            val destinations = listOf(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")),
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")),
            )
            for (destination in destinations) {
                try {
                    storageAccessLauncher.launch(destination)
                    return
                } catch (e: RuntimeException) {
                    Log.i(TAG, "Storage permission screen unavailable: ${destination.action}", e)
                }
            }
            Toast.makeText(this, R.string.presets_storage_unavailable, Toast.LENGTH_LONG).show()
        }
        startPersistedAudioSource()
    }

    private fun startPersistedAudioSource() = startAudioInput(settings.audioInput)

    private fun startAudioInput(input: AudioInput) {
        if (receivingLive || isDestroyed) return
        val changed = settings.audioInput != input
        audioConfigured = true
        showAudioInput(input)
        if (changed) playbackConsentRequested = false
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED) {
            binding.audioSourceDescription.setText(R.string.audio_source_permission_required)
            return
        }
        if (input == AudioInput.MIC) {
            PlaybackAudioAccess.close()
        } else if (settings.stereoInternalAudio && Build.VERSION.SDK_INT >= 29 &&
            PlaybackAudioAccess.projection == null && !PlaybackAudioAccess.connecting && !playbackConsentRequested) {
            playbackConsentRequested = true
            playbackConsentPending = true
            audioCaptureManager.stopAll()
            try {
                playbackConsentLauncher.launch(getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
                return
            } catch (e: RuntimeException) {
                playbackConsentPending = false
                playbackConsentRequested = false
                Log.w(TAG, "Playback consent unavailable; using mono capture", e)
            }
        }
        refreshAudioCapture()
    }

    private fun pauseAudioCapture() {
        audioCaptureManager.stopAll()
        resumeAudioCapture = audioConfigured
    }

    private fun selectedPlaybackProjection() = PlaybackAudioAccess.projection.takeIf {
        settings.stereoInternalAudio && settings.audioInput != AudioInput.MIC
    }

    private fun refreshAudioCapture() {
        if (!audioConfigured || playbackConsentPending || PlaybackAudioAccess.connecting ||
            receivingLive || isDestroyed || launchedFromAmbientPicker ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) return
        if (!foreground) {
            pauseAudioCapture()
            return
        }
        val input = settings.audioInput
        val projection = selectedPlaybackProjection()
        resumeAudioCapture = false
        capturedInput = input
        capturedProjection = projection
        audioCaptureManager.setPlaybackProjection(projection)
        when (input) {
            AudioInput.MIC -> {
                val description = if (audioCaptureManager.startMic()) R.string.audio_source_mic_description
                    else R.string.audio_source_mic_unavailable
                binding.audioSourceDescription.setText(description)
            }
            AudioInput.AUTOMATIC -> {
                if (audioCaptureManager.startAutomatic()) {
                    showAudioInput(AudioInput.AUTOMATIC)
                } else useMicFallback()
            }
            AudioInput.INTERNAL ->
                if (audioCaptureManager.startInternal()) {
                    showAudioInput(AudioInput.INTERNAL)
                } else if (useMicFallback()) {
                    binding.audioSourceDescription.setText(R.string.audio_source_internal_unavailable)
                }
        }
    }

    /** Match the visualizer's original Mic fallback while retaining an explicit stereo preference. */
    private fun useMicFallback(): Boolean {
        val intendedInput = settings.audioInput
        PlaybackAudioAccess.close()
        capturedProjection = null
        if (!playbackConsentPending) playbackConsentRequested = false
        val started = audioCaptureManager.startMic()
        showAudioInput(AudioInput.MIC)
        if (settings.stereoInternalAudio) settings.audioInput = intendedInput
        capturedInput = settings.audioInput
        if (!started) binding.audioSourceDescription.setText(R.string.audio_source_mic_unavailable)
        return started
    }

    /** Revoked or declined capture access also turns off the persisted stereo option. */
    private fun disableStereoInternalAudio() {
        settings.stereoInternalAudio = false
        playbackConsentRequested = false
        if (::binding.isInitialized) {
            val wasUpdating = updatingControls
            updatingControls = true
            try {
                binding.switchStereoInternalAudio.isChecked = false
            } finally {
                updatingControls = wasUpdating
            }
        }
    }

    /** Saves [input] and shows it as selected, with its description. */
    private fun showAudioInput(input: AudioInput) {
        settings.audioInput = input
        updatingControls = true
        binding.groupAudioSource.check(AUDIO_INPUT_BUTTON_IDS.getValue(input))
        updatingControls = false
        binding.audioSourceDescription.setText(AUDIO_INPUT_DESCRIPTIONS.getValue(input))
    }

    private companion object {
        const val TAG = "MainActivity"
        const val STATE_SETTINGS = "settings_open"
        const val STATE_AMBIENT_PICKER = "ambient_picker_open"
        const val STATE_PROPOSED_PRESET = "ambient_proposed_preset"
        const val SEARCH_DEBOUNCE_MS = 250L
        const val STATUS_TOP_GAP_DP = 12
        const val PRESET_NAME_FLASH_MS = 2000L
        const val DIVIDER_GAP_DP = 4
        const val LANDSCAPE_DIVIDER_HEIGHT_DP = 32
        const val LANDSCAPE_SHEET_WIDTH_DP = 560

        // 0 = uncapped ("Max"). Index 0 (30fps) is the default performance-friendly setting.

        // Quality affects the output buffer only. Per-point warp mesh density remains user-controlled.
        const val QUALITY_AUTO = 0
        val QUALITY_SCALES = RenderQuality.scales
        val QUALITY_NAME_IDS = intArrayOf(
            R.string.quality_auto, R.string.quality_ultra_low, R.string.quality_ultra_low,
            R.string.quality_very_low, R.string.quality_low, R.string.quality_low,
            R.string.quality_medium, R.string.quality_high, R.string.quality_high,
            R.string.quality_high, R.string.quality_very_high,
            R.string.quality_ultra_high,
        )
        const val MESH_SIZE_MIN = 8
        const val MESH_SIZE_MAX = 300

        val AUDIO_INPUT_BUTTON_IDS = mapOf(
            AudioInput.MIC to R.id.audioSourceMic,
            AudioInput.INTERNAL to R.id.audioSourceInternal,
            AudioInput.AUTOMATIC to R.id.audioSourceAutomatic,
        )
        val AUDIO_INPUT_DESCRIPTIONS = mapOf(
            AudioInput.MIC to R.string.audio_source_mic_description,
            AudioInput.INTERNAL to R.string.audio_source_internal_description,
            AudioInput.AUTOMATIC to R.string.audio_source_automatic_description,
        )
    }
}
