package com.shellbox.mcp.shell

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuRemoteProcess
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit

/**
 * Shell executor used by every MCP tool. Commands run through Shizuku as
 * uid 2000 (shell / adb-level), not as the app UID.
 */
object AdbShell {

    data class Result(
        val stdout: String,
        val stderr: String,
        val exit: Int?,
        val error: String? = null,
    ) {
        val combined: String
            get() = buildString {
                append(stdout)
                if (stderr.isNotBlank()) {
                    if (isNotEmpty()) append('\n')
                    append(stderr)
                }
                if (!error.isNullOrBlank()) {
                    if (isNotEmpty()) append('\n')
                    append(error)
                }
                if (isBlank()) append("(no output)")
            }
    }

    data class RawResult(
        val stdout: ByteArray,
        val stderr: String,
        val exit: Int?,
        val error: String? = null,
    )

    fun isReady(): Boolean = try {
        Shizuku.pingBinder() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Exception) {
        false
    }

    fun exec(command: String, timeoutMs: Long = 30_000): Result =
        execArgs(arrayOf("sh", "-c", command), null, timeoutMs).let {
            Result(it.stdout.toString(Charsets.UTF_8), it.stderr, it.exit, it.error)
        }

    fun execArgs(
        command: Array<String>,
        stdin: ByteArray? = null,
        timeoutMs: Long = 30_000,
    ): RawResult {
        val process: ShizukuRemoteProcess = try {
            ShizukuProcess.newProcess(command, null, null)
        } catch (e: Exception) {
            return RawResult(ByteArray(0), "", null, "Shizuku error: ${e.message}")
        }
        try {
            if (stdin != null) {
                try {
                    process.outputStream.write(stdin)
                    process.outputStream.flush()
                } finally {
                    try { process.outputStream.close() } catch (_: Exception) {}
                }
            }
            val stdout = readBytes(process.inputStream, timeoutMs)
            val stderr = String(readBytes(process.errorStream, 1_000), Charsets.UTF_8)
            val finished = try {
                process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (_: Exception) {
                false
            }
            if (!finished) {
                try { process.destroy() } catch (_: Exception) {}
            }
            val exit = try { process.exitValue() } catch (_: Exception) { null }
            return RawResult(stdout, stderr, exit)
        } finally {
            try { process.destroy() } catch (_: Exception) {}
        }
    }

    private fun readBytes(stream: InputStream, timeoutMs: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val thread = Thread {
            try {
                val buf = ByteArray(8192)
                var n: Int
                while (stream.read(buf).also { n = it } != -1) {
                    out.write(buf, 0, n)
                    if (out.size() > MAX_OUTPUT) break
                }
            } catch (_: Exception) {}
        }
        thread.isDaemon = true
        thread.start()
        thread.join(timeoutMs)
        if (thread.isAlive) thread.interrupt()
        val bytes = out.toByteArray()
        return if (bytes.size > MAX_OUTPUT) bytes.copyOf(MAX_OUTPUT) else bytes
    }

    const val MAX_OUTPUT = 2 * 1024 * 1024
}
