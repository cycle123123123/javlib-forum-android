package com.javlib.forum.ui.screens

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import com.javlib.forum.BuildConfig
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.javlib.forum.data.network.ImageRequestPolicy
import com.javlib.forum.data.network.SessionStore
import com.javlib.forum.data.session.WebViewTask
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosHairline
import org.json.JSONObject

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebViewModalScreen(
    task: WebViewTask,
    sessionStore: SessionStore,
    onClose: (message: String?, capturedAccountHtml: String?, finalUrl: String?) -> Unit
) {
    val context = LocalContext.current
    var progress by remember { mutableIntStateOf(0) }
    var currentTitle by remember { mutableStateOf(task.title) }
    var currentUrl by remember { mutableStateOf(task.url) }
    var injected by remember { mutableStateOf(false) }
    var autoClosed by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var customView by remember { mutableStateOf<View?>(null) }
    var customViewCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }

    val isMirrorTask = remember(task.url, sessionStore.mirrorHost) {
        ImageRequestPolicy.isMirrorHost(task.url, sessionStore.mirrorHost)
    }

    fun syncMirrorCookiesIfNeeded(url: String, runtimeUa: String? = null) {
        if (ImageRequestPolicy.isMirrorHost(url, sessionStore.mirrorHost)) {
            sessionStore.syncFromWebView(runtimeUa)
        }
    }

    fun dismissCustomView() {
        val cb = customViewCallback
        customView = null
        customViewCallback = null
        runCatching { cb?.onCustomViewHidden() }
    }

    BackHandler(enabled = customView != null || canGoBack) {
        when {
            customView != null -> dismissCustomView()
            webViewRef?.canGoBack() == true -> webViewRef?.goBack()
            else -> {
                canGoBack = false
                syncMirrorCookiesIfNeeded(currentUrl)
                onClose(null, null, currentUrl)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(IosColors.Background)
                .statusBarsPadding()
        ) {
            // iOS Modal Navigation Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(IosColors.Glass)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "关闭",
                    color = IosColors.Muted,
                    fontSize = 15.sp,
                    modifier = Modifier.clickable {
                        dismissCustomView()
                        syncMirrorCookiesIfNeeded(currentUrl)
                        onClose(null, null, currentUrl)
                    }
                )
                Text(
                    text = currentTitle,
                    color = IosColors.Label,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp)
                )
                Text(
                    text = "完成",
                    color = IosColors.Blue,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable {
                        dismissCustomView()
                        syncMirrorCookiesIfNeeded(currentUrl)
                        onClose(
                            if (isMirrorTask) "已同步当前 Cookie" else null,
                            null,
                            currentUrl
                        )
                    }
                )
            }

            // Helper banner
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(IosColors.BlueSoft)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = task.subtitle,
                    color = IosColors.Blue,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
                if (!task.autoCloseOnLogin && !task.autoCloseOnCloudflarePass) {
                    Text(
                        text = "系统浏览器 ›",
                        color = IosColors.Blue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .padding(start = 10.dp)
                            .clickable {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl)).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                    )
                                }
                            }
                    )
                }
            }

            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth(),
                    color = IosColors.Blue,
                    trackColor = IosColors.Background
                )
            } else {
                IosHairline()
            }

            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        webViewRef = this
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
                        settings.javaScriptCanOpenWindowsAutomatically = true
                        settings.setSupportMultipleWindows(false)
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        settings.userAgentString = if (isMirrorTask) {
                            sessionStore.userAgent
                        } else {
                            ImageRequestPolicy.externalBrowserUserAgent(sessionStore.userAgent)
                        }

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                            }

                            override fun onReceivedTitle(view: WebView?, title: String?) {
                                if (!title.isNullOrBlank()) {
                                    currentTitle = title.take(24)
                                }
                            }

                            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                                if (view == null) {
                                    callback?.onCustomViewHidden()
                                    return
                                }
                                if (customView != null) {
                                    customViewCallback?.onCustomViewHidden()
                                }
                                customView = view
                                customViewCallback = callback
                            }

                            override fun onHideCustomView() {
                                dismissCustomView()
                            }

                            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                if (BuildConfig.DEBUG && consoleMessage != null) {
                                    Log.d(
                                        "JavLibForum",
                                        "WebModal console [${consoleMessage.messageLevel()}]: ${consoleMessage.message()} (${consoleMessage.sourceId()}:${consoleMessage.lineNumber()})"
                                    )
                                }
                                return super.onConsoleMessage(consoleMessage)
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val targetUri = request?.url ?: return false
                                val scheme = targetUri.scheme?.lowercase().orEmpty()
                                if (scheme != "http" && scheme != "https") {
                                    // Block sinaweibo://, weibo://, intent:// etc. so WebView stays on-page
                                    return true
                                }
                                val targetUrl = targetUri.toString()
                                if (request.isForMainFrame) {
                                    val existingReferer = request.requestHeaders?.entries
                                        ?.firstOrNull { it.key.equals("Referer", ignoreCase = true) }
                                        ?.value
                                    val neededReferer = ImageRequestPolicy.refererForUrl(
                                        url = targetUrl,
                                        mirrorHost = sessionStore.mirrorHost,
                                        baseLangUrl = sessionStore.baseLangUrl
                                    )
                                    if (existingReferer.isNullOrBlank() && neededReferer != null) {
                                        view?.loadUrl(targetUrl, mapOf("Referer" to neededReferer))
                                        return true
                                    }
                                }
                                return false
                            }

                            override fun onReceivedHttpError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                errorResponse: WebResourceResponse?
                            ) {
                                super.onReceivedHttpError(view, request, errorResponse)
                                if (BuildConfig.DEBUG) {
                                    Log.w(
                                        "JavLibForum",
                                        "WebModal HTTP ${errorResponse?.statusCode} main=${request?.isForMainFrame} url=${request?.url} referer=${request?.requestHeaders?.get("Referer")}"
                                    )
                                }
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                super.onReceivedError(view, request, error)
                                if (BuildConfig.DEBUG) {
                                    Log.w(
                                        "JavLibForum",
                                        "WebModal ERR ${error?.errorCode} ${error?.description} main=${request?.isForMainFrame} url=${request?.url}"
                                    )
                                }
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                super.onPageStarted(view, url, favicon)
                                if (!url.isNullOrBlank()) {
                                    currentUrl = url
                                }
                                canGoBack = view?.canGoBack() == true
                            }

                            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                super.doUpdateVisitedHistory(view, url, isReload)
                                if (!url.isNullOrBlank()) {
                                    currentUrl = url
                                }
                                canGoBack = view?.canGoBack() == true
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                val loadedUrl = url ?: task.url
                                currentUrl = loadedUrl
                                canGoBack = view?.canGoBack() == true
                                syncMirrorCookiesIfNeeded(
                                    url = loadedUrl,
                                    runtimeUa = if (isMirrorTask) view?.settings?.userAgentString else null
                                )

                                if (ImageRequestPolicy.isMirrorHost(loadedUrl, sessionStore.mirrorHost)) {
                                    val viewportFixJs = """
                                        (function() {
                                          var head = document.head || document.documentElement;
                                          if (head && !document.querySelector('meta[name="viewport"]')) {
                                            var meta = document.createElement('meta');
                                            meta.name = 'viewport';
                                            meta.content = 'width=1024';
                                            head.appendChild(meta);
                                          }
                                          if (head && !document.getElementById('javlib-mobile-fit')) {
                                            var style = document.createElement('style');
                                            style.id = 'javlib-mobile-fit';
                                            style.textContent = 'html, body { max-width: 100%; overflow-x: auto; } table.over18, div.warning, #over18 { max-width: 96vw !important; box-sizing: border-box !important; overflow-x: auto !important; }';
                                            head.appendChild(style);
                                          }
                                        })();
                                    """.trimIndent()
                                    view?.evaluateJavascript(viewportFixJs, null)
                                }

                                val js = task.autoFillJs
                                if (!js.isNullOrBlank() && !injected) {
                                    injected = true
                                    view?.evaluateJavascript(js, null)
                                }

                                if (!autoClosed && (task.autoCloseOnLogin || task.autoCloseOnCloudflarePass)) {
                                    val probeJs = """
                                        (function() {
                                          var t = document.title || '';
                                          var isCf = /Just a moment|请稍候|正在进行安全验证/i.test(t) ||
                                                     !!document.querySelector('#challenge-running, #cf-wrapper');
                                          var hasLogout = !!document.querySelector('a[href*="logout.php"]');
                                          var hasForum = !!document.querySelector('#rightcolumn, table.pubgroup, #publicposts');
                                          var html = hasLogout ? document.documentElement.outerHTML : '';
                                          return JSON.stringify({
                                            isCf: isCf,
                                            hasLogout: hasLogout,
                                            hasForum: hasForum,
                                            html: html
                                          });
                                        })();
                                    """.trimIndent()
                                    view?.evaluateJavascript(probeJs) { raw ->
                                        try {
                                            val unquoted = JSONObject("{\"v\":$raw}").getString("v")
                                            val obj = JSONObject(unquoted)
                                            val isCf = obj.optBoolean("isCf", false)
                                            val isLoggedIn = obj.optBoolean("hasLogout", false)
                                            val hasPage = obj.optBoolean("hasForum", false)
                                            val capturedHtml = obj.optString("html", "").ifBlank { null }

                                            Log.d("JavLibForum", "Modal probe url=$loadedUrl isCf=$isCf loggedIn=$isLoggedIn hasPage=$hasPage")

                                            if (!isCf && !autoClosed) {
                                                if (task.autoCloseOnLogin && isLoggedIn) {
                                                    autoClosed = true
                                                    onClose("登录成功，已自动同步会话", capturedHtml, loadedUrl)
                                                } else if (task.autoCloseOnCloudflarePass && hasPage) {
                                                    autoClosed = true
                                                    onClose("安全验证已通过，Cookie 已同步", capturedHtml, loadedUrl)
                                                }
                                            }
                                        } catch (e: Exception) {
                                            Log.w("JavLibForum", "Probe parse error: ${e.message}")
                                        }
                                    }
                                }
                            }
                        }

                        if (isMirrorTask) {
                            cm.setCookie(sessionStore.baseOrigin, "over18=18; Path=/")
                            cm.flush()
                        }
                        val initialReferer = ImageRequestPolicy.refererForUrl(
                            url = task.url,
                            mirrorHost = sessionStore.mirrorHost,
                            baseLangUrl = sessionStore.baseLangUrl
                        )
                        if (initialReferer != null) {
                            loadUrl(task.url, mapOf("Referer" to initialReferer))
                        } else {
                            loadUrl(task.url)
                        }
                    }
                },
                onRelease = { wv ->
                    dismissCustomView()
                    if (webViewRef === wv) webViewRef = null
                    runCatching {
                        wv.stopLoading()
                        wv.loadUrl("about:blank")
                        wv.destroy()
                    }
                }
            )
        }

        // Fullscreen HTML5 video / media overlay (e.g. Weibo LivePhoto / video player)
        val activeCustomView = customView
        if (activeCustomView != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            (activeCustomView.parent as? ViewGroup)?.removeView(activeCustomView)
                            addView(
                                activeCustomView,
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            )
                        }
                    },
                    onRelease = { container ->
                        container.removeAllViews()
                    }
                )
            }
        }
    }
}
