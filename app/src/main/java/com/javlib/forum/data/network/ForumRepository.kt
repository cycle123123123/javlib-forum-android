package com.javlib.forum.data.network

import android.content.Context
import android.util.LruCache
import android.webkit.CookieManager
import com.javlib.forum.data.model.BlacklistPage
import com.javlib.forum.data.model.CommentedListPage
import com.javlib.forum.data.model.FavUsersPage
import com.javlib.forum.data.model.ForumBoard
import com.javlib.forum.data.model.PrivateMessage
import com.javlib.forum.data.model.PrivateMessageDetail
import com.javlib.forum.data.model.SignaturePage
import com.javlib.forum.data.model.SocialUserItem
import com.javlib.forum.data.model.TopicDetailPage
import com.javlib.forum.data.model.TopicListPage
import com.javlib.forum.data.model.UserPostsPage
import com.javlib.forum.data.model.UserProfile
import com.javlib.forum.data.model.UserPublicProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class SubmitPostResult(
    val topicId: Int,
    val page: Int,
    val postId: String
)

class CloudflareChallengeException(val targetUrl: String) : IOException("需要完成 Cloudflare 安全验证")
class LoginRequiredException(val targetUrl: String) : IOException("请先登录 JAVLibrary 帐号")
class PmDeleteUnconfirmedException(message: String, cause: Throwable? = null) : IOException(message, cause)

class ForumRepository(
    appContext: Context,
    val sessionStore: SessionStore
) {
    val webEngine = WebViewHttpEngine(appContext, sessionStore)

    // CookieManager selects cookies for the exact image URL, including redirects.
    private val imageCookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val cm = runCatching { CookieManager.getInstance() }.getOrNull() ?: return
            val urlStr = url.toString()
            cookies.forEach { cookie ->
                runCatching { cm.setCookie(urlStr, cookie.toString()) }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val raw = runCatching {
                CookieManager.getInstance().getCookie(url.toString())
            }.getOrNull() ?: return emptyList()
            return raw.split(";").mapNotNull { part ->
                val trimmed = part.trim()
                val idx = trimmed.indexOf('=')
                if (idx <= 0) return@mapNotNull null
                val name = trimmed.substring(0, idx).trim()
                val value = trimmed.substring(idx + 1).trim()
                runCatching {
                    Cookie.Builder().hostOnlyDomain(url.host).path("/").name(name).value(value).build()
                }.getOrNull()
            }
        }
    }

    // Used by Coil for loading images & GIFs
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(imageCookieJar)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .addInterceptor { chain ->
            val original = chain.request()
            val builder = original.newBuilder()
                .header("User-Agent", sessionStore.userAgent)
                .header("Accept", "image/avif,image/webp,image/apng,image/gif,image/*,*/*;q=0.8")
            val referer = ImageRequestPolicy.refererForUrl(
                url = original.url.toString(),
                mirrorHost = sessionStore.mirrorHost,
                baseLangUrl = sessionStore.baseLangUrl
            )
            if (referer != null) {
                builder.header("Referer", referer)
            }
            chain.proceed(builder.build())
        }
        .build()

    private suspend fun getHtml(relativeOrAbsoluteUrl: String): Pair<String, String> {
        val url = sessionStore.buildUrl(relativeOrAbsoluteUrl)
        val resp = webEngine.fetch(url)
        if (ForumParser.isCloudflareChallenge(resp.body)) {
            throw CloudflareChallengeException(url)
        }
        if (resp.statusCode !in 200..299) {
            throw IOException("请求失败 (HTTP ${resp.statusCode})")
        }
        return resp.body to resp.finalUrl
    }

    private val searchSessionCache = LruCache<String, Pair<String, String>>(64)
    private val topicTitleCache = LruCache<Int, String>(256)

    private suspend inline fun <T> parseOffMain(crossinline block: () -> T): T =
        withContext(Dispatchers.Default) { block() }

    fun onMirrorOrSessionChanged() {
        webEngine.resetOrigin()
        searchSessionCache.evictAll()
        topicTitleCache.evictAll()
    }

    fun getCachedTopicTitle(topicId: Int): String? = topicTitleCache.get(topicId)

    suspend fun fetchTopicTitle(topicId: Int): String? {
        topicTitleCache.get(topicId)?.let { return it }
        val (html, _) = getHtml("publictopic.php?id=$topicId&page=1")
        val title = parseOffMain {
            val doc = org.jsoup.Jsoup.parse(html)
            doc.selectFirst("div.boxtitle a.topictitle")?.text()?.trim()
                ?: doc.selectFirst("div.boxtitle")?.text()?.trim()
        }?.ifBlank { null }
        if (title != null) {
            topicTitleCache.put(topicId, title)
        }
        return title
    }

    suspend fun fetchBoards(): List<ForumBoard> {
        val (html, _) = getHtml("publicgroups.php")
        return parseOffMain { ForumParser.parseBoards(html) }
    }

    suspend fun fetchBoardTopics(boardId: Int, page: Int = 1, titleQuery: String = ""): TopicListPage {
        val trimmed = titleQuery.trim()
        if (trimmed.isEmpty()) {
            val (html, _) = getHtml("publicgroup.php?id=$boardId&page=$page")
            return parseOffMain { ForumParser.parseBoardTopics(html, boardId, page) }.also { res ->
                res.topics.forEach { t ->
                    if (t.title.isNotBlank()) topicTitleCache.put(t.id, t.title)
                }
            }
        }

        if (trimmed.toByteArray(Charsets.UTF_8).size < 2) {
            throw IOException("搜索关键词至少需要 2 个字符")
        }

        val cacheKey = "${sessionStore.languagePath}:$boardId:$trimmed"
        val (resultPath, searchId) = searchSessionCache.get(cacheKey) ?: run {
            val ajaxUrl = sessionStore.buildUrl("../ajax/ajax_simplesearch.php")
            val resp = webEngine.fetch(
                url = ajaxUrl,
                postForm = mapOf(
                    "groupid" to boardId.toString(),
                    "lang" to sessionStore.languagePath,
                    "type" to "6",
                    "data" to trimmed
                )
            )
            if (ForumParser.isCloudflareChallenge(resp.body)) {
                throw CloudflareChallengeException(sessionStore.buildUrl("publicgroup.php?id=$boardId"))
            }
            android.util.Log.d("JavLibForum", "ajax_simplesearch resp: ${resp.body.take(200)}")
            val json = runCatching { JSONObject(resp.body) }.getOrNull()
                ?: throw IOException("搜索接口返回异常，请先确认已登录")
            val err = json.optInt("ERROR", 0)
            if (err <= 0) {
                when (err) {
                    -3 -> {
                        val delay = json.optInt("DELAY", 0)
                        throw IOException("搜索太频繁，请 ${maxOf(1, 15 - delay)} 秒后再试")
                    }
                    -99 -> return TopicListPage(
                        boardId = boardId,
                        boardName = "搜索：$trimmed",
                        topics = emptyList(),
                        currentPage = 1,
                        totalPages = 1,
                        hasNextPage = false
                    )
                    else -> throw IOException("搜索失败 (错误码 $err)，请确认已登录")
                }
            }
            val urlPath = json.optString("URL", "publicgroup.php").ifBlank { "publicgroup.php" }
            val sid = json.optString("ID", "")
            val pair = urlPath to sid
            if (sid.isNotBlank()) {
                searchSessionCache.put(cacheKey, pair)
            }
            pair
        }

        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val searchUrl = if (page <= 1) {
            "$resultPath?id=$boardId&searchid=$searchId&keyword=$encoded"
        } else {
            "$resultPath?id=$boardId&searchid=$searchId&keyword=$encoded&page=$page"
        }
        val (html, _) = getHtml(searchUrl)
        return parseOffMain { ForumParser.parseBoardTopics(html, boardId, page) }
    }

    suspend fun submitPublicPost(
        boardId: Int,
        topicId: Int,
        title: String,
        postText: String,
        postId: String = "",
        preservePostText: Boolean = false
    ): SubmitPostResult {
        val ajaxUrl = sessionStore.buildUrl("../ajax/ajax_publicpost_submit.php")
        val safeTitle = title.trim().take(60)
        val safeBody = if (preservePostText) postText else postText.trim()
        val tidParam = if (topicId > 0) topicId.toString() else ""
        android.util.Log.d(
            "JavLibForum",
            "submitPublicPost req: lang=${sessionStore.languagePath}, gid=$boardId, tid='$tidParam', pid='$postId', titleLen=${safeTitle.length}, bodyLen=${safeBody.length}"
        )
        val resp = webEngine.fetch(
            url = ajaxUrl,
            postForm = mapOf(
                "lang" to sessionStore.languagePath,
                "gid" to boardId.toString(),
                "tid" to tidParam,
                "pid" to postId,
                "title" to safeTitle,
                "posttext" to safeBody
            )
        )
        android.util.Log.d("JavLibForum", "ajax_publicpost_submit status=${resp.statusCode} resp=${resp.body.take(300)}")
        return parseSubmitPublicPostResponse(
            resp = resp,
            topicId = topicId,
            challengeUrl = if (topicId > 0) sessionStore.buildUrl("publictopic.php?id=$topicId")
            else sessionStore.buildUrl("publicgroup.php?id=$boardId"),
            loginUrl = sessionStore.buildUrl("myaccount.php")
        )
    }

    /**
     * Official publicpost.min.js: POST ../ajax/ajax_publicpost_delete.php
     * Data: lang=%s&targetid=post_%s&type=1
     * Returns true if DATA == 1 (the entire topic was deleted).
     */
    suspend fun deletePublicPost(postId: String): Boolean {
        val ajaxUrl = sessionStore.buildUrl("../ajax/ajax_publicpost_delete.php")
        val cleanPid = postId.removePrefix("post_").trim()
        val resp = webEngine.fetch(
            url = ajaxUrl,
            postForm = mapOf(
                "lang" to sessionStore.languagePath,
                "targetid" to "post_$cleanPid",
                "type" to "1"
            )
        )
        if (ForumParser.isCloudflareChallenge(resp.body)) {
            throw CloudflareChallengeException(sessionStore.buildUrl("publicgroups.php"))
        }
        android.util.Log.d("JavLibForum", "ajax_publicpost_delete resp: ${resp.body.take(200)}")
        val json = runCatching { JSONObject(resp.body) }.getOrNull()
            ?: throw IOException("删除失败，请确认已登录")
        val err = json.optInt("ERROR", 0)
        if (err <= 0) {
            throw IOException("删除失败 (错误码 $err)")
        }
        return json.optInt("DATA", 0) == 1
    }

    suspend fun fetchTopicDetail(topicId: Int, boardId: Int, page: Int = 1): TopicDetailPage {
        val (html, _) = getHtml("publictopic.php?id=$topicId&page=$page")
        val detail = parseOffMain {
            ForumParser.parseTopicDetail(
                html = html,
                topicId = topicId,
                fallbackBoardId = boardId,
                fallbackPage = page,
                baseOrigin = sessionStore.baseOrigin
            )
        }
        if (detail.title.isNotBlank()) {
            topicTitleCache.put(detail.topicId, detail.title)
        }
        android.util.Log.d(
            "JavLibForum",
            "Parsed topic=$topicId posts=${detail.posts.size}, firstBlocks=${detail.posts.firstOrNull()?.blocks?.size ?: 0}, firstText=${detail.posts.firstOrNull()?.rawPlainText?.take(80)}"
        )
        return detail
    }

    suspend fun fetchPrivateMessages(outbox: Boolean = false): List<PrivateMessage> {
        val path = if (outbox) "pm_outbox.php" else "pm_inbox.php"
        val listUrl = sessionStore.buildUrl(path)
        val resp = webEngine.fetch(listUrl)
        return parseOffMain {
            parsePrivateMessagesResponse(
                resp = resp,
                outbox = outbox,
                listUrl = listUrl,
                loginUrl = sessionStore.buildUrl("myaccount.php")
            )
        }
    }

    suspend fun fetchPmDetail(pm: PrivateMessage, isOutbox: Boolean): PrivateMessageDetail {
        val target = pm.url.ifBlank { "pm_read.php?id=${pm.id}" }
        val (html, finalUrl) = getHtml(target)
        return parseOffMain {
            if (ForumParser.isLoginPage(html, finalUrl)) {
                throw LoginRequiredException(sessionStore.buildUrl("myaccount.php"))
            }
            ForumParser.parsePmDetail(html, pm, isOutbox)
        }
    }

    suspend fun deletePrivateMessage(pmId: String, isOutbox: Boolean): List<PrivateMessage> {
        val listPath = if (isOutbox) "pm_outbox.php" else "pm_inbox.php"
        val listUrl = sessionStore.buildUrl(listPath)
        val loginUrl = sessionStore.buildUrl("myaccount.php")
        return executeDeletePrivateMessage(
            pmId = pmId,
            isOutbox = isOutbox,
            listUrl = listUrl,
            loginUrl = loginUrl,
            timestampSec = System.currentTimeMillis() / 1000,
            fetchGet = { url -> webEngine.fetch(url) },
            fetchPost = { url, form -> webEngine.fetch(url = url, postForm = form) }
        )
    }

    suspend fun sendPrivateMessage(recipient: String, title: String, content: String): Boolean {
        val targetUrl = sessionStore.buildUrl("pm_send.php?${System.currentTimeMillis() / 1000}")
        val resp = webEngine.fetch(
            url = targetUrl,
            postForm = mapOf(
                "recipient" to recipient.trim(),
                "title" to title.trim(),
                "m_text" to content.trim()
            )
        )
        if (ForumParser.isCloudflareChallenge(resp.body)) {
            throw CloudflareChallengeException(sessionStore.buildUrl("pm_send.php"))
        }
        if (ForumParser.isLoginPage(resp.body, resp.finalUrl)) {
            throw LoginRequiredException(sessionStore.buildUrl("myaccount.php"))
        }
        if (resp.statusCode !in 200..299) {
            throw IOException("发送失败 (HTTP ${resp.statusCode})")
        }
        // If pm_send.php still renders the compose form #fm_pm, extract any error message
        val doc = org.jsoup.Jsoup.parse(resp.body)
        if (doc.selectFirst("#fm_pm") != null) {
            val errText = doc.selectFirst(".error, .warning, font[color=red], font[color=#ff0000]")?.text()?.trim()
            throw IOException(errText?.ifBlank { null } ?: "发送失败：请检查收件人 ID 是否正确或对方收件夹是否已满")
        }
        return true
    }

    suspend fun fetchAccountProfile(): UserProfile {
        val (html, finalUrl) = getHtml("myaccount.php")
        return parseOffMain { ForumParser.parseAccountProfile(html, finalUrl) }
    }

    suspend fun fetchFavUsers(): FavUsersPage {
        val (html, finalUrl) = getHtml("mv_favusers.php")
        return parseOffMain {
            if (ForumParser.isLoginPage(html, finalUrl)) {
                throw LoginRequiredException(sessionStore.buildUrl("myaccount.php"))
            }
            ForumParser.parseFavUsers(html)
        }
    }

    suspend fun removeFavUser(page: FavUsersPage, user: SocialUserItem): FavUsersPage {
        // Official main.min.js endpoint: POST ../ajax/ajax_favoriteremove_user.php with u=<userId>&type=
        val resp = webEngine.fetch(
            url = sessionStore.buildUrl("../ajax/ajax_favoriteremove_user.php"),
            postForm = mapOf("u" to user.username.trim(), "type" to "")
        )
        if (ForumParser.isCloudflareChallenge(resp.body)) {
            throw CloudflareChallengeException(sessionStore.buildUrl("mv_favusers.php"))
        }
        android.util.Log.d("JavLibForum", "ajax_favoriteremove_user resp: ${resp.body.take(150)}")
        val json = runCatching { JSONObject(resp.body) }.getOrNull()
        val err = json?.optInt("ERROR", 0) ?: 0
        if (err != 1) {
            throw IOException(if (err == -2) "请先登录帐号" else "取消关注失败 (错误码 $err)")
        }
        return fetchFavUsers()
    }

    suspend fun fetchSignaturePage(): SignaturePage {
        val (html, finalUrl) = getHtml("myac_editsign.php")
        return parseOffMain {
            if (ForumParser.isLoginPage(html, finalUrl)) {
                throw LoginRequiredException(sessionStore.buildUrl("myaccount.php"))
            }
            ForumParser.parseSignaturePage(html)
        }
    }

    suspend fun saveSignature(page: SignaturePage, newSignature: String): SignaturePage {
        // Official myac_editsign.php submits form[name=sig] with field "signature"
        val form = LinkedHashMap(page.hiddenFields)
        form["signature"] = newSignature
        val resp = webEngine.fetch(
            url = sessionStore.buildUrl(page.formAction),
            postForm = form
        )
        if (ForumParser.isCloudflareChallenge(resp.body)) {
            throw CloudflareChallengeException(sessionStore.buildUrl("myac_editsign.php"))
        }
        if (ForumParser.isLoginPage(resp.body, resp.finalUrl)) {
            throw LoginRequiredException(sessionStore.buildUrl("myaccount.php"))
        }
        if (resp.statusCode !in 200..299) {
            throw IOException("保存签名失败 (HTTP ${resp.statusCode})")
        }
        return fetchSignaturePage()
    }

    suspend fun fetchBlacklistPage(): BlacklistPage {
        // Official myac_blacklist.php stores the blacklist CSV in localStorage["Blacklist"]
        val lsCsv = webEngine.getLocalStorage("Blacklist")
        val csv = when {
            !lsCsv.isNullOrBlank() && lsCsv != "undefined" && lsCsv != "null" -> {
                sessionStore.blacklistCsv = lsCsv
                lsCsv
            }
            else -> sessionStore.blacklistCsv
        }
        val names = csv.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        return BlacklistPage(
            users = names.map { SocialUserItem(username = it, subtitle = "已同步黑名单") },
            addFormAction = "../ajax/ajax_blacklist_user.php",
            addFieldName = "u",
            addHiddenFields = emptyMap(),
            removeFormAction = "../ajax/ajax_blacklist_user.php",
            removeHiddenFields = emptyMap()
        )
    }

    suspend fun addBlacklistUser(page: BlacklistPage, username: String): BlacklistPage {
        val target = username.trim()
        // Official main.min.js: POST ../ajax/ajax_blacklist_user.php with u=<userId>&type=1
        val resp = webEngine.fetch(
            url = sessionStore.buildUrl("../ajax/ajax_blacklist_user.php"),
            postForm = mapOf("u" to target, "type" to "1")
        )
        if (ForumParser.isCloudflareChallenge(resp.body)) {
            throw CloudflareChallengeException(sessionStore.buildUrl("myac_blacklist.php"))
        }
        android.util.Log.d("JavLibForum", "ajax_blacklist_user(add) resp: ${resp.body.take(200)}")
        val json = runCatching { JSONObject(resp.body) }.getOrNull()
            ?: throw IOException("拉黑接口返回异常，请确认已登录")
        val err = json.optInt("ERROR", 0)
        if (err != 1) {
            throw IOException("拉黑失败 (错误码 $err)，请确认用户名存在且已登录")
        }
        val blacked = if (json.has("BLACKED") && !json.isNull("BLACKED")) json.optString("BLACKED", "") else ""
        if (blacked.isNotBlank() && blacked != "undefined" && blacked != "null") {
            sessionStore.blacklistCsv = blacked
            webEngine.setLocalStorage("Blacklist", blacked)
        } else {
            val merged = (sessionStore.blacklistCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() } + target)
                .distinct().joinToString(",")
            sessionStore.blacklistCsv = merged
            webEngine.setLocalStorage("Blacklist", merged)
        }
        return fetchBlacklistPage()
    }

    suspend fun removeBlacklistUser(page: BlacklistPage, user: SocialUserItem): BlacklistPage {
        val target = user.username.trim()
        // Official main.min.js: POST ../ajax/ajax_blacklist_user.php with u=<userId>&type=0
        val resp = webEngine.fetch(
            url = sessionStore.buildUrl("../ajax/ajax_blacklist_user.php"),
            postForm = mapOf("u" to target, "type" to "0")
        )
        if (ForumParser.isCloudflareChallenge(resp.body)) {
            throw CloudflareChallengeException(sessionStore.buildUrl("myac_blacklist.php"))
        }
        android.util.Log.d("JavLibForum", "ajax_blacklist_user(remove) resp: ${resp.body.take(200)}")
        val json = runCatching { JSONObject(resp.body) }.getOrNull()
            ?: throw IOException("移出黑名单失败，请确认已登录")
        val err = json.optInt("ERROR", 0)
        if (err != 1) {
            throw IOException("移出黑名单失败 (错误码 $err)")
        }
        val blacked = if (json.has("BLACKED") && !json.isNull("BLACKED")) json.optString("BLACKED", "") else ""
        val nextCsv = if (json.has("BLACKED") && !json.isNull("BLACKED") && blacked != "undefined" && blacked != "null") {
            blacked
        } else {
            sessionStore.blacklistCsv.split(",").map { it.trim() }
                .filter { it.isNotEmpty() && !it.equals(target, ignoreCase = true) }
                .joinToString(",")
        }
        sessionStore.blacklistCsv = nextCsv
        webEngine.setLocalStorage("Blacklist", nextCsv)
        return fetchBlacklistPage()
    }

    suspend fun fetchCommentedList(page: Int = 1): CommentedListPage {
        val (html, finalUrl) = getHtml("mv_commented.php?page=$page")
        return parseOffMain {
            if (ForumParser.isLoginPage(html, finalUrl)) {
                throw LoginRequiredException(sessionStore.buildUrl("myaccount.php"))
            }
            ForumParser.parseCommentedList(html, page)
        }
    }

    suspend fun followUser(username: String): String {
        // Official main.min.js: POST ../ajax/ajax_favoriteadd_user.php with u=<userId>&type=8
        val resp = webEngine.fetch(
            url = sessionStore.buildUrl("../ajax/ajax_favoriteadd_user.php"),
            postForm = mapOf("u" to username.trim(), "type" to "8")
        )
        if (ForumParser.isCloudflareChallenge(resp.body)) {
            throw CloudflareChallengeException(sessionStore.buildUrl("publicgroups.php"))
        }
        android.util.Log.d("JavLibForum", "ajax_favoriteadd_user($username) resp: ${resp.body.take(150)}")
        val json = runCatching { JSONObject(resp.body) }.getOrNull()
            ?: throw IOException("关注失败，请先确认已登录")
        return when (val err = json.optInt("ERROR", 0)) {
            1 -> "你已经关注过 $username"
            2 -> "已关注坛友 $username"
            -2 -> throw LoginRequiredException(sessionStore.buildUrl("myaccount.php"))
            else -> throw IOException("关注失败 (错误码 $err)")
        }
    }

    suspend fun blockUserByUsername(username: String): BlacklistPage {
        val page = fetchBlacklistPage()
        return addBlacklistUser(page, username)
    }

    suspend fun unblockUserByUsername(username: String): BlacklistPage {
        val page = fetchBlacklistPage()
        return removeBlacklistUser(page, SocialUserItem(username = username.trim()))
    }

    suspend fun unfollowUser(username: String) {
        val target = username.trim()
        val resp = webEngine.fetch(
            url = sessionStore.buildUrl("../ajax/ajax_favoriteremove_user.php"),
            postForm = mapOf("u" to target, "type" to "")
        )
        if (ForumParser.isCloudflareChallenge(resp.body)) {
            throw CloudflareChallengeException(sessionStore.buildUrl("user.php?u=${URLEncoder.encode(target, "UTF-8")}"))
        }
        val json = runCatching { JSONObject(resp.body) }.getOrNull()
        val err = json?.optInt("ERROR", 0) ?: 0
        if (err != 1) {
            if (err == -2) throw LoginRequiredException(sessionStore.buildUrl("myaccount.php"))
            throw IOException("取消关注失败 (错误码 $err)")
        }
    }

    suspend fun fetchUserProfile(username: String): UserPublicProfile {
        val trimmed = username.trim()
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val (html, _) = getHtml("user.php?u=$encoded")
        return parseOffMain { ForumParser.parseUserProfile(html, trimmed) }
    }

    suspend fun fetchUserPosts(username: String, page: Int = 1): UserPostsPage {
        val trimmed = username.trim()
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val (html, _) = getHtml("userposts.php?u=$encoded&page=${page.coerceAtLeast(1)}")
        return parseOffMain { ForumParser.parseUserPosts(html, trimmed, page) }
    }
}

internal fun parsePrivateMessagesResponse(
    resp: WebViewHttpResponse,
    outbox: Boolean,
    listUrl: String,
    loginUrl: String
): List<PrivateMessage> {
    if (ForumParser.isCloudflareChallenge(resp.body)) {
        throw CloudflareChallengeException(listUrl)
    }
    if (resp.statusCode !in 200..299) {
        throw IOException("请求失败 (HTTP ${resp.statusCode})")
    }
    if (ForumParser.isLoginPage(resp.body, resp.finalUrl) || !ForumParser.isLoggedIn(resp.body, resp.finalUrl)) {
        throw LoginRequiredException(loginUrl)
    }
    val expectedFile = if (outbox) "pm_outbox.php" else "pm_inbox.php"
    val requested = URI.create(listUrl)
    val received = runCatching { URI.create(resp.finalUrl) }.getOrNull()
    if (received == null ||
        !requested.scheme.equals(received.scheme, ignoreCase = true) ||
        !requested.host.equals(received.host, ignoreCase = true) ||
        effectivePort(requested) != effectivePort(received) ||
        received.path.orEmpty().substringAfterLast('/') != expectedFile
    ) {
        throw PmParseException("返回的页面与请求的私信信箱不一致")
    }
    return ForumParser.parsePmList(resp.body)
}

internal fun resolvePmDeletePostUrl(
    action: String,
    listPath: String,
    listUrl: String,
    timestampSec: Long
): String {
    val rawAction = action.trim()
    val baseUri = URI(listUrl)
    val fallbackUrl = baseUri.resolve("$listPath?$timestampSec").toString()
    if (rawAction.isEmpty() || rawAction.startsWith("#")) {
        return fallbackUrl
    }
    if (rawAction.startsWith("//")) {
        throw PmParseException("删除失败：表单提交地址协议异常")
    }
    val resolved = try {
        if (rawAction.startsWith("?")) {
            // java.net.URI.resolve("?query") drops the last path segment (JDK-4708535).
            URI.create(baseUri.toASCIIString().substringBefore('#').substringBefore('?') + rawAction)
        } else {
            baseUri.resolve(rawAction)
        }
    } catch (_: IllegalArgumentException) {
        throw PmParseException("删除失败：表单提交地址格式异常")
    }
    val scheme = resolved.scheme?.lowercase().orEmpty()
    val baseScheme = baseUri.scheme?.lowercase().orEmpty()
    if (scheme !in setOf("http", "https") || scheme != baseScheme) {
        throw PmParseException("删除失败：拒绝跨协议表单提交地址")
    }
    if (resolved.userInfo != null) {
        throw PmParseException("删除失败：拒绝包含认证信息的表单提交地址")
    }
    val host = resolved.host?.lowercase().orEmpty()
    val baseHost = baseUri.host?.lowercase().orEmpty()
    if (host.isEmpty() || host != baseHost) {
        throw PmParseException("删除失败：拒绝跨站表单提交地址")
    }
    if (effectivePort(resolved) != effectivePort(baseUri)) {
        throw PmParseException("删除失败：拒绝跨端口表单提交地址")
    }
    val targetFile = resolved.path.orEmpty().substringAfterLast('/').lowercase()
    val expectedFile = listPath.substringAfterLast('/').lowercase()
    if (targetFile != expectedFile) {
        throw PmParseException("删除失败：表单提交目标异常 (${targetFile.ifBlank { "/" }})")
    }
    return resolved.toASCIIString().substringBefore('#')
}

private fun effectivePort(uri: URI): Int {
    if (uri.port != -1) return uri.port
    return if (uri.scheme.equals("https", ignoreCase = true)) 443 else 80
}

internal suspend fun executeDeletePrivateMessage(
    pmId: String,
    isOutbox: Boolean,
    listUrl: String,
    loginUrl: String,
    timestampSec: Long,
    fetchGet: suspend (url: String) -> WebViewHttpResponse,
    fetchPost: suspend (url: String, form: Map<String, String>) -> WebViewHttpResponse,
    parseDispatcher: CoroutineDispatcher = Dispatchers.Default
): List<PrivateMessage> {
    val listPath = if (isOutbox) "pm_outbox.php" else "pm_inbox.php"
    val targetId = pmId.trim()

    val preResp = fetchGet(listUrl)
    val (postUrl, fields, targetUrl) = withContext(parseDispatcher) {
        val messages = parsePrivateMessagesResponse(
            resp = preResp,
            outbox = isOutbox,
            listUrl = listUrl,
            loginUrl = loginUrl
        )
        val target = messages.firstOrNull { it.id == targetId }
            ?: throw PmParseException("无法删除：当前列表中找不到目标私信")
        val (action, formFields) = ForumParser.parsePmDeleteForm(preResp.body, targetId)
        val resolvedPostUrl = resolvePmDeletePostUrl(
            action = action,
            listPath = listPath,
            listUrl = listUrl,
            timestampSec = timestampSec
        )
        Triple(resolvedPostUrl, formFields, target.url)
    }

    val postResp = try {
        fetchPost(postUrl, fields)
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        throw PmDeleteUnconfirmedException(
            "删除请求发送异常，未能确认是否已删除，请刷新列表后再操作：${e.message ?: "网络错误"}",
            e
        )
    }
    val postError = withContext(parseDispatcher) {
        when {
            ForumParser.isCloudflareChallenge(postResp.body) -> PmDeleteUnconfirmedException(
                "删除请求返回安全验证，未能确认是否已删除，请完成验证后刷新列表",
                CloudflareChallengeException(listUrl)
            )
            ForumParser.isLoginPage(postResp.body, postResp.finalUrl) -> PmDeleteUnconfirmedException(
                "删除请求返回登录页，未能确认是否已删除，请重新登录后刷新列表",
                LoginRequiredException(loginUrl)
            )
            postResp.statusCode == 408 || postResp.statusCode in 500..599 -> PmDeleteUnconfirmedException(
                "删除请求返回 HTTP ${postResp.statusCode}，未能确认结果，请刷新列表核实"
            )
            postResp.statusCode !in 200..299 -> IOException("删除失败 (HTTP ${postResp.statusCode})")
            else -> null
        }
    }
    if (postError != null) {
        throw postError
    }

    val (updatedList, targetStillPresent) = try {
        val verifyResp = fetchGet(listUrl)
        withContext(parseDispatcher) {
            val parsed = parsePrivateMessagesResponse(
                resp = verifyResp,
                outbox = isOutbox,
                listUrl = listUrl,
                loginUrl = loginUrl
            )
            val stillPresent = parsed.any { it.id == targetId } ||
                ForumParser.hasPmTarget(verifyResp.body, targetId, targetUrl)
            parsed to stillPresent
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: CloudflareChallengeException) {
        throw PmDeleteUnconfirmedException(
            "删除请求已提交，但重新读取列表时触发安全验证，未能确认结果，请完成验证后刷新列表",
            e
        )
    } catch (e: LoginRequiredException) {
        throw PmDeleteUnconfirmedException(
            "删除请求已提交，但重新读取列表时需要登录，未能确认结果，请重新登录后刷新列表",
            e
        )
    } catch (e: PmParseException) {
        throw PmDeleteUnconfirmedException(
            "删除请求已提交，但无法解析最新列表，未能确认结果，请刷新列表核实：${e.message}",
            e
        )
    } catch (e: IOException) {
        throw PmDeleteUnconfirmedException(
            "删除请求已提交，但重新读取列表失败，未能确认结果，请刷新列表核实：${e.message ?: "网络错误"}",
            e
        )
    }
    if (targetStillPresent) {
        throw IOException("删除失败：私信仍在列表中")
    }
    return updatedList
}

internal fun parseSubmitPublicPostResponse(
    resp: WebViewHttpResponse,
    topicId: Int,
    challengeUrl: String,
    loginUrl: String
): SubmitPostResult {
    if (ForumParser.isCloudflareChallenge(resp.body)) {
        throw CloudflareChallengeException(challengeUrl)
    }
    val json = runCatching { JSONObject(resp.body) }.getOrNull()
    if (json == null) {
        if (ForumParser.isLoginPage(resp.body, resp.finalUrl)) {
            throw LoginRequiredException(loginUrl)
        }
        throw IOException("发布失败 (HTTP ${resp.statusCode})：${resp.body.take(80).ifBlank { "请确认已登录" }}")
    }
    val err = json.optInt("ERROR", 0)
    if (err <= 0) {
        val reason = when (err) {
            -2 -> "该主题已锁定或无权操作 (错误码 -2)"
            -6 -> "发帖/回帖过于频繁，请稍后再试"
            -9 -> "包含不支持的外链图床地址"
            -33 -> "当前帐号暂无权限操作"
            else -> "发布失败 (错误码 $err)"
        }
        throw IOException(reason)
    }
    return SubmitPostResult(
        topicId = json.optInt("TID", topicId),
        page = json.optInt("PAGE", 1),
        postId = json.optString("PID", "")
    )
}
