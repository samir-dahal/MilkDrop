package com.milkdrop.visualizer.ui

import android.Manifest
import android.animation.ValueAnimator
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
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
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
import com.milkdrop.visualizer.databinding.ActivityMainBinding
import com.milkdrop.visualizer.presets.PresetListCache
import com.milkdrop.visualizer.presets.PresetPaths
import com.milkdrop.visualizer.presets.PresetRatings
import com.milkdrop.visualizer.presets.PresetRatingsStore
import com.milkdrop.visualizer.render.AnimatedPresetTexture
import com.milkdrop.visualizer.render.VideoTextureDecoder
import com.milkdrop.visualizer.render.MilkDropRenderer.MeshSize
import com.milkdrop.visualizer.render.MilkDropRenderer.Navigation
import com.milkdrop.visualizer.render.MilkDropSurfaceView
import com.milkdrop.visualizer.render.GraphicsSupport
import com.milkdrop.visualizer.render.HdrCalibration
import com.milkdrop.visualizer.render.supportsMilkDropHdr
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
    private val appearancePreferences by lazy { AppearancePreferences(this) }
    internal val uiFont by lazy { UiFont(this) }
    private val fontReader = Executors.newSingleThreadExecutor()
    private var fontRequest = 0
    private val fontPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importUiFont(uri)
    }
    private var appearance = Appearance()
    private val overlays = OverlayMotion()
    private lateinit var presetLock: PresetLockMotion
    private var splitControls = false
    private var presetCorner: PresetCorner? = null
    private val landscapePresetPanel: View get() = presetCorner ?: binding.presetControls
    private var headerShown = false
    private lateinit var topUtilitiesMotion: TopUtilitiesMotion
    private var controlsShown = false
    private var wavluentIntroShowing = false
    private val presetTitleMotion by lazy { PresetTitleMotion(binding.currentPresetLabel) }
    private var closingPanel = false
    private val settingsCards = mutableListOf<LinearLayout>()
    private var startupHintPending = false
    private var startupHintReady = false
    private val hideControlsHint = Runnable {
        overlays.setVisible(binding.controlsHint, false, OverlayMotion.Edge.FADE)
    }
    private var savedLibraryQuery = ""
    private var savedLibraryFavourites = false
    private var libraryScrollState: android.os.Parcelable? = null
    private var libraryReturnFocus: View? = null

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
            if (!launchedFromAmbientPicker) {
                val fps = surfaceView.milkDropRenderer.currentFramesPerSecond()
                val measured = fps?.let { getString(R.string.engine_fps_value, it) }
                    ?: getString(R.string.engine_fps_measuring)
                binding.engineLiveInfo.updateInfoText(measured)
            }
            val graphics = surfaceView.milkDropRenderer.graphicsInfo
            val unavailable = getString(R.string.engine_info_unavailable)
            val displaySize = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(displaySize)
            binding.engineGraphicsInfo.updateInfoText(getString(R.string.engine_graphics_info,
                displaySize.widthPixels, displaySize.heightPixels,
                surfaceView.display?.refreshRate ?: windowManager.defaultDisplay.refreshRate,
                processorInfo(),
                graphics?.gpu?.takeIf { it.isNotBlank() } ?: unavailable,
                graphics?.version?.takeIf { it.isNotBlank() } ?: unavailable))
            val captureFormat = surfaceView.milkDropRenderer.currentCaptureFormat()
            binding.engineAudioInfo.updateInfoText(captureFormat?.let {
                getString(R.string.engine_capture_format, it.bitrateKbps, it.sampleRateHz, it.bitsPerSample, it.channels)
            } ?: getString(R.string.engine_capture_inactive))
            binding.engineAudioDeviceInfo.updateInfoText(audioDeviceInformation.text())
            binding.settingsSheet.postDelayed(this, 1_000)
        }
    }
    private fun TextView.updateInfoText(value: CharSequence) {
        if (text.toString() != value.toString()) text = value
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
            finishStartupPermissions()
        }

    private var playbackConsentRequested = false
    private var playbackConsentPending = false
    private var audioConfigured = false
    private var resumeAudioCapture = false
    private var capturedInput: AudioInput? = null
    private var openingAmbientPicker = false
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
        if (!foreground) {
            if (audioConfigured) pauseAudioCapture()
            PlaybackAudioAccess.setHostActive(this, false)
        }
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
            if (usesPlaybackCapture() && result.resultCode == RESULT_OK && grant != null && Build.VERSION.SDK_INT >= 29) {
                PlaybackAudioAccess.open(this, result.resultCode, grant)
            } else {
                // Consent is optional; resume with the legacy source without prompting again.
                refreshAudioCapture()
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
            val style = appearancePreferences.read()
            val recovery = ReceiverMessageView(
                this, style, getText(R.string.graphics_unsupported_title),
                getString(R.string.graphics_unsupported_message, graphics.version),
                getText(R.string.switch_live_receiver),
            ) {
                startActivity(Intent(this, LiveReceiverActivity::class.java))
                finish()
            }
            recovery.secondaryAction(style, getText(R.string.close_app)) { finish() }
            setContentView(recovery)
            recovery.primary.requestFocus()
            return
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        topUtilitiesMotion = TopUtilitiesMotion(binding.topUtilities, binding.fpsBadge, binding.btnCast)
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

        val hdrSupported = !launchedFromAmbientPicker && windowManager.defaultDisplay.supportsMilkDropHdr()
        val requestHdr = hdrSupported && settings.hdrEnabled
        setWindowHdrMode(requestHdr)
        surfaceView = MilkDropSurfaceView(this, PresetPaths.texturesDir, PresetPaths.transitionsDir,
            supportsHdr = hdrSupported, requestHdr = requestHdr) { active ->
            if (!active && settings.hdrEnabled) fallBackFromHdr()
            else updateHdrSettings()
        }
        surfaceView.milkDropRenderer.hdrCalibration = HdrCalibration(settings.hdrPaperWhite, settings.hdrPeak,
            settings.hdrCompressionPercent / 100f)
        surfaceView.milkDropRenderer.onHdrOutputFailed = { runOnUiThread { fallBackFromHdr() } }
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
            if (!wasCasting && castingFrameRateLimited()) {
                touchInput.endGesture()
                activeTouchPointer = -1
                surfaceView.milkDropRenderer.clearPointer()
            }
            updateCastButton()
            updateHdrSettings()
            binding.castStatus.isVisible = state.casting && !receivingLive
            binding.castDeviceName.text = state.device
            binding.castControlMessage.setText(when {
                state.disconnecting && !state.connecting -> R.string.cast_finish_disconnect
                state.buffered -> R.string.cast_control_message_buffered
                else -> R.string.cast_control_message
            })
        }, onError = { Toast.makeText(this, R.string.cast_failed, Toast.LENGTH_LONG).show() },
            onNamePermissionNeeded = { permissions ->
                Toast.makeText(this, R.string.cast_name_permission, Toast.LENGTH_LONG).show()
                castNamePermissionsLauncher.launch(permissions)
            })
        binding.btnCast.setOnClickListener { castingController?.chooseOrStop() }
        androidx.appcompat.widget.TooltipCompat.setTooltipText(binding.btnCast, getText(R.string.cast_start))
        binding.btnStopCast.setOnClickListener { castingController?.chooseOrStop() }
        presetLock = PresetLockMotion(binding.btnHoldPreset)
        setupControlBar()
        setupSettingsSheet()
        setupPlaylistPanel()
        startupHintPending = savedInstanceState?.getBoolean("controls_hint_pending") == true
        applyAppearance(appearancePreferences.read())
        applyUiFont()
        onBackPressedDispatcher.addCallback(this, closePanelOnBack)
        onBackPressedDispatcher.addCallback(this, stopReceiverOnBack)
        applyOrientation(resources.configuration.orientation)
        applySystemBarInsets()
        if (isTelevision() && !launchedFromAmbientPicker) {
            setupTvReceiver()
            remoteNavigation = true
        }
        if (launchedFromAmbientPicker || savedInstanceState?.getBoolean(STATE_SETTINGS) == true) {
            if (isTelevision()) remoteNavigation = true
            openSettingsSheet()
            if (savedInstanceState?.getBoolean(STATE_AMBIENT_PICKER) == true) {
                openAmbientPresetSelection(binding.switchSingleVisual, savedInstanceState.getString(STATE_PROPOSED_PRESET))
            }
        }
        if (!launchedFromAmbientPicker) {
            when {
                settings.welcomeCompleted -> requestPermissionsThenStartAudio()
                savedInstanceState?.getBoolean(STATE_WAVLUENT_INTRO) == true -> showWavluentIntro()
                else -> showWelcome()
            }
        }
        loadPresetsInBackground()
    }

    private fun showWelcome(firstRun: Boolean = true) {
        val card = MilkDropCard(this, appearance, getText(if (firstRun) R.string.welcome_title else R.string.controls_help))
        card.setCancelable(!firstRun)
        fun section(@StringRes title: Int, @StringRes description: Int, icon: Int) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.TOP
                setPadding(0, dp(7), 0, dp(12))
            }
            row.addView(android.widget.ImageView(this).apply {
                setImageResource(icon)
                setPadding(dp(9), dp(9), dp(9), dp(9))
                imageTintList = android.content.res.ColorStateList.valueOf(appearance.focus)
                background = appearance.outline(this@MainActivity)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(14) })
            val copy = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            row.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
            copy.addView(TextView(this).apply {
                setText(title)
                setTextColor(appearance.primary)
                textSize = 17f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            copy.addView(TextView(this).apply {
                setText(description)
                setTextColor(appearance.secondary)
                textSize = 15f
                setPadding(0, dp(4), 0, 0)
            })
            card.content.addView(row)
        }
        val tv = isTelevision()
        section(R.string.welcome_reveal, if (tv) R.string.welcome_reveal_remote else R.string.welcome_reveal_touch,
            R.drawable.ic_controls_hint)
        section(R.string.welcome_navigate, if (tv) R.string.welcome_navigate_remote else R.string.welcome_navigate_touch,
            R.drawable.ic_preset_list)
        if (!tv) section(R.string.welcome_modes, R.string.welcome_modes_touch, R.drawable.ic_sparkles)
        if (firstRun) {
            card.paragraph(R.string.welcome_add_files)
            card.paragraph(R.string.welcome_get_packs, links = true)
            card.paragraph(R.string.welcome_projectm, links = true)
        } else {
            card.paragraph(if (tv) R.string.controls_help_remote else R.string.controls_help_touch)
        }
        card.action(getText(if (firstRun) R.string.welcome_open else android.R.string.ok), primary = true) {
            card.dismiss()
            if (firstRun) showWavluentIntro()
        }
        card.show()
    }

    private fun showWavluentIntro() {
        wavluentIntroShowing = true
        val card = MilkDropCard(this, appearance, getText(R.string.wavluent_intro_title))
        card.setCancelable(false)
        card.paragraph(R.string.wavluent_intro_look)
        card.paragraph(R.string.wavluent_intro_controls)
        card.paragraph(R.string.wavluent_intro_appearance)
        card.paragraph(R.string.wavluent_intro_fonts)
        card.action(getText(R.string.welcome_open), primary = true) {
            wavluentIntroShowing = false
            settings.welcomeCompleted = true
            startupHintPending = true
            card.dismiss()
            requestPermissionsThenStartAudio()
        }
        card.show()
    }

    private fun finishStartupPermissions() {
        startupHintReady = true
        startPersistedAudioSource()
        showStartupHintIfReady()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) showStartupHintIfReady()
    }

    private fun showStartupHintIfReady() {
        if (!startupHintPending || !startupHintReady || !foreground || !hasWindowFocus() ||
            playbackConsentPending || receivingLive || launchedFromAmbientPicker ||
            binding.settingsSheet.isVisible || binding.playlistPanel.isVisible) return
        startupHintPending = false
        if (controlsShown) return
        binding.controlsHint.setText(if (isTelevision()) R.string.welcome_hint_remote else R.string.welcome_hint_touch)
        overlays.setVisible(binding.controlsHint, true, OverlayMotion.Edge.FADE)
        binding.controlsHint.setOnClickListener {
            if (!controlsShown) toggleControlBar()
            hideControlsHint.run()
        }
        binding.controlsHint.removeCallbacks(hideControlsHint)
        binding.controlsHint.postDelayed(hideControlsHint, 4_000)
    }

    private fun applyUiFont() {
        uiFont.apply(binding.root)
        presetAdapter.refreshFont()
        presetTitleMotion.refreshTitle()
        val fontName = uiFont.name
        binding.settingsFontLabel.text = getString(R.string.appearance_font_summary,
            fontName ?: getText(R.string.appearance_font_system))
        binding.btnResetFont.isEnabled = fontName != null
        ViewCompat.requestApplyInsets(binding.root)
    }

    private fun importUiFont(uri: Uri) {
        val request = ++fontRequest
        val font = uiFont
        fontReader.execute {
            val result = runCatching { font.read(uri) }
            runOnUiThread {
                val imported = result.getOrNull()
                try {
                    if (!isDestroyed && request == fontRequest) {
                        runCatching { font.install(result.getOrThrow()) }
                            .onSuccess { applyUiFont() }
                            .onFailure { showFontError() }
                    }
                } finally {
                    imported?.file?.delete()
                }
            }
        }
    }

    private fun resetUiFont() {
        fontRequest++
        runCatching { uiFont.reset() }
            .onSuccess { applyUiFont() }
            .onFailure { showFontError() }
    }

    private fun showFontError() {
        Toast.makeText(this, R.string.appearance_font_error, Toast.LENGTH_LONG).show()
    }

    private fun applyAppearance(value: Appearance) {
        appearance = value
        listOf(binding.controlBar, binding.mediaDock).forEach {
            it.background = value.sheet(this)
        }
        listOf(binding.settingsSheet, binding.playlistPanel).forEach {
            it.background = if (launchedFromAmbientPicker) value.surface(this) else value.sheet(this)
        }
        binding.castStatus.background = value.readableSheet(this)
        binding.fpsBadge.background = value.readableSheet(this)
        binding.presetHeader.background = value.readableSheet(this, 24)
        listOf(binding.settingsToolbar, binding.trackInfo, binding.libraryHeading, binding.playlistResultsStatus,
            binding.playlistSearchField.parent as View, binding.wallpaperSelectionBar).forEach {
            it.background = value.readabilityBackdrop(this)
        }
        binding.controlsHint.background = value.surface(this, 24)
        binding.controlsHint.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_controls_hint, 0, 0, 0)
        binding.controlsHint.compoundDrawablePadding = dp(10)
        androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(binding.controlsHint,
            android.content.res.ColorStateList.valueOf(value.focus))
        binding.controlsHint.setTextColor(value.primary)
        binding.fpsBadge.setTextColor(value.focus)
        settingsCards.forEach { it.background = value.section(this) }
        binding.presetControls.background = if (splitControls) value.cornerPanel(this) else null
        presetCorner?.appearance = value
        binding.btnCast.background = value.control(this, filled = true)
        binding.castButtonIcon.imageTintList = android.content.res.ColorStateList.valueOf(value.focus)
        binding.castButtonLabel.setTextColor(value.focus)
        val headings = listOf(binding.visualSettingsHeading, binding.audioSettingsHeading, binding.controlsSettingsHeading,
            binding.appearanceSettingsHeading, binding.wallpaperSection)
        headings.forEach {
            it.background = value.readabilityBackdrop(this)
            it.setTextColor(value.focus)
            ViewCompat.setAccessibilityHeading(it, true)
        }
        fun styleControls(view: View) {
            if (view == binding.playlistRecyclerView) return
            when (view) {
                is androidx.appcompat.widget.SwitchCompat -> {
                    view.setTextColor(value.primary)
                    value.styleSwitch(view)
                    view.background = value.control(this)
                }
                is AudioSourceGroup -> view.applyAppearance(value)
                is android.widget.RadioButton -> {
                    view.setTextColor(value.primary)
                    view.background = value.copy(customTransparency = 0).control(this)
                }
                is SeekBar -> {
                    view.progressTintList = android.content.res.ColorStateList.valueOf(value.focus)
                    view.thumbTintList = value.switchColors()
                    view.background = value.control(this)
                }
                is Spinner -> {
                    view.setPopupBackgroundDrawable(value.surface(this))
                    view.backgroundTintList = android.content.res.ColorStateList.valueOf(value.focus)
                    (view.selectedView as? TextView)?.setTextColor(value.primary)
                }
                is EditText -> {
                    view.setTextColor(value.primary)
                    view.setHintTextColor(value.secondary)
                    view.backgroundTintList = android.content.res.ColorStateList.valueOf(value.focus)
                }
                is ImageButton -> {
                    view.imageTintList = value.activated()
                    view.background = value.control(this)
                }
                is TextView -> when {
                    view in headings -> Unit
                    view.isClickable && view.isFocusable -> {
                        view.background = value.control(this)
                        view.setTextColor(value.activated())
                        androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(view, value.activated())
                    }
                    else -> view.setTextColor(value.primary)
                }
            }
            if (view is ViewGroup) for (index in 0 until view.childCount) styleControls(view.getChildAt(index))
        }
        listOf(binding.controlBar, binding.mediaDock, binding.presetHeader, binding.settingsSheet,
            binding.playlistPanel, binding.castStatus).forEach(::styleControls)
        presetCorner?.let(::styleControls)
        binding.engineInfo.background = value.section(this)
        value.stylePrimary(binding.btnStopCast)
        ViewCompat.setAccessibilityHeading(binding.libraryHeading, true)
        val name = resources.getStringArray(R.array.appearance_palettes)[Appearance.paletteOrder.indexOf(value.palette)]
        val summary = if (value.highContrast)
            getString(R.string.appearance_summary, name, getString(R.string.appearance_high_contrast)) else name
        binding.btnAppearance.text = getString(R.string.appearance_summary,
            getString(R.string.appearance_choose), summary)
        presetAdapter.updateAppearance(value)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (::binding.isInitialized) {
            outState.putBoolean("controls_hint_pending", startupHintPending)
            outState.putBoolean(STATE_SETTINGS, binding.settingsSheet.isVisible)
            outState.putBoolean(STATE_AMBIENT_PICKER, selectingAmbientPreset)
            outState.putString(STATE_PROPOSED_PRESET, proposedAmbientPreset)
        }
        outState.putBoolean(STATE_WAVLUENT_INTRO, wavluentIntroShowing)
        super.onSaveInstanceState(outState)
    }

    /** The layout shows defaults; set every control to match what was restored. */
    private fun restoreControlStates() {
        updateShuffleButton()
        updatingControls = true
        binding.switchAutoAdvance.isChecked = autoAdvanceEnabled
        binding.switchBeatCuts.isChecked = beatCutsEnabled
        binding.switchPresetNameDuringTransitions.isChecked = settings.showPresetNameDuringTransitions
        binding.switchFilterPresetProfanity.isChecked = settings.filterPresetProfanity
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
        configureTimingSpinner(binding.spinnerVideoTextureDecoder, R.array.video_texture_decoders,
            settings.videoTextureDecoder.ordinal)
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
        binding.presetHeader.removeCallbacks(hidePresetName)
        presetNameShownUntil = if (settings.showPresetNameDuringTransitions) {
            SystemClock.uptimeMillis() + PRESET_NAME_FLASH_MS
        } else 0L
        if (settings.showPresetNameDuringTransitions) {
            binding.presetHeader.postDelayed(hidePresetName, PRESET_NAME_FLASH_MS)
        }
        updateTopLabel()
    }

    private fun displayPresetName(name: String): String =
        if (settings.filterPresetProfanity) PresetNameFilter.mask(name) else name

    private fun updateTopLabel() {
        updateCastButton()
        updateScreenOverlays()
        val panelOpen = binding.settingsSheet.isVisible || binding.playlistPanel.isVisible
        surfaceView.importantForAccessibility = if (panelOpen || launchedFromAmbientPicker)
            View.IMPORTANT_FOR_ACCESSIBILITY_NO else View.IMPORTANT_FOR_ACCESSIBILITY_YES
        surfaceView.contentDescription = getString(if (controlsShown)
            R.string.controls_hide else R.string.welcome_reveal)
        if (controlsShown || panelOpen || !foreground || receivingLive) hideControlsHint.run()
        val name = currentPresetName?.let(::displayPresetName)
        val message = statusMessage
        val announcingPreset = name != null && message == null && settings.showPresetNameDuringTransitions &&
            SystemClock.uptimeMillis() < presetNameShownUntil
        val showHeader = foreground && !receivingLive && !launchedFromAmbientPicker && !panelOpen &&
            (controlsShown || message != null || announcingPreset)
        val animateHeaderControls = announcingPreset && headerShown && showHeader
        val titleLines = if (message == null) 1 else 2
        if (binding.currentPresetLabel.maxLines != titleLines) binding.currentPresetLabel.maxLines = titleLines
        val title = message?.let(::getString) ?: name ?: getString(R.string.preset_none_selected)
        if (binding.currentPresetLabel.text.toString() != title) {
            binding.currentPresetLabel.text = title
            presetTitleMotion.refreshTitle()
        }
        fun resetHiddenHeader() {
            presetTitleMotion.center(!controlsShown, animate = false)
            presetLock.setExpanded(false, animate = false)
        }
        if (showHeader) {
            presetTitleMotion.center(!controlsShown, animate = animateHeaderControls)
            presetLock.setExpanded(controlsShown, animate = animateHeaderControls)
        } else if (headerShown) {
            presetTitleMotion.stop()
            presetLock.stop()
        } else if (binding.presetHeader.visibility == View.GONE) {
            resetHiddenHeader()
        }
        headerShown = showHeader
        overlays.setVisible(binding.presetHeader, showHeader, OverlayMotion.Edge.TOP) {
            if (!showHeader) resetHiddenHeader()
        }
        topUtilitiesMotion.moveBelow(if (showHeader) maxOf(binding.presetHeader.height, dp(48)) else 0)
    }

    private fun updateFpsReading() {
        binding.fpsBadge.text = surfaceView.milkDropRenderer.currentFramesPerSecond()
            ?.let { getString(R.string.engine_fps_value, it) } ?: getString(R.string.engine_fps_measuring)
    }

    private fun updateScreenOverlays() {
        val visualShowing = foreground && !receivingLive && !launchedFromAmbientPicker &&
            !binding.settingsSheet.isVisible && !binding.playlistPanel.isVisible && !visualizationFailed
        val fpsShowing = visualShowing && settings.showFps
        if (fpsShowing) updateFpsReading()
        overlays.setVisible(binding.fpsBadge, fpsShowing, OverlayMotion.Edge.FADE)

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
        val visible = controlsShown && !receivingLive &&
            !binding.settingsSheet.isVisible && !binding.playlistPanel.isVisible &&
            foreground && castingController != null &&
            (state.available || state.device != null || state.connecting || state.disconnecting)
        topUtilitiesMotion.setCastVisible(visible)
        val label = when {
            state.disconnecting -> R.string.cast_disconnecting
            state.connecting -> R.string.cast_connecting
            state.device != null -> R.string.cast_stop
            else -> R.string.cast_start
        }
        if (binding.btnCast.contentDescription != getText(label)) {
            binding.castButtonLabel.setText(label)
            binding.btnCast.setContentDescription(getText(label))
            androidx.appcompat.widget.TooltipCompat.setTooltipText(binding.btnCast, getText(label))
        }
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
            overlays.setVisible(binding.settingsSheet, false, OverlayMotion.Edge.FADE)
            overlays.setVisible(binding.playlistPanel, false, OverlayMotion.Edge.FADE)
            setDockVisible(false)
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
        val headerMargin = dp(10)
        binding.presetHeader.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (headerShown && bottom - top != oldBottom - oldTop) {
                topUtilitiesMotion.moveBelow(bottom - top)
                ViewCompat.requestApplyInsets(binding.root)
            }
        }
        binding.root.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                ViewCompat.requestApplyInsets(binding.root)
            }
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsetsIgnoringVisibility(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            binding.controlBar.updatePadding(
                left = barPadding.left, right = barPadding.right,
                bottom = barPadding.bottom + bars.bottom,
            )
            val cutout = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.displayCutout())
            val rootWidth = binding.root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
            val sheetWidth = binding.settingsSheet.layoutParams.width.takeIf { it > 0 } ?: rootWidth
            val sideGap = ((rootWidth - sheetWidth) / 2).coerceAtLeast(0)
            val sidePadding = (maxOf(bars.left, bars.right) - sideGap).coerceAtLeast(0)
            binding.settingsSheet.updatePadding(
                left = sheetPadding.left + sidePadding,
                top = sheetPadding.top + cutout.top,
                right = sheetPadding.right + sidePadding,
                bottom = sheetPadding.bottom + bars.bottom,
            )
            binding.playlistPanel.updatePadding(
                left = panelPadding.left + bars.left, top = panelPadding.top + bars.top,
                right = panelPadding.right + bars.right, bottom = panelPadding.bottom + bars.bottom,
            )
            binding.presetHeader.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = headerMargin + bars.top
                leftMargin = dp(12) + bars.left
                rightMargin = dp(12) + bars.right
            }
            binding.topUtilities.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = headerMargin + bars.top
                leftMargin = dp(12) + bars.left
                rightMargin = dp(12) + bars.right
            }
            topUtilitiesMotion.refreshDirection()
            binding.dockContainer.updateLayoutParams<FrameLayout.LayoutParams> {
                // Compact portrait widths keep the full 48dp touch targets.
                leftMargin = dp(10) + bars.left
                rightMargin = dp(10) + bars.right
            }
            if (splitControls) {
                val rootHeight = binding.root.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
                // Reserve the entire FPS/Cast row and its gap even while those controls animate away.
                val utilitiesBottom = bars.top + headerMargin + maxOf(binding.presetHeader.height, dp(48)) +
                    dp(6) + binding.topUtilities.layoutParams.height
                val listButton = binding.btnPlaylist
                val listLabelFits = listButton.paint.measureText(listButton.text.toString()) <=
                    dp(PresetCorner.BUTTON_WIDTH) - listButton.paddingStart - listButton.paddingEnd
                val useArc = rootHeight - utilitiesBottom >= dp(PresetCorner.SIZE + 6) &&
                    rootWidth - bars.left - bars.right >= dp(PresetCorner.SIZE + 224) && listLabelFits &&
                    bars.bottom <= PresetCorner.bottomClearance(this) && resources.configuration.fontScale < 1.25f
                arrangePresetCorner(useArc)
                landscapePresetPanel.updateLayoutParams<FrameLayout.LayoutParams> {
                    rightMargin = bars.right + if (useArc) 0 else dp(12)
                    bottomMargin = if (useArc) 0 else dp(12) + bars.bottom
                }
            }
            if (binding.mediaDock.parent == binding.root) {
                binding.mediaDock.updateLayoutParams<FrameLayout.LayoutParams> {
                    leftMargin = dp(12) + bars.left
                    bottomMargin = dp(12) + bars.bottom
                }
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
        appearance = appearance.withSystemColors(this, newConfig)
        applyOrientation(newConfig.orientation)
    }

    private fun applyOrientation(orientation: Int) {
        val landscape = orientation == Configuration.ORIENTATION_LANDSCAPE
        val density = resources.displayMetrics.density
        val split = (landscape || isTelevision()) && resources.configuration.screenWidthDp >= 520
        val stacked = split || resources.configuration.screenWidthDp < 350 || resources.configuration.fontScale >= 1.3f
        binding.presetControls.orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        for (row in listOf(binding.presetNav, binding.presetTools)) {
            row.updateLayoutParams<LinearLayout.LayoutParams> {
                width = if (stacked) ViewGroup.LayoutParams.MATCH_PARENT else 0
                weight = if (stacked) 0f else 1f
            }
        }
        if (split != splitControls) {
            splitControls = split
            val presetPanel = binding.presetControls
            val media = binding.mediaDock
            (presetPanel.parent as ViewGroup).removeView(presetPanel)
            (media.parent as ViewGroup).removeView(media)
            if (split) {
                binding.root.addView(presetPanel, binding.root.indexOfChild(binding.topUtilities),
                    FrameLayout.LayoutParams(dp(244), -2, android.view.Gravity.BOTTOM or android.view.Gravity.RIGHT))
                presetPanel.setPadding(dp(18), dp(10), dp(8), dp(8))
                binding.root.addView(media, binding.root.indexOfChild(binding.topUtilities),
                    FrameLayout.LayoutParams(-2, -2, android.view.Gravity.BOTTOM or android.view.Gravity.LEFT))
                media.setPadding(dp(8), dp(4), dp(8), dp(4))
            } else {
                binding.controlRows.addView(presetPanel, 0, LinearLayout.LayoutParams(-1, -2))
                presetPanel.setPadding(0, 0, 0, 0)
                binding.controlRows.addView(media, LinearLayout.LayoutParams(-1, -2))
                media.setPadding(0, 0, 0, 0)
            }
            binding.trackInfo.updateLayoutParams<LinearLayout.LayoutParams> { width = if (split) dp(192) else -1 }
        }
        if (!split) arrangePresetCorner(false)
        val compactMedia = landscape || isTelevision()
        for (button in listOf(binding.btnMediaPrevious, binding.btnMediaPlayPause, binding.btnMediaNext)) {
            button.updateLayoutParams<LinearLayout.LayoutParams> { width = dp(if (compactMedia) 48 else 64) }
            val padding = dp(if (compactMedia) 14 else 11)
            button.setPadding(padding, padding, padding, padding)
        }
        overlays.reset(binding.dockContainer, controlsShown && !split)
        overlays.reset(binding.presetControls, presetCorner == null && (!split || controlsShown))
        presetCorner?.let { overlays.reset(it, controlsShown) }
        overlays.reset(binding.mediaDock, !split || controlsShown)
        applyAppearance(appearance)
        binding.settingsSheet.updateLayoutParams<FrameLayout.LayoutParams> {
            width = if (landscape) minOf((LANDSCAPE_SHEET_WIDTH_DP * density).toInt(),
                resources.displayMetrics.widthPixels) else ViewGroup.LayoutParams.MATCH_PARENT
            height = ViewGroup.LayoutParams.MATCH_PARENT
        }
        ViewCompat.requestApplyInsets(binding.root)
    }

    private fun arrangePresetCorner(useArc: Boolean) {
        val oldCorner = presetCorner
        if (useArc == (oldCorner != null)) return
        val buttons = listOf(binding.btnPrevious, binding.btnNext, binding.btnShuffle,
            binding.btnFavourite, binding.btnPlaylist, binding.btnSettings)
        if (useArc) {
            val corner = PresetCorner(this).apply { appearance = this@MainActivity.appearance }
            presetCorner = corner
            for (button in buttons) {
                (button.parent as ViewGroup).removeView(button)
                button.updatePadding(top = 0, bottom = 0)
                corner.addView(button, ViewGroup.LayoutParams(dp(PresetCorner.BUTTON_WIDTH), dp(PresetCorner.BUTTON_HEIGHT)))
            }
            binding.root.addView(corner, binding.root.indexOfChild(binding.topUtilities),
                FrameLayout.LayoutParams(dp(PresetCorner.SIZE), dp(PresetCorner.SIZE),
                    android.view.Gravity.BOTTOM or android.view.Gravity.RIGHT))
        } else if (oldCorner != null) {
            buttons.forEachIndexed { index, button ->
                oldCorner.removeView(button)
                button.updatePadding(top = dp(6), bottom = dp(6))
                val row = if (index < 3) binding.presetNav else binding.presetTools
                row.addView(button, LinearLayout.LayoutParams(0, -2, 1f))
            }
            overlays.reset(oldCorner, false)
            binding.root.removeView(oldCorner)
            presetCorner = null
        }
        overlays.reset(binding.presetControls, !useArc && (!splitControls || controlsShown))
        presetCorner?.let { overlays.reset(it, controlsShown) }
    }

    override fun onStart() {
        if (::binding.isInitialized) PlaybackAudioAccess.setHostActive(this, true)
        super.onStart()
    }

    override fun onStop() {
        if (::audioCaptureManager.isInitialized && !launchedFromAmbientPicker) pauseAudioCapture()
        // A normal app switch pauses the PCM reader. Keep the approved stereo session
        // with this task so returning can restart the reader without another prompt.
        if (isFinishing || launchedFromAmbientPicker || openingAmbientPicker || AmbientAudio.visible) {
            PlaybackAudioAccess.setHostActive(this, false)
        }
        if (isFinishing && !launchedFromAmbientPicker) PlaybackAudioAccess.close()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (graphicsBlocked) return
        openingAmbientPicker = false
        PlaybackAudioAccess.setHostActive(this, true)
        foreground = true
        val savedAppearance = appearancePreferences.read()
        if (savedAppearance != appearance) applyAppearance(savedAppearance)
        if (!launchedFromAmbientPicker) AmbientAudio.setMainForeground(this, true)
        val mode = settings.touchMode
        if (binding.spinnerTouchMode.selectedItemPosition != mode.ordinal) {
            touchInput.endGesture()
            binding.spinnerTouchMode.setSelection(mode.ordinal)
        }
        binding.switchAutoAdvance.isChecked = settings.autoAdvanceEnabled
        updatingControls = true
        binding.switchShowFps.isChecked = settings.showFps
        val filterPresetProfanity = settings.filterPresetProfanity
        if (binding.switchFilterPresetProfanity.isChecked != filterPresetProfanity) {
            binding.switchFilterPresetProfanity.isChecked = filterPresetProfanity
            presetAdapter.refreshNames()
            updateAmbientSelection()
        }
        updatingControls = false
        updateWallpaperSettings()
        syncTrackInfoSettings()
        updateTopLabel()
        binding.settingsSheet.removeCallbacks(refreshSettingsInfo)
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
        showStartupHintIfReady()
    }

    /** Observe at the Activity boundary so buttons, sliders and the preset list still feed touches. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (::surfaceView.isInitialized && !castingFrameRateLimited()) {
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
        if (::surfaceView.isInitialized && !castingFrameRateLimited() && event.isFromSource(InputDevice.SOURCE_MOUSE)) {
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
        val mode = if (castingFrameRateLimited() || binding.settingsSheet.isVisible || binding.playlistPanel.isVisible)
            TouchMode.OFF else settings.touchMode
        touchInput.onTouch(event, view.width, view.height, mode)
    }

    override fun onPause() {
        super.onPause()
        if (graphicsBlocked) return
        foreground = false
        updateCastButton()
        if (BuildConfig.HAS_NOTIFICATION_ACCESS) nowPlayingMonitor.stop()
        updateScreenOverlays()
        binding.settingsSheet.removeCallbacks(refreshSettingsInfo)
        (binding.castButtonIcon.drawable as? Animatable)?.stop()
        tvReceiver?.stop()
        castingController?.pause(ending = isFinishing)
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
        PlaybackAudioAccess.setHostActive(this, false)
        PlaybackAudioAccess.removeListener(playbackAccessChanged)
        PlaybackAudioAccess.removeEndedListener(playbackAccessEnded)
        AmbientAudio.removeVisibilityListener(ambientAudioStarted)
        if (::binding.isInitialized) {
            binding.settingsSheet.removeCallbacks(refreshSettingsInfo)
            binding.playlistSearch.removeCallbacks(pendingSearch)
            binding.presetHeader.removeCallbacks(hidePresetName)
        }
        searchExecutor.shutdownNow()
        ratingsWriter.shutdown() // lets a pending save finish
        fontReader.shutdownNow()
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
                    settings.swipeGesturesEnabled &&
                        (castingFrameRateLimited() || target !== surfaceView || settings.touchMode != TouchMode.DRAW) &&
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
        binding.controlBar.isVisible = true
        binding.btnHoldPreset.setOnClickListener { binding.switchAutoAdvance.isChecked = !autoAdvanceEnabled }
        updateHoldButton()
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

    private fun updateHoldButton() {
        binding.btnHoldPreset.isActivated = !autoAdvanceEnabled
        ViewCompat.setStateDescription(binding.btnHoldPreset,
            getString(if (autoAdvanceEnabled) R.string.state_off else R.string.state_on))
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

    private fun groupSettingsControls() {
        val content = binding.settingsContent
        val boundaries = setOf<View>(binding.visualSettingsHeading, binding.audioSettingsHeading,
            binding.controlsSettingsHeading, binding.appearanceSettingsHeading, binding.wallpaperSection, binding.engineInfo)
        val rows = (0 until content.childCount).map(content::getChildAt)
        var card: LinearLayout? = null
        for (row in rows) {
            if (row in boundaries) {
                card = null
            } else {
                val group = card ?: LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(4), dp(12), dp(8))
                    content.addView(this, content.indexOfChild(row), LinearLayout.LayoutParams(-1, -2))
                    card = this
                    settingsCards.add(this)
                }
                val params = row.layoutParams
                content.removeView(row)
                group.addView(row, params)
            }
        }
    }

    private fun setupSettingsSheet() {
        binding.btnControlsHelp.setOnClickListener { showWelcome(firstRun = false) }
        binding.btnAppearance.setOnClickListener {
            showAppearancePicker(this, appearance, uiFont) {
                appearancePreferences.save(it)
                applyAppearance(it)
            }
        }
        binding.btnChooseFont.setOnClickListener {
            runCatching { fontPicker.launch(arrayOf("*/*")) }.onFailure { showFontError() }
        }
        binding.btnResetFont.setOnClickListener { resetUiFont() }
        binding.switchHdr.isChecked = settings.hdrEnabled
        binding.switchHdr.setOnCheckedChangeListener { _, enabled ->
            if (settings.hdrEnabled == enabled) return@setOnCheckedChangeListener
            settings.hdrEnabled = enabled
            if (enabled) {
                surfaceView.milkDropRenderer.onHdrOutputFailed = { runOnUiThread { fallBackFromHdr() } }
            }
            setWindowHdrMode(enabled)
            surfaceView.setHdrOutput(enabled)
            updateHdrSettings()
        }
        binding.btnHdrCalibration.setOnClickListener { showHdrCalibration() }
        updateHdrSettings()
        binding.switchShowFps.isVisible = !launchedFromAmbientPicker
        binding.engineLiveInfo.isVisible = !launchedFromAmbientPicker
        groupSettingsControls()
        listOf(binding.switchAutoAdvance, binding.switchBeatCuts, binding.switchPresetNameDuringTransitions,
            binding.switchFilterPresetProfanity,
            binding.switchScreenDependentRendering, binding.switchShowFps, binding.switchStereoInternalAudio,
            binding.switchTrackInfo, binding.switchAlbumArt, binding.switchSingleVisual,
            binding.switchSwipeGestures, binding.resetAudioSensitivity,
            binding.resetFftShaderScaling, binding.resetFftShaderNoiseFloor,
            binding.sliderMeshSizeX, binding.sliderMeshSizeY, binding.inputMeshSizeX, binding.inputMeshSizeY,
            binding.sliderAudioSensitivity, binding.sliderFftShaderScaling, binding.sliderFftShaderNoiseFloor).forEach {
            it.setBackgroundResource(R.drawable.remote_focus_background)
        }
        setupSliderCompanion(binding.sliderMeshSizeX, binding.inputMeshSizeX)
        setupSliderCompanion(binding.sliderMeshSizeY, binding.inputMeshSizeY)
        binding.sliderMeshSizeX.nextFocusDownId = R.id.sliderMeshSizeY
        binding.inputMeshSizeX.nextFocusDownId = R.id.inputMeshSizeY
        binding.sliderMeshSizeY.nextFocusUpId = R.id.sliderMeshSizeX
        binding.inputMeshSizeY.nextFocusUpId = R.id.inputMeshSizeX
        binding.inputMeshSizeY.nextFocusDownId = R.id.spinnerQuality
        binding.resetAudioSensitivity.nextFocusDownId = R.id.resetFftShaderScaling
        binding.resetFftShaderScaling.nextFocusUpId = R.id.resetAudioSensitivity
        binding.resetFftShaderScaling.nextFocusDownId = R.id.resetFftShaderNoiseFloor
        binding.resetFftShaderNoiseFloor.nextFocusUpId = R.id.resetFftShaderScaling
        binding.btnCloseSettings.setOnClickListener { closeSettingsSheet() }
        binding.switchPresetNameDuringTransitions.setOnCheckedChangeListener { _, checked ->
            if (updatingControls) return@setOnCheckedChangeListener
            settings.showPresetNameDuringTransitions = checked
            if (!checked) {
                presetNameShownUntil = 0L
                binding.presetHeader.removeCallbacks(hidePresetName)
            }
            updateTopLabel()
        }
        binding.switchFilterPresetProfanity.setOnCheckedChangeListener { _, checked ->
            if (updatingControls) return@setOnCheckedChangeListener
            settings.filterPresetProfanity = checked
            presetAdapter.refreshNames()
            updateTopLabel()
            updateWallpaperSettings()
            updateAmbientSelection()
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
            updateHoldButton()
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
        binding.spinnerVideoTextureDecoder.onUserSelection { index ->
            val decoder = VideoTextureDecoder.entries[index]
            settings.videoTextureDecoder = decoder
            AnimatedPresetTexture.preferredDecoder = decoder
        }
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
            if (checked && settings.audioInput == AudioInput.MIC) startAudioInput(AudioInput.INTERNAL)
            else startPersistedAudioSource()
        }
        binding.groupAudioSource.setOnCheckedChangeListener { _, id ->
            binding.groupAudioSource.moveSelection()
            if (!updatingControls && id != View.NO_ID) {
                audioCaptureManager.stopAll()
                startAudioInput(AUDIO_INPUT_BUTTON_IDS.entries.first { it.value == id }.key)
            }
        }
        binding.switchSwipeGestures.setOnCheckedChangeListener { _, checked ->
            settings.swipeGesturesEnabled = checked
        }
        binding.sliderAudioSensitivity.onUserProgress(
            binding.resetAudioSensitivity, (AudioTuning.SENSITIVITY_DEFAULT * 10).roundToInt(),
        ) { progress ->
            settings.audioSensitivity = progress / 10.0f
            surfaceView.milkDropRenderer.audioSensitivity = settings.audioSensitivity
            updateAudioTuningLabels()
        }
        binding.sliderFftShaderScaling.onUserProgress(
            binding.resetFftShaderScaling, (AudioTuning.FFT_SCALING_DEFAULT * 100).roundToInt(),
        ) { progress ->
            settings.fftShaderScaling = progress / 100.0f
            surfaceView.milkDropRenderer.fftShaderScaling = settings.fftShaderScaling
            updateAudioTuningLabels()
        }
        binding.sliderFftShaderNoiseFloor.onUserProgress(
            binding.resetFftShaderNoiseFloor, (AudioTuning.FFT_NOISE_FLOOR_DEFAULT * 100).roundToInt(),
        ) { progress ->
            settings.fftShaderNoiseFloor = progress / 100.0f
            surfaceView.milkDropRenderer.fftShaderNoiseFloor = settings.fftShaderNoiseFloor
            updateAudioTuningLabels()
        }
    }

    private fun setWindowHdrMode(enabled: Boolean) {
        if (Build.VERSION.SDK_INT >= 26) {
            window.colorMode = if (enabled) ActivityInfo.COLOR_MODE_HDR else ActivityInfo.COLOR_MODE_DEFAULT
        }
    }

    private fun fallBackFromHdr() {
        if (isFinishing || isDestroyed || !settings.hdrEnabled) return
        settings.hdrEnabled = false
        setWindowHdrMode(false)
        surfaceView.setHdrOutput(false)
        binding.switchHdr.isChecked = false
        updateHdrSettings()
        Toast.makeText(this, R.string.hdr_fallback, Toast.LENGTH_LONG).show()
    }

    private fun updateHdrSettings() {
        val supported = !launchedFromAmbientPicker && windowManager.defaultDisplay.supportsMilkDropHdr()
        val casting = castingFrameRateLimited()
        binding.switchHdr.isEnabled = supported && !casting
        binding.btnHdrCalibration.isEnabled = supported && !casting && settings.hdrEnabled && surfaceView.milkDropRenderer.hdrOutput
        binding.hdrStatus.setText(when {
            !supported -> R.string.hdr_unsupported
            casting -> R.string.hdr_cast_note
            else -> R.string.hdr_description
        })
    }

    private fun showHdrCalibration() {
        val renderer = surfaceView.milkDropRenderer
        if (!renderer.hdrOutput || castingFrameRateLimited()) return
        val card = MilkDropCard(this, appearance, getText(R.string.hdr_calibration), compact = true)
        card.paragraph(R.string.hdr_calibration_help)
        fun control(@StringRes label: Int, start: Int, end: Int, value: Int, update: (Int) -> Unit) {
            val text = TextView(this).apply {
                setTextColor(appearance.primary)
                this.text = getString(label, value)
            }
            card.content.addView(text)
            card.content.addView(SeekBar(this).apply {
                max = (end - start) / 10
                progress = (value - start) / 10
                minimumHeight = dp(48)
                contentDescription = text.text
                progressTintList = android.content.res.ColorStateList.valueOf(appearance.focus)
                thumbTintList = appearance.switchColors()
                onUserProgress {
                    val selection = start + it * 10
                    text.text = getString(label, selection)
                    contentDescription = text.text
                    update(selection)
                    renderer.hdrCalibration = HdrCalibration(settings.hdrPaperWhite, settings.hdrPeak,
                        settings.hdrCompressionPercent / 100f)
                }
            })
        }
        control(R.string.hdr_paper_white, 80, 400, settings.hdrPaperWhite) { settings.hdrPaperWhite = it }
        control(R.string.hdr_peak, 400, 1600, settings.hdrPeak) { settings.hdrPeak = it }
        control(R.string.hdr_compression, 50, 200, settings.hdrCompressionPercent) {
            settings.hdrCompressionPercent = it
        }
        card.content.addView(Button(this).apply {
            isAllCaps = false
            setText(R.string.hdr_hide_pattern)
            setOnClickListener {
                renderer.showHdrPattern = !renderer.showHdrPattern
                setText(if (renderer.showHdrPattern) R.string.hdr_hide_pattern else R.string.hdr_show_pattern)
            }
        })
        card.action(getText(android.R.string.ok), primary = true) { card.dismiss() }
        val alpha = binding.settingsSheet.alpha
        binding.settingsSheet.alpha = 0f
        renderer.showHdrPattern = true
        card.setOnDismissListener {
            renderer.showHdrPattern = false
            binding.settingsSheet.alpha = alpha
        }
        card.show()
        card.window?.setGravity(android.view.Gravity.BOTTOM)
        card.window?.setDimAmount(0f)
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
            if (tryOpenSystemSettings(preview) ||
                tryOpenSystemSettings(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
            ) {
                openingAmbientPicker = true
                PlaybackAudioAccess.prepareAmbientHandoff()
            } else {
                Toast.makeText(this, R.string.setting_wallpaper_unavailable, Toast.LENGTH_SHORT).show()
            }
        }
        binding.btnScreensaverSettings.setOnClickListener {
            if (tryOpenSystemSettings(Intent("android.settings.DREAM_SETTINGS"))) {
                openingAmbientPicker = true
                PlaybackAudioAccess.prepareAmbientHandoff()
            } else {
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
            getString(R.string.setting_selected_visual, displayPresetName(File(it).nameWithoutExtension))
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
            getString(R.string.setting_selected_visual, displayPresetName(File(it).nameWithoutExtension))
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

    private fun SeekBar.onUserProgress(
        reset: View? = null,
        defaultProgress: Int = 0,
        action: (Int) -> Unit,
    ) {
        var resetAnimation: ValueAnimator? = null
        keyProgressIncrement = 1
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && !updatingControls) {
                    resetAnimation?.cancel()
                    action(progress)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                resetAnimation?.takeIf { it.isStarted }?.end()
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        if (reset != null) {
            setupSliderCompanion(this, reset)
            reset.setOnClickListener {
                resetAnimation?.cancel()
                action(defaultProgress)
                val animate = isShown && OverlayMotion.animationsEnabled(context)
                if (Build.VERSION.SDK_INT >= 24) {
                    setProgress(defaultProgress, animate)
                } else if (animate && progress != defaultProgress) {
                    resetAnimation = ValueAnimator.ofInt(progress, defaultProgress).apply {
                        duration = 220L
                        interpolator = DecelerateInterpolator()
                        addUpdateListener { progress = it.animatedValue as Int }
                        start()
                    }
                } else {
                    progress = defaultProgress
                }
            }
        }
    }

    private fun settingsDropdown(labels: List<CharSequence>): ArrayAdapter<CharSequence> =
        object : ArrayAdapter<CharSequence>(this, android.R.layout.simple_spinner_item, labels) {
            init {
                setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }

            override fun getView(position: Int, view: View?, parent: ViewGroup): View =
                (super.getView(position, view, parent) as TextView).apply {
                    setTextColor(appearance.primary)
                    uiFont.apply(this)
                }

            override fun getDropDownView(position: Int, view: View?, parent: ViewGroup): View =
                (super.getDropDownView(position, view, parent) as TextView).apply {
                    // Popup rows are outside the Settings view tree and may be recycled.
                    setTextColor(appearance.primary)
                    uiFont.apply(this)
                }
        }

    private fun configureTimingSpinner(spinner: Spinner, labels: Int, index: Int) {
        spinner.adapter = settingsDropdown(resources.getTextArray(labels).toList())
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
        binding.spinnerFrameRate.adapter = settingsDropdown(
            values.map { if (it == 0) getString(R.string.fps_max) else "$it FPS" },
        )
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

    private fun openSettingsSheet() {
        val opening = !binding.settingsSheet.isVisible
        if (opening) restoreControlsAfterSettings = controlsShown
        setDockVisible(false)
        overlays.setVisible(binding.settingsSheet, true, OverlayMotion.Edge.BOTTOM)
        binding.engineAppVersion.text = getString(R.string.engine_app_version, BuildConfig.VERSION_NAME)
        binding.engineVersionInfo.text = getString(R.string.engine_version_info,
            BuildConfig.PROJECTM_VERSION, BuildConfig.PROJECTM_EVAL_VERSION)
        binding.engineUpstreamInfo.text = getString(R.string.engine_upstream_info,
            BuildConfig.PROJECTM_VERSION, BuildConfig.PROJECTM_COMMIT)
        binding.settingsSheet.removeCallbacks(refreshSettingsInfo)
        refreshSettingsInfo.run()
        binding.settingsScroll.scrollTo(0, 0)
        closePanelOnBack.isEnabled = true
        if (remoteNavigation) binding.switchAutoAdvance.requestFocus()
        updateTopLabel()
    }

    private fun closeSettingsSheet() {
        if (closingPanel) return
        closingPanel = true
        val showControls = restoreControlsAfterSettings
        binding.settingsSheet.removeCallbacks(refreshSettingsInfo)
        overlays.setVisible(binding.settingsSheet, false, OverlayMotion.Edge.BOTTOM) {
            closingPanel = false
            if (launchedFromAmbientPicker) {
                finish()
            } else {
                setDockVisible(showControls)
                closePanelOnBack.isEnabled = showControls || binding.playlistPanel.isVisible
                if (remoteNavigation && showControls) binding.btnSettings.requestFocus()
                updateTopLabel()
            }
        }
    }

    private fun setupPlaylistPanel() {
        binding.playlistRecyclerView.layoutManager = LinearLayoutManager(this)
        presetAdapter = PresetListAdapter(
            uiFont = uiFont,
            ratings = { ratings },
            appearance = appearance,
            displayName = ::displayPresetName,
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
        val search = binding.playlistSearch
        val clearSearch = binding.btnClearPlaylistSearch
        val searchEndPadding = search.paddingEnd
        fun updateClearSearch(hasQuery: Boolean) {
            clearSearch.isVisible = hasQuery
            search.setPaddingRelative(search.paddingStart, search.paddingTop,
                searchEndPadding + if (hasQuery) dp(48) else 0, search.paddingBottom)
            search.nextFocusRightId = if (hasQuery) clearSearch.id else binding.btnFavouritesOnly.id
            binding.btnFavouritesOnly.nextFocusLeftId = if (hasQuery) clearSearch.id else search.id
        }
        updateClearSearch(!search.text.isNullOrEmpty())
        search.doAfterTextChanged {
            val hasQuery = !it.isNullOrEmpty()
            updateClearSearch(hasQuery)
            scheduleSearch(if (hasQuery) SEARCH_DEBOUNCE_MS else 0L)
        }
        clearSearch.setOnClickListener {
            if (clearSearch.hasFocus()) search.requestFocus()
            search.text.clear()
        }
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
                if (key == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    (if (clearSearch.isVisible) clearSearch else binding.btnFavouritesOnly).requestFocus()
                } else presetAdapter.focusLastRow(binding.playlistRecyclerView, 2)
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

    private fun openPlaylistPanel(restoreControls: Boolean = controlsShown) {
        restoreControlsAfterPlaylist = restoreControls
        libraryReturnFocus = currentFocus
        setDockVisible(false)
        if (selectingAmbientPreset) {
            savedLibraryQuery = binding.playlistSearch.text.toString()
            savedLibraryFavourites = favouritesOnly
            favouritesOnly = false
            binding.playlistSearch.setText("")
        }
        val highlight = if (selectingAmbientPreset) proposedAmbientPreset else currentPresetPath
        val query = binding.playlistSearch.text.toString()
        val entries = PresetSearch.filter(visibleEntries(), query)
        updateFavouritesOnlyButton()
        overlays.setVisible(binding.playlistPanel, true, OverlayMotion.Edge.BOTTOM)
        closePanelOnBack.isEnabled = true
        updateTopLabel()
        showSearchResults(entries, query)
        val current = entries.indexOfFirst { it.path == highlight }
        val layout = binding.playlistRecyclerView.layoutManager
        if (selectingAmbientPreset || libraryScrollState == null) {
            if (current >= 0) layout?.scrollToPosition(current)
        } else {
            layout?.onRestoreInstanceState(libraryScrollState)
        }
        if (remoteNavigation) {
            if (selectingAmbientPreset) binding.btnCancelVisualSelection.requestFocus()
            else binding.btnClosePlaylist.requestFocus()
            binding.playlistRecyclerView.post {
                if (!binding.playlistPanel.isVisible) return@post
                if (selectingAmbientPreset) {
                    layout?.findViewByPosition(current.coerceAtLeast(0))?.requestFocus()
                } else presetAdapter.focusLastRow(binding.playlistRecyclerView, 0)
            }
        }
    }

    /** The List before the search query: all presets, or only favourites. */
    private fun visibleEntries(): List<PresetEntry> =
        if (favouritesOnly) presetEntries.filter { ratings.isFavourite(it.path) } else presetEntries

    private fun closePlaylistPanel() {
        if (closingPanel) return
        closingPanel = true
        val returnView = ambientSelectionReturnView ?: libraryReturnFocus
        val ambientPicker = selectingAmbientPreset
        if (!ambientPicker) libraryScrollState = binding.playlistRecyclerView.layoutManager?.onSaveInstanceState()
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
        overlays.setVisible(binding.playlistPanel, false, OverlayMotion.Edge.BOTTOM) {
        if (ambientPicker) {
            favouritesOnly = savedLibraryFavourites
            binding.playlistSearch.setText(savedLibraryQuery)
            updateFavouritesOnlyButton()
        }
        libraryReturnFocus = null
        setDockVisible(restoreControlsAfterPlaylist)
        closePanelOnBack.isEnabled = restoreControlsAfterPlaylist || binding.settingsSheet.isVisible
        if (remoteNavigation && restoreControlsAfterPlaylist) binding.btnPlaylist.requestFocus()
        if (remoteNavigation && returnView?.isVisible == true) returnView.requestFocus()
        closingPanel = false
        updateTopLabel()
        }
    }

    /**
     * Waits for a pause in typing, then filters ~15k paths off the main thread, so each keystroke
     * doesn't re-filter and rebind the whole list. Results from an older query are dropped.
     */
    private fun scheduleSearch(delay: Long = SEARCH_DEBOUNCE_MS) {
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
        binding.playlistSearch.postDelayed(pendingSearch, delay)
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
        setDockVisible(!controlsShown)
        closePanelOnBack.isEnabled = controlsShown
        updateTopLabel()
        if (controlsShown) revealDock()
    }

    private fun setDockVisible(show: Boolean) {
        if (controlsShown == show) return
        controlsShown = show
        if (!splitControls) {
            overlays.setVisible(binding.dockContainer, show, OverlayMotion.Edge.BOTTOM)
        } else {
            overlays.setVisible(landscapePresetPanel, show, OverlayMotion.Edge.BOTTOM)
            overlays.setVisible(binding.mediaDock, show, OverlayMotion.Edge.BOTTOM)
        }
    }

    private fun revealDock() {
        if (remoteNavigation) binding.btnNext.requestFocus()
    }

    private fun isTelevision(): Boolean =
        resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

    private fun showRemoteControls() {
        setDockVisible(true)
        closePanelOnBack.isEnabled = true
        updateTopLabel()
        revealDock()
    }

    private fun hideRemoteControls() {
        // A held OK may have pressed a button before it became a hide gesture.
        currentFocus?.apply {
            isPressed = false
            cancelPendingInputEvents()
            clearFocus()
        }
        setDockVisible(false)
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
                if (!controlsShown) {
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
                if (key == KeyEvent.KEYCODE_DPAD_DOWN && binding.btnCast.isVisible && binding.btnCast.isEnabled &&
                    currentFocus == binding.btnHoldPreset) {
                    consumedRemoteKeys.add(key)
                    binding.btnCast.requestFocus()
                    return true
                }
                if (key == KeyEvent.KEYCODE_DPAD_UP && currentFocus == binding.btnCast) {
                    consumedRemoteKeys.add(key)
                    if (!binding.btnHoldPreset.requestFocus()) binding.btnNext.requestFocus()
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
        finishStartupPermissions()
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
        if (!usesPlaybackCapture(input)) {
            PlaybackAudioAccess.close()
        } else if (Build.VERSION.SDK_INT >= 29 &&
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

    private fun usesPlaybackCapture(input: AudioInput = settings.audioInput): Boolean =
        input != AudioInput.MIC && settings.stereoInternalAudio

    private fun selectedPlaybackProjection() = PlaybackAudioAccess.projection.takeIf { usesPlaybackCapture() }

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
        playbackConsentRequested = true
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
        const val STATE_WAVLUENT_INTRO = "wavluent_intro_open"
        const val STATE_AMBIENT_PICKER = "ambient_picker_open"
        const val STATE_PROPOSED_PRESET = "ambient_proposed_preset"
        const val SEARCH_DEBOUNCE_MS = 250L
        const val STATUS_TOP_GAP_DP = 12
        const val PRESET_NAME_FLASH_MS = 2000L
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
