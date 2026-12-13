package com.javlib.forum.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun `isNewerVersion compares semantic version numbers properly`() {
        assertTrue(AppUpdater.isNewerVersion("1.1.1", "1.1.0"))
        assertTrue(AppUpdater.isNewerVersion("v1.2.0", "1.1.9"))
        assertTrue(AppUpdater.isNewerVersion("2.0.0", "1.9.9"))
        assertTrue(AppUpdater.isNewerVersion("1.1.0.1", "1.1.0"))

        assertFalse(AppUpdater.isNewerVersion("1.1.0", "1.1.0"))
        assertFalse(AppUpdater.isNewerVersion("v1.1.0", "1.1.0"))
        assertFalse(AppUpdater.isNewerVersion("1.0.9", "1.1.0"))
        assertFalse(AppUpdater.isNewerVersion("", "1.1.0"))
    }

    @Test
    fun `parseLatestReleaseJson extracts apk asset and metadata`() {
        val json = """
            {
              "tag_name": "v1.2.0",
              "html_url": "https://github.com/cycle123123123/javlib-forum-android/releases/tag/v1.2.0",
              "body": "- Added OTA updater\n- Fixed scroll position",
              "assets": [
                {
                  "name": "checksums.txt",
                  "size": 128,
                  "browser_download_url": "https://example.com/checksums.txt"
                },
                {
                  "name": "javlib-forum-v1.2.0.apk",
                  "size": 15728640,
                  "browser_download_url": "https://example.com/javlib-forum-v1.2.0.apk"
                }
              ]
            }
        """.trimIndent()

        val info = AppUpdater.parseLatestReleaseJson(json)
        assertNotNull(info)
        info!!
        assertEquals("v1.2.0", info.tagName)
        assertEquals("1.2.0", info.versionName)
        assertEquals("- Added OTA updater\n- Fixed scroll position", info.releaseNotes)
        assertEquals("javlib-forum-v1.2.0.apk", info.apkName)
        assertEquals("https://example.com/javlib-forum-v1.2.0.apk", info.apkUrl)
        assertEquals(15728640L, info.apkSizeBytes)
    }

    @Test
    fun `parseLatestReleaseJson returns null when no apk asset exists`() {
        val json = """
            {
              "tag_name": "v1.2.0",
              "body": "Notes only",
              "assets": [
                {
                  "name": "source.zip",
                  "size": 100,
                  "browser_download_url": "https://example.com/source.zip"
                }
              ]
            }
        """.trimIndent()
        assertNull(AppUpdater.parseLatestReleaseJson(json))
    }
}
