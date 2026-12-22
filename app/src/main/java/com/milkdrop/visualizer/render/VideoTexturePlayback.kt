package com.milkdrop.visualizer.render

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaPlayer as AndroidPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer as VlcPlayer
import java.io.File
import kotlin.random.Random

internal enum class VideoTextureDecoder {
    AUTOMATIC, EXOPLAYER, VLC, ANDROID;

    fun order(): List<VideoTextureDecoder> {
        val defaults = listOf(EXOPLAYER, VLC, ANDROID)
        return if (this == AUTOMATIC) defaults else listOf(this) + defaults.filterNot { it == this }
    }
}

/** Owns decoder attempts on the main thread while GL keeps sampling the same texture. */
@OptIn(UnstableApi::class)
internal class VideoTexturePlayback(
    private val context: Context,
    private val file: File,
    private val texture: SurfaceTexture,
    private val size: Int,
    private val inUse: () -> Boolean,
) {
    private val surface = Surface(texture)
    private var release: (() -> Unit)? = null
    private var setPlaying: ((Boolean) -> Unit)? = null
    private var preference = VideoTextureDecoder.AUTOMATIC
    private var attempt = 0
    private var generation = 0
    private var ticksWithoutFrame = 0
    private var hasFrame = false
    private var playing = true

    private val monitor = object : Runnable {
        override fun run() {
            if (release == null) return
            val wanted = inUse()
            if (playing != wanted) {
                playing = wanted
                try { setPlaying?.invoke(wanted) }
                catch (e: RuntimeException) {
                    Log.w(TAG, "Cannot change video texture playback state", e)
                    nextAttempt()
                    return
                }
            }
            if (wanted && !hasFrame && ++ticksWithoutFrame >= 12) nextAttempt()
            else main.postDelayed(this, 750)
        }
    }

    fun restart(decoder: VideoTextureDecoder) {
        preference = decoder
        attempt = 0
        nextAttempt()
    }

    fun onFrame() { hasFrame = true }

    private fun nextAttempt() {
        main.removeCallbacks(monitor)
        val token = ++generation
        releaseDecoder()
        val order = preference.order()
        val path: File
        val decoder: VideoTextureDecoder
        when {
            attempt < order.size -> {
                path = file
                decoder = order[attempt]
            }
            attempt == order.size -> {
                path = file.siblings { it.extension.lowercase() in videoExtensions }.randomOrNull() ?: return
                decoder = if (preference == VideoTextureDecoder.AUTOMATIC) VideoTextureDecoder.VLC else order.first()
            }
            else -> return
        }
        attempt++
        playing = inUse()
        hasFrame = false
        ticksWithoutFrame = 0
        fun retry() {
            main.post {
                if (token == generation) nextAttempt()
            }
        }
        try {
            when (decoder) {
                VideoTextureDecoder.EXOPLAYER -> openExo(path, ::retry)
                VideoTextureDecoder.VLC -> openVlc(path, ::retry)
                VideoTextureDecoder.ANDROID -> openAndroid(path, ::retry)
                VideoTextureDecoder.AUTOMATIC -> error("Automatic is not a decoder")
            }
            main.postDelayed(monitor, 750)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Cannot open ${path.name} with ${decoder.name}", e)
            retry()
        } catch (e: LinkageError) {
            Log.w(TAG, "Decoder unavailable: ${decoder.name}", e)
            retry()
        }
    }

    private fun openExo(path: File, retry: () -> Unit) {
        val renderers = DefaultRenderersFactory(context).setEnableDecoderFallback(true)
        val decoder = ExoPlayer.Builder(context, renderers).build()
        release = decoder::release
        setPlaying = { decoder.playWhenReady = it }
        decoder.setVideoSurface(surface)
        decoder.repeatMode = Player.REPEAT_MODE_ONE
        decoder.volume = 0f
        decoder.trackSelectionParameters = decoder.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        var initialSeekDone = false
        decoder.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (!initialSeekDone && player.duration > 0) {
                    if (player.duration <= TWO_MINUTES_MS) initialSeekDone = true
                    else if (player.isCurrentMediaItemSeekable) {
                        initialSeekDone = true
                        player.seekTo(Random.nextLong(player.duration))
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) = retry()
        })
        decoder.setMediaItem(MediaItem.fromUri(Uri.fromFile(path)))
        decoder.playWhenReady = playing
        decoder.prepare()
    }

    private fun openVlc(path: File, retry: () -> Unit) {
        val engine = vlc ?: LibVLC(context, arrayListOf(
            "--no-audio", "--no-spu", "--no-video-title-show", "--no-metadata-network-access",
        )).also { vlc = it }
        val decoder = VlcPlayer(engine)
        release = {
            decoder.setEventListener(null)
            try {
                decoder.vlcVout.detachViews()
                decoder.stop()
            } finally {
                decoder.release()
            }
        }
        setPlaying = { active ->
            if (active) decoder.play()
            else if (decoder.isPlaying) decoder.pause()
        }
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
        } finally {
            media.release()
        }
        var initialSeekDone = false
        decoder.setEventListener { event ->
            when (event.type) {
                VlcPlayer.Event.Playing, VlcPlayer.Event.LengthChanged, VlcPlayer.Event.SeekableChanged -> {
                    val length = decoder.length
                    if (!initialSeekDone && length > 0) {
                        if (length <= TWO_MINUTES_MS) initialSeekDone = true
                        else if (decoder.isSeekable) {
                            initialSeekDone = true
                            decoder.setTime(Random.nextLong(length), false)
                        }
                    }
                    if (!playing && decoder.isPlaying) decoder.pause()
                }
                VlcPlayer.Event.EncounteredError -> retry()
            }
        }
        if (playing) decoder.play()
    }

    private fun openAndroid(path: File, retry: () -> Unit) {
        val decoder = AndroidPlayer()
        release = decoder::release
        var ready = false
        setPlaying = { active ->
            if (ready) {
                if (active) decoder.start() else decoder.pause()
            }
        }
        decoder.setDataSource(path.absolutePath)
        decoder.setSurface(surface)
        decoder.isLooping = true
        decoder.setVolume(0f, 0f)
        decoder.setOnPreparedListener {
            ready = true
            val length = decoder.duration.toLong()
            if (length > TWO_MINUTES_MS) decoder.seekTo(Random.nextLong(length).toInt())
            if (playing) decoder.start()
        }
        decoder.setOnErrorListener { _, _, _ ->
            ready = false
            retry()
            true
        }
        decoder.prepareAsync()
    }

    private fun releaseDecoder() {
        val cleanup = release
        release = null
        setPlaying = null
        try {
            cleanup?.invoke()
        } catch (e: RuntimeException) {
            Log.w(TAG, "Cannot release video texture decoder", e)
        }
    }

    fun close() {
        ++generation
        main.removeCallbacks(monitor)
        try { releaseDecoder() }
        finally { surface.release() }
    }

    companion object {
        private const val TAG = "VideoTexturePlayback"
        private const val TWO_MINUTES_MS = 120_000L
        private val main = Handler(Looper.getMainLooper())
        private var vlc: LibVLC? = null
        private val videoExtensions = (
            "webm mkv flv vob ogv mng avi mts m2ts ts mov qt wmv yuv rm rmvb viv asf amv mp4 " +
                "m4p mp2 mpe mpv mpg mpeg m2v m4v svi 3gp 3g2 mxf roq nsv f4v f4p f4a f4b"
            ).split(' ').toSet()
    }
}

internal fun File.siblings(matches: (File) -> Boolean): List<File> =
    parentFile?.listFiles { candidate ->
        candidate != this && candidate.isFile && candidate.length() > 0 && matches(candidate)
    }?.toList().orEmpty()
