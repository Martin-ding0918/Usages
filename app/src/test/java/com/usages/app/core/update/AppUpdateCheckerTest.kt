package com.usages.app.core.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateCheckerTest {

    @Test
    fun isNewerVersion_comparesSemanticVersionsCorrectly() {
        assertTrue(AppUpdateChecker.isNewerVersion("v1.2.0", "1.1.0"))
        assertTrue(AppUpdateChecker.isNewerVersion("v1.2.1", "1.2.0-debug"))
        assertTrue(AppUpdateChecker.isNewerVersion("2.0.0", "1.9.9"))
        assertFalse(AppUpdateChecker.isNewerVersion("v1.2.0", "1.2.0"))
        assertFalse(AppUpdateChecker.isNewerVersion("v1.1.0", "1.2.0"))
        assertFalse(AppUpdateChecker.isNewerVersion("v1.2.0", "1.2.0-debug"))
    }

    @Test
    fun parseLatestReleaseJson_prefersSignedUniversalReleaseApk() {
        val sampleJson = """
            {
              "tag_name": "v1.2.0",
              "name": "Usages v1.2.0",
              "body": "Release notes here",
              "html_url": "https://github.com/Martin-ding0918/Usages/releases/tag/v1.2.0",
              "assets": [
                {
                  "name": "Usages-v1.2.0-universal-debug.apk",
                  "size": 40000000,
                  "browser_download_url": "https://example.com/debug.apk"
                },
                {
                  "name": "Usages-v1.2.0-universal-release-unsigned.apk",
                  "size": 28000000,
                  "browser_download_url": "https://example.com/unsigned.apk"
                },
                {
                  "name": "Usages-v1.2.0-universal-release.apk",
                  "size": 28500000,
                  "browser_download_url": "https://example.com/universal-release.apk"
                }
              ]
            }
        """.trimIndent()

        val info = AppUpdateChecker.parseLatestReleaseJson(sampleJson)
        assertEquals("v1.2.0", info.versionTag)
        assertEquals("Usages v1.2.0", info.releaseTitle)
        assertEquals("Release notes here", info.releaseNotes)
        assertEquals("Usages-v1.2.0-universal-release.apk", info.apkName)
        assertEquals("https://example.com/universal-release.apk", info.apkDownloadUrl)
        assertEquals(28500000L, info.apkSizeBytes)
    }
}
