package com.milkdrop.visualizer.audio

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationManagerCompat

internal data class NowPlaying(
    val source: String,
    val mediaId: String?,
    val title: String?,
    val artist: String?,
    val artwork: Bitmap?,
) {
    fun matches(other: NowPlaying): Boolean =
        source == other.source && mediaId == other.mediaId && title == other.title && artist == other.artist &&
            (artwork === other.artwork || (artwork != null && other.artwork != null &&
                runCatching { artwork?.sameAs(other.artwork) == true }.getOrDefault(false)))
}

/** Reads only media sessions, and subscribes only while the visualizer is foregrounded. */
internal class NowPlayingMonitor(context: Context, private val onTrack: (NowPlaying?) -> Unit) {
    private val app = context.applicationContext
    private val component = ComponentName(app.packageName, "com.milkdrop.visualizer.audio.MediaAccessService")
    private val manager = app.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
    private val handler = Handler(Looper.getMainLooper())
    private var sessions = emptyList<MediaController>()
    private var listening = false
    private var includeArtwork = false

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
        override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
        override fun onSessionDestroyed() = refresh()
    }

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { setSessions(it.orEmpty()) }

    fun hasAccess() = app.packageName in NotificationManagerCompat.getEnabledListenerPackages(app)

    fun start(showArtwork: Boolean) {
        includeArtwork = showArtwork
        if (!hasAccess()) {
            stop()
            onTrack(null)
            return
        }
        try {
            if (!listening) {
                manager.addOnActiveSessionsChangedListener(sessionsChanged, component, handler)
                listening = true
            }
            refresh()
        } catch (_: SecurityException) {
            stop()
            onTrack(null)
        }
    }

    fun stop() {
        if (listening) manager.removeOnActiveSessionsChangedListener(sessionsChanged)
        listening = false
        sessions.forEach { it.unregisterCallback(controllerCallback) }
        sessions = emptyList()
    }

    private fun refresh() {
        if (!listening) return
        try {
            setSessions(manager.getActiveSessions(component))
        } catch (_: SecurityException) {
            stop()
            onTrack(null)
        }
    }

    private fun setSessions(active: List<MediaController>) {
        if (!listening) return
        if (sessions.map { it.sessionToken } != active.map { it.sessionToken }) {
            sessions.forEach { it.unregisterCallback(controllerCallback) }
            sessions = active
            sessions.forEach { it.registerCallback(controllerCallback, handler) }
        }
        publish()
    }

    private fun publish() {
        if (!listening) return
        // Android orders active sessions by priority. Prefer one playing over a paused media app.
        val active = sessions.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING ||
                it.playbackState?.state == PlaybackState.STATE_BUFFERING
        } ?: sessions.firstOrNull()
        val metadata = active?.metadata
        if (active == null || metadata == null) {
            onTrack(null)
            return
        }
        val title = metadata.firstText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, MediaMetadata.METADATA_KEY_TITLE)
        val artist = metadata.firstText(MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST,
            MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
        if (title == null && artist == null) {
            onTrack(null)
            return
        }
        val artwork = if (includeArtwork) {
            metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        } else null
        onTrack(NowPlaying(active.packageName, metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID), title, artist, artwork))
    }

    private fun MediaMetadata.firstText(vararg keys: String): String? =
        keys.firstNotNullOfOrNull { key -> getText(key)?.toString()?.trim()?.takeIf(String::isNotEmpty) }
}
