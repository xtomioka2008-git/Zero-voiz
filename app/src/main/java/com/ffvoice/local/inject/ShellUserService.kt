package com.ffvoice.local.inject

import com.ffvoice.local.IShellService
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.system.exitProcess

/**
 * Runs inside Shizuku's privileged process (uid 2000 shell or uid 0 root).
 * Provides a clean, official Shizuku UserService bridge instead of hidden APIs.
 */
class ShellUserService : IShellService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun exec(command: String): String {
        return try {
            val process = ProcessBuilder("sh", "-c", command)
                .redirectErrorStream(true)
                .start()
            val output = BufferedReader(InputStreamReader(process.inputStream)).use { it.readText() }
            val code = process.waitFor()
            if (code == 0) output.trim() else "ERR($code): ${output.trim()}"
        } catch (t: Throwable) {
            "ERR: ${t.message ?: t.javaClass.simpleName}"
        }
    }
}
