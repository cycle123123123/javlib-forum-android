package com.javlib.forum.ui.screens.topic

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.javlib.forum.JavLibApplication
import com.javlib.forum.data.network.ImageRequestPolicy

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun InlineWebViewImage(
    url: String,
    modifier: Modifier = Modifier,
    backgroundColor: Int = android.graphics.Color.parseColor("#F2F2F7")
) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            val sessionStore = (ctx.applicationContext as JavLibApplication).sessionStore
            val isMirror = ImageRequestPolicy.isMirrorHost(url, sessionStore.mirrorHost)
            WebView(ctx).apply {
                // Explicit MATCH_PARENT prevents Chromium WebView wrap_content mode (which forces 100vh = 0px)
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                cm.setAcceptThirdPartyCookies(this, true)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                settings.mediaPlaybackRequiresUserGesture = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                settings.builtInZoomControls = false
                settings.displayZoomControls = false
                settings.userAgentString = if (isMirror) {
                    sessionStore.userAgent
                } else {
                    ImageRequestPolicy.externalBrowserUserAgent(sessionStore.userAgent)
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val scheme = request?.url?.scheme?.lowercase().orEmpty()
                        return scheme != "http" && scheme != "https"
                    }
                }
                setBackgroundColor(backgroundColor)
            }
        },
        update = { wv ->
            if (wv.tag != url) {
                wv.tag = url
                val sessionStore = (wv.context.applicationContext as JavLibApplication).sessionStore
                val isMirror = ImageRequestPolicy.isMirrorHost(url, sessionStore.mirrorHost)
                wv.settings.userAgentString = if (isMirror) {
                    sessionStore.userAgent
                } else {
                    ImageRequestPolicy.externalBrowserUserAgent(sessionStore.userAgent)
                }
                val referer = ImageRequestPolicy.refererForUrl(
                    url = url,
                    mirrorHost = sessionStore.mirrorHost,
                    baseLangUrl = sessionStore.baseLangUrl
                )
                if (referer != null) {
                    wv.loadUrl(url, mapOf("Referer" to referer))
                } else {
                    wv.loadUrl(url)
                }
            }
        },
        onRelease = { wv ->
            runCatching {
                wv.stopLoading()
                wv.loadUrl("about:blank")
                wv.destroy()
            }
        }
    )
}
