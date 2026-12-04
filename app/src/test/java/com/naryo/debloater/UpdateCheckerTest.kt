package com.naryo.debloater

import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.io.ByteArrayInputStream

class UpdateCheckerTest {
    private val api = "https://api.github.com/repos/NaryoStudio/Debloater/releases/latest"
    private val apk = "https://github.com/NaryoStudio/Debloater/releases/download/v0.9.4/Debloater-v0.9.4.apk"
    private fun json(url: String = apk, name: String = "Debloater-v0.9.4.apk") =
        """{"tag_name":"v0.9.4","draft":false,"prerelease":false,"body":"notes","assets":[{"name":"$name","browser_download_url":"$url"}]}"""

    private class Response(url: URL, val status: Int, val location: String? = null,
                           val body: String = "") : HttpURLConnection(url) {
        var closed = false
        override fun getResponseCode() = status
        override fun getHeaderField(name: String?) = if (name == "Location") location else null
        override fun getInputStream() = ByteArrayInputStream(body.toByteArray(Charsets.UTF_8))
        override fun disconnect() { closed = true }
        override fun connect() = Unit
        override fun usingProxy() = false
    }

    @Test fun canonicalRelease() {
        val result = UpdateChecker.latest { url ->
            assertEquals(api, url.toString())
            Response(url, 200, body = json())
        }
        assertEquals(apk, result.downloadUrl)
        assertTrue(UpdateChecker.isNewer(result.version, "0.9.3"))
        assertFalse(UpdateChecker.isNewer(result.version, "0.9.4"))
    }

    @Test fun redirectsAreBoundedAndConnectionsClosed() {
        for (status in listOf(301, 302, 303, 307, 308)) {
            val responses = mutableListOf<Response>()
            val result = UpdateChecker.latest { url ->
                val response = if (responses.isEmpty()) Response(url, status,
                    "/repos/naryostudio/Debloater/releases/latest") else Response(url, 200, body = json())
                responses.add(response)
                response
            }
            assertEquals(apk, result.downloadUrl)
            assertEquals(2, responses.size)
            assertTrue(responses.all { it.closed && !it.instanceFollowRedirects })
        }
        var calls = 0
        assertThrows(IllegalStateException::class.java) {
            UpdateChecker.latest { url -> calls++; Response(url, 301, api) }
        }
        assertEquals(4, calls)
    }

    @Test fun rejectsUntrustedRedirectsBeforeOpeningConnection() {
        for (target in listOf("http://api.github.com/repos/NaryoStudio/Debloater/releases/latest",
            "https://api.github.com.evil.test/repos/NaryoStudio/Debloater/releases/latest",
            "https://api.github.com/repos/attacker/Debloater/releases/latest",
            "https://user@api.github.com/repos/NaryoStudio/Debloater/releases/latest",
            "https://api.github.com:444/repos/NaryoStudio/Debloater/releases/latest",
            "$api?other=1", "$api#fragment", "https://api.github.com/repositories/123/releases/latest", "")) {
            var calls = 0
            assertThrows(IllegalStateException::class.java) {
                UpdateChecker.latest { url -> calls++; Response(url, 301, target) }
            }
            assertEquals(1, calls)
        }
    }

    @Test fun rejectsUnexpectedAssets() {
        for (url in listOf(apk.replace("https:", "http:"), apk.replace("github.com", "github.com.evil.test"),
            apk.replace("NaryoStudio", "attacker"), apk.replace("NaryoStudio", "emilwang0508"),
            "$apk?x=1", "$apk#x", apk.replace("v0.9.4/", "v0.9.3/"))) {
            assertNull(UpdateChecker.parseRelease(json(url)).downloadUrl)
        }
        assertNull(UpdateChecker.parseRelease(json(name = "other.apk")).downloadUrl)
    }

    @Test fun rejectsBadResponses() {
        for (status in listOf(403, 404, 429, 500)) {
            assertThrows(IllegalStateException::class.java) {
                UpdateChecker.latest { Response(it, status) }
            }
        }
        assertThrows(IllegalStateException::class.java) {
            UpdateChecker.latest { Response(it, 200, body = "x".repeat(1_048_577)) }
        }
        for (key in listOf("draft", "prerelease")) {
            assertThrows(IllegalStateException::class.java) {
                UpdateChecker.parseRelease(json().replace("\"$key\":false", "\"$key\":true"))
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            UpdateChecker.parseRelease(json().replace("v0.9.4", "v0.9.4-preview.1"))
        }
    }
}
