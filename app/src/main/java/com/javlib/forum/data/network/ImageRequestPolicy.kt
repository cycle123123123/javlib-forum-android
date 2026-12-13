package com.javlib.forum.data.network

import java.net.URI

/**
 * Resolves per-host Referer headers and UA normalization for third-party image CDNs
 * (such as Weibo's sinaimg.cn anti-hotlink protection) without leaking forum Referer
 * or polluting mirror Cloudflare fingerprint.
 */
object ImageRequestPolicy {

    fun extractHost(url: String): String {
        return runCatching { URI(url.trim()).host.orEmpty().lowercase() }.getOrDefault("")
    }

    fun isMirrorHost(url: String, mirrorHost: String): Boolean {
        val host = extractHost(url)
        if (host.isEmpty()) return false
        val mirrorBare = mirrorHost.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .trimEnd('/')
            .removePrefix("www.")
            .lowercase()
        if (mirrorBare.isEmpty()) return false
        return host == mirrorBare || host.endsWith(".$mirrorBare")
    }

    fun refererForUrl(url: String, mirrorHost: String, baseLangUrl: String): String? {
        val host = extractHost(url)
        if (host.isEmpty()) return null
        if (isMirrorHost(url, mirrorHost)) {
            return baseLangUrl
        }
        if (host == "sinaimg.cn" || host.endsWith(".sinaimg.cn") ||
            host == "weibocdn.com" || host.endsWith(".weibocdn.com") ||
            host == "weibo.cn" || host.endsWith(".weibo.cn") ||
            host == "weibo.com" || host.endsWith(".weibo.com")
        ) {
            return "https://weibo.com/"
        }
        return null
    }

    fun externalBrowserUserAgent(defaultUa: String): String {
        return defaultUa
            .replace("; wv)", ")")
            .replace("; wv;", ";")
            .replace("Version/4.0 ", "")
    }
}
