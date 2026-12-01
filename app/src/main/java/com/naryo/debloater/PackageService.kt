package com.naryo.debloater

import android.content.Context
import android.content.res.Configuration
import java.util.Locale
import android.os.Binder
import android.os.Bundle
import android.os.Process
import kotlin.system.exitProcess

internal val packageNamePattern = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")

class PackageService(private val context: Context) : IPackageService.Stub() {
    override fun destroy() = exitProcess(0)

    @Synchronized
    override fun execute(operation: String, packageName: String, expectedUser: Int, language: String): Bundle {
        val config = Configuration(context.resources.configuration).apply {
            setLocale(if (language == "zh") Locale.SIMPLIFIED_CHINESE else Locale.ENGLISH)
        }
        val localized = context.createConfigurationContext(config)
        if (operation == "behavior-live" || operation == "behavior-stop") {
            check(Binder.getCallingUid() == context.applicationInfo.uid)
            require(expectedUser >= 0)
            val request = org.json.JSONObject(packageName)
            val name = request.getString("pkg")
            require(packageNamePattern.matches(name))
            return try {
                Bundle().apply {
                    putInt("exit", 0)
                    if (operation == "behavior-stop") BehaviorLive.stop(name, expectedUser)
                    else putString("output", BehaviorLive.read(context, name, expectedUser, request.optString("ack")))
                }
            } catch (error: Exception) {
                Bundle().apply {
                    putInt("exit", 1)
                    putString("state", if(error is NoSuchMethodException || error is ClassNotFoundException ||
                        error is UnsupportedOperationException) "unsupported" else "error")
                    putString("output", (error.cause?.message ?: error.message ?: error.javaClass.simpleName).take(1000))
                }
            }
        }
        if (operation == "behavior-snapshot") {
            check(Binder.getCallingUid() == context.applicationInfo.uid)
            require(expectedUser >= 0)
            return try {
                Bundle().apply {
                    putInt("exit", 0)
                    putString("output", BehaviorSnapshot.read(context, packageName, expectedUser))
                }
            } catch (error: Exception) {
                Bundle().apply {
                    putInt("exit", 1)
                    putString("output", (error.cause?.message ?: error.message ?: error.javaClass.simpleName).take(1000))
                }
            }
        }
        if (operation == "root-probe" || operation == "root-uninstall") {
            check(Binder.getCallingUid() == context.applicationInfo.uid) { localized.getString(R.string.shell_caller_denied) }
            check(Process.myUid() == 2000 || Process.myUid() == 0) { localized.getString(R.string.shell_requires_adb) }
            return if (operation == "root-probe") RootShell.probe()
                else RootShell.uninstall(packageName, expectedUser, localized)
        }
        if (operation == "shell") {
            check(Binder.getCallingUid() == context.applicationInfo.uid) { localized.getString(R.string.shell_caller_denied) }
            check(Process.myUid() == 2000) { localized.getString(R.string.shell_requires_adb) }
            require(packageName.isNotBlank() && packageName.length <= 8192) { localized.getString(R.string.invalid_command) }
            return run("/system/bin/sh", "-c", packageName)
        }
        val userResult = run("am", "get-current-user")
        val user = userResult.getString("output")?.trim()?.toIntOrNull()
        check(userResult.getInt("exit") == 0 && user != null && user >= 0) {
            localized.getString(R.string.unknown_user, userResult.getString("output"))
        }
        if (operation == "user") return Bundle().apply { putInt("user", user) }

        if (operation == "inventory") return inventory(user, localized)

        if (operation != "list" && operation != "system") {
            require(packageNamePattern.matches(packageName)) { localized.getString(R.string.invalid_package) }
        }
        val userId = user.toString()
        val appOp = listOf("cmd", "appops")
        val command = when (operation) {
            "background-status" -> appOp + listOf("get", "--user", userId, packageName, "RUN_ANY_IN_BACKGROUND")
            "background-restrict", "background-reset" -> {
                check(user == expectedUser) { localized.getString(R.string.user_changed) }
                val mode = if (operation == "background-restrict") "ignore" else "default"
                val result = run(*(appOp + listOf("set", "--user", userId, packageName, "RUN_ANY_IN_BACKGROUND", mode)).toTypedArray())
                val status = run(*(appOp + listOf("get", "--user", userId, packageName, "RUN_ANY_IN_BACKGROUND")).toTypedArray())
                val state = status.getString("output").orEmpty()
                val reportedMode = Regex("(?m)^RUN_ANY_IN_BACKGROUND: ([a-z_]+)").find(state)?.groupValues?.get(1)
                val usesDefault = reportedMode == "default" ||
                    (reportedMode == null && state.lineSequence().any { it.trim() == "No operations." } &&
                        state.lineSequence().any { it.trim().startsWith("Default mode:") })
                return result.apply {
                    putInt("user", user)
                    val verified = getInt("exit") == 0 && status.getInt("exit") == 0 &&
                        (if (mode == "default") usesDefault else reportedMode == mode)
                    putBoolean("verified", verified)
                    putString("verification", if (verified) {
                        if (mode == "default") localized.getString(R.string.verified_default) else localized.getString(R.string.verified_restricted)
                    }
                        else localized.getString(R.string.unverified_background))
                    putString("output", listOf(getString("output").orEmpty().trim(),
                        localized.getString(R.string.state_readback, status.getInt("exit")), state.trim())
                        .filter { it.isNotBlank() }.joinToString("\n"))
                }
            }
            "system" -> listOf("pm", "list", "packages", "-s", "--user", userId)
            "list" -> listOf("pm", "list", "packages", "-u", "--user", userId)
            "system-logs" -> {
                val result = run("logcat", "-b", "system", "-b", "events", "-b", "crash", "-d", "-t", "1000", "-v", "threadtime")
                if (result.getInt("exit") == 0) {
                    val pattern = Regex("(?<![A-Za-z0-9_.])" + Regex.escape(packageName) + "(?![A-Za-z0-9_.])")
                    val matched = result.getString("output").orEmpty().lineSequence().filter { pattern.containsMatchIn(it) }.toList()
                    result.putString("output", matched.takeLast(500).joinToString("\n").ifBlank { localized.getString(R.string.system_logs_empty) })
                    result.putString("stdout", result.getString("output"))
                    result.putBoolean("truncated", result.getBoolean("truncated") || matched.size > 500)
                }
                return result.apply { putInt("user", user) }
            }
            "app-logs" -> {
                val packages = run("pm", "list", "packages", "-U", "--user", userId, packageName)
                val line = packages.getString("output").orEmpty().lineSequence()
                    .firstOrNull { it.startsWith("package:$packageName ") }
                val uid = line?.let { Regex("\\buid:(\\d+)\\b").find(it)?.groupValues?.get(1) }
                check(packages.getInt("exit") == 0 && uid != null) { localized.getString(R.string.app_uid_unavailable) }
                return run("logcat", "--uid=$uid", "-d", "-t", "500", "-v", "threadtime").apply {
                    putInt("user", user)
                    if (getInt("exit") == 0 && getString("output").isNullOrBlank()) putString("output", localized.getString(R.string.system_logs_empty))
                }
            }
            "exit-history" -> {
                check(android.os.Build.VERSION.SDK_INT >= 30) { localized.getString(R.string.exit_history_requires_30) }
                return run("dumpsys", "activity", "exit-info", packageName).apply { putInt("user", user) }
            }
            "details" -> listOf("dumpsys", "package", packageName)
            "path" -> listOf("pm", "path", "--user", userId, packageName)
            "freeze", "unfreeze" -> {
                check(user == expectedUser) { localized.getString(R.string.user_changed) }
                val freeze = operation == "freeze"
                val verb = if (freeze) "suspend" else "unsuspend"
                val result = run("pm", verb, "--user", userId, packageName)
                val prefix = "Package $packageName new suspended state: "
                val suspended = result.getString("output").orEmpty().lineSequence()
                    .firstOrNull { it.startsWith(prefix) }?.removePrefix(prefix)?.trim()
                val verified = result.getInt("exit") == 0 && suspended == freeze.toString()
                return result.apply {
                    putInt("user", user)
                    putBoolean("verified", verified)
                    putString("verification", when {
                        verified && freeze -> localized.getString(R.string.verified_frozen)
                        verified -> localized.getString(R.string.verified_unfrozen)
                        freeze && suspended == "false" -> localized.getString(R.string.unverified_frozen)
                        !freeze && suspended == "true" -> localized.getString(R.string.unverified_unfrozen)
                        else -> localized.getString(R.string.unverified_freeze_result)
                    })
                }
            }
            "force-stop" -> listOf("am", "force-stop", "--user", userId, packageName)
            "disable" -> listOf("pm", "disable-user", "--user", userId, packageName)
            "uninstall" -> {
                check(user == expectedUser) { localized.getString(R.string.user_changed) }
                val result = run("pm", "uninstall", "--user", userId, packageName)
                val state = run("pm", "list", "packages", "--user", userId, packageName)
                val installed = state.getString("output").orEmpty().lineSequence().any { it.trim() == "package:$packageName" }
                return result.apply {
                    putInt("user", user)
                    val verified = getInt("exit") == 0 && state.getInt("exit") == 0 && !installed &&
                        !state.getBoolean("truncated") && getString("output").orEmpty().lineSequence().any { it.trim() == "Success" }
                    putBoolean("verified", verified)
                    putString("verification", localized.getString(if (verified) R.string.root_verified else R.string.root_unverified))
                }
            }
            "restore" -> listOf("cmd", "package", "install-existing", "--user", userId, packageName)
            "enable" -> listOf("pm", "enable", "--user", userId, packageName)
            else -> error(localized.getString(R.string.unknown_operation))
        }
        if (operation in setOf("disable", "uninstall", "restore", "enable", "force-stop")) {
            check(user == expectedUser) { localized.getString(R.string.user_changed) }
        }
        return run(*command.toTypedArray()).apply { putInt("user", user) }
    }

    private fun inventory(user: Int, localized: Context): Bundle {
        fun packages(vararg flags: String): Set<String> {
            val result = run("pm", "list", "packages", "--user", user.toString(), *flags)
            check(result.getInt("exit") == 0 && !result.getBoolean("truncated")) {
                localized.getString(R.string.inventory_incomplete, result.getString("output").orEmpty().take(300))
            }
            return result.getString("output").orEmpty().lineSequence()
                .filter { it.startsWith("package:") }.map { it.removePrefix("package:").trim() }.toSet()
        }
        val all = packages("-u")
        val installed = packages()
        val system = packages("-s", "-u")
        val disabled = packages("-d")
        val rows = (all + installed).map { name ->
            val kind = if (name in system) "system" else "user"
            val state = when {
                name !in installed -> "removed"
                name in disabled -> "disabled"
                else -> "installed"
            }
            "$kind|$state|$name"
        }
        return Bundle().apply {
            putInt("user", user)
            putStringArrayList("packages", ArrayList(rows))
        }
    }

    private fun run(vararg command: String) = executeCommand(*command)
}
