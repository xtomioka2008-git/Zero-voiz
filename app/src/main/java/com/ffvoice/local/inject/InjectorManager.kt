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

    private fun execOn(backend: Backend, command: String): String {
        return when (backend) {
            Backend.ROOT -> runCatching {
                val p = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
                val text = p.inputStream.bufferedReader().readText().trim()
                val code = p.waitFor()
                if (code == 0) text else "ERR($code): $text"
            }.getOrElse { "ERR: ${it.message}" }

            Backend.SHIZUKU -> {
                val svc = shellService ?: return "ERR: Shizuku সার্ভিস যুক্ত নেই"
                runCatching { svc.exec(command) }.getOrElse { "ERR: ${it.message}" }
            }

            Backend.NONE -> "ERR: Root বা Shizuku প্রস্তুত নয়"
        }
    }

    fun execPrivileged(command: String): Pair<Backend, String> {
        if (hasRoot()) {
            return Backend.ROOT to execOn(Backend.ROOT, command)
        }
        if (shellService != null) {
            return Backend.SHIZUKU to execOn(Backend.SHIZUKU, command)
        }
        return Backend.NONE to "Root বা Shizuku প্রস্তুত নয়"
    }

    fun isRunning(context: Context): Boolean {
        val status = File(ipcDir(context), "status.txt")
        return status.exists() && status.readText(Charsets.UTF_8).startsWith("READY|")
    }

    fun startInjector(context: Context): String {
        val dir = ipcDir(context)
        val statusFile = File(dir, "status.txt")
        val logFile = File(dir, "log.txt")
        val bootFile = File(dir, "boot.txt")
        val pidFile = File(dir, "pid.txt")
        statusFile.delete()
        logFile.delete()
        bootFile.delete()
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

        // Stop any previous injector instance using a separate command + bracket regex
        // so pkill -f never matches and kills its own `sh -c` process (exit code 143).
        val oldPid = pidFile.takeIf { it.exists() }?.readText(Charsets.UTF_8)?.trim()
        val killCmd = buildString {
            if (!oldPid.isNullOrBlank() && oldPid.all { it.isDigit() }) {
                append("kill -9 $oldPid >/dev/null 2>&1 || true; ")
            }
            append("pkill -f '[c]om.ffvoice.local.inject.Injector' >/dev/null 2>&1 || true; ")
            append("exit 0")
        }
        execOn(backend, killCmd)
        pidFile.delete()
        Thread.sleep(120)

        // Pre-create readable output files so both shell/root uid and app uid can read logs.
        runCatching {
            bootFile.createNewFile()
            bootFile.setReadable(true, false)
            bootFile.setWritable(true, false)
            logFile.createNewFile()
            logFile.setReadable(true, false)
            logFile.setWritable(true, false)
        }

        val token = UUID.randomUUID().toString().take(8)
        val apkPath = context.applicationInfo.sourceDir
        val cmd = buildString {
            append("export CLASSPATH='${apkPath}'; ")
            append("nohup /system/bin/app_process /system/bin ")
            append("com.ffvoice.local.inject.Injector '${dir.absolutePath}' '$token' ")
            append("</dev/null >'${bootFile.absolutePath}' 2>&1 & ")
            append("echo $! >'${pidFile.absolutePath}'; ")
            append("echo STARTED")
        }

        val res = execOn(backend, cmd)
        if (res.startsWith("ERR")) {
            return "ইনজেক্টর চালু হয়নি ❌ ($res)"
        }

        repeat(40) {
            if (statusFile.exists()) {
                val txt = runCatching { statusFile.readText(Charsets.UTF_8).trim() }.getOrDefault("")
                if (txt.startsWith("READY|")) {
                    return "মাইক ইনজেকশন চালু হয়েছে (${backend.name}) ✅"
                }
                if (txt.startsWith("ERROR:")) {
                    return "চালু ব্যর্থ ❌ (${backend.name}): $txt"
                }
            }
            Thread.sleep(150)
        }

        val logTail = runCatching {
            logFile.takeIf { it.exists() }?.readText(Charsets.UTF_8)?.trim()
        }.getOrNull().orEmpty()
        val bootTail = runCatching {
            bootFile.takeIf { it.exists() }?.readText(Charsets.UTF_8)?.trim()
        }.getOrNull().orEmpty()
        val combined = buildString {
            if (logTail.isNotEmpty()) appendLine(logTail.takeLast(300))
            if (bootTail.isNotEmpty()) appendLine("boot: ${bootTail.takeLast(300)}")
        }.trim().ifEmpty { "(লগ নেই)" }
        return "ইনজেক্টর সাড়া দেয়নি ❌ (${backend.name})\n$combined"
    }

    fun stopInjector(context: Context): String {
        val dir = ipcDir(context)
        val pidFile = File(dir, "pid.txt")
        runCatching { File(dir, "cmd.txt").writeText("EXIT", Charsets.UTF_8) }
        runCatching { File(dir, "status.txt").delete() }
        val oldPid = pidFile.takeIf { it.exists() }?.readText(Charsets.UTF_8)?.trim()
        val killCmd = buildString {
            if (!oldPid.isNullOrBlank() && oldPid.all { it.isDigit() }) {
                append("kill -9 $oldPid >/dev/null 2>&1 || true; ")
            }
            append("pkill -f '[c]om.ffvoice.local.inject.Injector' >/dev/null 2>&1 || true; ")
            append("exit 0")
        }
        execPrivileged(killCmd)
        pidFile.delete()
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
        val bootFile = File(ipcDir(context), "boot.txt")
        if (bootFile.exists()) {
            val bt = bootFile.readText(Charsets.UTF_8).trim()
            if (bt.isNotEmpty()) {
                sb.appendLine("\nboot আউটপুট:")
                sb.appendLine(bt.takeLast(600))
            }
        }
        return sb.toString().trim()
    }
}
