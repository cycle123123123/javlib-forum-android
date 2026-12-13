package com.javlib.forum.data.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageRequestPolicyTest {

    @Test
    fun `refererForUrl attaches mirror referer only for mirror host and subdomains`() {
        val baseLang = "https://www.f101w.com/cn/"
        assertEquals(
            baseLang,
            ImageRequestPolicy.refererForUrl("https://www.f101w.com/uploads/a.jpg", "www.f101w.com", baseLang)
        )
        assertEquals(
            baseLang,
            ImageRequestPolicy.refererForUrl("https://img.f101w.com/a.gif", "www.f101w.com", baseLang)
        )
        assertNull(
            ImageRequestPolicy.refererForUrl("https://i.imgur.com/test.gif", "www.f101w.com", baseLang)
        )
    }

    @Test
    fun `refererForUrl attaches weibo referer for sinaimg and weibo hosts`() {
        val baseLang = "https://www.f101w.com/cn/"
        assertEquals(
            "https://weibo.com/",
            ImageRequestPolicy.refererForUrl("https://wx1.sinaimg.cn/mw690/abc.jpg", "www.f101w.com", baseLang)
        )
        assertEquals(
            "https://weibo.com/",
            ImageRequestPolicy.refererForUrl("https://tvax2.sinaimg.cn/large/xyz.gif", "www.f101w.com", baseLang)
        )
        assertEquals(
            "https://weibo.com/",
            ImageRequestPolicy.refererForUrl("https://f.video.weibocdn.com/foo.mp4", "www.f101w.com", baseLang)
        )
        assertEquals(
            "https://weibo.com/",
            ImageRequestPolicy.refererForUrl("https://m.weibo.cn/detail/12345", "www.f101w.com", baseLang)
        )
    }

    @Test
    fun `externalBrowserUserAgent strips Android WebView wv token`() {
        val wvUa = "Mozilla/5.0 (Linux; Android 14; Pixel 8; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/126.0.0.0 Mobile Safari/537.36"
        val cleaned = ImageRequestPolicy.externalBrowserUserAgent(wvUa)
        assertFalse(cleaned.contains("; wv"))
        assertFalse(cleaned.contains("Version/4.0 "))
        assertTrue(cleaned.contains("Chrome/126.0.0.0"))
    }
}
