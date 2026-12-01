package com.naryo.debloater

import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import java.io.IOException

internal object RootShell {
    @Volatile private var executable: String? = null
    @Volatile private var alreadyRoot = false

    fun probe(): Bundle {
        alreadyRoot = false
        if (android.os.Process.myUid() == 0) {
            val identity = executeCommand("/system/bin/id", "-u")
            alreadyRoot = identity.getInt("exit") == 0 && identity.getString("stdout").orEmpty().trim() == "0"
            return identity.apply { putBoolean("rootGranted", alreadyRoot) }
        }
        val attempts = mutableListOf<String>()
        // KernelSU can expose su virtually. Execute it instead of checking File.exists().
        val candidates = (listOfNotNull(executable) + listOf(
            "/system/bin/su", "su", "/system/xbin/su", "/debug_ramdisk/su", "/sbin/su"
        )).distinct()
        for (candidate in candidates) {
            val result = try {
                executeCommand(candidate, "-c", "/system/bin/id -u")
            } catch (error: IOException) {
                attempts.add("$candidate\n${error.message}")
                // Only try another location when this executable is absent.
                if (error.message.orEmpty().contains("error=2") ||
                    error.message.orEmpty().contains("No such file")) continue
                return Bundle().apply {
                    putString("output", attempts.joinToString("\n\n").take(12_000))
                    putInt("exit", -1)
                    putBoolean("rootGranted", false)
                }
            }
            val uid = result.getString("stdout").orEmpty().lineSequence()
                .lastOrNull { it.isNotBlank() }?.trim()
            val granted = result.getInt("exit") == 0 && !result.getBoolean("timedOut") && uid == "0"
            attempts.add(result.getString("command").orEmpty() + "\n" +
                result.getString("output").orEmpty() + "\nexit=" + result.getInt("exit"))
            executable = if (granted) candidate else null
            return result.apply {
                putBoolean("rootGranted", granted)
                putString("probeDetails", attempts.joinToString("\n\n").take(12_000))
            }
        }
        executable = null
        return Bundle().apply {
            putInt("exit", -1)
            putBoolean("rootGranted", false)
            putBoolean("rootMissing", true)
            putString("output", attempts.joinToString("\n\n").take(12_000))
        }
    }

    fun behavior(context: Context, name: String): Bundle {
        require(packageNamePattern.matches(name))
        val identity = probe()
        check(identity.getBoolean("rootGranted")) { "Root authorization unavailable" }
        fun quote(value: String) = "'" + value.replace("'", "'\"'\"'") + "'"
        val command = "CLASSPATH=" + quote(context.applicationInfo.sourceDir) +
            " /system/bin/app_process /system/bin com.naryo.debloater.BehaviorSnapshotMain " + name +
            " " + android.os.Process.myUserHandle().hashCode()
        return if (alreadyRoot) executeCommand("/system/bin/sh", "-c", command)
            else executeCommand(checkNotNull(executable), "-c", command)
    }

    fun uninstall(name: String, user: Int, localized: Context): Bundle {
        require(packageNamePattern.matches(name) && user >= 0)
        val started = SystemClock.elapsedRealtime()
        val identity = probe()
        if (!identity.getBoolean("rootGranted")) return identity.apply {
            putInt("exit", if (getInt("exit") == 0) 1 else getInt("exit"))
            putString("output", localized.getString(R.string.root_denied) + "\n" + getString("output").orEmpty())
            putInt("user", user)
        }
        fun privileged(command: String): Bundle = if (alreadyRoot)
            executeCommand("/system/bin/sh", "-c", command)
        else executeCommand(checkNotNull(executable), "-c", command)
        val command = "test \"\$(/system/bin/am get-current-user)\" = $user && /system/bin/pm uninstall --user $user $name"
        val result = privileged(command)
        val status = privileged("/system/bin/pm list packages --user $user $name")
        val removed = status.getString("output").orEmpty().lineSequence().none { it.trim() == "package:$name" }
        return result.apply {
            putInt("user", user)
            putBoolean("rootGranted", true)
            putLong("durationMs", SystemClock.elapsedRealtime() - started)
            val verified = getInt("exit") == 0 && status.getInt("exit") == 0 &&
                !status.getBoolean("truncated") && removed &&
                getString("output").orEmpty().lineSequence().any { it.trim() == "Success" }
            putBoolean("verified", verified)
            putString("verification", localized.getString(if (verified) R.string.root_verified else R.string.root_unverified))
        }
    }
}
