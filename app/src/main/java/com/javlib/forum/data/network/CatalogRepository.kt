package com.javlib.forum.data.network

import com.javlib.forum.data.model.CatalogListTarget
import com.javlib.forum.data.model.CatalogSearchType
import com.javlib.forum.data.model.CatalogSection
import com.javlib.forum.data.model.ComboLookupKind
import com.javlib.forum.data.model.ComboLookupOption
import com.javlib.forum.data.model.ComboSearchDraft
import com.javlib.forum.data.model.GenreGroup
import com.javlib.forum.data.model.StarListPage
import com.javlib.forum.data.model.VideoCommentPage
import com.javlib.forum.data.model.VideoDetail
import com.javlib.forum.data.model.VideoFavoriteType
import com.javlib.forum.data.model.VideoListPage
import com.javlib.forum.data.model.VideoSearchResult
import org.json.JSONObject
import org.jsoup.nodes.Document
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

class CatalogRepository(
    val sessionStore: SessionStore,
    private val webEngine: WebViewHttpEngine
) {
    @Volatile
    private var cachedGenresKey: String? = null

    @Volatile
    private var cachedGenres: List<GenreGroup>? = null

    fun onMirrorOrSessionChanged() {
        cachedGenresKey = null
        cachedGenres = null
    }

    private suspend fun <T> readCatalogPage(
        path: String,
        parse: (Document, WebViewHttpResponse) -> T
    ): T {
        val url = sessionStore.buildUrl(path)
        val response = webEngine.fetch(url)
        return response.parsePage(url, loginUrl = sessionStore.buildUrl("myaccount.php"), parse = parse)
    }

    private fun enc(value: String): String =
        URLEncoder.encode(value.trim(), StandardCharsets.UTF_8.name())

    suspend fun fetchSectionVideos(
        section: CatalogSection,
        mode: Int = 1,
        page: Int = 1
    ): VideoListPage {
        val basePath = requireNotNull(section.path) { "Section ${section.name} does not have a URL path" }
        val safePage = page.coerceAtLeast(1)
        val path = if (section.hasModeToggle) {
            "$basePath?mode=$mode&page=$safePage"
        } else {
            "$basePath?page=$safePage"
        }
        val baseOrigin = sessionStore.baseOrigin
        return readCatalogPage(path) { doc, _ ->
            parseCatalogVideoList(doc, safePage, baseOrigin)
        }
    }

    suspend fun fetchTargetVideos(
        target: CatalogListTarget,
        mode: Int = 1,
        page: Int = 1
    ): VideoSearchResult {
        val safePage = page.coerceAtLeast(1)
        val baseOrigin = sessionStore.baseOrigin
        val path = when (target) {
            is CatalogListTarget.Genre -> "vl_genre.php?g=${enc(target.genreId)}&mode=$mode&page=$safePage"
            is CatalogListTarget.Star -> "vl_star.php?s=${enc(target.starId)}&mode=$mode&page=$safePage"
            is CatalogListTarget.Director -> "vl_director.php?d=${enc(target.directorId)}&mode=$mode&page=$safePage"
            is CatalogListTarget.Maker -> "vl_maker.php?m=${enc(target.makerId)}&mode=$mode&page=$safePage"
            is CatalogListTarget.Label -> "vl_label.php?l=${enc(target.labelId)}&mode=$mode&page=$safePage"
            is CatalogListTarget.Search -> "${target.searchType.path}?keyword=${enc(target.keyword)}&page=$safePage"
            is CatalogListTarget.ResolvedSearch ->
                "${target.resultPath}?searchid=${enc(target.searchId)}&keyword=${enc(target.keywordParam)}&page=$safePage"
        }
        return readCatalogPage(path) { doc, resp ->
            if (target is CatalogListTarget.Search && CatalogParser.isVideoDetailPage(doc)) {
                VideoSearchResult.DirectDetail(
                    CatalogParser.parseVideoDetail(
                        doc = doc,
                        fallbackVideoId = CatalogParser.extractQueryParam(resp.finalUrl, "v").orEmpty(),
                        baseOrigin = baseOrigin,
                        finalUrl = resp.finalUrl
                    )
                )
            } else {
                VideoSearchResult.ListResult(
                    parseCatalogVideoList(doc, safePage, baseOrigin)
                )
            }
        }
    }

    suspend fun fetchGenres(forceRefresh: Boolean = false): List<GenreGroup> {
        val cacheKey = "${sessionStore.mirrorHost}/${sessionStore.languagePath}"
        if (!forceRefresh && cachedGenresKey == cacheKey) {
            cachedGenres?.let { return it }
        }
        val groups = readCatalogPage("genres.php") { doc, _ ->
            val groups = CatalogParser.parseGenres(doc)
            if (groups.isEmpty() && doc.selectFirst("#genres, div.genrebox") == null) {
                throw IOException("无法识别影片分类")
            }
            groups
        }
        if (groups.isNotEmpty()) {
            cachedGenresKey = cacheKey
            cachedGenres = groups
        }
        return groups
    }

    suspend fun fetchStarRanking(page: Int = 1): StarListPage {
        val safePage = page.coerceAtLeast(1)
        val baseOrigin = sessionStore.baseOrigin
        return readCatalogPage("star_mostfav.php?page=$safePage") { doc, _ ->
            val result = CatalogParser.parseStarRanking(doc, safePage, baseOrigin)
            if (result.items.isEmpty() && doc.selectFirst("div.starbox") == null) {
                throw IOException("无法识别演员列表")
            }
            result
        }
    }

    suspend fun fetchStarDirectory(prefix: String, page: Int = 1): StarListPage {
        val safePrefix = prefix.trim().uppercase().take(1).ifEmpty { "A" }
        val safePage = page.coerceAtLeast(1)
        val baseOrigin = sessionStore.baseOrigin
        return readCatalogPage("star_list.php?prefix=${enc(safePrefix)}&page=$safePage") { doc, _ ->
            val result = CatalogParser.parseStarDirectory(doc, safePage, baseOrigin)
            if (result.items.isEmpty() && doc.selectFirst("div.starbox") == null) {
                throw IOException("无法识别演员列表")
            }
            result
        }
    }

    suspend fun fetchVideoDetail(videoId: String): VideoDetail {
        val cleanId = videoId.trim()
        val baseOrigin = sessionStore.baseOrigin
        return readCatalogPage(videoDetailPath(cleanId)) { doc, resp ->
            if (!CatalogParser.isVideoDetailPage(doc)) throw IOException("无法识别影片详情")
            CatalogParser.parseVideoDetail(
                doc = doc,
                fallbackVideoId = cleanId,
                baseOrigin = baseOrigin,
                finalUrl = resp.finalUrl
            )
        }
    }

    suspend fun fetchVideoCommentsPage(
        videoId: String,
        page: Int = 1,
        allLanguages: Boolean = false
    ): VideoCommentPage {
        val safePage = page.coerceAtLeast(1)
        val mode = if (allLanguages) 2 else 1
        return readCatalogPage("videocomments.php?v=${enc(videoId)}&mode=$mode&page=$safePage") { doc, _ ->
            CatalogParser.parseVideoCommentPage(doc, safePage, isReviews = false)
        }
    }

    suspend fun fetchVideoReviewsPage(
        videoId: String,
        page: Int = 1,
        allLanguages: Boolean = false
    ): VideoCommentPage {
        val safePage = page.coerceAtLeast(1)
        val mode = if (allLanguages) 2 else 1
        return readCatalogPage("videoreviews.php?v=${enc(videoId)}&mode=$mode&page=$safePage") { doc, _ ->
            CatalogParser.parseVideoCommentPage(doc, safePage, isReviews = true)
        }
    }

    suspend fun toggleVideoFavoriteStatus(
        ajaxId: String,
        type: VideoFavoriteType,
        currentlyMarked: Boolean
    ) {
        val cleanId = ajaxId.trim()
        if (cleanId.isEmpty()) throw IOException("缺少影片标识")
        val endpoint = if (currentlyMarked) "../ajax/ajax_cv_favoriteremove.php" else "../ajax/ajax_cv_favoriteadd.php"
        val url = sessionStore.buildUrl(endpoint)
        val resp = webEngine.fetch(
            url = url,
            postForm = mapOf(
                "type" to type.typeCode.toString(),
                "targetid" to cleanId
            )
        )
        if (ForumParser.isCloudflareChallenge(resp.body)) {
            throw CloudflareChallengeException(url)
        }
        val parsed = parseVideoFavoriteAjaxResponse(resp.body)
        if (parsed.needsLogin) throw LoginRequiredException(parsed.message)
        if (!parsed.ok) throw IOException(parsed.message)
    }

    suspend fun submitVideoRating(ajaxId: String, score: Int): String? {
        val cleanId = ajaxId.trim()
        if (cleanId.isEmpty()) throw IOException("缺少影片标识")
        val safeScore = score.coerceIn(1, 10)
        val url = sessionStore.buildUrl("../ajax/ajax_cv_review_edit.php")
        val resp = webEngine.fetch(
            url = url,
            postForm = mapOf(
                "lang" to sessionStore.languagePath,
                "targetid" to cleanId,
                "score" to safeScore.toString()
            )
        )
        if (ForumParser.isCloudflareChallenge(resp.body)) {
            throw CloudflareChallengeException(url)
        }
        val parsed = parseVideoRatingAjaxResponse(resp.body)
        if (parsed.needsLogin) throw LoginRequiredException(parsed.message)
        if (!parsed.ok) throw IOException(parsed.message)
        return parsed.updatedScore
    }

    suspend fun submitSimpleSearch(
        type: CatalogSearchType,
        keyword: String
    ): CatalogListTarget.ResolvedSearch {
        val ajaxType = type.simpleAjaxType ?: throw IOException("不支持的搜索类型")
        val cleanKeyword = keyword.trim()
        val url = sessionStore.buildUrl("../ajax/ajax_simplesearch.php")
        val resp = webEngine.fetch(
            url = url,
            postForm = mapOf(
                "type" to ajaxType.toString(),
                "data" to cleanKeyword
            )
        )
        if (ForumParser.isCloudflareChallenge(resp.body)) {
            throw CloudflareChallengeException(url)
        }
        val parsed = parseSearchAjaxResponse(resp.body)
        if (parsed.needsLogin) throw LoginRequiredException(parsed.message)
        if (!parsed.ok) throw IOException(parsed.message)
        return CatalogListTarget.ResolvedSearch(
            resultPath = parsed.url.ifBlank { type.path },
            searchId = parsed.searchId,
            keywordParam = cleanKeyword,
            displayTitle = "${type.label}: $cleanKeyword"
        )
    }

    suspend fun lookupComboOptions(
        kind: ComboLookupKind,
        query: String
    ): List<ComboLookupOption> {
        val cleanQuery = query.trim()
        if (cleanQuery.length < 2) return emptyList()
        val url = sessionStore.buildUrl(
            "${kind.endpoint}?lang=${enc(sessionStore.languagePath)}&data=${enc(cleanQuery)}"
        )
        val resp = webEngine.fetch(url)
        if (ForumParser.isCloudflareChallenge(resp.body)) {
            throw CloudflareChallengeException(url)
        }
        return parseComboLookupResponse(resp.body)
    }

    suspend fun submitComboSearch(draft: ComboSearchDraft): CatalogListTarget.ResolvedSearch {
        val url = sessionStore.buildUrl("../ajax/ajax_combosearch.php")
        val resp = webEngine.fetch(url = url, postForm = draft.toPostForm())
        if (ForumParser.isCloudflareChallenge(resp.body)) {
            throw CloudflareChallengeException(url)
        }
        val parsed = parseSearchAjaxResponse(resp.body)
        if (parsed.needsLogin) throw LoginRequiredException(parsed.message)
        if (!parsed.ok) throw IOException(parsed.message)
        return CatalogListTarget.ResolvedSearch(
            resultPath = parsed.url.ifBlank { "vl_searchbycombo.php" },
            searchId = parsed.searchId,
            keywordParam = draft.buildSummaryKeyword(),
            displayTitle = "多重筛选"
        )
    }
}

internal data class SearchAjaxResult(
    val ok: Boolean,
    val url: String = "",
    val searchId: String = "",
    val needsLogin: Boolean = false,
    val cooldownSeconds: Int = 0,
    val message: String = ""
)

internal fun parseSearchAjaxResponse(body: String): SearchAjaxResult {
    return runCatching {
        val obj = JSONObject(body)
        val error = obj.optInt("ERROR", 0)
        when {
            error > 0 -> {
                val resultUrl = obj.optString("URL", "").trim()
                val searchId = obj.optString("ID", "").trim()
                if (searchId.isEmpty() || searchId == "0") {
                    SearchAjaxResult(ok = false, message = "未获取到搜索结果编号，请重试")
                } else {
                    SearchAjaxResult(ok = true, url = resultUrl, searchId = searchId)
                }
            }
            error == -3 -> {
                val delay = obj.optInt("DELAY", 0).coerceAtLeast(0)
                val msg = if (delay > 0) "搜索过于频繁，请 ${delay} 秒后再试" else "搜索过于频繁，请稍后再试"
                SearchAjaxResult(ok = false, cooldownSeconds = delay, message = msg)
            }
            error == -2 || error == -99 -> SearchAjaxResult(
                ok = false,
                needsLogin = true,
                message = "请先登录后再使用进阶搜索"
            )
            else -> SearchAjaxResult(ok = false, message = "搜索请求失败，请稍后重试")
        }
    }.getOrElse {
        SearchAjaxResult(ok = false, message = "搜索响应解析失败，请稍后重试")
    }
}

internal fun parseComboLookupResponse(body: String): List<ComboLookupOption> {
    return runCatching {
        val obj = JSONObject(body)
        if (obj.optInt("ERROR", 0) <= 0) return@runCatching emptyList()
        val arr = obj.optJSONArray("Queue") ?: return@runCatching emptyList()
        buildList<ComboLookupOption> {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val key = item.optString("key", "").trim()
                val value = item.optString("value", "").trim()
                if (key.isNotEmpty() && value.isNotEmpty()) {
                    add(ComboLookupOption(key = key, label = value))
                }
            }
        }
    }.getOrDefault(emptyList())
}

internal data class VideoFavoriteAjaxResult(
    val ok: Boolean,
    val needsLogin: Boolean = false,
    val message: String = ""
)

internal fun parseVideoFavoriteAjaxResponse(body: String): VideoFavoriteAjaxResult {
    return runCatching {
        val obj = JSONObject(body)
        val error = obj.optInt("ERROR", 0)
        when {
            error > 0 -> VideoFavoriteAjaxResult(ok = true)
            error == -2 -> VideoFavoriteAjaxResult(ok = false, needsLogin = true, message = "请先登录后再标记影片状态")
            else -> VideoFavoriteAjaxResult(ok = false, message = "操作失败，请稍后重试")
        }
    }.getOrElse {
        VideoFavoriteAjaxResult(ok = false, message = "响应解析失败，请稍后重试")
    }
}

internal data class VideoRatingAjaxResult(
    val ok: Boolean,
    val needsLogin: Boolean = false,
    val updatedScore: String? = null,
    val message: String = ""
)

internal fun parseVideoRatingAjaxResponse(body: String): VideoRatingAjaxResult {
    return runCatching {
        val obj = JSONObject(body)
        val error = obj.optInt("ERROR", 0)
        when {
            error > 0 -> {
                val rawScore = obj.optString("SCORE", "").trim()
                val formattedScore = rawScore.toDoubleOrNull()?.let {
                    String.format(Locale.US, "%.2f", it / 10.0)
                }
                VideoRatingAjaxResult(ok = true, updatedScore = formattedScore)
            }
            error == -2 || error == -21 -> VideoRatingAjaxResult(
                ok = false,
                needsLogin = true,
                message = "请先登录后再评分"
            )
            error == -6 -> VideoRatingAjaxResult(ok = false, message = "操作过于频繁，请稍后再试")
            else -> VideoRatingAjaxResult(ok = false, message = "评分提交失败，请稍后重试")
        }
    }.getOrElse {
        VideoRatingAjaxResult(ok = false, message = "响应解析失败，请稍后重试")
    }
}

internal fun videoDetailPath(videoId: String): String =
    "?v=${URLEncoder.encode(videoId.trim(), StandardCharsets.UTF_8.name())}"

internal fun parseCatalogVideoList(doc: Document, page: Int, baseOrigin: String): VideoListPage {
    if (doc.selectFirst("div.videos, #videoitems") == null) {
        throw IOException("无法识别影片列表")
    }
    return CatalogParser.parseVideoList(doc, page, baseOrigin)
}
