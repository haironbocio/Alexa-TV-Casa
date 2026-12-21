package com.alexatv.controller.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateManifestParserTest {

    @Test
    fun parsesValidHttpsManifestWithSha256() {
        val sha = "a".repeat(64)
        val raw = """
            {
              "version_code": 5,
              "version_name": "1.2.0",
              "apk_url": "https://tv.example.com/releases/alexa-tv-1.2.0.apk",
              "sha256": "$sha",
              "changelog": "Mejora de reconexión Wi-Fi y soporte Alexa",
              "mandatory": false,
              "published_at": "2026-12-21T12:00:00Z"
            }
        """.trimIndent()

        val result = UpdateManifestParser.parse(raw)
        assertTrue(result is ManifestParseResult.Valid)
        val release = (result as ManifestParseResult.Valid).release
        assertEquals(5, release.versionCode)
        assertEquals("1.2.0", release.versionName)
        assertEquals(sha, release.sha256)
        assertTrue(UpdateManifestParser.isNewerVersion(release.versionCode, currentVersionCode = 1))
        assertFalse(UpdateManifestParser.isNewerVersion(release.versionCode, currentVersionCode = 5))
    }

    @Test
    fun rejectsInsecureHttpApkUrl() {
        val raw = """
            {
              "version_code": 2,
              "version_name": "0.4.0",
              "apk_url": "http://insecure.example.com/app.apk",
              "sha256": ""
            }
        """.trimIndent()

        val result = UpdateManifestParser.parse(raw)
        assertTrue(result is ManifestParseResult.Invalid)
    }

    @Test
    fun rejectsMalformedSha256() {
        val raw = """
            {
              "version_code": 2,
              "version_name": "0.4.0",
              "apk_url": "https://tv.example.com/app.apk",
              "sha256": "not-a-valid-sha"
            }
        """.trimIndent()

        val result = UpdateManifestParser.parse(raw)
        assertTrue(result is ManifestParseResult.Invalid)
    }
}
