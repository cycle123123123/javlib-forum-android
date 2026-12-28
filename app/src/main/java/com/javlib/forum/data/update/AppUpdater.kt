package com.javlib.forum.data.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val apkUrl: String,
    val apkName: String,
    val apkSizeBytes: Long,
    val htmlUrl: String
)

data class RootInstallResult(
    val success: Boolean,
    val output: String
)

internal data class ParsedApkMetadata(
    val packageName: String,
    val versionCode: Long,
    val certDigests: Set<String>
)

data class ApkVerificationResult(
    val valid: Boolean,
    val errorMessage: String? = null
)

object AppUpdater {
    private const val TAG = "JavLibForum"

    val updaterHttpClient: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(CookieJar.NO_COOKIES)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun normalizeVersion(version: String): List<Int> {
        val cleaned = version.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
        if (cleaned.isEmpty()) return emptyList()
        return cleaned.split('.').map { seg ->
            seg.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        }
    }

    fun isNewerVersion(remoteVersion: String, currentVersion: String): Boolean {
        val r = normalizeVersion(remoteVersion)
        val c = normalizeVersion(currentVersion)
        if (r.isEmpty()) return false
        val maxLen = maxOf(r.size, c.size)
        for (i in 0 until maxLen) {
            val rv = r.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        return false
    }

    fun parseLatestReleaseJson(jsonBody: String): ReleaseInfo? {
        val root = runCatching { JSONObject(jsonBody) }.getOrNull() ?: return null
        val tagName = root.optString("tag_name", "").trim()
        if (tagName.isEmpty()) return null
        val versionName = tagName.removePrefix("v").removePrefix("V").trim()
        val releaseNotes = root.optString("body", "").trim()
        val htmlUrl = root.optString("html_url", "").trim()

        val assets = root.optJSONArray("assets") ?: return null
        var apkUrl = ""
        var apkName = ""
        var apkSize = 0L
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name", "").trim()
            val url = asset.optString("browser_download_url", "").trim()
            if (name.endsWith(".apk", ignoreCase = true) && url.isNotEmpty()) {
                apkUrl = url
                apkName = name
                apkSize = asset.optLong("size", 0L).coerceAtLeast(0L)
                break
            }
        }
        if (apkUrl.isEmpty()) return null

        return ReleaseInfo(
            tagName = tagName,
            versionName = versionName,
            releaseNotes = releaseNotes,
            apkUrl = apkUrl,
            apkName = apkName,
            apkSizeBytes = apkSize,
            htmlUrl = htmlUrl
        )
    }

    suspend fun fetchLatestRelease(
        httpClient: OkHttpClient = updaterHttpClient,
        githubRepo: String
    ): ReleaseInfo? =
        withContext(Dispatchers.IO) {
            val repo = githubRepo.trim().trim('/')
            if (repo.isEmpty() || !repo.contains('/')) {
                throw IOException("GitHub 仓库格式无效（应为 owner/repo）")
            }
            val url = "https://api.github.com/repos/$repo/releases/latest"
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "JAVLibForum-Android")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 404) {
                    return@withContext null
                }
                if (resp.code == 403 || resp.code == 429) {
                    runCatching {
                        Log.w(TAG, "GitHub API returned HTTP ${resp.code}, falling back to web release page")
                    }
                    return@withContext fetchLatestReleaseFromWeb(httpClient, repo)
                }
                if (!resp.isSuccessful) {
                    throw IOException("检查更新失败 (HTTP ${resp.code})")
                }
                val body = resp.body?.string().orEmpty()
                parseLatestReleaseJson(body)
            }
        }

    internal fun extractTagFromReleaseUrl(url: String): String? {
        val marker = "/releases/tag/"
        val idx = url.indexOf(marker)
        if (idx < 0) return null
        val rawTag = url.substring(idx + marker.length)
            .substringBefore('?')
            .substringBefore('#')
            .trim('/')
            .trim()
        if (rawTag.isEmpty()) return null
        return runCatching { URLDecoder.decode(rawTag, "UTF-8") }.getOrDefault(rawTag).trim()
            .takeIf { it.isNotEmpty() }
    }

    internal fun parseApkAssetFromHtml(html: String): Pair<String, String>? {
        if (html.isBlank()) return null
        val doc = Jsoup.parse(html, "https://github.com")
        for (link in doc.select("a[href]")) {
            val href = link.attr("href").trim()
            if (href.isEmpty()) continue
            val pathOnly = href.substringBefore('?').substringBefore('#')
            if (!pathOnly.contains("/releases/download/") || !pathOnly.endsWith(".apk", ignoreCase = true)) {
                continue
            }
            val fullUrl = when {
                href.startsWith("https://", ignoreCase = true) ||
                    href.startsWith("http://", ignoreCase = true) -> href
                href.startsWith("/") -> "https://github.com$href"
                else -> "https://github.com/$href"
            }
            val rawName = pathOnly.substringAfterLast('/')
            val apkName = runCatching { URLDecoder.decode(rawName, "UTF-8") }.getOrDefault(rawName)
                .ifBlank { "update.apk" }
            return apkName to fullUrl
        }
        return null
    }

    internal fun parseReleaseNotesFromHtml(html: String): String {
        if (html.isBlank()) return ""
        val body = Jsoup.parse(html).selectFirst(".markdown-body") ?: return ""
        val lines = mutableListOf<String>()
        val blocks = body.select("p, li, h1, h2, h3, h4")
        if (blocks.isNotEmpty()) {
            for (el in blocks) {
                val text = el.text().trim()
                if (text.isEmpty()) continue
                if (el.tagName().equals("li", ignoreCase = true)) {
                    lines.add("- $text")
                } else {
                    lines.add(text)
                }
            }
        }
        return if (lines.isNotEmpty()) lines.joinToString("\n") else body.text().trim()
    }

    private fun fetchLatestReleaseFromWeb(
        httpClient: OkHttpClient,
        repo: String
    ): ReleaseInfo? {
        val latestWebUrl = "https://github.com/$repo/releases/latest"
        val latestReq = Request.Builder()
            .url(latestWebUrl)
            .header("Accept", "text/html,application/xhtml+xml")
            .header("User-Agent", "JAVLibForum-Android")
            .get()
            .build()

        val (finalUrl, releaseHtml) = httpClient.newCall(latestReq).execute().use { resp ->
            if (resp.code == 404) return null
            if (!resp.isSuccessful) {
                throw IOException("检查更新失败 (备用线路 HTTP ${resp.code})")
            }
            resp.request.url.toString() to resp.body?.string().orEmpty()
        }

        val tagName = extractTagFromReleaseUrl(finalUrl) ?: return null
        val versionName = tagName.removePrefix("v").removePrefix("V").trim()
        val releaseNotes = parseReleaseNotesFromHtml(releaseHtml)

        var apkAsset = parseApkAssetFromHtml(releaseHtml)
        if (apkAsset == null) {
            val encodedTag = URLEncoder.encode(tagName, "UTF-8").replace("+", "%20")
            val assetsUrl = "https://github.com/$repo/releases/expanded_assets/$encodedTag"
            val assetsReq = Request.Builder()
                .url(assetsUrl)
                .header("Accept", "text/html,application/xhtml+xml")
                .header("User-Agent", "JAVLibForum-Android")
                .get()
                .build()
            val assetsHtml = httpClient.newCall(assetsReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("获取安装包信息失败 (HTTP ${resp.code})")
                }
                resp.body?.string().orEmpty()
            }
            apkAsset = parseApkAssetFromHtml(assetsHtml)
        }

        val (apkName, apkUrl) = apkAsset ?: return null
        return ReleaseInfo(
            tagName = tagName,
            versionName = versionName,
            releaseNotes = releaseNotes,
            apkUrl = apkUrl,
            apkName = apkName,
            apkSizeBytes = 0L,
            htmlUrl = finalUrl
        )
    }

    suspend fun downloadApk(
        httpClient: OkHttpClient = updaterHttpClient,
        apkUrl: String,
        destFile: File,
        onProgress: (Long, Long) -> Unit
    ): File = withContext(Dispatchers.IO) {
        destFile.parentFile?.mkdirs()
        if (destFile.exists()) {
            destFile.delete()
        }
        val req = Request.Builder()
            .url(apkUrl)
            .header("User-Agent", "JAVLibForum-Android")
            .get()
            .build()
        try {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("下载安装包失败 (HTTP ${resp.code})")
                }
                val body = resp.body ?: throw IOException("下载响应为空")
                val totalBytes = body.contentLength().coerceAtLeast(0L)
                var downloaded = 0L
                body.byteStream().use { input ->
                    FileOutputStream(destFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            onProgress(downloaded, totalBytes)
                        }
                        output.flush()
                    }
                }
            }
            destFile
        } catch (t: Throwable) {
            runCatching { if (destFile.exists()) destFile.delete() }
            throw t
        }
    }

    suspend fun installApkWithRoot(
        apkFile: File,
        launchComponent: String = "com.javlib.forum/.MainActivity"
    ): RootInstallResult = withContext(Dispatchers.IO) {
        if (!apkFile.exists() || apkFile.length() <= 0L) {
            return@withContext RootInstallResult(false, "安装包文件不存在")
        }
        val escapedPath = apkFile.absolutePath.replace("'", "'\\''")
        val size = apkFile.length()
        val cmd = """
            cat '$escapedPath' | pm install -r -S $size
            rc=${'$'}?
            if [ ${'$'}rc -eq 0 ]; then
              (sleep 1; am start -n $launchComponent) </dev/null >/dev/null 2>&1 &
            fi
            exit ${'$'}rc
        """.trimIndent() + "\n"

        runCatching {
            val process = ProcessBuilder("su")
                .redirectErrorStream(true)
                .start()
            process.outputStream.bufferedWriter().use { writer ->
                writer.write(cmd)
                writer.flush()
            }
            val output = process.inputStream.bufferedReader().readText().trim()
            val exitCode = process.waitFor()
            Log.d(TAG, "Root pm install exit=$exitCode output=$output")
            val ok = exitCode == 0 && output.contains("Success", ignoreCase = true)
            RootInstallResult(ok, output.ifBlank { "exit=$exitCode" })
        }.getOrElse { err ->
            Log.w(TAG, "Root install failed: ${err.message}", err)
            RootInstallResult(false, err.message ?: "无法获取 Root 权限")
        }
    }

    fun installApkWithSystemInstaller(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    internal fun validateApkMetadata(
        expectedPackageName: String,
        installedVersionCode: Long,
        installedCertDigests: Set<String>,
        archive: ParsedApkMetadata?
    ): ApkVerificationResult {
        if (archive == null || archive.packageName.isBlank()) {
            return ApkVerificationResult(false, "安装包解析失败，文件可能已损坏")
        }
        if (archive.packageName != expectedPackageName) {
            return ApkVerificationResult(false, "安装包包名不匹配 (${archive.packageName})")
        }
        if (installedCertDigests.isEmpty()) {
            return ApkVerificationResult(false, "无法获取当前应用签名证书")
        }
        if (archive.certDigests.isEmpty()) {
            return ApkVerificationResult(false, "安装包缺少有效签名证书")
        }
        if (archive.certDigests != installedCertDigests) {
            return ApkVerificationResult(false, "安装包签名与当前应用不一致，已拒绝安装")
        }
        if (archive.versionCode < installedVersionCode) {
            return ApkVerificationResult(
                false,
                "禁止降级安装：安装包版本 (${archive.versionCode}) 低于当前版本 ($installedVersionCode)"
            )
        }
        return ApkVerificationResult(true)
    }

    suspend fun verifyDownloadedApk(context: Context, apkFile: File): ApkVerificationResult =
        withContext(Dispatchers.IO) {
            if (!apkFile.exists() || apkFile.length() <= 0L) {
                return@withContext ApkVerificationResult(false, "安装包文件不存在或为空")
            }
            runCatching {
                val pm = context.packageManager
                val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    PackageManager.GET_SIGNING_CERTIFICATES
                } else {
                    @Suppress("DEPRECATION")
                    PackageManager.GET_SIGNATURES
                }

                val installedInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(
                        context.packageName,
                        PackageManager.PackageInfoFlags.of(flags.toLong())
                    )
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(context.packageName, flags)
                }

                val archiveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageArchiveInfo(
                        apkFile.absolutePath,
                        PackageManager.PackageInfoFlags.of(flags.toLong())
                    )
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
                }

                val installedVersionCode = extractVersionCode(installedInfo)
                val installedCerts = extractCertDigests(installedInfo)
                val parsedArchive = archiveInfo?.let { info ->
                    ParsedApkMetadata(
                        packageName = info.packageName.orEmpty(),
                        versionCode = extractVersionCode(info),
                        certDigests = extractCertDigests(info)
                    )
                }
                validateApkMetadata(
                    expectedPackageName = context.packageName,
                    installedVersionCode = installedVersionCode,
                    installedCertDigests = installedCerts,
                    archive = parsedArchive
                )
            }.getOrElse { err ->
                Log.w(TAG, "verifyDownloadedApk failed: ${err.message}", err)
                ApkVerificationResult(false, "安装包校验失败：${err.message ?: "无法读取签名或版本信息"}")
            }
        }

    private fun extractVersionCode(info: PackageInfo): Long {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
    }

    private fun extractCertDigests(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }
        if (signatures == null || signatures.isEmpty()) return emptySet()
        return digestSigningCertificates(signatures.map { it.toByteArray() })
    }

    internal fun digestSigningCertificates(certBytesList: List<ByteArray>): Set<String> {
        if (certBytesList.isEmpty()) return emptySet()
        return certBytesList.map { bytes ->
            require(bytes.isNotEmpty()) { "签名证书内容为空" }
            sha256Hex(bytes)
        }.toSet()
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
