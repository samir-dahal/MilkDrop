package com.milkdrop.visualizer.audio

import android.content.Context
import android.media.AudioManager
import android.media.AudioTrack
import android.media.audiofx.Visualizer
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Internal playback audio through Android's Visualizer effect on the output mix.
 *
 * Polls the latest 8-bit snapshot on an audio-priority thread rather than waiting for rate-limited
 * callbacks on the UI looper. Normalize capture so the waveform stays visible at low volume.
 * Apps that block capture (DRM video, some streaming apps) come through as silence.
 */
class InternalAudioSource(context: Context, private val sink: PcmSink) : AudioSource {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private var capture: Capture? = null

    override val isRunning: Boolean
        get() = capture?.running?.get() == true

    /** Throws if the platform refuses (no output-mix access on this device, or it's in use). */
    override fun start() {
        if (capture != null) return
        val captureSize = Visualizer.getCaptureSizeRange()[1]
        val effect = Visualizer(OUTPUT_MIX_SESSION)
        try {
            check(effect.setCaptureSize(captureSize) == Visualizer.SUCCESS)
            check(effect.setScalingMode(Visualizer.SCALING_MODE_NORMALIZED) == Visualizer.SUCCESS)
            check(effect.setEnabled(true) == Visualizer.SUCCESS)
            val session = Capture(effect, captureSize, audioManager, sink)
            session.thread.start()
            capture = session
        } catch (e: RuntimeException) {
            effect.release()
            throw e
        }
    }

    override fun stop() {
        val session = capture ?: return
        capture = null
        session.running.set(false)
        session.thread.interrupt()
        session.thread.join(500)
        // The worker releases its effect, even if a platform call takes longer than the join.
    }

    private class Capture(effect: Visualizer, captureSize: Int, audioManager: AudioManager, sink: PcmSink) {
        val running = AtomicBoolean(true)
        val thread = Thread({
            val waveform = ByteArray(captureSize)
            val samples = ShortArray(captureSize)
            val decoder = LegacyWaveformDecoder()
            var sampleRateHz = 0
            var refreshRateAt = 0L
            var refreshMusicAt = 0L
            var musicActive = false
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
                while (running.get()) {
                    val status = effect.getWaveForm(waveform)
                    if (status != Visualizer.SUCCESS) {
                        Log.w(TAG, "Output mix capture failed: $status")
                        break
                    }
                    val now = SystemClock.elapsedRealtime()
                    if (now >= refreshMusicAt) {
                        musicActive = audioManager.isMusicActive
                        refreshMusicAt = now + MUSIC_REFRESH_MS
                    }
                    decoder.decode(waveform, samples, musicActive)
                    if (now >= refreshRateAt) {
                        // This effect taps the output mix. Some builds report a stale
                        // 44.1 kHz effect rate while the music mixer runs at 48 kHz.
                        val outputRate = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC)
                        sampleRateHz = if (outputRate in 8_000..384_000) outputRate else effect.samplingRate / 1000
                        refreshRateAt = now + RATE_REFRESH_MS
                    }
                    if (sampleRateHz > 0 && running.get()) sink(samples, captureSize, MONO, sampleRateHz, true)
                    // Poll fresh data after a stall; never queue snapshots to replay later.
                    Thread.sleep(POLL_INTERVAL_MS)
                }
            } catch (_: InterruptedException) {
                // Normal stop: wake the sleeping worker immediately.
            } catch (e: RuntimeException) {
                Log.w(TAG, "Output mix capture stopped", e)
            } finally {
                running.set(false)
                effect.release()
            }
        }, "milkdrop-output-mix")
    }

    private companion object {
        const val OUTPUT_MIX_SESSION = 0
        const val MONO = 1
        const val POLL_INTERVAL_MS = 5L
        const val RATE_REFRESH_MS = 250L
        const val MUSIC_REFRESH_MS = 40L
        const val TAG = "InternalAudioSource"
    }
}

/** Keeps the waveform level usable when the device still scales normalized snapshots. */
private class LegacyWaveformDecoder {
    private var gain = 1f

    fun decode(waveform: ByteArray, samples: ShortArray, musicActive: Boolean) {
        if (!musicActive) {
            samples.fill(0)
            return
        }

        var minimum = Int.MAX_VALUE
        var maximum = Int.MIN_VALUE
        for (index in waveform.indices) {
            val value = ((waveform[index].toInt() and 0xFF) - 128) shl 8
            minimum = minOf(minimum, value)
            maximum = maxOf(maximum, value)
            samples[index] = value.toShort()
        }
        if (minimum == maximum) {
            samples.fill(0)
            return
        }

        val peak = maxOf(abs(minimum), maximum)
        val peakGain = (Short.MAX_VALUE.toFloat() / peak).coerceAtMost(16f)
        // Recover gradually when the level drops. Reduce gain immediately to keep peaks intact.
        gain = minOf(peakGain, gain + (peakGain - gain) * 0.05f)
        for (index in samples.indices) {
            samples[index] = (samples[index] * gain).toInt().toShort()
        }
    }
}
