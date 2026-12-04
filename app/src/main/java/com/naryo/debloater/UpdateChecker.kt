package com.naryo.debloater

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal data class AppRelease(val version: String, val notes: String, val downloadUrl: String?)

internal object UpdateChecker {
    private val stableVersion = Regex("[0-9]+\\.[0-9]+\\.[0-9]+")
    private const val repository = "NaryoStudio/Debloater"
    private const val apiPath = "/repos/$repository/releases/latest"
    private val latestUrl = URL("https://api.github.com$apiPath")
    private const val maxRedirects = 3

    private fun trustedApi(url: URL): Boolean =
        url.protocol == "https" && url.host.equals("api.github.com", ignoreCase = true) &&
            (url.port == -1 || url.port == 443) && url.userInfo == null &&
            url.query == null && url.ref == null && url.path.equals(apiPath, ignoreCase = true)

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

    fun latest(): AppRelease = latest { it.openConnection() as HttpURLConnection }

    internal fun latest(open: (URL) -> HttpURLConnection): AppRelease {
        var url = latestUrl
        repeat(maxRedirects + 1) { hop ->
            check(trustedApi(url)) { "Untrusted GitHub API URL" }
            val connection = open(url)
            try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                connection.setRequestProperty("User-Agent", "Debloater-Android")
                val status = connection.responseCode
                if (status in setOf(301, 302, 303, 307, 308)) {
                    check(hop < maxRedirects) { "Too many GitHub redirects" }
                    val location = connection.getHeaderField("Location")
                    check(!location.isNullOrBlank()) { "Missing GitHub redirect location" }
                    url = URL(url, location)
                    check(trustedApi(url)) { "Untrusted GitHub redirect" }
                    return@repeat
                }
                check(status == 200) { "GitHub HTTP $status" }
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
                return parseRelease(String(bytes, Charsets.UTF_8))
            } finally {
                connection.disconnect()
            }
        }
        error("Too many GitHub redirects")
    }

    internal fun parseRelease(json: String): AppRelease {
        val release = JSONObject(json)
        check(!release.optBoolean("draft") && !release.optBoolean("prerelease"))
        val version = release.getString("tag_name").removePrefix("v")
        require(stableVersion.matches(version))
        val assets = release.getJSONArray("assets")
        val assetName = "Debloater-v$version.apk"
        val expectedUrl = "https://github.com/$repository/releases/download/v$version/$assetName"
        val download = (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { it.optString("name") == assetName &&
                it.optString("browser_download_url") == expectedUrl }
            ?.getString("browser_download_url")
        return AppRelease(version, release.optString("body").take(12_000), download)
    }
}
