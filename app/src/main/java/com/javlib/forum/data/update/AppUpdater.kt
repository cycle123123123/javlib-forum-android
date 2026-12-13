package com.javlib.forum.data.update

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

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

object AppUpdater {
    private const val TAG = "JavLibForum"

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

    suspend fun fetchLatestRelease(httpClient: OkHttpClient, githubRepo: String): ReleaseInfo? =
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
                if (!resp.isSuccessful) {
                    throw IOException("检查更新失败 (HTTP ${resp.code})")
                }
                val body = resp.body?.string().orEmpty()
                parseLatestReleaseJson(body)
            }
        }

    suspend fun downloadApk(
        httpClient: OkHttpClient,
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
}
