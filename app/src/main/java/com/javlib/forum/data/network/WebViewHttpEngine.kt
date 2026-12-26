package com.javlib.forum.data.network

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.util.Log
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.javlib.forum.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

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
    private val sessionStore: SessionStore
) {
    private class PendingRequest(
        val isRead: Boolean,
        val response: CompletableDeferred<WebViewHttpResponse>
    )

    private val pending = ConcurrentHashMap<String, PendingRequest>()

    private val session = AtomicLong()

    private val attachedView = MutableStateFlow<WebView?>(null)
    private val webView: WebView? get() = attachedView.value

    private val originLoad = AtomicReference<WebViewOriginLoad?>()
    private val initialBoardsAvailable = AtomicBoolean(true)

    @SuppressLint("SetJavaScriptEnabled")
    fun configureWebView(wv: WebView): WebView {
        val prev = webView
        if (prev !== wv) {
            originLoad.getAndSet(null)?.fail(WebViewRecreatedException())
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
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                val load = originLoad.get() ?: return
                if (view !== webView) return
                if (url != load.bootstrapUrl) load.canReuseBoardsPage = false
                if (load.isSameOrigin(url)) load.started = true
            }

            override fun onPageCommitVisible(view: WebView, url: String) {
                super.onPageCommitVisible(view, url)
                val load = originLoad.get() ?: return
                if (view === webView && load.bootstrapUrl == url) {
                    probeForumReadiness(view, load)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                val load = originLoad.get() ?: return
                if (view != null && view === webView && load.started &&
                    url == view.url && load.isSameOrigin(url)
                ) {
                    load.finish()
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                val load = originLoad.get() ?: return
                if (view === webView && request?.isForMainFrame == true &&
                    (request.url.toString() == view?.url || request.url.toString() == load.bootstrapUrl)
                ) {
                    invalidate(load, OriginUnavailableException("页面加载失败: ${error?.description ?: "网络异常"}"))
                }
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse
            ) {
                super.onReceivedHttpError(view, request, errorResponse)
                if (view === webView && request.isForMainFrame) {
                    originLoad.get()?.canReuseBoardsPage = false
                }
            }
        }
        attachedView.value = wv
        return wv
    }

    private fun probeForumReadiness(view: WebView, load: WebViewOriginLoad, remainingChecks: Int = 31) {
        if (remainingChecks <= 0 || load.forumReadReady.isCompleted ||
            view !== webView || originLoad.get() !== load || view.url != load.bootstrapUrl
        ) return

        val expectedUrl = JSONObject.quote(load.bootstrapUrl)
        view.evaluateJavascript(
            """
            (function() {
                return location.href === $expectedUrl && document.readyState !== 'loading' &&
                    !!document.querySelector('table.pubgroup') &&
                    !document.querySelector('#challenge-form, #challenge-running, #cf-browser-verification, .cf-browser-verification, input[name=userid], input[type=password]');
            })();
            """.trimIndent()
        ) { result ->
            if (view !== webView || originLoad.get() !== load || view.url != load.bootstrapUrl) {
                return@evaluateJavascript
            }
            if (result == "true") {
                load.forumReadReady.complete(Unit)
            } else if (!load.forumReadReady.isCompleted) {
                view.postDelayed({ probeForumReadiness(view, load, remainingChecks - 1) }, 75L)
            }
        }
    }

    private fun failAllPending(reason: String) {
        val keys = pending.keys.toList()
        for (key in keys) {
            val request = pending.remove(key) ?: continue
            val error = if (request.isRead) TransientReadException(reason) else IOException(reason)
            request.response.completeExceptionally(error)
        }
    }

    fun detachAndDestroy(target: WebView? = null) {
        val current = webView
        if (target != null && current !== target) return
        attachedView.value = null
        // Activity recreation replaces the view, but does not change the user session.
        originLoad.getAndSet(null)?.fail(WebViewRecreatedException())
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

    private suspend fun ensureReady(forumReadUrl: String? = null): WebViewOriginLoad =
        try {
            awaitOriginReady(forumReadUrl)
        } catch (_: WebViewRecreatedException) {
            // An Activity can be recreated while the origin is still loading.
            awaitOriginReady(forumReadUrl)
        }

    private suspend fun awaitOriginReady(forumReadUrl: String?): WebViewOriginLoad {
        val generation = session.get()
        val load = withContext(Dispatchers.Main) {
            // Compose may still be creating the Activity-owned WebView when the ViewModel starts.
            val wv = attachedView.awaitAttachment()
            if (wv !== webView) throw WebViewRecreatedException()
            if (session.get() != generation) throw IOException("WebView 会话已切换")
            val origin = sessionStore.baseOrigin
            val bootstrapUrl = sessionStore.buildUrl("publicgroups.php")
            val current = originLoad.get()
            if (current != null && current.bootstrapUrl == bootstrapUrl) {
                current
            } else {
                val next = WebViewOriginLoad(origin, bootstrapUrl)
                originLoad.getAndSet(next)?.fail(IOException("WebView 会话已切换"))
                try {
                    wv.settings.userAgentString = sessionStore.userAgent
                    Log.d(TAG, "Bootstrapping hidden WebView origin: $bootstrapUrl")
                    wv.loadUrl(bootstrapUrl)
                } catch (e: Exception) {
                    invalidate(next, e)
                    throw e
                }
                next
            }
        }
        withTimeoutOrNull(15_000L) {
            load.awaitReady(forumReadUrl)
        } ?: run {
            val error = OriginUnavailableException("页面初始化超时，请检查网络连接")
            invalidate(load, error)
            throw error
        }
        return load
    }

    fun resetOrigin() {
        session.incrementAndGet()
        initialBoardsAvailable.set(false)
        originLoad.getAndSet(null)?.fail(IOException("WebView 会话已重置"))
        for (request in pending.values) {
            if (request.isRead) request.response.completeExceptionally(IOException("WebView 会话已切换"))
        }
    }

    private fun invalidate(load: WebViewOriginLoad, error: Exception) {
        if (originLoad.compareAndSet(load, null)) load.fail(error)
    }

    private fun requireCurrentWebView(load: WebViewOriginLoad): WebView {
        val wv = webView
        if (wv == null || originLoad.get() !== load || !load.isSameOrigin(wv.url)) {
            throw IOException("WebView 会话已切换")
        }
        if (!load.finished.isCompleted && wv.url != load.bootstrapUrl) {
            throw IOException("WebView 正在切换页面")
        }
        return wv
    }

    internal suspend fun <T> readInitialBoards(url: String, parse: suspend (String) -> T?): T? {
        if (!initialBoardsAvailable.compareAndSet(true, false)) return null
        return try {
            readInitialBoardsPage(url, parse)
        } catch (e: OriginUnavailableException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun <T> readInitialBoardsPage(url: String, parse: suspend (String) -> T?): T? {
        val load = ensureReady(url)
        if (load.bootstrapUrl != url) return null

        val result = CompletableDeferred<String?>()
        val expectedUrl = JSONObject.quote(url)
        withContext(Dispatchers.Main) {
            val currentView = webView
            if (currentView == null || !isCurrentBoardsPage(currentView, load)) {
                result.complete(null)
                return@withContext
            }
            currentView.evaluateJavascript(
                """
                (function() {
                    if (location.href !== $expectedUrl || document.readyState === 'loading' ||
                        document.querySelector('#challenge-form, #challenge-running, #cf-browser-verification, .cf-browser-verification, input[name=userid], input[type=password]')) return null;
                    const tables = document.querySelectorAll('table.pubgroup');
                    if (tables.length !== 1 || !tables[0].querySelector('td.left a[href*="publicgroup.php"]')) return null;
                    const html = tables[0].outerHTML;
                    return html.length <= 262144 ? html : null;
                })();
                """.trimIndent()
            ) { raw ->
                val html = if (isCurrentBoardsPage(currentView, load)) {
                    runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull()
                } else null
                result.complete(html)
            }
        }
        val html = withTimeoutOrNull(500L) { result.await() } ?: return null
        val boards = parse(html) ?: return null
        return withContext(Dispatchers.Main) {
            boards.takeIf { webView?.let { isCurrentBoardsPage(it, load) } == true }
        }
    }

    private fun isCurrentBoardsPage(view: WebView, load: WebViewOriginLoad): Boolean =
        view === webView && originLoad.get() === load && load.canReuseBoardsPage &&
            view.url == load.bootstrapUrl && sessionStore.buildUrl("publicgroups.php") == load.bootstrapUrl

    suspend fun getLocalStorage(key: String): String? {
        val load = ensureReady()
        val deferred = CompletableDeferred<String?>()
        val jsKey = JSONObject.quote(key)
        withContext(Dispatchers.Main) {
            requireCurrentWebView(load).evaluateJavascript("(function(){try{return localStorage.getItem($jsKey);}catch(e){return null;}})();") { raw ->
                val parsed = runCatching {
                    if (raw == null || raw == "null") null
                    else JSONObject("{\"v\":$raw}").optString("v", "")
                }.getOrNull()
                deferred.complete(parsed)
            }
        }
        val box = withTimeoutOrNull(5_000L) { ValueBox(deferred.await()) }
            ?: throw IOException("读取本地存储超时")
        return box.value
    }

    suspend fun setLocalStorage(key: String, value: String) {
        val load = ensureReady()
        val jsKey = JSONObject.quote(key)
        val jsVal = JSONObject.quote(value)
        withContext(Dispatchers.Main) {
            requireCurrentWebView(load).evaluateJavascript(
                "(function(){try{localStorage.setItem($jsKey,$jsVal);}catch(e){}})();",
                null
            )
        }
    }

    suspend fun fetch(
        url: String,
        postForm: Map<String, String>? = null
    ): WebViewHttpResponse = fetchWithRetry(url, postForm, allowEarlyForumRead = false)

    internal suspend fun fetchForumListing(url: String): WebViewHttpResponse =
        fetchWithRetry(url, postForm = null, allowEarlyForumRead = true)

    private suspend fun fetchWithRetry(
        url: String,
        postForm: Map<String, String>?,
        allowEarlyForumRead: Boolean
    ): WebViewHttpResponse {
        if (postForm != null) return fetchOnce(url, postForm)
        val generation = session.get()
        return readWithRetry(allowEarlyForumRead) { early ->
            if (generation != session.get()) throw IOException("WebView 会话已切换")
            val result = fetchOnce(url, allowEarlyForumRead = early)
            if (generation != session.get()) throw IOException("WebView 会话已切换")
            result
        }
    }

    private suspend fun fetchOnce(
        url: String,
        postForm: Map<String, String>? = null,
        allowEarlyForumRead: Boolean = false
    ): WebViewHttpResponse {
        val load = ensureReady(url.takeIf { allowEarlyForumRead })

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

        val readSetup = if (postForm == null) """
            if (typeof AbortController !== 'undefined') {
              const reads = window.__javlibReads || (window.__javlibReads = Object.create(null));
              controller = reads[$jsReqId] = new AbortController();
            }
        """.trimIndent() else ""
        val script = """
            (function() {
              let controller;
              function cleanup() {
                if (controller) delete window.__javlibReads[$jsReqId];
              }
              try {
                $readSetup
                fetch($jsUrl, {
                  method: $jsMethod,
                  signal: controller ? controller.signal : undefined,
                  credentials: 'include',
                  redirect: 'follow',
                  $jsBodyPart
                }).then(function(resp) {
                  return resp.text().then(function(txt) {
                    cleanup();
                    AndroidFetchBridge.onResult($jsReqId, resp.status, resp.url || $jsUrl, txt);
                  });
                }).catch(function(err) {
                  cleanup();
                  AndroidFetchBridge.onError($jsReqId, String(err));
                });
              } catch (e) {
                cleanup();
                AndroidFetchBridge.onError($jsReqId, String(e));
              }
            })();
        """.trimIndent()

        var requestView: WebView? = null
        pending[reqId] = PendingRequest(postForm == null, deferred)
        return try {
            withContext(Dispatchers.Main) {
                val wv = requireCurrentWebView(load)
                requestView = wv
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
            // Bridge callbacks remove completed requests. Only unfinished GETs need aborting.
            if (pending.remove(reqId)?.isRead == true) {
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    val view = requestView
                    if (view != null && view === webView) {
                        runCatching {
                            view.evaluateJavascript(
                                "(function(){var r=window.__javlibReads; if(r && r[$jsReqId]) r[$jsReqId].abort();})();",
                                null
                            )
                        }
                    }
                }
            }
        }
    }

    private inner class FetchBridge {
        @JavascriptInterface
        fun onResult(requestId: String, statusCode: Int, finalUrl: String, body: String) {
            pending.remove(requestId)?.response?.complete(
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
            pending.remove(requestId)?.response?.completeExceptionally(TransientReadException("网络请求异常: $error"))
        }
    }

    private class ValueBox<T>(val value: T)

    private class WebViewRecreatedException : IOException("WebView 已重建")

    companion object {
        private const val TAG = "JavLibForum"
    }
}

internal suspend fun <T : Any> StateFlow<T?>.awaitAttachment(timeoutMs: Long = 5_000L): T =
    value ?: withTimeoutOrNull(timeoutMs) { filterNotNull().first() }
        ?: throw OriginUnavailableException("页面尚未就绪，请返回应用后重试")

internal open class ReadUnavailableException(message: String) : IOException(message)
internal class OriginUnavailableException(message: String) : ReadUnavailableException(message)
internal class TransientReadException(message: String) : ReadUnavailableException(message)

// The initial page wait and both attempts share one deadline. Writes never enter this path.
internal suspend fun <T : Any> readWithRetry(
    allowEarly: Boolean,
    budgetMs: Long = 20_000L,
    attempt: suspend (Boolean) -> T
): T = withTimeoutOrNull(budgetMs) {
    try {
        attempt(allowEarly)
    } catch (_: TransientReadException) {
        attempt(false)
    }
} ?: throw ReadUnavailableException("网络请求超时，请检查代理或节点连接")

internal class WebViewOriginLoad(origin: String, val bootstrapUrl: String) {
    private val expectedOrigin = origin.toHttpUrlOrNull()
    // Only accessed by WebView main-thread callbacks.
    var started = false
    var canReuseBoardsPage = true
    val forumReadReady = CompletableDeferred<Unit>()
    val finished = CompletableDeferred<Unit>()

    fun isSameOrigin(url: String?): Boolean {
        val candidate = url?.toHttpUrlOrNull() ?: return false
        return expectedOrigin != null && candidate.scheme == expectedOrigin.scheme &&
            candidate.host == expectedOrigin.host && candidate.port == expectedOrigin.port
    }

    suspend fun awaitReady(forumReadUrl: String?) {
        if (isSameOrigin(forumReadUrl)) forumReadReady.await() else finished.await()
    }

    fun finish() {
        finished.complete(Unit)
        forumReadReady.complete(Unit)
    }

    fun fail(error: Exception) {
        finished.completeExceptionally(error)
        forumReadReady.completeExceptionally(error)
    }
}
