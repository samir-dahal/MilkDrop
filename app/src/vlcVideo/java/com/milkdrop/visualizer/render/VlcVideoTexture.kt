package com.milkdrop.visualizer.render

import android.content.Context
import android.graphics.SurfaceTexture
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import java.io.File
import kotlin.random.Random

internal class VlcVideoTexture(context: Context) {
    private val engine = sharedEngine ?: LibVLC(context, arrayListOf(
        "--no-audio", "--no-spu", "--no-video-title-show", "--no-metadata-network-access",
    )).also { sharedEngine = it }
    private val decoder = MediaPlayer(engine)

    fun prepare(path: File, texture: SurfaceTexture, size: Int, playing: () -> Boolean, retry: () -> Unit) {
        decoder.vlcVout.apply {
            setVideoSurface(texture)
            attachViews()
            setWindowSize(size, size)
        }
        val media = Media(engine, path.absolutePath)
        try {
            media.addOption(":input-repeat=65535")
            media.addOption(":no-audio")
            decoder.media = media
            // The square texture is a UV space. The preset does the final projection.
            // Override VLC's display aspect so it doesn't letterbox the video in that space.
            decoder.setAspectRatio("1:1")
        } finally {
            media.release()
        }
        var initialSeekDone = false
        decoder.setEventListener { event ->
            when (event.type) {
                MediaPlayer.Event.Playing, MediaPlayer.Event.LengthChanged, MediaPlayer.Event.SeekableChanged -> {
                    val length = decoder.length
                    if (!initialSeekDone && length > 0) {
                        if (length <= TWO_MINUTES_MS) initialSeekDone = true
                        else if (decoder.isSeekable) {
                            initialSeekDone = true
                            decoder.setTime(Random.nextLong(length), false)
                        }
                    }
                    if (!playing() && decoder.isPlaying) decoder.pause()
                }
                MediaPlayer.Event.EncounteredError -> retry()
            }
        }
        if (playing()) setPlaying(true)
    }

    fun setPlaying(active: Boolean) {
        if (active) decoder.play()
        else if (decoder.isPlaying) decoder.pause()
    }

    fun close() {
        try {
            decoder.setEventListener(null)
            decoder.vlcVout.detachViews()
            decoder.stop()
        } finally {
            decoder.release()
        }
    }

    companion object {
        const val available = true
        private const val TWO_MINUTES_MS = 120_000L
        private var sharedEngine: LibVLC? = null
    }
}
