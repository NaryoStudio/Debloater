package com.naryo.debloater

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal data class AppRelease(val version: String, val notes: String, val downloadUrl: String?)

internal object UpdateChecker {
    private val stableVersion = Regex("[0-9]+\\.[0-9]+\\.[0-9]+")
    private const val repository = "https://github.com/emilwang0508/Debloater"

    internal fun isNewer(release: String, installed: String): Boolean {
        require(stableVersion.matches(release))
        val available = release.split('.').map { it.toLong() }
        val current = installed.substringBefore('-').split('.').map { it.toLong() }
        require(current.size == 3)
        for (index in 0..2) {
            if (available[index] != current[index]) return available[index] > current[index]
        }
        return '-' in installed
    }

    fun latest(): AppRelease {
        val connection = URL("https://api.github.com/repos/emilwang0508/Debloater/releases/latest")
            .openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "Debloater-Android")
            check(connection.responseCode == 200) { "GitHub HTTP ${connection.responseCode}" }
            val bytes = connection.inputStream.use { stream ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (output.size() <= 1_048_576) {
                    val count = stream.read(buffer, 0, minOf(buffer.size, 1_048_577 - output.size()))
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            check(bytes.size <= 1_048_576) { "GitHub response exceeds limit" }
            val release = JSONObject(String(bytes, Charsets.UTF_8))
            check(!release.optBoolean("draft") && !release.optBoolean("prerelease"))
            val version = release.getString("tag_name").removePrefix("v")
            require(stableVersion.matches(version))
            val assets = release.getJSONArray("assets")
            val assetName = "Debloater-v$version.apk"
            val expectedUrl = "$repository/releases/download/v$version/$assetName"
            val download = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.optString("name") == assetName &&
                    it.optString("browser_download_url") == expectedUrl }
                ?.getString("browser_download_url")
            return AppRelease(version, release.optString("body").take(12_000), download)
        } finally {
            connection.disconnect()
        }
    }
}
