package com.javlib.forum.data.network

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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class SubmitPostResult(
    val topicId: Int,
    val page: Int,
    val postId: String
)

class CloudflareChallengeException(val targetUrl: String) : IOException("需要完成 Cloudflare 安全验证")
class LoginRequiredException(val targetUrl: String) : IOException("请先登录 JAVLibrary 帐号")

class ForumRepository(
    val sessionStore: SessionStore
) {
    val webEngine = WebViewHttpEngine(sessionStore)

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

    private suspend fun <T> readPage(
        path: String,
        allowEarlyForumRead: Boolean = false,
        requiresLogin: Boolean = false,
        detectLoginRedirect: Boolean = false,
        parse: (Document, WebViewHttpResponse) -> T
    ): T {
        val url = sessionStore.buildUrl(path)
        val loginUrl = if (requiresLogin || detectLoginRedirect) sessionStore.buildUrl("myaccount.php") else null
        val response = if (allowEarlyForumRead) webEngine.fetchForumListing(url) else webEngine.fetch(url)
        return response.parsePage(url, loginUrl, parse)
    }

    private suspend fun isChallenge(response: WebViewHttpResponse): Boolean =
        '<' in response.body && parseOffMain { ForumParser.isCloudflareChallenge(response.body) }

    private class ForumCaches {
        val searches = LruCache<String, Pair<String, String>>(64)
        val titles = LruCache<Int, String>(256)
    }

    // A late result only has a reference to the detached cache for its original session.
    @Volatile private var caches = ForumCaches()
    private val pmRepository = PmRepository(sessionStore, webEngine)

    private suspend inline fun <T> parseOffMain(crossinline block: () -> T): T =
        withContext(Dispatchers.Default) { block() }

    fun onMirrorOrSessionChanged() {
        webEngine.resetOrigin()
        caches = ForumCaches()
    }

    fun getCachedTopicTitle(topicId: Int): String? = caches.titles.get(topicId)

    suspend fun fetchTopicTitle(topicId: Int): String? {
        val topicTitleCache = caches.titles
        topicTitleCache.get(topicId)?.let { return it }
        val title = readPage("publictopic.php?id=$topicId&page=1") { doc, _ ->
            doc.selectFirst("div.boxtitle a.topictitle")?.text()?.trim()
                ?: doc.selectFirst("div.boxtitle")?.text()?.trim()
        }?.ifBlank { null }
        if (title != null) {
            topicTitleCache.put(topicId, title)
        }
        return title
    }

    suspend fun fetchBoards(): List<ForumBoard> {
        val url = sessionStore.buildUrl("publicgroups.php")
        webEngine.readInitialBoards(url) { snapshot ->
            parseOffMain {
                ForumParser.parseBoardsOrNull(snapshot)?.takeIf { boards ->
                    boards.all { it.id > 0 && it.name.isNotBlank() } &&
                        boards.distinctBy { it.id }.size == boards.size
                }
            }
        }?.let { return it }
        return readPage("publicgroups.php", allowEarlyForumRead = true, detectLoginRedirect = true) { doc, _ ->
            if (doc.selectFirst("table.pubgroup") == null) throw IOException("无法识别论坛版块列表")
            ForumParser.parseBoards(doc)
        }
    }

    suspend fun fetchBoardTopics(boardId: Int, page: Int = 1, titleQuery: String = ""): TopicListPage {
        val owner = caches
        val trimmed = titleQuery.trim()
        if (trimmed.isEmpty()) {
            return readPage("publicgroup.php?id=$boardId&page=$page", allowEarlyForumRead = true, detectLoginRedirect = true) { doc, _ ->
                parseForumListing(doc, boardId, page)
            }.also { owner.cacheTopicTitles(it) }
        }

        if (trimmed.toByteArray(Charsets.UTF_8).size < 2) {
            throw IOException("搜索关键词至少需要 2 个字符")
        }

        val cacheKey = "${sessionStore.languagePath}:$boardId:$trimmed"
        val (resultPath, searchId) = owner.searches.get(cacheKey) ?: run {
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
            if (isChallenge(resp)) {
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
                owner.searches.put(cacheKey, pair)
            }
            pair
        }

        if (owner !== caches) throw IOException("搜索会话已变化，请重新搜索")
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val searchUrl = if (page <= 1) {
            "$resultPath?id=$boardId&searchid=$searchId&keyword=$encoded"
        } else {
            "$resultPath?id=$boardId&searchid=$searchId&keyword=$encoded&page=$page"
        }
        return readPage(searchUrl, detectLoginRedirect = true) { doc, _ ->
            parseForumListing(doc, boardId, page)
        }
            .also { owner.cacheTopicTitles(it) }
    }

    private fun ForumCaches.cacheTopicTitles(page: TopicListPage) {
        page.topics.forEach { topic ->
            if (topic.title.isNotBlank()) titles.put(topic.id, topic.title)
        }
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
        return parseOffMain {
            parseSubmitPublicPostResponse(
                resp = resp,
                topicId = topicId,
                challengeUrl = if (topicId > 0) sessionStore.buildUrl("publictopic.php?id=$topicId")
                else sessionStore.buildUrl("publicgroup.php?id=$boardId"),
                loginUrl = sessionStore.buildUrl("myaccount.php")
            )
        }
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
        if (isChallenge(resp)) {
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
        val origin = sessionStore.baseOrigin
        val topicTitleCache = caches.titles
        val detail = readPage("publictopic.php?id=$topicId&page=$page", detectLoginRedirect = true) { doc, response ->
            ForumParser.parseTopicDetail(
                doc = doc,
                html = response.body,
                topicId = topicId,
                fallbackBoardId = boardId,
                fallbackPage = page,
                baseOrigin = origin
            ).also {
                if (it.posts.isEmpty()) throw IOException("无法识别帖子正文")
            }
        }
        if (detail.title.isNotBlank()) {
            topicTitleCache.put(detail.topicId, detail.title)
        }
        return detail
    }

    suspend fun fetchPrivateMessages(outbox: Boolean = false): List<PrivateMessage> =
        pmRepository.fetchPrivateMessages(outbox)

    suspend fun fetchPmDetail(pm: PrivateMessage, isOutbox: Boolean): PrivateMessageDetail =
        pmRepository.fetchPmDetail(pm, isOutbox)

    suspend fun deletePrivateMessage(pmId: String, isOutbox: Boolean): List<PrivateMessage> =
        pmRepository.deletePrivateMessage(pmId, isOutbox)

    suspend fun sendPrivateMessage(recipient: String, title: String, content: String): Boolean =
        pmRepository.sendPrivateMessage(recipient, title, content)

    suspend fun fetchAccountProfile(): UserProfile {
        return readPage("myaccount.php") { doc, response ->
            ForumParser.parseAccountProfile(doc, response.finalUrl)
        }
    }

    suspend fun logoutAccount() {
        val logoutUrl = sessionStore.buildUrl("logout.php")
        val accountUrl = sessionStore.buildUrl("myaccount.php")
        webEngine.fetch(logoutUrl).parsePage(logoutUrl) { _, _ -> Unit }
        webEngine.fetch(accountUrl).parsePage(accountUrl) { doc, response ->
            requireLogoutConfirmation(doc, response.finalUrl)
        }
        CookieManager.getInstance().flush()
    }

    suspend fun fetchFavUsers(): FavUsersPage {
        return readPage("mv_favusers.php", requiresLogin = true) { doc, _ ->
            ForumParser.parseFavUsers(doc)
        }
    }

    suspend fun fetchSignaturePage(): SignaturePage {
        return readPage("myac_editsign.php", requiresLogin = true) { doc, _ ->
            ForumParser.parseSignaturePage(doc)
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
        parseOffMain {
            val doc = Jsoup.parse(resp.body)
            if (ForumParser.isCloudflareChallenge(doc)) {
                throw CloudflareChallengeException(sessionStore.buildUrl("myac_editsign.php"))
            }
            if (ForumParser.isLoginPage(doc, resp.finalUrl)) {
                throw LoginRequiredException(sessionStore.buildUrl("myaccount.php"))
            }
            if (resp.statusCode !in 200..299) {
                throw IOException("保存签名失败 (HTTP ${resp.statusCode})")
            }
        }
        val saved = fetchSignaturePage()
        if (saved.currentSignature.replace("\r\n", "\n").trim() != newSignature.replace("\r\n", "\n").trim()) {
            throw IOException("未能确认签名已更新，请核对网页")
        }
        return saved
    }

    private fun currentBlacklist(): BlacklistPage {
        val site = sessionStore.siteBlocks()
        val imported = sessionStore.importedBlocks()
        return BlacklistPage((site + imported).distinctBy { it.lowercase() }.map {
            SocialUserItem(it, if (it in site) "站点黑名单" else "本机导入")
        })
    }

    suspend fun fetchBlacklistPage(): BlacklistPage {
        val owner = sessionStore.blockOwner
        if (sessionStore.canReadWebBlocks) {
            val csv = webEngine.getLocalStorage("Blacklist")
            check(owner == sessionStore.blockOwner) { "帐号已变化" }
            if (csv != null && csv != "undefined" && csv != "null") {
                sessionStore.blacklistCsv = csv
                sessionStore.markWebBlocksOwner()
            }
        }
        return currentBlacklist()
    }

    private suspend fun commitSiteBlocks(owner: String, csv: String): BlacklistPage {
        check(owner == sessionStore.blockOwner) { "帐号已变化" }
        sessionStore.blacklistCsv = csv
        sessionStore.markWebBlocksOwner(pending = true)
        try {
            webEngine.setLocalStorage("Blacklist", csv)
            val confirmed = webEngine.getLocalStorage("Blacklist")
            if (confirmed == csv && owner == sessionStore.blockOwner && sessionStore.blacklistCsv == csv) {
                sessionStore.markWebBlocksOwner()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // The POST already succeeded. Keep the confirmed snapshot instead of replaying the write.
        }
        check(owner == sessionStore.blockOwner) { "帐号已变化" }
        return currentBlacklist()
    }

    suspend fun addBlacklistUser(username: String): BlacklistPage {
        val owner = sessionStore.blockOwner
        val target = username.trim()
        // Official main.min.js: POST ../ajax/ajax_blacklist_user.php with u=<userId>&type=1
        val resp = webEngine.fetch(
            url = sessionStore.buildUrl("../ajax/ajax_blacklist_user.php"),
            postForm = mapOf("u" to target, "type" to "1")
        )
        if (isChallenge(resp)) {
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
        val next = blacked.takeUnless { it.isBlank() || it == "undefined" || it == "null" }
            ?: (sessionStore.siteBlocks() + target).joinToString(",")
        return commitSiteBlocks(owner, next)
    }

    suspend fun removeBlacklistUser(user: SocialUserItem): BlacklistPage {
        val owner = sessionStore.blockOwner
        val target = user.username.trim()
        if (sessionStore.importedBlocks().any { it.equals(target, true) } &&
            sessionStore.siteBlocks().none { it.equals(target, true) }
        ) {
            sessionStore.removeImportedBlock(target)
            return currentBlacklist()
        }
        // Official main.min.js: POST ../ajax/ajax_blacklist_user.php with u=<userId>&type=0
        val resp = webEngine.fetch(
            url = sessionStore.buildUrl("../ajax/ajax_blacklist_user.php"),
            postForm = mapOf("u" to target, "type" to "0")
        )
        if (isChallenge(resp)) {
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
        check(owner == sessionStore.blockOwner) { "帐号已变化" }
        sessionStore.removeImportedBlock(target)
        return commitSiteBlocks(owner, nextCsv)
    }

    suspend fun fetchCommentedList(page: Int = 1): CommentedListPage {
        return readPage("mv_commented.php?page=$page", requiresLogin = true) { doc, _ ->
            ForumParser.parseCommentedList(doc, page)
        }
    }

    suspend fun followUser(username: String): String {
        // Official main.min.js: POST ../ajax/ajax_favoriteadd_user.php with u=<userId>&type=8
        val resp = webEngine.fetch(
            url = sessionStore.buildUrl("../ajax/ajax_favoriteadd_user.php"),
            postForm = mapOf("u" to username.trim(), "type" to "8")
        )
        if (isChallenge(resp)) {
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
        fetchBlacklistPage()
        return addBlacklistUser(username)
    }

    suspend fun unblockUserByUsername(username: String): BlacklistPage {
        fetchBlacklistPage()
        return removeBlacklistUser(SocialUserItem(username = username.trim()))
    }

    suspend fun unfollowUser(username: String) {
        val target = username.trim()
        val resp = webEngine.fetch(
            url = sessionStore.buildUrl("../ajax/ajax_favoriteremove_user.php"),
            postForm = mapOf("u" to target, "type" to "")
        )
        if (isChallenge(resp)) {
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
        return readPage("user.php?u=$encoded") { doc, _ ->
            ForumParser.parseUserProfile(doc, trimmed)
        }
    }

    suspend fun fetchUserPosts(username: String, page: Int = 1): UserPostsPage {
        val trimmed = username.trim()
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        return readPage("userposts.php?u=$encoded&page=${page.coerceAtLeast(1)}") { doc, _ ->
            ForumParser.parseUserPosts(doc, trimmed, page)
        }
    }
}

internal fun parseForumListing(doc: Document, boardId: Int, page: Int): TopicListPage {
    if (doc.selectFirst("table.pubgroup") == null) throw IOException("无法识别主题列表")
    return ForumParser.parseBoardTopics(doc, boardId, page)
}

// Keep validation and extraction on the same worker. Topic scripts still need the raw response.
internal suspend fun <T> WebViewHttpResponse.parsePage(
    requestUrl: String,
    loginUrl: String? = null,
    parse: (Document, WebViewHttpResponse) -> T
): T = withContext(Dispatchers.Default) {
    val doc = Jsoup.parse(body)
    if (ForumParser.isCloudflareChallenge(doc)) throw CloudflareChallengeException(requestUrl)
    if (statusCode !in 200..299) throw IOException("请求失败 (HTTP $statusCode)")
    if (loginUrl != null && ForumParser.isLoginPage(doc, finalUrl)) throw LoginRequiredException(loginUrl)
    parse(doc, this@parsePage)
}

internal fun parseSubmitPublicPostResponse(
    resp: WebViewHttpResponse,
    topicId: Int,
    challengeUrl: String,
    loginUrl: String
): SubmitPostResult {
    val doc = if ('<' in resp.body) Jsoup.parse(resp.body) else null
    if (doc != null && ForumParser.isCloudflareChallenge(doc)) {
        throw CloudflareChallengeException(challengeUrl)
    }
    val json = runCatching { JSONObject(resp.body) }.getOrNull()
    if (json == null) {
        if (ForumParser.isLoginPage(doc ?: Jsoup.parse(resp.body), resp.finalUrl)) {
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

internal fun requireLogoutConfirmation(doc: Document, finalUrl: String) {
    if (!ForumParser.isLoginPage(doc, finalUrl)) {
        throw IOException("未能确认退出登录，请刷新帐号状态后重试")
    }
}
