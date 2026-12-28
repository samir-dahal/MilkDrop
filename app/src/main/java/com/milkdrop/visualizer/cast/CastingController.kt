package com.milkdrop.visualizer.cast

import androidx.core.content.ContextCompat
import android.app.Presentation
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaRouter as PlatformMediaRouter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.Log
import android.view.Display
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.mediarouter.media.MediaControlIntent
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastDevice
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.milkdrop.visualizer.R
import com.milkdrop.visualizer.render.MilkDropSurfaceView
import com.milkdrop.visualizer.ui.AppearancePreferences
import com.milkdrop.visualizer.ui.MilkDropCard
import com.milkdrop.visualizer.ui.dp
import java.io.Closeable
import java.net.Inet4Address
import java.util.concurrent.Executors
import org.json.JSONObject

/** One foreground-only cast session. All session/UI mutations run on the main thread. */
class CastingController(
    private val context: Context,
    private val renderer: MilkDropSurfaceView,
    private val onState: (State) -> Unit,
    private val onError: () -> Unit,
    private val onNamePermissionNeeded: (Array<String>) -> Unit = {},
) : Closeable {
    data class State(val device: String? = null,
        val connecting: Boolean = false, val casting: Boolean = false,
        val disconnecting: Boolean = false, val wireless: Boolean = false, val buffered: Boolean = false,
        val receiverAvailable: Boolean = false)

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val router = MediaRouter.getInstance(context)
    private val displays = requireNotNull(ContextCompat.getSystemService(context, DisplayManager::class.java))
    private val systemRoutes = SystemDisplayRoutes(context)
    private val connectedPeer = ConnectedDisplayPeer(context)
    private val wirelessDiscovery = WirelessDisplayDiscovery(context)
    private var wirelessPeers = emptyList<String>()
    private val scanWireless = object : Runnable {
        override fun run() {
            if (!started || closed) return
            if (device == null && pendingDisconnect == null) scanWirelessDisplays()
            main.postDelayed(this, 45_000)
        }
    }
    private var peerName: Pair<Int, String>? = null
    private var peerQueryActive = false
    private var peerQueryAttempts = 0
    private var namePermissionRequested = false
    private val retryPeerName = Runnable { resolvePeerName() }
    private data class PendingDisconnect(val displayId: Int, val name: String, var prompted: Boolean = false)
    private var pendingDisconnect: PendingDisconnect? = null
    private val checkDisconnect = Runnable { verifyDisconnect(prompt = true) }
    private val suppressedDisplays = mutableSetOf<Int>()
    private val selector = MediaRouteSelector.Builder()
        .addControlCategory(MediaControlIntent.CATEGORY_LIVE_VIDEO)
        .addControlCategory(CastMediaControlIntent.categoryForCast(CastReceiverConfig.applicationId))
        .build()
    private var castContext: CastContext? = null
    private var started = false
    private var closed = false
    private var generation = 0
    private var device: String? = null
    private var connecting = false
    private var casting = false
    private var output: VisualOutput? = null
    private var presentation: ReceiverPresentation? = null
    private var selectedSystemRoute: PlatformMediaRouter.RouteInfo? = null
    private var selectedMediaRoute: MediaRouter.RouteInfo? = null
    private var encoder: VisualStreamEncoder? = null
    private var server: LiveStreamServer? = null
    private var liveServer: LiveCastServer? = null
    private var customProbeTimeout: Runnable? = null
    private var streamStarting = false
    private var session: CastSession? = null
    private var mediaClient: RemoteMediaClient? = null
    private var lastLiveSeek = 0L
    private val checkLivePosition = object : Runnable {
        override fun run() {
            val client = mediaClient ?: return
            val status = client.mediaStatus
            val now = SystemClock.elapsedRealtime()
            // Leave the player's normal safety buffer alone; only recover excessive drift.
            if (client.playerState == MediaStatus.PLAYER_STATE_PLAYING && status?.liveSeekableRange != null &&
                client.approximateLiveSeekableRangeEnd - client.approximateStreamPosition > 8_000 &&
                now - lastLiveSeek >= 30_000) {
                lastLiveSeek = now
                client.seek(MediaSeekOptions.Builder().setIsSeekToInfinite(true).build())
            }
            main.postDelayed(this, 2_000)
        }
    }
    private var chooser: MilkDropCard? = null
    private var chooserRows: LinearLayout? = null
    private var displayedChoices = emptyList<Pair<Class<out Choice>, String>>()
    private sealed class Choice(val name: String) {
        class Direct(val device: DirectCastDevice) : Choice(device.name)
        class Route(val route: MediaRouter.RouteInfo) : Choice(route.name)
        class SystemRoute(val route: PlatformMediaRouter.RouteInfo, name: String) : Choice(name)
        class Connected(val display: Display, name: String) : Choice(name)
        class WirelessPeer(name: String) : Choice(name)
    }
    private var choices: List<Choice> = emptyList()
    private var directDevices: List<DirectCastDevice> = emptyList()
    private val directDiscovery = DirectCastDiscovery(context) { devices -> directDevices = devices; refresh() }
    private var directSender: DirectVideoSender? = null
    private val timeout = Runnable { if (connecting) fail(generation, IllegalStateException("Casting timed out")) }

    private val displayEvents = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) { refresh(); adoptConnectedDisplay() }
        override fun onDisplayChanged(displayId: Int) {
            if (presentation?.display?.displayId == displayId && displays.getDisplay(displayId)?.isValid != true) {
                stop(selectLocal = false, suppressDisplay = false)
            }
            refresh(); adoptConnectedDisplay()
        }
        override fun onDisplayRemoved(displayId: Int) {
            suppressedDisplays.remove(displayId)
            if (pendingDisconnect?.displayId == displayId) { pendingDisconnect = null; main.removeCallbacks(checkDisconnect) }
            if (presentation?.display?.displayId == displayId) stop(selectLocal = false, suppressDisplay = false)
            refresh()
        }
    }

    private val platformRoutes = object : PlatformMediaRouter.SimpleCallback() {
        override fun onRouteAdded(r: PlatformMediaRouter, route: PlatformMediaRouter.RouteInfo) = refresh()
        override fun onRouteRemoved(r: PlatformMediaRouter, route: PlatformMediaRouter.RouteInfo) {
            if (selectedSystemRoute === route) stop(selectLocal = false, suppressDisplay = false) else refresh()
        }
        override fun onRouteChanged(r: PlatformMediaRouter, route: PlatformMediaRouter.RouteInfo) {
            if (selectedSystemRoute === route && !route.isEnabled) stop() else refresh()
        }
        override fun onRouteSelected(r: PlatformMediaRouter, type: Int, route: PlatformMediaRouter.RouteInfo) {
            refresh()
            adoptConnectedDisplay()
        }
        override fun onRouteUnselected(r: PlatformMediaRouter, type: Int, route: PlatformMediaRouter.RouteInfo) {
            if (selectedSystemRoute === route) stop(selectLocal = false)
        }
        override fun onRoutePresentationDisplayChanged(r: PlatformMediaRouter, route: PlatformMediaRouter.RouteInfo) {
            refresh()
            adoptConnectedDisplay()
        }
    }

    private val routes = object : MediaRouter.Callback() {
        override fun onRouteAdded(r: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
        override fun onRouteRemoved(r: MediaRouter, route: MediaRouter.RouteInfo) {
            if (selectedMediaRoute === route) stop() else refresh()
        }
        override fun onRouteChanged(r: MediaRouter, route: MediaRouter.RouteInfo) {
            if (selectedMediaRoute === route && !route.isEnabled) stop() else refresh()
        }
        override fun onRouteSelected(r: MediaRouter, route: MediaRouter.RouteInfo) {
            if (selectedMediaRoute === route && CastDevice.getFromBundle(route.extras) == null) {
                showPresentation(route)
            }
        }
        override fun onRouteUnselected(r: MediaRouter, route: MediaRouter.RouteInfo) {
            if (selectedMediaRoute === route) stop(selectLocal = false)
        }
        override fun onRoutePresentationDisplayChanged(r: MediaRouter, route: MediaRouter.RouteInfo) {
            if (selectedMediaRoute === route && route.isSelected && CastDevice.getFromBundle(route.extras) == null) {
                showPresentation(route)
            }
            refresh()
        }
    }

    private val mediaEvents = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            val client = mediaClient ?: return
            when (client.playerState) {
                MediaStatus.PLAYER_STATE_PLAYING -> {
                    connecting = false; casting = true; main.removeCallbacks(timeout); refresh()
                }
                MediaStatus.PLAYER_STATE_IDLE -> if (casting || client.idleReason == MediaStatus.IDLE_REASON_ERROR) {
                    if (client.idleReason == MediaStatus.IDLE_REASON_ERROR) fail(generation, IllegalStateException("Receiver playback failed"))
                    else stop()
                }
            }
        }
    }

    private val sessions = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(s: CastSession, id: String) = startGoogleStream(s)
        override fun onSessionResumed(s: CastSession, suspended: Boolean) = startGoogleStream(s)
        override fun onSessionEnded(s: CastSession, error: Int) { if (session === s) stop(selectLocal = false) }
        override fun onSessionStartFailed(s: CastSession, error: Int) {
            if (ownsGoogleSession(s)) fail(generation, IllegalStateException("Cast connection failed: $error"))
        }
        override fun onSessionResumeFailed(s: CastSession, error: Int) {
            if (ownsGoogleSession(s)) fail(generation, IllegalStateException("Cast resume failed: $error"))
        }
        override fun onSessionSuspended(s: CastSession, reason: Int) { if (session === s) stop() }
        override fun onSessionStarting(s: CastSession) = Unit
        override fun onSessionEnding(s: CastSession) = Unit
        override fun onSessionResuming(s: CastSession, id: String) = Unit
    }

    init {
        // Play Services is optional: initialization failure must not affect local/Miracast rendering.
        try {
            CastContext.getSharedInstance(context, worker).addOnSuccessListener { value ->
                if (!closed) {
                    castContext = value
                    if (started) value.sessionManager.addSessionManagerListener(sessions, CastSession::class.java)
                    refresh()
                }
            }.addOnFailureListener { Log.i(TAG, "Google Cast unavailable on this device", it) }
        } catch (e: Exception) { Log.i(TAG, "Google Cast unavailable on this device", e) }
    }

    fun start() {
        if (closed || started) return
        started = true
        displays.registerDisplayListener(displayEvents, main)
        directDiscovery.start()
        discover(active = false)
        if (wirelessDiscovery.isSupported) scanWireless.run()
        castContext?.sessionManager?.addSessionManagerListener(sessions, CastSession::class.java)
        refresh()
        if (pendingDisconnect != null) verifyDisconnect(prompt = false) else adoptConnectedDisplay()
    }

    fun pause(ending: Boolean = false) {
        if (!started) return
        // Pairing/permissions may take the phone into system UI. Leave that system-owned
        // wireless link intact so its presentation display can be adopted on return.
        stop(selectLocal = ending && (session != null || presentation != null), suppressDisplay = ending)
        started = false
        main.removeCallbacks(checkDisconnect)
        displays.unregisterDisplayListener(displayEvents)
        directDiscovery.stop()
        main.removeCallbacks(scanWireless)
        wirelessDiscovery.close()
        wirelessPeers = emptyList()
        chooser?.dismiss(); chooser = null
        router.removeCallback(routes)
        systemRoutes.stopObserving(platformRoutes)
        castContext?.sessionManager?.removeSessionManagerListener(sessions, CastSession::class.java)
    }

    fun chooseOrStop() {
        if (!started || chooser != null) return
        if (device != null || pendingDisconnect != null) { requestStop(); return }
        showChooser()
    }

    private fun showChooser() {
        if (!started || chooser != null || device != null || pendingDisconnect != null) return
        refresh()
        val style = AppearancePreferences(context).read()
        val card = MilkDropCard(context, style, context.getText(R.string.cast_choose_device), compact = true)
        chooser = card
        chooserRows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            .also(card.content::addView)
        card.action(context.getText(android.R.string.cancel), primary = false) { card.dismiss() }
        card.setOnDismissListener {
            chooser = null
            chooserRows = null
            displayedChoices = emptyList()
            if (started) discover(active = false)
        }
        updateChooser(force = true)
        card.show()
        discover(active = true)
        scanWirelessDisplays()
    }

    fun wirelessDiscoveryPermissions(): Array<String> =
        if (wirelessDiscovery.isSupported) connectedPeer.missingPermissions() else emptyArray()

    private fun scanWirelessDisplays() {
        if (!wirelessDiscovery.isSupported) return
        if (wirelessDiscoveryPermissions().isNotEmpty()) {
            if (wirelessPeers.isNotEmpty()) {
                wirelessPeers = emptyList()
                refresh()
            }
            return
        }

        // If a scan cannot report any peers (for example after Wi-Fi is disabled),
        // expire the previous results instead of showing the Cast button indefinitely.
        wirelessDiscovery.start { names ->
            if (wirelessPeers != names) {
                wirelessPeers = names
                refresh()
            }
        }
    }

    private fun updateChooser(force: Boolean = false) {
        val rows = chooserRows ?: return
        val newChoices = choices.map { it.javaClass to it.name }
        if (!force && displayedChoices == newChoices) return
        val oldFocus = rows.focusedChild?.let(rows::indexOfChild) ?: -1
        displayedChoices = newChoices
        rows.removeAllViews()
        val style = AppearancePreferences(context).read()
        if (choices.isEmpty()) {
            rows.addView(TextView(context).apply {
                setText(R.string.cast_scanning_devices)
                setTextColor(style.secondary)
                setPadding(0, 0, 0, context.dp(6))
                accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
            })
        }
        choices.forEachIndexed { index, choice ->
            rows.addView(Button(context).apply {
                val detail = when (choice) {
                    is Choice.WirelessPeer -> R.string.cast_wireless_pair_device
                    is Choice.Route -> if (CastDevice.getFromBundle(choice.route.extras) != null)
                        R.string.cast_google_receiver else R.string.cast_wireless_device
                    is Choice.SystemRoute, is Choice.Connected -> R.string.cast_wireless_device
                    is Choice.Direct -> R.string.cast_live_device
                }
                val label = context.getString(detail)
                text = SpannableString(choice.name + "\n" + label).apply {
                    val start = choice.name.length + 1
                    setSpan(RelativeSizeSpan(.85f), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    setSpan(ForegroundColorSpan(style.secondary), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                isAllCaps = false
                setSingleLine(false)
                minimumHeight = context.dp(48)
                minHeight = context.dp(48)
                stateListAnimator = null
                backgroundTintList = null
                background = style.control(context, filled = true)
                setTextColor(style.primary)
                gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
                setPadding(context.dp(14), context.dp(8), context.dp(14), context.dp(8))
                setOnClickListener {
                    val selected = choices.getOrNull(index) ?: return@setOnClickListener
                    // Release the scan before Android Settings starts its own discovery.
                    wirelessDiscovery.close()
                    chooser?.dismiss()
                    choose(selected)
                }
            }, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = context.dp(4)
            })
        }
        chooser?.applyContentFont()
        if (oldFocus >= 0) rows.getChildAt(oldFocus.coerceAtMost(rows.childCount - 1))?.requestFocus()
    }

    private fun choose(choice: Choice) {
        when (choice) {
            is Choice.WirelessPeer -> if (!openWirelessDisplaySettings()) onError()
            is Choice.Direct -> startDirectStream(choice.device)
            is Choice.Route -> if (choice.route.isEnabled) {
                selectedMediaRoute = choice.route
                begin(choice.name)
                router.selectRoute(choice.route)
                if (CastDevice.getFromBundle(choice.route.extras) == null && choice.route.isSelected) {
                    showPresentation(choice.route)
                }
            }
            is Choice.SystemRoute -> {
                selectedSystemRoute = choice.route
                begin(choice.name)
                if (systemRoutes.select(choice.route)) {
                    adoptConnectedDisplay()
                } else {
                    stop(selectLocal = false, suppressDisplay = false)
                    if (!openWirelessDisplaySettings()) onError()
                }
            }
            is Choice.Connected -> if (choice.display.isValid) {
                suppressedDisplays.remove(choice.display.displayId)
                begin(choice.name)
                showPresentation(choice.display)
            }
        }
    }

    fun openWirelessDisplaySettings(): Boolean {
        if (device != null || pendingDisconnect != null) { requestStop(); return true }
        val opened = WirelessDisplaySettings.open(context)
        if (opened) suppressedDisplays.clear()
        return opened
    }

    private fun discover(active: Boolean) {
        router.removeCallback(routes)
        if (started) systemRoutes.observe(platformRoutes, active)
        if (started) {
            router.addCallback(selector, routes, if (active)
                MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN else MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY)
            refresh()
        }
    }

    private fun begin(name: String) {
        device = name; connecting = true; casting = false
        main.removeCallbacks(timeout); main.postDelayed(timeout, 25_000)
        refresh()
    }

    private fun compatible(route: MediaRouter.RouteInfo): Boolean {
        if (!route.isEnabled || route.isDefault || route.isBluetooth) return false
        val cast = CastDevice.getFromBundle(route.extras)
        return if (cast != null) castContext != null && cast.hasCapability(CastDevice.CAPABILITY_VIDEO_OUT)
        else route.supportsControlCategory(MediaControlIntent.CATEGORY_LIVE_VIDEO) || route.presentationDisplay != null
    }

    private fun refresh() {
        if (closed) return
        presentation?.display?.let { device = displayName(it) }
        val displays = connectedDisplays()
        val displayIds = displays.map { it.displayId }.toSet()
        val nativeRoutes = systemRoutes.videoRoutes().filter { it.presentationDisplay?.displayId !in displayIds }
            .map { Choice.SystemRoute(it, it.getName(context)?.toString() ?: context.getString(R.string.cast_wireless_device)) }
        val mediaRoutes = router.routes.filter(::compatible).map { Choice.Route(it) }
        val (googleRoutes, otherVideoRoutes) = mediaRoutes.partition { CastDevice.getFromBundle(it.route.extras) != null }
        val presentationRoutes = otherVideoRoutes.filter { route ->
            route.route.presentationDisplay?.displayId !in displayIds &&
                nativeRoutes.none { it.name.equals(route.name, ignoreCase = true) }
        }
        val wirelessRoutes = displays.map { Choice.Connected(it, displayName(it)) } + nativeRoutes + presentationRoutes
        val liveReceivers = directDevices.map { Choice.Direct(it) }
        val routedWirelessNames = wirelessRoutes.map { it.name.lowercase() }.toSet()
        val nearbyWireless = wirelessPeers.filter { it.lowercase() !in routedWirelessNames }
            .map { Choice.WirelessPeer(it) }
        val castReceivers = googleRoutes.distinctBy {
            CastDevice.getFromBundle(it.route.extras)?.deviceId?.takeIf(String::isNotBlank) ?: it.route.id
        }
        choices = castReceivers + wirelessRoutes + nearbyWireless + liveReceivers
        updateChooser()
        val ending = pendingDisconnect
        onState(State(ending?.name ?: device,
            connecting || ending?.let { !it.prompted } == true, casting || ending != null, ending != null,
            presentation != null || ending != null, session != null && !CastReceiverConfig.custom,
            receiverAvailable = started && choices.isNotEmpty()))
        resolvePeerName()
    }

    /** Retry after an optional Nearby devices / Location permission result. */
    fun refreshReceiverName() {
        peerQueryAttempts = 0
        refresh()
    }

    private fun resolvePeerName() {
        val display = presentation?.display ?: return
        if (!started || pendingDisconnect != null || peerQueryActive || peerQueryAttempts >= 3 ||
            displayName(display) != context.getString(R.string.cast_wireless_device)) return
        val missing = connectedPeer.missingPermissions()
        if (missing.isNotEmpty()) {
            if (!namePermissionRequested) {
                namePermissionRequested = true
                main.post {
                    if (started && presentation != null) onNamePermissionNeeded(missing)
                    else namePermissionRequested = false
                }
            }
            return
        }
        peerQueryActive = true
        peerQueryAttempts++
        val id = generation
        connectedPeer.query { name ->
            if (id != generation || presentation?.display?.displayId != display.displayId) return@query
            peerQueryActive = false
            if (name != null) {
                peerName = display.displayId to name
                refresh()
            } else if (peerQueryAttempts < 3) main.postDelayed(retryPeerName, 2_000)
        }
    }

    private fun displayName(display: Display): String {
        val routeNames = router.routes.filter { !it.isDefault && !it.isBluetooth &&
            it.presentationDisplay?.displayId == display.displayId }.map { it.name }
        val localNames = systemRoutes.localNames() + router.routes.filter { it.isDefault }.map { it.name } +
            listOf(displays.getDisplay(Display.DEFAULT_DISPLAY)?.name)
        return ReceiverNames.choose(routeNames + systemRoutes.names(display) +
            listOf(peerName?.takeIf { it.first == display.displayId }?.second, display.name, device),
            context.getString(R.string.cast_wireless_device), localNames)
    }

    private fun connectedDisplays() = displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
        .filter { it.isValid && it.displayId != Display.DEFAULT_DISPLAY }

    private fun adoptConnectedDisplay() {
        if (!started || closed || pendingDisconnect != null) return
        val route = selectedSystemRoute
        if (route != null) {
            route.presentationDisplay?.takeIf { it.isValid && it.displayId != Display.DEFAULT_DISPLAY }?.let {
                suppressedDisplays.remove(it.displayId)
                showPresentation(it)
            }
            return
        }
        if (device != null) return
        val connected = connectedDisplays()
        suppressedDisplays.retainAll(connected.map { it.displayId }.toSet())
        val selected = systemRoutes.selectedPresentationDisplay()
        val display = selected?.takeIf { it.displayId !in suppressedDisplays }
            ?: connected.firstOrNull { it.displayId !in suppressedDisplays }
            ?: return
        begin(displayName(display)); showPresentation(display)
    }

    /** Keep reporting the connection until Android confirms the display was removed. */
    private fun requestStop() {
        if (pendingDisconnect != null) { verifyDisconnect(prompt = true, force = true); return }
        val display = presentation?.display
        if (display == null) { stop(); return }
        pendingDisconnect = PendingDisconnect(display.displayId, device ?: displayName(display))
        stop()
        main.postDelayed(checkDisconnect, 1500)
    }

    private fun verifyDisconnect(prompt: Boolean, force: Boolean = false) {
        val ending = pendingDisconnect ?: return
        if (displays.getDisplay(ending.displayId)?.isValid != true) {
            pendingDisconnect = null; refresh(); return
        }
        if (started && prompt && (!ending.prompted || force)) {
            ending.prompted = true
            Toast.makeText(context, R.string.cast_finish_disconnect, Toast.LENGTH_LONG).show()
            WirelessDisplaySettings.open(context)
        }
        refresh()
    }

    private fun showPresentation(route: MediaRouter.RouteInfo) {
        val display = route.presentationDisplay ?: return
        showPresentation(display)
    }

    private fun showPresentation(display: Display) {
        if (presentation?.display?.displayId == display.displayId) return
        if (presentation != null) { stop(); return }
        val id = generation
        var outputSize: Pair<Int, Int>? = null
        try {
            presentation = ReceiverPresentation(context, display, { holder, w, h ->
                if (id != generation || !started) return@ReceiverPresentation
                if (output != null) {
                    if (outputSize != (w to h)) {
                        outputSize = w to h
                        output?.resize(w, h); renderer.setCastSize(w to h)
                    }
                    return@ReceiverPresentation
                }
                outputSize = w to h
                val size = w to h
                val destination = VisualOutput(holder.surface, w, h, false, { error ->
                    main.post { fail(id, error) }
                }, onStarted = {
                    main.post { if (id == generation && device != null) {
                        connecting = false; casting = true; main.removeCallbacks(timeout); refresh()
                    } }
                })
                installOutput(destination, size)
            }, { main.post { if (id == generation && device != null) stop() } }).also { it.show() }
        } catch (e: WindowManager.InvalidDisplayException) { fail(id, e) }
    }

    private fun ownsGoogleSession(s: CastSession): Boolean {
        if (session === s) return true
        val target = selectedMediaRoute?.let { CastDevice.getFromBundle(it.extras) } ?: return false
        return s.castDevice?.deviceId == target.deviceId
    }

    private fun startGoogleStream(s: CastSession) {
        if (!started || closed || streamStarting || session != null || !ownsGoogleSession(s)) return
        s.castDevice?.friendlyName?.takeIf { it.isNotBlank() }?.let { device = it }
        session = s; streamStarting = true
        val id = generation
        if (CastReceiverConfig.custom) {
            startCustomGoogleStream(s, id)
            return
        }
        // Standard Cast video receivers support up to 60 fps; the codec can negotiate lower.
        val frameRate = encodingFrameRate().coerceAtMost(60)
        worker.execute {
            var pendingServer: LiveStreamServer? = null
            var pendingEncoder: VisualStreamEncoder? = null
            try {
                val address = lanAddress()
                pendingServer = LiveStreamServer()
                val stream = pendingServer
                pendingEncoder = VisualStreamEncoder(stream, onReady = {
                    main.post { if (id == generation && session === s && started) loadStream(s, stream.url(address), id) }
                }, onError = { error -> main.post { fail(id, error) } },
                    requestedFramesPerSecond = frameRate, fullHdSupported = true)
                val video = pendingEncoder
                main.post {
                    if (id != generation || !started || closed) {
                        cleanup(null, video, stream)
                    } else {
                        encoder = video; server = stream; streamStarting = false
                        installOutput(VisualOutput(video.surface, video.width, video.height, true,
                            { error -> main.post { fail(id, error) } }).apply { maxFramesPerSecond = video.framesPerSecond },
                            video.width to video.height)
                    }
                }
            } catch (e: Exception) {
                pendingEncoder?.close(); pendingServer?.close()
                main.post { fail(id, e) }
            }
        }
    }

    /** A registered web receiver consumes fMP4 immediately instead of waiting for an HLS playlist. */
    private fun startCustomGoogleStream(s: CastSession, id: Int) {
        var encodingStarted = false
        fun negotiated(fullHd: Boolean) {
            if (encodingStarted || id != generation || session !== s || !started || closed) return
            encodingStarted = true
            customProbeTimeout?.let(main::removeCallbacks); customProbeTimeout = null
            encodeCustomGoogleStream(s, id, fullHd)
        }
        try {
            s.setMessageReceivedCallbacks(CastReceiverConfig.NAMESPACE) { _, _, message ->
                main.post {
                    if (id != generation || session !== s) return@post
                    val status = runCatching { JSONObject(message) }.getOrNull() ?: return@post
                    when (status.optString("type")) {
                        "CAPABILITIES" -> negotiated(status.optBoolean("fullHd60", false))
                        "PLAYING" -> {
                            connecting = false; casting = true; main.removeCallbacks(timeout); refresh()
                        }
                        "ERROR" -> fail(id, IllegalStateException("Live receiver: ${status.optString("message")}"))
                        "STATS" -> Log.d(TAG, "Live receiver: $status")
                        "STOPPED" -> stop()
                    }
                }
            }
            // Older hosted receivers do not answer this probe; keep their 720p fallback.
            customProbeTimeout = Runnable { negotiated(false) }.also { main.postDelayed(it, 2000) }
            s.sendMessage(CastReceiverConfig.NAMESPACE, "{\"type\":\"HELLO\"}").setResultCallback { result ->
                if (!result.isSuccess) negotiated(false)
            }
        } catch (e: Exception) { fail(id, e); return }
    }

    private fun encodeCustomGoogleStream(s: CastSession, id: Int, fullHd: Boolean) {
        val frameRate = encodingFrameRate().coerceAtMost(60)
        worker.execute {
            var stream: LiveCastServer? = null
            var video: VisualStreamEncoder? = null
            try {
                val address = lanAddress()
                val live = LiveCastServer().also { stream = it }
                video = VisualStreamEncoder(onReady = {
                    main.post {
                        if (id == generation && session === s && started) {
                            val start = JSONObject().put("type", "START").put("version", 1)
                                .put("url", live.url(address)).put("mime", live.mime)
                                .put("maxRecordBytes", live.recordLimit)
                            try {
                                s.sendMessage(CastReceiverConfig.NAMESPACE, start.toString()).setResultCallback { result ->
                                    if (!result.isSuccess) fail(id, IllegalStateException("Custom receiver refused live stream"))
                                }
                            } catch (error: Exception) { fail(id, error) }
                        }
                    }
                }, onError = { error -> main.post { fail(id, error) } },
                    requestedFramesPerSecond = frameRate, live = live, fullHdSupported = fullHd)
                val pending = video
                main.post {
                    if (id != generation || !started || closed) cleanup(null, pending, null, live)
                    else {
                        encoder = pending; liveServer = live; streamStarting = false
                        installOutput(VisualOutput(pending.surface, pending.width, pending.height, true,
                            { error -> main.post { fail(id, error) } }).apply { maxFramesPerSecond = pending.framesPerSecond },
                            pending.width to pending.height)
                    }
                }
            } catch (e: Exception) {
                video?.close(); stream?.close()
                main.post { fail(id, e) }
            }
        }
    }

    private fun startDirectStream(target: DirectCastDevice, compatibilityMode: Boolean = false) {
        begin(target.name)
        val id = generation
        val frameRate = if (compatibilityMode) minOf(30, encodingFrameRate()) else encodingFrameRate()
        fun streamFailed(error: Exception) {
            if (id != generation || closed || device == null) return
            if (casting || compatibilityMode) {
                fail(id, error)
                return
            }
            Log.i(TAG, "Retrying MilkDrop Live with a smaller, slower AVC stream", error)
            stop()
            val retryGeneration = generation
            main.postDelayed({
                if (retryGeneration == generation && started && !closed && device == null) {
                    startDirectStream(target, compatibilityMode = true)
                }
            }, 500)
        }
        val sender = DirectVideoSender(onPresented = {
            main.post { if (id == generation && started && device != null) {
                connecting = false; casting = true; main.removeCallbacks(timeout); refresh()
            } }
        }, onStopped = { main.post { if (id == generation) stop() } },
            onError = { error -> main.post { streamFailed(error) } })
        directSender = sender // Stop can interrupt a pending socket connection immediately.
        worker.execute {
            var video: VisualStreamEncoder? = null
            try {
                sender.connect(target, "${Build.MANUFACTURER} ${Build.MODEL}".trim())
                video = VisualStreamEncoder(onReady = {},
                    onError = { error -> main.post { streamFailed(error) } }, direct = sender,
                    requestedFramesPerSecond = frameRate, fullHdSupported = !compatibilityMode)
                val pending = video
                main.post {
                    if (id != generation || !started || closed) {
                        sender.close(); cleanup(null, pending, null)
                    } else {
                        encoder = pending
                        installOutput(VisualOutput(pending.surface, pending.width, pending.height, true,
                            { error -> main.post { streamFailed(error) } }).apply { maxFramesPerSecond = pending.framesPerSecond },
                            pending.width to pending.height)
                    }
                }
            } catch (e: Exception) {
                sender.close(); video?.close()
                main.post { streamFailed(e) }
            }
        }
    }

    private fun loadStream(s: CastSession, url: String, id: Int) {
        val client = s.remoteMediaClient ?: return fail(id, IllegalStateException("No receiver player"))
        mediaClient = client; client.registerCallback(mediaEvents)
        lastLiveSeek = SystemClock.elapsedRealtime() - 30_000
        main.removeCallbacks(checkLivePosition)
        main.postDelayed(checkLivePosition, 2_000)
        val metadata = MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE).apply {
            putString(MediaMetadata.KEY_TITLE, context.getString(R.string.app_name))
        }
        val info = MediaInfo.Builder(url).setContentType("application/x-mpegURL")
            .setStreamType(MediaInfo.STREAM_TYPE_LIVE).setMetadata(metadata).build()
        client.load(MediaLoadRequestData.Builder().setMediaInfo(info).setAutoplay(true).build())
            .setResultCallback { result ->
                if (!result.status.isSuccess) fail(id, IllegalStateException("Receiver rejected stream: ${result.status.statusCode}"))
            }
    }

    private fun installOutput(destination: VisualOutput, size: Pair<Int, Int>) {
        val old = output
        output = destination; renderer.milkDropRenderer.visualOutput = destination
        renderer.setCastSize(size, destination.maxFramesPerSecond)
        if (old != null) cleanup(old, null, null)
    }

    private fun encodingFrameRate(): Int {
        // Use the cast render cap for every transport, including direct live receivers.
        return renderer.targetFps.takeIf { it > 0 }?.coerceIn(1, 60) ?: 60
    }

    fun stop(selectLocal: Boolean = true, suppressDisplay: Boolean = true) {
        generation++
        customProbeTimeout?.let(main::removeCallbacks); customProbeTimeout = null
        main.removeCallbacks(timeout)
        main.removeCallbacks(checkLivePosition)
        main.removeCallbacks(retryPeerName)
        connectedPeer.close()
        peerName = null; peerQueryActive = false; peerQueryAttempts = 0
        val oldOutput = output; val oldEncoder = encoder; val oldServer = server
        val oldLive = liveServer
        renderer.milkDropRenderer.visualOutput = null; renderer.setCastSize(null)
        output = null; encoder = null; server = null; liveServer = null; streamStarting = false
        directSender?.close(); directSender = null
        mediaClient?.unregisterCallback(mediaEvents); mediaClient = null
        val hadSession = session != null
        session?.let { s ->
            if (CastReceiverConfig.custom) {
                runCatching { s.sendMessage(CastReceiverConfig.NAMESPACE, "{\"type\":\"STOP\"}") }
                runCatching { s.removeMessageReceivedCallbacks(CastReceiverConfig.NAMESPACE) }
            }
        }
        session = null
        val oldSystemRoute = selectedSystemRoute
        val oldMediaRoute = selectedMediaRoute
        selectedSystemRoute = null
        selectedMediaRoute = null
        val oldPresentation = presentation; presentation = null
        if (suppressDisplay && oldPresentation != null) suppressedDisplays.add(oldPresentation.display.displayId)
        device = null; connecting = false; casting = false
        cleanup(oldOutput, oldEncoder, oldServer, oldLive)
        oldPresentation?.dismiss()
        if (hadSession) castContext?.sessionManager?.endCurrentSession(true)
        if (selectLocal) {
            if (oldMediaRoute?.isSelected == true) {
                runCatching { router.unselect(MediaRouter.UNSELECT_REASON_STOPPED) }
                    .onFailure { Log.i(TAG, "System route needs manual disconnection", it) }
            }
            if (oldPresentation != null) systemRoutes.disconnect(oldPresentation.display)
            else if (oldSystemRoute != null) systemRoutes.unselect(oldSystemRoute)
        }
        refresh()
    }

    private fun fail(id: Int, error: Exception) {
        if (id != generation || closed || device == null) return
        Log.w(TAG, "Casting stopped", error)
        stop(); onError()
    }

    private fun cleanup(destination: VisualOutput?, video: VisualStreamEncoder?, stream: LiveStreamServer?, live: LiveCastServer? = null) {
        if (destination == null && video == null && stream == null && live == null) return
        val release = Runnable {
            runCatching { destination?.close() }
            runCatching { video?.close() }
            runCatching { stream?.close() }
            runCatching { live?.close() }
        }
        try { worker.execute(release) } catch (_: java.util.concurrent.RejectedExecutionException) {
            Thread(release, "MilkDrop-cast-cleanup").apply { isDaemon = true; start() }
        }
    }

    @Suppress("DEPRECATION") // API 28 needs the existing LAN networks, not only the internet default.
    private fun lanAddress(): String {
        val connectivity = requireNotNull(ContextCompat.getSystemService(context, ConnectivityManager::class.java))
        val defaultNetwork = if (Build.VERSION.SDK_INT >= 23) connectivity.activeNetwork else null
        for (network in (listOfNotNull(defaultNetwork) + connectivity.allNetworks).distinct()) {
            val capabilities = connectivity.getNetworkCapabilities(network) ?: continue
            if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) continue
            val ip = connectivity.getLinkProperties(network)?.linkAddresses?.firstOrNull {
                it.address is Inet4Address && !it.address.isLoopbackAddress && !it.address.isLinkLocalAddress
            }?.address?.hostAddress
            if (ip != null) return ip
        }
        error("No local Wi-Fi or Ethernet address")
    }

    override fun close() {
        if (closed) return
        pause(ending = true); closed = true
        // Pending install callbacks own encoders/sockets. Let their generation guards release
        // those resources instead of discarding the callbacks when the Activity is destroyed.
        main.removeCallbacks(timeout)
        main.removeCallbacks(checkDisconnect)
        worker.shutdown() // Drain resource cleanup already queued; never interrupt codec release.
    }

    private class ReceiverPresentation(context: Context, display: Display,
        val onSurface: (SurfaceHolder, Int, Int) -> Unit, val onLost: () -> Unit,
    ) : Presentation(context, display) {
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window?.let { receiverWindow ->
                WindowCompat.setDecorFitsSystemWindows(receiverWindow, false)
                WindowCompat.getInsetsController(receiverWindow, receiverWindow.decorView).apply {
                    hide(WindowInsetsCompat.Type.systemBars())
                    systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            }
            setContentView(SurfaceView(context).apply {
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) = Unit
                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                        if (width > 0 && height > 0) onSurface(holder, width, height)
                    }
                    override fun surfaceDestroyed(holder: SurfaceHolder) = onLost()
                })
            })
            setOnDismissListener { onLost() }
        }
    }

    private companion object {
        const val TAG = "MilkDropCast"
    }
}
