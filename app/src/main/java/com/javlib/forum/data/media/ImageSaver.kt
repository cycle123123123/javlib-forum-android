package com.javlib.forum.data.media

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import coil.Coil
import coil.annotation.ExperimentalCoilApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream

data class DetectedImageFormat(
    val mimeType: String,
    val extension: String
)

object ImageSaver {

    fun detectImageFormat(
        bytes: ByteArray,
        contentType: String? = null,
        url: String = ""
    ): DetectedImageFormat {
        if (bytes.size >= 6) {
            val head6 = String(bytes, 0, 6, Charsets.US_ASCII)
            if (head6 == "GIF87a" || head6 == "GIF89a") {
                return DetectedImageFormat("image/gif", "gif")
            }
        }
        if (bytes.size >= 4 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
        ) {
            return DetectedImageFormat("image/png", "png")
        }
        if (bytes.size >= 12 &&
            String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP"
        ) {
            return DetectedImageFormat("image/webp", "webp")
        }
        if (bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
        ) {
            return DetectedImageFormat("image/jpeg", "jpg")
        }

        val ct = contentType.orEmpty().lowercase()
        return when {
            ct.contains("gif") -> DetectedImageFormat("image/gif", "gif")
            ct.contains("png") -> DetectedImageFormat("image/png", "png")
            ct.contains("webp") -> DetectedImageFormat("image/webp", "webp")
            ct.contains("jpeg") || ct.contains("jpg") -> DetectedImageFormat("image/jpeg", "jpg")
            url.contains(".gif", ignoreCase = true) -> DetectedImageFormat("image/gif", "gif")
            url.contains(".png", ignoreCase = true) -> DetectedImageFormat("image/png", "png")
            url.contains(".webp", ignoreCase = true) -> DetectedImageFormat("image/webp", "webp")
            else -> DetectedImageFormat("image/jpeg", "jpg")
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    suspend fun saveToGallery(
        context: Context,
        imageUrl: String,
        httpClient: OkHttpClient
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val diskCache = runCatching { Coil.imageLoader(context).diskCache }.getOrNull()
            diskCache?.openSnapshot(imageUrl)?.use { snapshot ->
                val file = snapshot.data.toFile()
                if (file.isFile && file.length() > 0L) {
                    return@runCatching file.inputStream().use { saveImage(context, it, null, imageUrl) }
                }
            }

            val request = Request.Builder().url(imageUrl).build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("下载失败 (HTTP ${response.code})")
                val body = response.body ?: throw IOException("响应内容为空")
                saveImage(context, body.byteStream(), response.header("Content-Type"), imageUrl)
            }
        }
    }

    private fun saveImage(context: Context, input: InputStream, contentType: String?, imageUrl: String): String {
        val source = input.buffered()
        source.mark(12)
        val header = ByteArray(12)
        var count = 0
        while (count < header.size) {
            val read = source.read(header, count, header.size - count)
            if (read == -1) break
            count += read
        }
        source.reset()
        if (count == 0) throw IOException("图片数据为空")
        if (contentType?.startsWith("text/", ignoreCase = true) == true ||
            String(header, 0, count, Charsets.US_ASCII).trimStart().startsWith("<")
        ) throw IOException("服务器未返回图片")
        val format = detectImageFormat(header.copyOf(count), contentType, imageUrl)
        val fileName = "javlib_${System.currentTimeMillis()}.${format.extension}"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, format.mimeType)
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/JAVLibForum"
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("无法创建相册文件")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    source.copyTo(out)
                } ?: throw IOException("无法写入相册")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            val appDir = File(picturesDir, "JAVLibForum")
            if (!appDir.exists() && !appDir.mkdirs()) {
                throw IOException("无法创建 Pictures/JAVLibForum 目录")
            }
            val outFile = File(appDir, fileName)
            try {
                outFile.outputStream().use { source.copyTo(it) }
            } catch (e: Exception) {
                outFile.delete()
                throw e
            }
            MediaScannerConnection.scanFile(
                context,
                arrayOf(outFile.absolutePath),
                arrayOf(format.mimeType),
                null
            )
        }

        return "已保存 ${format.extension.uppercase()} 到相册 ($fileName)"
    }
}
