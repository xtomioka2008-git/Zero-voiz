package com.ffvoice.local.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.ffvoice.local.data.VoiceStore
import com.ffvoice.local.inject.InjectorManager
import com.ffvoice.local.model.VoiceClip
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Handles both speaker playback and Root/Shizuku mic injection,
 * plus live elapsed/total progress ticks for dynamic bottom player bars.
 */
object AudioPlayer {

    data class PlaybackState(
        val clip: VoiceClip?,
        val isPlaying: Boolean,
        val isInjected: Boolean,
        val elapsedMs: Long,
        val totalMs: Long
    )

    fun interface PlaybackListener {
        fun onPlaybackState(state: PlaybackState)
    }

    private const val PREFS = "ffvoice_prefs"
    private const val KEY_GAIN = "gain_percent"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<PlaybackListener>()

    private val isPlaying = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var activeClip: VoiceClip? = null
    @Volatile private var activeInjected: Boolean = false
    @Volatile private var startedAtElapsed: Long = 0L
    @Volatile private var playSessionId: Int = 0

    private val tickerRunnable = object : Runnable {
        override fun run() {
            val clip = activeClip
            if (!isPlaying.get() || clip == null) return
            val elapsed = (SystemClock.elapsedRealtime() - startedAtElapsed).coerceAtLeast(0L)
            val total = clip.durationMs.coerceAtLeast(1L)
            if (activeInjected && elapsed >= total) {
                finishPlayback()
                return
            }
            dispatchState(
                PlaybackState(
                    clip = clip,
                    isPlaying = true,
                    isInjected = activeInjected,
                    elapsedMs = elapsed.coerceAtMost(total),
                    totalMs = total
                )
            )
            mainHandler.postDelayed(this, 100L)
        }
    }

    fun addListener(listener: PlaybackListener) {
        listeners.add(listener)
        listener.onPlaybackState(currentState())
    }

    fun removeListener(listener: PlaybackListener) {
        listeners.remove(listener)
    }

    fun currentState(): PlaybackState {
        val clip = activeClip
        val playing = isPlaying.get() && clip != null
        val elapsed = if (playing) {
            (SystemClock.elapsedRealtime() - startedAtElapsed).coerceIn(0L, clip!!.durationMs.coerceAtLeast(1L))
        } else 0L
        return PlaybackState(
            clip = if (playing) clip else null,
            isPlaying = playing,
            isInjected = activeInjected,
            elapsedMs = elapsed,
            totalMs = clip?.durationMs ?: 0L
        )
    }

    private fun dispatchState(state: PlaybackState) {
        mainHandler.post {
            listeners.forEach { it.onPlaybackState(state) }
        }
    }

    private fun startTicker() {
        mainHandler.removeCallbacks(tickerRunnable)
        mainHandler.post(tickerRunnable)
    }

    private fun stopTicker() {
        mainHandler.removeCallbacks(tickerRunnable)
    }

    private fun finishPlayback(session: Int = playSessionId) {
        if (session != playSessionId) return
        stopTicker()
        activeClip = null
        activeInjected = false
        isPlaying.set(false)
        dispatchState(PlaybackState(null, isPlaying = false, isInjected = false, elapsedMs = 0L, totalMs = 0L))
    }

    fun getGainPercent(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_GAIN, 100)

    fun setGainPercent(context: Context, percent: Int) {
        val clamped = percent.coerceIn(25, 250)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_GAIN, clamped)
            .apply()
    }

    fun playingClipId(): String? = if (isPlaying.get()) activeClip?.id else null

    fun stop(context: Context) {
        playSessionId++
        cancelRequested.set(true)
        stopTicker()
        runCatching {
            activeTrack?.pause()
            activeTrack?.flush()
            activeTrack?.release()
        }
        activeTrack = null
        activeClip = null
        activeInjected = false
        isPlaying.set(false)
        InjectorManager.sendStop(context)
        dispatchState(PlaybackState(null, isPlaying = false, isInjected = false, elapsedMs = 0L, totalMs = 0L))
    }

    fun play(
        context: Context,
        store: VoiceStore,
        clip: VoiceClip,
        onStateChanged: ((Boolean, String?) -> Unit)? = null
    ) {
        val pcmFile = store.pcmFileFor(clip)
        if (!pcmFile.exists()) {
            onStateChanged?.invoke(false, "ফাইল পাওয়া যায়নি")
            return
        }

        // Stop any previous playback first without flashing duplicate injector stops if needed
        cancelRequested.set(true)
        runCatching {
            activeTrack?.pause()
            activeTrack?.flush()
            activeTrack?.release()
        }
        activeTrack = null
        val mySession = ++playSessionId

        // If Root/Shizuku mic injector is running, send command to injector daemon
        if (InjectorManager.isRunning(context)) {
            val gain = getGainPercent(context)
            InjectorManager.sendPlay(context, pcmFile.absolutePath, clip.sampleRate, clip.channels, gain)
            activeClip = clip
            activeInjected = true
            startedAtElapsed = SystemClock.elapsedRealtime()
            isPlaying.set(true)
            startTicker()
            onStateChanged?.invoke(true, "মাইকে প্লে হচ্ছে: ${clip.name}")
            return
        }

        // Non-root speaker playback
        cancelRequested.set(false)
        activeClip = clip
        activeInjected = false
        startedAtElapsed = SystemClock.elapsedRealtime()
        isPlaying.set(true)
        startTicker()
        onStateChanged?.invoke(true, "স্পিকারে প্লে হচ্ছে: ${clip.name}")

        val gainFactor = getGainPercent(context) / 100f

        thread(name = "FFVoicePlayer") {
            var track: AudioTrack? = null
            try {
                val channelMask = if (clip.channels == 2) {
                    AudioFormat.CHANNEL_OUT_STEREO
                } else {
                    AudioFormat.CHANNEL_OUT_MONO
                }
                val minBuf = AudioTrack.getMinBufferSize(
                    clip.sampleRate,
                    channelMask,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)

                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(clip.sampleRate)
                            .setChannelMask(channelMask)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                if (mySession != playSessionId) {
                    track.release()
                    return@thread
                }
                activeTrack = track
                track.play()

                val buf = ByteArray(minBuf)
                FileInputStream(pcmFile).use { fis ->
                    while (!cancelRequested.get() && mySession == playSessionId) {
                        val read = fis.read(buf)
                        if (read <= 0) break
                        val outBytes = if (gainFactor != 1.0f) {
                            applyGain(buf, read, gainFactor)
                        } else {
                            buf
                        }
                        track.write(outBytes, 0, read)
                    }
                }
            } catch (_: Throwable) {
                // Ignore cancellation / release errors
            } finally {
                runCatching {
                    track?.stop()
                    track?.release()
                }
                if (activeTrack === track) activeTrack = null
                finishPlayback(mySession)
                onStateChanged?.invoke(false, null)
            }
        }
    }

    fun applyGain(src: ByteArray, length: Int, gain: Float): ByteArray {
        val sampleCount = length / 2
        if (sampleCount <= 0) return src
        val out = ByteArray(length)
        val inBuf = ByteBuffer.wrap(src, 0, length).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val outBuf = ByteBuffer.wrap(out, 0, length).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        for (i in 0 until sampleCount) {
            val scaled = (inBuf.get(i) * gain).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            outBuf.put(scaled.toShort())
        }
        return out
    }
}
