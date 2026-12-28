package com.milkdrop.visualizer.cast

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.WifiP2pWfdInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import java.io.Closeable

/** Finds Wi-Fi Direct peers that advertise a wireless display receiver. Android handles pairing. */
internal class WirelessDisplayDiscovery(context: Context) : Closeable {
    private val app = context.applicationContext
    private val manager = if (Build.VERSION.SDK_INT >= 30 &&
        app.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)) {
        ContextCompat.getSystemService(app, WifiP2pManager::class.java)
    } else null
    val isSupported: Boolean get() = manager != null

    private val main = Handler(Looper.getMainLooper())
    private var channel: WifiP2pManager.Channel? = null
    private var startedScan = false
    private var nextRead: Runnable? = null
    private var timeout: Runnable? = null

    @SuppressLint("MissingPermission") // The controller checks Wi-Fi Direct permissions before starting.
    fun start(onReceivers: (List<String>) -> Unit) {
        if (channel != null || Build.VERSION.SDK_INT < 30) return
        val service = manager ?: return
        val connection = runCatching { service.initialize(app, main.looper, null) }.getOrNull()
        if (connection == null) {
            onReceivers(emptyList())
            return
        }
        channel = connection
        var receivedPeers = false
        val deadline = SystemClock.elapsedRealtime() + 14_000
        timeout = Runnable {
            close()
            if (!receivedPeers) onReceivers(emptyList())
        }.also { main.postDelayed(it, 15_000) }

        val readPeers = object : Runnable {
            override fun run() {
                if (channel !== connection || SystemClock.elapsedRealtime() > deadline) return
                try {
                    service.requestPeers(connection) { peers ->
                        if (channel !== connection) return@requestPeers
                        val names = peers.deviceList.mapNotNull { peer ->
                            val wfd = peer.wfdInfo ?: return@mapNotNull null
                            if (!wfd.isEnabled || wfd.deviceType !in RECEIVER_TYPES) return@mapNotNull null
                            peer.deviceName?.trim()?.takeIf(String::isNotEmpty)
                        }
                        receivedPeers = true
                        onReceivers(names.distinctBy { it.lowercase() }.sortedWith(String.CASE_INSENSITIVE_ORDER))
                        if (channel === connection) main.postDelayed(this, 1_500)
                    }
                } catch (_: RuntimeException) {
                    close()
                    onReceivers(emptyList())
                }
            }
        }
        nextRead = readPeers
        readPeers.run()
        if (channel !== connection) return
        runCatching {
            service.requestDiscoveryState(connection) { state ->
                if (channel === connection && state != WifiP2pManager.WIFI_P2P_DISCOVERY_STARTED) {
                    runCatching {
                        service.discoverPeers(connection, object : WifiP2pManager.ActionListener {
                            override fun onSuccess() {
                                if (channel === connection) startedScan = true
                            }

                            override fun onFailure(reason: Int) = Unit
                        })
                    }
                }
            }
        }
    }

    override fun close() {
        timeout?.let(main::removeCallbacks)
        timeout = null
        nextRead?.let(main::removeCallbacks)
        nextRead = null
        val connection = channel
        channel = null
        if (connection != null && Build.VERSION.SDK_INT >= 27) {
            if (startedScan) runCatching { manager?.stopPeerDiscovery(connection, null) }
            runCatching { connection.close() }
        }
        startedScan = false
    }

    private companion object {
        val RECEIVER_TYPES = setOf(
            WifiP2pWfdInfo.DEVICE_TYPE_PRIMARY_SINK,
            WifiP2pWfdInfo.DEVICE_TYPE_SECONDARY_SINK,
            WifiP2pWfdInfo.DEVICE_TYPE_SOURCE_OR_PRIMARY_SINK,
        )
    }
}
