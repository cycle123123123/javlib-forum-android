package com.javlib.forum.ui.screens.topic

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.javlib.forum.BuildConfig
import com.javlib.forum.JavLibApplication
import com.javlib.forum.data.network.ImageRequestPolicy
import java.security.MessageDigest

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
                    private val wvId = Integer.toHexString(System.identityHashCode(this@apply))
                    private var pageStartMs = 0L

                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        if (BuildConfig.DEBUG) {
                            pageStartMs = SystemClock.elapsedRealtime()
                            val safeUrl = url.orEmpty()
                            val host = runCatching { Uri.parse(safeUrl).host }.getOrNull().orEmpty().ifBlank { "unknown" }
                            val digest = shortUrlDigest(safeUrl)
                            Log.d("JavLibForum", "WebView pageStart id=$wvId host=$host urlId=$digest")
                        }
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (BuildConfig.DEBUG) {
                            val elapsedMs = if (pageStartMs > 0L) SystemClock.elapsedRealtime() - pageStartMs else -1L
                            val safeUrl = url.orEmpty()
                            val host = runCatching { Uri.parse(safeUrl).host }.getOrNull().orEmpty().ifBlank { "unknown" }
                            val digest = shortUrlDigest(safeUrl)
                            Log.d(
                                "JavLibForum",
                                "WebView pageFinish(not_first_frame) id=$wvId host=$host urlId=$digest elapsedMs=$elapsedMs"
                            )
                        }
                    }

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

private fun shortUrlDigest(url: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
    return bytes.take(5).joinToString("") { "%02x".format(it) }
}
