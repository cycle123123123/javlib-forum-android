package com.javlib.forum.data.media

import org.junit.Assert.assertEquals
import org.junit.Test

class ImageSaverFormatTest {

    @Test
    fun `detectImageFormat identifies GIF89a, PNG, WEBP, and JPEG magic bytes`() {
        val gif = "GIF89a...".toByteArray(Charsets.US_ASCII)
        assertEquals(DetectedImageFormat("image/gif", "gif"), ImageSaver.detectImageFormat(gif))

        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A)
        assertEquals(DetectedImageFormat("image/png", "png"), ImageSaver.detectImageFormat(png))

        val webp = "RIFF1234WEBP".toByteArray(Charsets.US_ASCII)
        assertEquals(DetectedImageFormat("image/webp", "webp"), ImageSaver.detectImageFormat(webp))

        val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        assertEquals(DetectedImageFormat("image/jpeg", "jpg"), ImageSaver.detectImageFormat(jpg))
    }

    @Test
    fun `detectImageFormat falls back to contentType and url extension`() {
        val unknown = byteArrayOf(1, 2, 3, 4)
        assertEquals(
            DetectedImageFormat("image/gif", "gif"),
            ImageSaver.detectImageFormat(unknown, contentType = "image/gif", url = "https://example.com/a")
        )
        assertEquals(
            DetectedImageFormat("image/png", "png"),
            ImageSaver.detectImageFormat(unknown, contentType = null, url = "https://example.com/pic.png?v=1")
        )
        assertEquals(
            DetectedImageFormat("image/jpeg", "jpg"),
            ImageSaver.detectImageFormat(unknown, contentType = null, url = "https://example.com/file")
        )
    }
}
