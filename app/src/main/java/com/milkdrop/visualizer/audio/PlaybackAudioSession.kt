package com.milkdrop.visualizer.audio

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.media.projection.MediaProjection
import android.os.IBinder
import androidx.core.content.ContextCompat

/** Owns the system-granted capture session while either visualizer host can use it. */
internal object PlaybackAudioAccess {
    private var session: PlaybackAudioSession? = null
    var projection: MediaProjection? = null
        private set
    val connecting get() = session != null && projection == null
    private val listeners = mutableSetOf<() -> Unit>()
    private val endedListeners = mutableSetOf<() -> Unit>()
    private val hosts = mutableSetOf<Any>()

    fun setHostActive(host: Any, active: Boolean) {
        if (active) hosts.add(host) else hosts.remove(host)
        if (hosts.isEmpty()) close()
    }

    fun addListener(listener: () -> Unit) { listeners.add(listener) }
    fun removeListener(listener: () -> Unit) { listeners.remove(listener) }
    fun addEndedListener(listener: () -> Unit) { endedListeners.add(listener) }
    fun removeEndedListener(listener: () -> Unit) { endedListeners.remove(listener) }

    fun open(context: Context, code: Int, data: Intent) {
        if (hosts.isEmpty()) return
        close()
        val next = PlaybackAudioSession(context.applicationContext)
        session = next
        next.open(code, data, ready = {
            if (session === next) {
                projection = it
                notifyChanged()
            }
        }, ended = {
            if (session === next) {
                session = null
                projection = null
                endedListeners.toList().forEach { it() }
                notifyChanged()
            }
        })
    }

    fun close() {
        val current = session ?: return
        session = null
        projection = null
        notifyChanged()
        current.close()
    }

    private fun notifyChanged() = listeners.toList().forEach { it() }
}

private class PlaybackAudioSession(private val context: Context) {
    private var connection: ServiceConnection? = null
    private var binder: PlaybackProjectionService.SessionBinder? = null
    var active = false
        private set

    fun open(code: Int, data: Intent, ready: (MediaProjection) -> Unit, ended: () -> Unit) {
        val service = Intent(context, PlaybackProjectionService::class.java)
        val link = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, value: IBinder) {
                if (connection !== this) return
                val session = value as PlaybackProjectionService.SessionBinder
                binder = session
                try {
                    val projection = session.open(code, data) {
                        active = false
                        ended()
                        close()
                    }
                    active = true
                    ready(projection)
                } catch (_: RuntimeException) { close(); ended() }
            }
            override fun onServiceDisconnected(name: ComponentName) { active = false; ended(); close() }
            override fun onNullBinding(name: ComponentName) { close(); ended() }
            override fun onBindingDied(name: ComponentName) { close(); ended() }
        }
        connection = link
        try {
            ContextCompat.startForegroundService(context, service)
            check(context.bindService(service, link, Context.BIND_AUTO_CREATE)) { "Unable to bind capture service" }
        } catch (_: RuntimeException) { close(); ended() }
    }

    fun close() {
        binder?.stopCapture()
        binder = null
        val link = connection
        connection = null
        active = false
        if (link != null) {
            try { context.unbindService(link) } catch (_: IllegalArgumentException) { }
        }
        if (link != null) context.stopService(Intent(context, PlaybackProjectionService::class.java))
    }
}
