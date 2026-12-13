package com.javlib.forum.data.network

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.javlib.forum.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class WebViewHttpResponse(
    val statusCode: Int,
    val finalUrl: String,
    val body: String
)

/**
 * Executes HTTP GET/POST inside a real Activity-attached hidden Android Chromium WebView
 * via window.fetch(..., { credentials: 'include' }).
 * Guarantees identical TLS/JA4 fingerprint and HttpOnly CookieJar with the visible Login/CF WebView.
 */
class WebViewHttpEngine(
    private val appContext: Context,
    private val sessionStore: SessionStore
) {
    private val initMutex = Mutex()
    private val pending = ConcurrentHashMap<String, CompletableDeferred<WebViewHttpResponse>>()

    @Volatile
    private var webView: WebView? = null

    @Volatile
    private var loadedOrigin: String? = null

    @Volatile
    private var expectedOrigin: String? = null

    @Volatile
    private var originReadyDeferred: CompletableDeferred<Unit>? = null

    @SuppressLint("SetJavaScriptEnabled")
    fun configureWebView(wv: WebView): WebView {
        val prev = webView
        if (prev !== wv) {
            loadedOrigin = null
            originReadyDeferred?.completeExceptionally(IOException("WebView 已重建"))
            originReadyDeferred = null
        }
        if (prev != null && prev !== wv) {
            failAllPending("WebView 已重建")
            runCatching {
                prev.stopLoading()
                prev.webViewClient = WebViewClient()
                prev.removeJavascriptInterface("AndroidFetchBridge")
                prev.destroy()
            }
        }
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(wv, true)

        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.loadsImagesAutomatically = false
        wv.settings.blockNetworkImage = true
        wv.settings.allowFileAccess = false
        wv.settings.allowContentAccess = false
        wv.settings.userAgentString = sessionStore.userAgent

        wv.addJavascriptInterface(FetchBridge(), "AndroidFetchBridge")
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (view !== webView) return
                val targetOrigin = expectedOrigin
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "Hidden WebView onPageFinished: $url (expect=$targetOrigin)")
                }
                if (url != null && targetOrigin != null && url.startsWith(targetOrigin, ignoreCase = true)) {
                    loadedOrigin = targetOrigin
                    originReadyDeferred?.complete(Unit)
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (view !== webView) return
                if (request?.isForMainFrame == true) {
                    originReadyDeferred?.completeExceptionally(
                        IOException("页面加载失败: ${error?.description ?: "网络异常"}")
                    )
                }
            }
        }
        webView = wv
        return wv
    }

    private fun failAllPending(reason: String) {
        val keys = pending.keys.toList()
        for (key in keys) {
            pending.remove(key)?.completeExceptionally(IOException(reason))
        }
    }

    fun detachAndDestroy(target: WebView? = null) {
        val current = webView
        if (target != null && current !== target) return
        webView = null
        loadedOrigin = null
        originReadyDeferred?.completeExceptionally(IOException("WebView 已重置"))
        originReadyDeferred = null
        failAllPending("WebView 已重置")
        if (current != null) {
            runCatching {
                current.stopLoading()
                current.webViewClient = WebViewClient()
                current.removeJavascriptInterface("AndroidFetchBridge")
                current.destroy()
            }
        }
    }

    private suspend fun ensureReady(originUrl: String, bootstrapUrl: String) = initMutex.withLock {
        if (webView != null && loadedOrigin == originUrl) return@withLock

        val ready = CompletableDeferred<Unit>()
        withContext(Dispatchers.Main) {
            val wv = webView ?: configureWebView(WebView(appContext))
            expectedOrigin = originUrl
            originReadyDeferred = ready
            wv.settings.userAgentString = sessionStore.userAgent
            Log.d(TAG, "Bootstrapping hidden WebView origin: $bootstrapUrl")
            wv.loadUrl(bootstrapUrl)
        }

        withTimeoutOrNull(15_000L) {
            ready.await()
        } ?: throw IOException("页面初始化超时，请检查网络连接")
    }

    fun resetOrigin() {
        loadedOrigin = null
    }

    suspend fun getLocalStorage(key: String): String? {
        val origin = sessionStore.baseOrigin
        ensureReady(origin, sessionStore.buildUrl("publicgroups.php"))
        val deferred = CompletableDeferred<String?>()
        val jsKey = JSONObject.quote(key)
        withContext(Dispatchers.Main) {
            val wv = webView
            if (wv == null) {
                deferred.complete(null)
            } else {
                wv.evaluateJavascript("(function(){try{return localStorage.getItem($jsKey);}catch(e){return null;}})();") { raw ->
                    val parsed = runCatching {
                        if (raw == null || raw == "null") null
                        else JSONObject("{\"v\":$raw}").optString("v", "")
                    }.getOrNull()
                    deferred.complete(parsed)
                }
            }
        }
        val box = withTimeoutOrNull(5_000L) { ValueBox(deferred.await()) }
            ?: throw IOException("读取本地存储超时")
        return box.value
    }

    suspend fun setLocalStorage(key: String, value: String) {
        val origin = sessionStore.baseOrigin
        ensureReady(origin, sessionStore.buildUrl("publicgroups.php"))
        val jsKey = JSONObject.quote(key)
        val jsVal = JSONObject.quote(value)
        withContext(Dispatchers.Main) {
            webView?.evaluateJavascript(
                "(function(){try{localStorage.setItem($jsKey,$jsVal);}catch(e){}})();",
                null
            )
        }
    }

    suspend fun fetch(
        url: String,
        postForm: Map<String, String>? = null
    ): WebViewHttpResponse {
        try {
            return fetchOnce(url, postForm)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Fetch failed for $url: ${e.message}")
            resetOrigin()
            // A missing response can follow a successful server-side write.
            if (postForm != null) throw e
        }
        return fetchOnce(url)
    }

    private suspend fun fetchOnce(
        url: String,
        postForm: Map<String, String>? = null
    ): WebViewHttpResponse {
        val origin = sessionStore.baseOrigin
        ensureReady(origin, sessionStore.buildUrl("publicgroups.php"))

        val reqId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<WebViewHttpResponse>()
        val encodedBody = postForm?.entries?.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }

        val jsUrl = JSONObject.quote(url)
        val jsReqId = JSONObject.quote(reqId)
        val jsMethod = if (postForm != null) "'POST'" else "'GET'"
        val jsBodyPart = if (encodedBody != null) {
            "headers: { 'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8', 'X-Requested-With': 'XMLHttpRequest', 'Accept': 'application/json, text/javascript, */*; q=0.01' }, body: ${JSONObject.quote(encodedBody)},"
        } else {
            ""
        }

        val script = """
            (function() {
              try {
                fetch($jsUrl, {
                  method: $jsMethod,
                  credentials: 'include',
                  redirect: 'follow',
                  $jsBodyPart
                }).then(function(resp) {
                  return resp.text().then(function(txt) {
                    AndroidFetchBridge.onResult($jsReqId, resp.status, resp.url || $jsUrl, txt);
                  });
                }).catch(function(err) {
                  AndroidFetchBridge.onError($jsReqId, String(err));
                });
              } catch (e) {
                AndroidFetchBridge.onError($jsReqId, String(e));
              }
            })();
        """.trimIndent()

        pending[reqId] = deferred
        return try {
            withContext(Dispatchers.Main) {
                val wv = webView ?: throw IOException("WebView 未初始化")
                wv.evaluateJavascript(script, null)
            }
            val res = try {
                withTimeoutOrNull(20_000L) {
                    deferred.await()
                } ?: throw IOException("网络请求超时，请检查代理或节点连接")
            } catch (e: IOException) {
                if (postForm == null) throw e
                throw IOException("未收到服务器确认。请先查看操作结果，再决定是否重新提交", e)
            }
            if (BuildConfig.DEBUG) {
                val titleMatch = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                    .find(res.body)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                val textPreview = res.body
                    .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), " ")
                    .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), " ")
                    .replace(Regex("<[^>]+>"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                    .take(220)
                Log.d(TAG, "Fetch done: status=${res.statusCode}, url=${res.finalUrl}, len=${res.body.length}, title=[$titleMatch], text=[$textPreview]")
            }
            res
        } finally {
            pending.remove(reqId)
        }
    }

    private inner class FetchBridge {
        @JavascriptInterface
        fun onResult(requestId: String, statusCode: Int, finalUrl: String, body: String) {
            pending.remove(requestId)?.complete(
                WebViewHttpResponse(
                    statusCode = statusCode,
                    finalUrl = finalUrl,
                    body = body
                )
            )
        }

        @JavascriptInterface
        fun onError(requestId: String, error: String) {
            Log.w(TAG, "Fetch error: $error")
            pending.remove(requestId)?.completeExceptionally(IOException("网络请求异常: $error"))
        }
    }

    private class ValueBox<T>(val value: T)

    companion object {
        private const val TAG = "JavLibForum"
    }
}
