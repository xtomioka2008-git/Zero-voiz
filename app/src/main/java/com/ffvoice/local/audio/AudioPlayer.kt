package com.ffvoice.local.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.ffvoice.local.data.VoiceStore
import com.ffvoice.local.inject.InjectorManager
import com.ffvoice.local.model.VoiceClip
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Handles both:
 * 1) Non-root speaker playback via AudioTrack (with optional software gain boost)
 * 2) Forwarding clips to InjectorManager when Root / Shizuku injection is active
 */
object AudioPlayer {

    private const val PREFS = "ffvoice_prefs"
    private const val KEY_GAIN = "gain_percent"

    private val isPlaying = AtomicBoolean(false)
    private val cancelRequested = AtomicBoolean(false)
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var activeClipId: String? = null

    fun getGainPercent(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_GAIN, 100)

    fun setGainPercent(context: Context, percent: Int) {
        val clamped = percent.coerceIn(25, 250)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_GAIN, clamped)
            .apply()
    }

    fun playingClipId(): String? = if (isPlaying.get()) activeClipId else null

    fun stop(context: Context) {
        cancelRequested.set(true)
        runCatching {
            activeTrack?.pause()
            activeTrack?.flush()
            activeTrack?.release()
        }
        activeTrack = null
        activeClipId = null
        isPlaying.set(false)
        InjectorManager.sendStop(context)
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

        // If Root/Shizuku mic injector is running, send command to injector daemon
        if (InjectorManager.isRunning(context)) {
            val gain = getGainPercent(context)
            InjectorManager.sendPlay(context, pcmFile.absolutePath, clip.sampleRate, clip.channels, gain)
            onStateChanged?.invoke(true, "মাইকে প্লে হচ্ছে: ${clip.name}")
            return
        }

        // Otherwise play via speaker (Non-Root mode)
        stop(context)
        cancelRequested.set(false)
        isPlaying.set(true)
        activeClipId = clip.id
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

                activeTrack = track
                track.play()

                val buf = ByteArray(minBuf)
                FileInputStream(pcmFile).use { fis ->
                    while (!cancelRequested.get()) {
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
                // Ignore cancellation / release exceptions
            } finally {
                runCatching {
                    track?.stop()
                    track?.release()
                }
                if (activeTrack === track) activeTrack = null
                activeClipId = null
                isPlaying.set(false)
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
