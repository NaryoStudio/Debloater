package com.naryo.debloater

import android.os.Bundle
import android.os.SystemClock
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

// Drain both pipes concurrently so verbose commands cannot block on a full error pipe.
internal fun executeCommand(vararg command: String): Bundle {
    val started = SystemClock.elapsedRealtime()
    val process = ProcessBuilder(command.toList()).start()
    process.outputStream.close()
    val output = StringBuffer()
    val standard = StringBuffer()
    val errors = StringBuffer()
    var truncated = false
    fun drain(stream: java.io.InputStream, target: StringBuffer) = thread(isDaemon = true) {
        runCatching {
            stream.bufferedReader().use { reader ->
                val buffer = CharArray(4096)
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    synchronized(output) {
                        val remaining = (150_000 - output.length).coerceAtLeast(0)
                        val kept = minOf(remaining, count)
                        if (kept < count) truncated = true
                        output.append(buffer, 0, kept)
                        target.append(buffer, 0, kept)
                    }
                }
            }
        }
    }
    val stdout = drain(process.inputStream, standard)
    val stderr = drain(process.errorStream, errors)
    val completed = process.waitFor(20, TimeUnit.SECONDS)
    if (!completed) process.destroyForcibly()
    stdout.join(1000)
    stderr.join(1000)
    return synchronized(output) {
        Bundle().apply {
            putLong("durationMs", SystemClock.elapsedRealtime() - started)
            putString("command", command.joinToString(" "))
            putString("output", output.toString())
            putString("stdout", standard.toString())
            putString("stderr", errors.toString())
            putInt("exit", if (completed) process.exitValue() else 124)
            putBoolean("timedOut", !completed)
            putBoolean("truncated", truncated)
        }
    }
}
