package com.ffvoice.local.inject

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Looper
import android.os.Process
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.min

/**
 * Experimental virtual microphone injector executed via:
 *   app_process /system/bin com.ffvoice.local.inject.Injector <ipcDir> <token>
 *
 * Uses Android AudioPolicy loopback mix reflection (requires root or shell/Shizuku uid).
 * Behavior varies by Android version and vendor audio HAL.
 */
object Injector {

    private lateinit var ipcDir: File
    private var outRate = 48000
    private var outCh = 1
    @Volatile private var stopRequested = false

    @JvmStatic
    fun main(args: Array<String>) {
        if (args.size < 2) return
        ipcDir = File(args[0]).apply { mkdirs() }
        val token = args[1]

        log("start uid=${Process.myUid()} api=${Build.VERSION.SDK_INT} token=$token")

        try {
            Looper.prepareMainLooper()
            val atClass = Class.forName("android.app.ActivityThread")
            val sysMain = atClass.getMethod("systemMain").invoke(null)
            val context = atClass.getMethod("getSystemContext").invoke(sysMain) as Context
            log("context ok")

            fakeShellIdentity(context)

            val (track, failSummary) = setupAudioPolicyTrack(context)
            if (track == null) {
                writeStatus("ERROR: কোনো অডিও ফরম্যাটেই AudioPolicy চালু হয়নি\n$failSummary")
                return
            }

            track.play()
            writeStatus("READY|$outRate|$outCh|$token")
            log("ready rate=$outRate ch=$outCh")

            thread(name = "FFVoiceInjectorLoop") {
                commandLoop(track, token)
            }
            Looper.loop()
        } catch (t: Throwable) {
            val msg = unwrap(t)
            log("ERROR: $msg")
            writeStatus("ERROR: $msg")
        }
    }

    private fun fakeShellIdentity(context: Context) {
        val pkg = "com.android.shell"
        val uid = Process.myUid()
        runCatching {
            val f = context.javaClass.getDeclaredField("mOpPackageName")
            f.isAccessible = true
            f.set(context, pkg)
            log("opPackage=$pkg ok")
        }.onFailure { log("opPackage skip: ${unwrap(it)}") }

        if (Build.VERSION.SDK_INT >= 31) {
            runCatching {
                val builderCls = Class.forName("android.content.AttributionSource\$Builder")
                val builder = builderCls.getConstructor(Int::class.javaPrimitiveType).newInstance(uid)
                builderCls.getMethod("setPackageName", String::class.java).invoke(builder, pkg)
                val attrSrc = builderCls.getMethod("build").invoke(builder)
                val f = context.javaClass.getDeclaredField("mAttributionSource")
                f.isAccessible = true
                f.set(context, attrSrc)
                log("attribution=$pkg ok")
            }.onFailure { log("attribution skip: ${unwrap(it)}") }
        }
    }

    private fun setupAudioPolicyTrack(context: Context): Pair<AudioTrack?, String> {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val ruleCls = Class.forName("android.media.audiopolicy.AudioMixingRule")
        val ruleBuilderCls = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
        val mixCls = Class.forName("android.media.audiopolicy.AudioMix")
        val mixBuilderCls = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
        val policyCls = Class.forName("android.media.audiopolicy.AudioPolicy")
        val policyBuilderCls = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")

        val ruleBuilder = ruleBuilderCls.getConstructor().newInstance()
        runCatching {
            // MIX_ROLE_INJECTOR = 1 (inject audio into capture streams)
            ruleBuilderCls.getMethod("setTargetMixRole", Int::class.javaPrimitiveType)
                .invoke(ruleBuilder, 1)
        }.onFailure { log("setTargetMixRole skip: ${unwrap(it)}") }

        val capturePresetRule = ruleCls.getField("RULE_MATCH_ATTRIBUTE_CAPTURE_PRESET").getInt(null)
        val addMixRule = runCatching {
            ruleBuilderCls.getMethod("addMixRule", Int::class.javaPrimitiveType, Any::class.java)
        }.getOrNull()
        val addRuleFallback = runCatching {
            ruleBuilderCls.getMethod("addRule", AudioAttributes::class.java, Int::class.javaPrimitiveType)
        }.getOrNull()
        val setCapturePreset = AudioAttributes.Builder::class.java
            .getMethod("setCapturePreset", Int::class.javaPrimitiveType)

        // Cover all common game/VoIP capture presets (MIC, VOICE_COMMUNICATION, etc.)
        val presets = intArrayOf(
            android.media.MediaRecorder.AudioSource.MIC,                 // 1
            android.media.MediaRecorder.AudioSource.CAMCORDER,           // 5
            android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION,   // 6
            android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION, // 7
            android.media.MediaRecorder.AudioSource.UNPROCESSED          // 9
        )
        for (preset in presets) {
            runCatching {
                val attrBuilder = AudioAttributes.Builder()
                setCapturePreset.invoke(attrBuilder, preset)
                val attr = attrBuilder.build()
                if (addMixRule != null) {
                    addMixRule.invoke(ruleBuilder, capturePresetRule, attr)
                } else {
                    addRuleFallback?.invoke(ruleBuilder, attr, capturePresetRule)
                }
            }.onFailure { log("preset $preset skip: ${unwrap(it)}") }
        }
        val rule = ruleBuilderCls.getMethod("build").invoke(ruleBuilder)
        log("rule ok (presets=${presets.size})")

        val loopbackFlag = mixCls.getField("ROUTE_FLAG_LOOP_BACK").getInt(null) // 2
        val renderFlag = mixCls.getField("ROUTE_FLAG_RENDER").getInt(null)     // 1
        val flagOptions = intArrayOf(loopbackFlag, loopbackFlag or renderFlag)
        log("device=${Build.MODEL} api=${Build.VERSION.SDK_INT}")

        val formats = listOf(
            48000 to AudioFormat.CHANNEL_OUT_MONO,
            48000 to AudioFormat.CHANNEL_OUT_STEREO,
            44100 to AudioFormat.CHANNEL_OUT_MONO,
            16000 to AudioFormat.CHANNEL_OUT_MONO
        )

        val registerMethod = AudioManager::class.java.getMethod("registerAudioPolicy", policyCls)
        val unregisterMethod = runCatching {
            AudioManager::class.java.getMethod("unregisterAudioPolicy", policyCls)
        }.getOrNull()
        val createTrackMethod = policyCls.getMethod("createAudioTrackSource", mixCls)
        val errors = mutableListOf<String>()

        for (routeFlag in flagOptions) {
            val flagName = if (routeFlag == loopbackFlag) "LB" else "LB+R"
            for ((rate, chMask) in formats) {
                val chLabel = if (chMask == AudioFormat.CHANNEL_OUT_STEREO) 2 else 1
                val tag = "$rate/${chLabel}ch/$flagName"
                var policy: Any? = null
                try {
                    val fmt = AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(chMask)
                        .build()

                    val mixBuilder = mixBuilderCls.getConstructor(ruleCls).newInstance(rule)
                    mixBuilderCls.getMethod("setFormat", AudioFormat::class.java).invoke(mixBuilder, fmt)
                    mixBuilderCls.getMethod("setRouteFlags", Int::class.javaPrimitiveType).invoke(mixBuilder, routeFlag)
                    val mix = mixBuilderCls.getMethod("build").invoke(mixBuilder)

                    val policyBuilder = policyBuilderCls.getConstructor(Context::class.java).newInstance(context)
                    policyBuilderCls.getMethod("setLooper", Looper::class.java).invoke(policyBuilder, Looper.getMainLooper())
                    policyBuilderCls.getMethod("addMix", mixCls).invoke(policyBuilder, mix)
                    policy = policyBuilderCls.getMethod("build").invoke(policyBuilder)

                    val res = registerMethod.invoke(audioManager, policy) as Int
                    log("registerAudioPolicy [$tag] = $res")
                    if (res != 0) {
                        errors.add("$tag: reg=$res")
                        continue
                    }

                    val track = createTrackMethod.invoke(policy, mix) as? AudioTrack
                    if (track != null && track.state == AudioTrack.STATE_INITIALIZED) {
                        outRate = rate
                        outCh = chLabel
                        log("track ok [$tag]")
                        return track to ""
                    } else {
                        val st = track?.state
                        log("track uninit [$tag] state=$st")
                        errors.add("$tag: state=$st")
                        runCatching { track?.release() }
                        runCatching { unregisterMethod?.invoke(audioManager, policy) }
                    }
                } catch (t: Throwable) {
                    val err = unwrap(t)
                    log("fail [$tag]: $err")
                    errors.add("$tag: $err")
                    if (policy != null) runCatching { unregisterMethod?.invoke(audioManager, policy) }
                }
            }
        }
        return null to errors.take(4).joinToString("\n")
    }

    private fun commandLoop(track: AudioTrack, token: String) {
        val cmdFile = File(ipcDir, "cmd.txt")
        val stopFile = File(ipcDir, "stop.flag")

        while (true) {
            try {
                if (stopFile.exists()) {
                    stopRequested = true
                    stopFile.delete()
                }
                if (cmdFile.exists()) {
                    val line = cmdFile.readText(Charsets.UTF_8).trim()
                    cmdFile.delete()
                    when {
                        line == "EXIT" || line == "EXIT|$token" -> {
                            log("exit command received")
                            writeStatus("STOPPED")
                            runCatching {
                                track.stop()
                                track.release()
                            }
                            kotlin.system.exitProcess(0)
                        }
                        line == "STOP" -> {
                            stopRequested = true
                        }
                        line.startsWith("PLAY|") -> {
                            val parts = line.split("|")
                            if (parts.size >= 5) {
                                val path = parts[1]
                                val rate = parts[2].toIntOrNull() ?: outRate
                                val ch = parts[3].toIntOrNull() ?: 1
                                val gain = (parts[4].toIntOrNull() ?: 100) / 100f
                                stopRequested = false
                                playFile(track, File(path), rate, ch, gain)
                            }
                        }
                    }
                }
                Thread.sleep(40L)
            } catch (t: Throwable) {
                log("loop err: ${unwrap(t)}")
                Thread.sleep(100L)
            }
        }
    }

    private fun playFile(track: AudioTrack, file: File, srcRate: Int, srcCh: Int, gain: Float) {
        if (!file.exists()) {
            log("missing file: ${file.absolutePath}")
            return
        }
        val raw = FileInputStream(file).use { it.readBytes() }
        val converted = convertPcm(raw, srcRate, srcCh, outRate, outCh, gain)
        val chunkSize = 4096
        var offset = 0
        while (offset < converted.size && !stopRequested) {
            val stopFile = File(ipcDir, "stop.flag")
            if (stopFile.exists()) {
                stopRequested = true
                stopFile.delete()
                break
            }
            val n = min(chunkSize, converted.size - offset)
            track.write(converted, offset, n)
            offset += n
        }
    }

    private fun convertPcm(
        src: ByteArray,
        srcRate: Int,
        srcCh: Int,
        dstRate: Int,
        dstCh: Int,
        gain: Float
    ): ByteArray {
        val srcFrames = src.size / (srcCh * 2)
        if (srcFrames <= 0) return ByteArray(0)
        val inShorts = ByteBuffer.wrap(src).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val dstFrames = ((srcFrames.toLong() * dstRate) / srcRate.coerceAtLeast(1)).toInt().coerceAtLeast(1)
        val out = ByteArray(dstFrames * dstCh * 2)
        val outShorts = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()

        for (i in 0 until dstFrames) {
            val srcPos = (i.toLong() * srcRate) / dstRate
            val idx = srcPos.toInt().coerceIn(0, srcFrames - 1)
            val sampleVal = if (srcCh == 1) {
                inShorts.get(idx).toInt()
            } else {
                val l = inShorts.get(idx * srcCh).toInt()
                val r = inShorts.get(idx * srcCh + 1).toInt()
                (l + r) / 2
            }
            val scaled = (sampleVal * gain).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            for (c in 0 until dstCh) {
                outShorts.put(i * dstCh + c, scaled)
            }
        }
        return out
    }

    private fun writeStatus(msg: String) {
        runCatching {
            val f = File(ipcDir, "status.txt")
            f.writeText(msg, Charsets.UTF_8)
            f.setReadable(true, false)
        }
    }

    private fun log(msg: String) {
        runCatching {
            val f = File(ipcDir, "log.txt")
            f.appendText("$msg\n", Charsets.UTF_8)
            f.setReadable(true, false)
        }
    }

    private fun unwrap(t: Throwable): String {
        val cause = t.cause ?: t
        return "${cause.javaClass.simpleName}: ${cause.message ?: ""}"
    }
}
