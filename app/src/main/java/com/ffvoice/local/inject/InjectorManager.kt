package com.ffvoice.local.inject

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.ffvoice.local.BuildConfig
import com.ffvoice.local.IShellService
import rikka.shizuku.Shizuku
import java.io.File
import java.util.UUID

/**
 * Coordinates Root (`su`) and Shizuku UserService execution for the experimental
 * virtual microphone Injector process.
 */
object InjectorManager {

    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val SHIZUKU_REQ_CODE = 1042

    enum class Backend { NONE, ROOT, SHIZUKU }

    @Volatile private var shellService: IShellService? = null
    @Volatile private var activeBackend: Backend = Backend.NONE
    @Volatile private var bound = false

    private val userServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(BuildConfig.APPLICATION_ID, ShellUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("shizuku_shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            shellService = IShellService.Stub.asInterface(service)
            bound = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            shellService = null
            bound = false
        }
    }

    fun ipcDir(context: Context): File {
        val base = context.getExternalFilesDir("inject") ?: File(context.filesDir, "inject")
        return base.apply { mkdirs() }
    }

    fun hasRoot(): Boolean {
        return runCatching {
            val proc = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText()
            proc.waitFor() == 0 && out.contains("uid=0")
        }.getOrDefault(false)
    }

    fun isShizukuInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    }.getOrDefault(false)

    fun isShizukuRunning(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun hasShizukuPermission(): Boolean = runCatching {
        isShizukuRunning() &&
            !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun requestShizukuPermission() {
        if (isShizukuRunning() && !Shizuku.isPreV11()) {
            Shizuku.requestPermission(SHIZUKU_REQ_CODE)
        }
    }

    fun bindShizukuService() {
        if (!hasShizukuPermission() || bound) return
        runCatching { Shizuku.bindUserService(userServiceArgs, serviceConnection) }
    }

    fun unbindShizukuService() {
        if (!bound) return
        runCatching { Shizuku.unbindUserService(userServiceArgs, serviceConnection, true) }
        shellService = null
        bound = false
    }

    fun execPrivileged(command: String): Pair<Backend, String> {
        if (hasRoot()) {
            val out = runCatching {
                val p = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
                val text = p.inputStream.bufferedReader().readText().trim()
                p.waitFor()
                text
            }.getOrElse { "ERR: ${it.message}" }
            return Backend.ROOT to out
        }

        val svc = shellService
        if (svc != null) {
            val out = runCatching { svc.exec(command) }.getOrElse { "ERR: ${it.message}" }
            return Backend.SHIZUKU to out
        }

        return Backend.NONE to "Root বা Shizuku প্রস্তুত নয়"
    }

    fun isRunning(context: Context): Boolean {
        val status = File(ipcDir(context), "status.txt")
        return status.exists() && status.readText(Charsets.UTF_8).startsWith("READY|")
    }

    fun startInjector(context: Context): String {
        val dir = ipcDir(context)
        File(dir, "status.txt").delete()
        File(dir, "log.txt").delete()
        File(dir, "cmd.txt").delete()
        File(dir, "stop.flag").delete()

        val backend = when {
            hasRoot() -> Backend.ROOT
            hasShizukuPermission() -> {
                bindShizukuService()
                var waited = 0
                while (shellService == null && waited < 25) {
                    Thread.sleep(100)
                    waited++
                }
                if (shellService == null) {
                    return "Shizuku সার্ভিস যুক্ত হতে পারেনি — Shizuku রিস্টার্ট করে আবার চেষ্টা করুন ❌"
                }
                Backend.SHIZUKU
            }
            !isShizukuInstalled(context) ->
                return "Root নেই। রুট ছাড়া চালাতে Shizuku অ্যাপ ইনস্টল করুন ❌"
            !isShizukuRunning() ->
                return "Shizuku ইনস্টল আছে কিন্তু চালু নেই ❌ — Shizuku খুলে Start করুন"
            else ->
                return "Shizuku পারমিশন দেওয়া হয়নি ❌ — Allow করে আবার চেষ্টা করুন"
        }

        activeBackend = backend
        val token = UUID.randomUUID().toString().take(8)
        val apkPath = context.applicationInfo.sourceDir
        val cmd = buildString {
            append("pkill -f com.ffvoice.local.inject.Injector >/dev/null 2>&1 || true; ")
            append("CLASSPATH='$apkPath' nohup app_process /system/bin ")
            append("com.ffvoice.local.inject.Injector '${dir.absolutePath}' '$token' ")
            append(">/dev/null 2>&1 &")
        }

        val (_, res) = execPrivileged(cmd)
        if (res.startsWith("ERR")) {
            return "ইনজেক্টর চালু হয়নি ❌ ($res)"
        }

        val statusFile = File(dir, "status.txt")
        repeat(35) {
            if (statusFile.exists()) {
                val txt = statusFile.readText(Charsets.UTF_8).trim()
                if (txt.startsWith("READY|")) {
                    return "মাইক ইনজেকশন চালু হয়েছে (${backend.name}) ✅"
                }
                if (txt.startsWith("ERROR:")) {
                    return "চালু ব্যর্থ ❌: $txt"
                }
            }
            Thread.sleep(150)
        }

        val logTail = File(dir, "log.txt").takeIf { it.exists() }?.readText()?.takeLast(300) ?: "(লগ নেই)"
        return "ইনজেক্টর সাড়া দেয়নি ❌\n$logTail"
    }

    fun stopInjector(context: Context): String {
        val dir = ipcDir(context)
        runCatching { File(dir, "cmd.txt").writeText("EXIT", Charsets.UTF_8) }
        runCatching { File(dir, "status.txt").delete() }
        execPrivileged("pkill -f com.ffvoice.local.inject.Injector >/dev/null 2>&1 || true")
        activeBackend = Backend.NONE
        return "মাইক ইনজেকশন বন্ধ করা হয়েছে (স্পিকার মোড চালু)"
    }

    fun sendPlay(context: Context, pcmPath: String, rate: Int, ch: Int, gainPercent: Int) {
        val dir = ipcDir(context)
        runCatching {
            File(dir, "stop.flag").delete()
            // Stage clip into ipcDir so shell uid can read it reliably
            val staged = File(dir, "active_play.pcm")
            File(pcmPath).copyTo(staged, overwrite = true)
            File(dir, "cmd.txt").writeText(
                "PLAY|${staged.absolutePath}|$rate|$ch|$gainPercent",
                Charsets.UTF_8
            )
        }
    }

    fun sendStop(context: Context) {
        val dir = ipcDir(context)
        runCatching { File(dir, "stop.flag").writeText("1", Charsets.UTF_8) }
    }

    fun diagnostics(context: Context): String {
        val rootOk = hasRoot()
        val shizukuInstalled = isShizukuInstalled(context)
        val shizukuRun = isShizukuRunning()
        val shizukuPerm = hasShizukuPermission()
        val sb = StringBuilder()
        sb.appendLine("Root: ${if (rootOk) "✅ পাওয়া গেছে" else "❌ নেই"}")
        sb.appendLine("Shizuku ইনস্টল: ${if (shizukuInstalled) "✅ আছে" else "❌ নেই"}")
        sb.appendLine("Shizuku চালু: ${if (shizukuRun) "✅ হ্যাঁ" else "❌ না"}")
        sb.appendLine("Shizuku পারমিশন: ${if (shizukuPerm) "✅ দেওয়া আছে" else "❌ দেওয়া হয়নি"}")
        sb.appendLine("ইনজেক্টর: ${if (isRunning(context)) "✅ চালু (${activeBackend.name})" else "⏹ বন্ধ"}")

        if (rootOk || shizukuPerm) {
            val infoCmd = "getprop ro.product.manufacturer; getprop ro.product.model; getprop ro.build.version.release; which magisk ksud 2>/dev/null || true"
            val (_, info) = execPrivileged(infoCmd)
            sb.appendLine("\nডিভাইস তথ্য:")
            sb.appendLine(info.ifBlank { "(পাওয়া যায়নি)" })
        }
        val logFile = File(ipcDir(context), "log.txt")
        if (logFile.exists()) {
            sb.appendLine("\nসর্বশেষ লগ:")
            sb.appendLine(logFile.readText(Charsets.UTF_8).takeLast(600))
        }
        return sb.toString().trim()
    }
}
