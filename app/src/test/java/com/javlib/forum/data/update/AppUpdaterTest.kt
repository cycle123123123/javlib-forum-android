package com.javlib.forum.data.update

import kotlinx.coroutines.runBlocking
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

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

    @Test
    fun `parseLatestReleaseJson returns null for missing apk url, empty assets, blank tag, or invalid json`() {
        val emptyApkUrl = """
            {
              "tag_name": "v1.2.0",
              "assets": [
                {
                  "name": "javlib-forum-v1.2.0.apk",
                  "size": 1234,
                  "browser_download_url": "   "
                }
              ]
            }
        """.trimIndent()
        assertNull(AppUpdater.parseLatestReleaseJson(emptyApkUrl))

        val emptyAssets = """{"tag_name": "v1.2.0", "assets": []}"""
        assertNull(AppUpdater.parseLatestReleaseJson(emptyAssets))

        val noAssetsField = """{"tag_name": "v1.2.0"}"""
        assertNull(AppUpdater.parseLatestReleaseJson(noAssetsField))

        val blankTag = """
            {
              "tag_name": " ",
              "assets": [{"name": "app.apk", "browser_download_url": "https://example.com/app.apk"}]
            }
        """.trimIndent()
        assertNull(AppUpdater.parseLatestReleaseJson(blankTag))

        assertNull(AppUpdater.parseLatestReleaseJson("{not-valid-json"))
    }

    @Test
    fun `installApkWithRoot fails fast when apk file is missing or empty`() = runBlocking {
        val tempDir = Files.createTempDirectory("updater_test_").toFile()
        try {
            val missingFile = File(tempDir, "missing.apk")
            val missingResult = AppUpdater.installApkWithRoot(missingFile)
            assertFalse(missingResult.success)
            assertEquals("安装包文件不存在", missingResult.output)

            val emptyFile = File(tempDir, "empty.apk").apply { writeBytes(ByteArray(0)) }
            val emptyResult = AppUpdater.installApkWithRoot(emptyFile)
            assertFalse(emptyResult.success)
            assertEquals("安装包文件不存在", emptyResult.output)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `validateApkMetadata enforces package, non-empty matching certificates, and no downgrade`() {
        val pkg = "com.javlib.forum"
        val certs = setOf("aabbccdd")

        assertFalse(AppUpdater.validateApkMetadata(pkg, 2L, certs, null).valid)
        assertFalse(
            AppUpdater.validateApkMetadata(
                pkg, 2L, certs, ParsedApkMetadata("com.evil.app", 3L, certs)
            ).valid
        )
        assertFalse(
            AppUpdater.validateApkMetadata(
                pkg, 2L, emptySet(), ParsedApkMetadata(pkg, 3L, certs)
            ).valid
        )
        assertFalse(
            AppUpdater.validateApkMetadata(
                pkg, 2L, certs, ParsedApkMetadata(pkg, 3L, emptySet())
            ).valid
        )
        assertFalse(
            AppUpdater.validateApkMetadata(
                pkg, 2L, certs, ParsedApkMetadata(pkg, 3L, setOf("11223344"))
            ).valid
        )
        val downgrade = AppUpdater.validateApkMetadata(
            pkg, 5L, certs, ParsedApkMetadata(pkg, 4L, certs)
        )
        assertFalse(downgrade.valid)
        assertTrue(downgrade.errorMessage!!.contains("降级"))

        assertTrue(
            AppUpdater.validateApkMetadata(
                pkg, 2L, certs, ParsedApkMetadata(pkg, 3L, certs)
            ).valid
        )
        assertTrue(
            AppUpdater.validateApkMetadata(
                pkg, 2L, certs, ParsedApkMetadata(pkg, 2L, certs)
            ).valid
        )
    }

    @Test
    fun `updaterHttpClient is isolated from image headers and cookies`() {
        val client = AppUpdater.updaterHttpClient
        assertEquals(CookieJar.NO_COOKIES, client.cookieJar)
        assertTrue(client.interceptors.isEmpty())
    }

    @Test
    fun `digestSigningCertificates rejects empty cert bytes and hashes valid certs`() {
        var threw = false
        try {
            AppUpdater.digestSigningCertificates(listOf(ByteArray(0)))
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)

        val digests = AppUpdater.digestSigningCertificates(listOf(byteArrayOf(1, 2, 3, 4)))
        assertEquals(1, digests.size)
        assertEquals(64, digests.first().length)
    }

    @Test
    fun `extractTagFromReleaseUrl extracts decoded tag and rejects non-tag URLs`() {
        assertEquals(
            "v1.2.5",
            AppUpdater.extractTagFromReleaseUrl("https://github.com/owner/repo/releases/tag/v1.2.5")
        )
        assertEquals(
            "v1.2.5",
            AppUpdater.extractTagFromReleaseUrl("https://github.com/owner/repo/releases/tag/v1.2.5?foo=1#bar")
        )
        assertNull(AppUpdater.extractTagFromReleaseUrl("https://github.com/owner/repo/releases"))
    }

    @Test
    fun `parseApkAssetFromHtml extracts relative github apk download link`() {
        val html = """
            <ul>
              <li><a href="/owner/repo/releases/download/v1.2.5/checksums.txt">checksums.txt</a></li>
              <li><a href="/owner/repo/releases/download/v1.2.5/javlib-forum-v1.2.5.apk">javlib-forum-v1.2.5.apk</a></li>
            </ul>
        """.trimIndent()
        val parsed = AppUpdater.parseApkAssetFromHtml(html)
        assertEquals(
            "javlib-forum-v1.2.5.apk" to "https://github.com/owner/repo/releases/download/v1.2.5/javlib-forum-v1.2.5.apk",
            parsed
        )
    }

    @Test
    fun `fetchLatestRelease falls back to GitHub web release page on API 403 rate limit`() = runBlocking {
        val mockClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                when {
                    url == "https://api.github.com/repos/owner/repo/releases/latest" -> {
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(403)
                            .message("Forbidden")
                            .body("""{"message":"API rate limit exceeded"}""".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    url == "https://github.com/owner/repo/releases/latest" -> {
                        val redirectedReq = req.newBuilder()
                            .url("https://github.com/owner/repo/releases/tag/v1.2.5")
                            .build()
                        val html = """
                            <html><body>
                              <div class="markdown-body">
                                <h2>v1.2.5</h2>
                                <ul><li>支持速览图左右切换</li></ul>
                              </div>
                            </body></html>
                        """.trimIndent()
                        Response.Builder()
                            .request(redirectedReq)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(html.toResponseBody("text/html".toMediaType()))
                            .build()
                    }
                    url == "https://github.com/owner/repo/releases/expanded_assets/v1.2.5" -> {
                        val assetsHtml = """
                            <ul>
                              <li><a href="/owner/repo/releases/download/v1.2.5/javlib-forum-v1.2.5.apk">javlib-forum-v1.2.5.apk</a></li>
                            </ul>
                        """.trimIndent()
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(assetsHtml.toResponseBody("text/html".toMediaType()))
                            .build()
                    }
                    else -> error("Unexpected URL: $url")
                }
            }
            .build()

        val info = AppUpdater.fetchLatestRelease(httpClient = mockClient, githubRepo = "owner/repo")
        assertNotNull(info)
        info!!
        assertEquals("v1.2.5", info.tagName)
        assertEquals("1.2.5", info.versionName)
        assertEquals("javlib-forum-v1.2.5.apk", info.apkName)
        assertEquals("https://github.com/owner/repo/releases/download/v1.2.5/javlib-forum-v1.2.5.apk", info.apkUrl)
        assertEquals("https://github.com/owner/repo/releases/tag/v1.2.5", info.htmlUrl)
        assertTrue(info.releaseNotes.contains("支持速览图左右切换"))
    }
}
