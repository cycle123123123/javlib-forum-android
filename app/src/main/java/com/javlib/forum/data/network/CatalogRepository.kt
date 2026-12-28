package com.javlib.forum.data.network

import com.javlib.forum.data.model.CatalogListTarget
import com.javlib.forum.data.model.CatalogSection
import com.javlib.forum.data.model.GenreGroup
import com.javlib.forum.data.model.StarListPage
import com.javlib.forum.data.model.VideoDetail
import com.javlib.forum.data.model.VideoListPage
import com.javlib.forum.data.model.VideoSearchResult
import org.jsoup.nodes.Document
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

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
}

internal fun videoDetailPath(videoId: String): String =
    "?v=${URLEncoder.encode(videoId.trim(), StandardCharsets.UTF_8.name())}"

internal fun parseCatalogVideoList(doc: Document, page: Int, baseOrigin: String): VideoListPage {
    if (doc.selectFirst("div.videos, #videoitems") == null) {
        throw IOException("无法识别影片列表")
    }
    return CatalogParser.parseVideoList(doc, page, baseOrigin)
}
