package com.javlib.forum.data.network

import com.javlib.forum.data.model.DefaultMirrors
import com.javlib.forum.data.model.GenreGroup
import com.javlib.forum.data.model.NamedRef
import com.javlib.forum.data.model.PreviewImage
import com.javlib.forum.data.model.StarItem
import com.javlib.forum.data.model.StarListPage
import com.javlib.forum.data.model.VideoComment
import com.javlib.forum.data.model.VideoCommentPage
import com.javlib.forum.data.model.VideoDetail
import com.javlib.forum.data.model.VideoItem
import com.javlib.forum.data.model.VideoListPage
import com.javlib.forum.data.model.VideoUserStatus
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

object CatalogParser {
    private val leadingRankRegex = Regex("""^\s*#?(\d+)[\.\s、:：]+(.+)$""")
    private val videoLinkPathRegex = Regex(
        """^(?:https?://[^/]+)?(?:\./|/(?:cn|tw|ja|en)/|/)?(?:index\.php)?\?.*$""",
        RegexOption.IGNORE_CASE
    )
    private val forumOrOtherPhpRegex = Regex(
        """^(?:publictopic|publicgroup|publicgroups|pm_|user|myaccount|login|logout|vl_|star_|genres)""",
        RegexOption.IGNORE_CASE
    )

    fun normalizeAssetUrl(raw: String, baseOrigin: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val origin = baseOrigin.trimEnd('/')
        return when {
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("/") -> "$origin$trimmed"
            trimmed.startsWith("./") -> "$origin/${trimmed.removePrefix("./")}"
            else -> "$origin/$trimmed"
        }
    }

    fun extractQueryParam(url: String, param: String): String? {
        val qIdx = url.indexOf('?')
        if (qIdx < 0 || qIdx == url.lastIndex) return null
        val queryPart = url.substring(qIdx + 1).substringBefore('#')
        for (pair in queryPart.split('&')) {
            if (pair.isEmpty()) continue
            val eqIdx = pair.indexOf('=')
            val key = if (eqIdx >= 0) pair.substring(0, eqIdx) else pair
            if (key.equals(param, ignoreCase = true)) {
                val rawVal = if (eqIdx >= 0) pair.substring(eqIdx + 1) else ""
                if (rawVal.isBlank()) return null
                return runCatching {
                    URLDecoder.decode(rawVal, StandardCharsets.UTF_8.name())
                }.getOrDefault(rawVal).takeIf { it.isNotBlank() }
            }
        }
        return null
    }

    fun parseVideoLink(rawUrl: String, mirrorHost: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        val requestUrl = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
        if (requestUrl.startsWith("http://", true) || requestUrl.startsWith("https://", true)) {
            val host = ImageRequestPolicy.extractHost(requestUrl).removePrefix("www.")
            if (host.isEmpty() || (host != normalizeMirrorHost(mirrorHost).removePrefix("www.") &&
                    DefaultMirrors.none { host == it.host.removePrefix("www.") })
            ) return null
        }
        val withoutFragment = requestUrl.substringBefore('#')
        val pathPart = withoutFragment.substringBefore('?')
        val lastSegment = pathPart.substringAfterLast('/')
        if (lastSegment.isNotEmpty() &&
            !lastSegment.equals("index.php", ignoreCase = true) &&
            lastSegment != "." &&
            forumOrOtherPhpRegex.containsMatchIn(lastSegment)
        ) {
            return null
        }
        if (!videoLinkPathRegex.matches(withoutFragment)) return null
        val videoId = extractQueryParam(withoutFragment, "v") ?: return null
        return videoId.takeIf { it.matches(Regex("""[A-Za-z0-9_-]{4,32}""")) }
    }

    fun parsePagination(doc: Document, fallbackPage: Int): Triple<Int, Int, Boolean> {
        val selector = doc.selectFirst("div.page_selector")
            ?: return Triple(fallbackPage.coerceAtLeast(1), fallbackPage.coerceAtLeast(1), false)

        val currentPage = selector.selectFirst("span.page.current, a.page.current")
            ?.text()
            ?.trim()
            ?.toIntOrNull()
            ?: fallbackPage.coerceAtLeast(1)

        var maxPage = currentPage
        selector.selectFirst("a.page.last")?.let { lastLink ->
            extractQueryParam(lastLink.attr("href"), "page")?.toIntOrNull()?.let { p ->
                if (p > maxPage) maxPage = p
            }
        }
        selector.select("a.page").forEach { link ->
            link.text().trim().toIntOrNull()?.let { p ->
                if (p > maxPage) maxPage = p
            }
            extractQueryParam(link.attr("href"), "page")?.toIntOrNull()?.let { p ->
                if (p > maxPage) maxPage = p
            }
        }

        val hasNext = selector.selectFirst("a.page.next") != null || currentPage < maxPage
        return Triple(currentPage.coerceAtLeast(1), maxPage.coerceAtLeast(currentPage.coerceAtLeast(1)), hasNext)
    }

    fun parseVideoList(doc: Document, fallbackPage: Int, baseOrigin: String): VideoListPage {
        val nodes = doc.select("div.videos div.video").ifEmpty {
            doc.select("#videoitems div.video")
        }
        val seen = LinkedHashSet<String>()
        val items = mutableListOf<VideoItem>()
        for (node in nodes) {
            val link = node.selectFirst("a[href]") ?: continue
            val href = link.attr("href")
            val videoId = extractQueryParam(href, "v")
                ?: node.id().removePrefix("vid_").takeIf { it.isNotBlank() && it != node.id() }
                ?: continue
            if (!seen.add(videoId)) continue

            val code = node.selectFirst(".id")?.text()?.trim().orEmpty()
            val title = node.selectFirst(".title")?.text()?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: link.attr("title").trim()
            val imgEl = node.selectFirst("img")
            val rawCover = imgEl?.attr("src")?.takeIf { it.isNotBlank() }
                ?: imgEl?.attr("data-src")?.takeIf { it.isNotBlank() }
                .orEmpty()
            val coverUrl = normalizeAssetUrl(rawCover, baseOrigin)

            items += VideoItem(
                videoId = videoId,
                code = code,
                title = title,
                coverUrl = coverUrl
            )
        }
        val (currentPage, totalPages, hasNextPage) = parsePagination(doc, fallbackPage)
        return VideoListPage(
            items = items,
            currentPage = currentPage,
            totalPages = totalPages,
            hasNextPage = hasNextPage
        )
    }

    fun isVideoDetailPage(doc: Document): Boolean =
        doc.selectFirst("#video_title, #video_jacket_img, #video_id") != null

    fun parseVideoDetail(
        doc: Document,
        fallbackVideoId: String,
        baseOrigin: String,
        finalUrl: String = ""
    ): VideoDetail {
        val videoId = extractQueryParam(finalUrl, "v")
            ?: fallbackVideoId.trim()

        val code = doc.selectFirst("#video_id td.text")
            ?.text()?.trim()
            ?: doc.selectFirst("#video_id span.spec")?.text()?.trim()
            .orEmpty()

        val rawTitle = doc.selectFirst("#video_title h3.post-title a")?.text()?.trim()
            ?: doc.selectFirst("#video_title h3.post-title")?.text()?.trim()
            ?: doc.selectFirst("#video_title")?.text()?.trim()
            .orEmpty()

        val title = if (code.isNotEmpty() && rawTitle.startsWith(code, ignoreCase = true)) {
            rawTitle.substring(code.length).trim().ifEmpty { rawTitle }
        } else {
            rawTitle
        }

        val jacketEl = doc.selectFirst("#video_jacket_img")
            ?: doc.selectFirst("#video_jacket img")
        val rawCover = jacketEl?.attr("src")?.takeIf { it.isNotBlank() }
            ?: jacketEl?.attr("data-src")?.takeIf { it.isNotBlank() }
            .orEmpty()
        val coverUrl = normalizeAssetUrl(rawCover, baseOrigin)

        val releaseDate = doc.selectFirst("#video_date td.text")?.text()?.trim().orEmpty()
        val rawLength = doc.selectFirst("#video_length span.text")?.text()?.trim()
            ?: doc.selectFirst("#video_length td.text")?.text()?.trim()
            .orEmpty()
        val lengthMinutes = Regex("""\d+""").find(rawLength)?.value.orEmpty()

        val director = parseSingleNamedRef(doc.selectFirst("#video_director span.director a, #video_director a"), "d")
        val maker = parseSingleNamedRef(doc.selectFirst("#video_maker span.maker a, #video_maker a"), "m")
        val label = parseSingleNamedRef(doc.selectFirst("#video_label span.label a, #video_label a"), "l")

        val rawScore = doc.selectFirst("#video_review span.score")?.text()?.trim().orEmpty()
        val score = rawScore.trim().removePrefix("(").removeSuffix(")").trim()

        val genres = doc.select("#video_genres span.genre a, #video_genres a[href*=vl_genre.php]")
            .mapNotNull { parseSingleNamedRef(it, "g") }
            .distinctBy { it.id.ifEmpty { it.name } }

        val cast = doc.select("#video_cast span.star a, #video_cast a[href*=vl_star.php]")
            .mapNotNull { parseSingleNamedRef(it, "s") }
            .distinctBy { it.id.ifEmpty { it.name } }

        val reviews = parseCommentsFromSection(doc.selectFirst("#video_reviews"))
        val comments = parseCommentsFromSection(doc.selectFirst("#video_comments"))
        val hasMoreReviews = doc.selectFirst("#video_reviews_all a, #video_reviews_alllang a") != null ||
            reviews.size >= 3
        val hasMoreComments = doc.selectFirst("#video_comments_all a, #video_comments_alllang a") != null ||
            comments.size >= 10
        val previewImages = parsePreviewImages(doc, baseOrigin)
        val ajaxId = parseVideoAjaxId(doc, videoId)
        val userStatus = parseVideoUserStatus(doc)

        return VideoDetail(
            videoId = videoId,
            code = code,
            title = title,
            coverUrl = coverUrl,
            releaseDate = releaseDate,
            lengthMinutes = lengthMinutes,
            director = director,
            maker = maker,
            label = label,
            score = score,
            genres = genres,
            cast = cast,
            reviews = reviews,
            comments = comments,
            previewImages = previewImages,
            ajaxId = ajaxId,
            userStatus = userStatus,
            hasMoreReviews = hasMoreReviews,
            hasMoreComments = hasMoreComments
        )
    }

    internal fun parseVideoCommentPage(
        doc: Document,
        page: Int,
        isReviews: Boolean
    ): VideoCommentPage {
        val container = doc.selectFirst(if (isReviews) "#video_reviews" else "#video_comments") ?: doc.body()
        val items = parseCommentsFromSection(container)
        val (currentPage, totalPages, hasNext) = parsePagination(doc, page.coerceAtLeast(1))
        return VideoCommentPage(
            items = items,
            currentPage = currentPage,
            totalPages = totalPages,
            hasNextPage = hasNext
        )
    }

    private val ajaxIdRegex = Regex("""\${'$'}ajaxid\s*=\s*['"]?([A-Za-z0-9_-]+)['"]?""")

    internal fun parseVideoAjaxId(doc: Document, fallbackVideoId: String): String {
        for (script in doc.select("script")) {
            val match = ajaxIdRegex.find(script.data())
            if (match != null) {
                val id = match.groupValues[1].trim()
                if (id.isNotEmpty()) return id
            }
        }
        return fallbackVideoId
    }

    private fun isFavoriteSpanMarked(span: Element?): Boolean {
        span ?: return false
        val darkBtn = span.selectFirst(".smalldarkbutton") ?: return false
        if (darkBtn.hasClass("hidden")) return false
        val style = darkBtn.attr("style").replace(" ", "").lowercase()
        return !style.contains("display:none")
    }

    internal fun parseVideoUserStatus(doc: Document): VideoUserStatus {
        val favRoot = doc.selectFirst("#video_favorite_edit")
        val subscribed = favRoot?.selectFirst("#subscribed")
        val watched = favRoot?.selectFirst("#watched")
        val owned = favRoot?.selectFirst("#owned")
        val userScore = doc.selectFirst("#video_review input[type=radio][checked]")
            ?.attr("value")
            ?.trim()
            ?.toIntOrNull()
            ?.takeIf { it in 1..10 }
        return VideoUserStatus(
            wanted = isFavoriteSpanMarked(subscribed),
            wantedCount = subscribed?.selectFirst("a")?.text()?.trim()?.toIntOrNull() ?: 0,
            watched = isFavoriteSpanMarked(watched),
            watchedCount = watched?.selectFirst("a")?.text()?.trim()?.toIntOrNull() ?: 0,
            owned = isFavoriteSpanMarked(owned),
            ownedCount = owned?.selectFirst("a")?.text()?.trim()?.toIntOrNull() ?: 0,
            userScore = userScore
        )
    }

    private val dmmThumbRegex = Regex("""(?<!jp)-(\d+)\.(jpg|jpeg|webp|png)$""", RegexOption.IGNORE_CASE)
    private val directImageExtRegex = Regex("""\.(jpg|jpeg|webp|png)(?:[?#].*)?$""", RegexOption.IGNORE_CASE)

    internal fun upgradeDmmPreviewUrl(url: String): String {
        val trimmed = url.trim()
        if (!trimmed.contains("pics.dmm.co.jp", ignoreCase = true)) return trimmed
        return dmmThumbRegex.replace(trimmed) { m -> "jp-${m.groupValues[1]}.${m.groupValues[2]}" }
    }

    private fun parsePreviewImages(doc: Document, baseOrigin: String): List<PreviewImage> {
        val container = doc.selectFirst("div.previewthumbs") ?: return emptyList()
        val seen = LinkedHashSet<String>()
        val result = mutableListOf<PreviewImage>()

        val anchors = container.select("a:not(.btn_videoplayer)")
        if (anchors.isNotEmpty()) {
            for (a in anchors) {
                val img = a.selectFirst("img") ?: continue
                val rawThumb = img.attr("src")
                    .ifBlank { img.attr("data-src") }
                    .ifBlank { img.attr("data-original") }
                    .ifBlank { img.attr("data-lazy-src") }
                val thumbUrl = normalizeAssetUrl(rawThumb, baseOrigin)
                if (thumbUrl.isBlank()) continue
                val href = a.attr("href").trim()
                val fullUrl = if (href.isNotBlank() && directImageExtRegex.containsMatchIn(href)) {
                    normalizeAssetUrl(href, baseOrigin)
                } else {
                    upgradeDmmPreviewUrl(thumbUrl)
                }
                if (seen.add(fullUrl)) {
                    result += PreviewImage(thumbUrl = thumbUrl, fullUrl = fullUrl)
                }
            }
        }
        if (result.isEmpty()) {
            for (img in container.select("img")) {
                val rawThumb = img.attr("src")
                    .ifBlank { img.attr("data-src") }
                    .ifBlank { img.attr("data-original") }
                    .ifBlank { img.attr("data-lazy-src") }
                val thumbUrl = normalizeAssetUrl(rawThumb, baseOrigin)
                if (thumbUrl.isBlank()) continue
                val fullUrl = upgradeDmmPreviewUrl(thumbUrl)
                if (seen.add(fullUrl)) {
                    result += PreviewImage(thumbUrl = thumbUrl, fullUrl = fullUrl)
                }
            }
        }
        return result
    }

    private fun parseSingleNamedRef(anchor: Element?, paramName: String): NamedRef? {
        anchor ?: return null
        val name = anchor.text().trim()
        if (name.isEmpty()) return null
        val id = extractQueryParam(anchor.attr("href"), paramName).orEmpty()
        return NamedRef(id = id, name = name)
    }

    private fun parseCommentsFromSection(container: Element?): List<VideoComment> {
        container ?: return emptyList()
        val tables = container.select("table.comment, table.review")
        val out = mutableListOf<VideoComment>()
        for (table in tables) {
            val author = table.selectFirst("td.info div.userid a, td.info div.userid, span.userid a, td.userid a, td.userid")
                ?.text()?.trim().orEmpty()
            val date = table.selectFirst("td.info div.date, td.date, span.date")
                ?.text()?.trim().orEmpty()
            val spanScore = table.selectFirst("span.score")
                ?.text()?.trim()?.removePrefix("(")?.removeSuffix(")")?.trim().orEmpty()
            val score = spanScore.ifBlank {
                val ratingEl = table.selectFirst("td.info div[class^=rating], div[class^=rating]")
                val fromTitle = ratingEl?.attr("title")?.trim().orEmpty()
                fromTitle.ifBlank {
                    ratingEl?.className()?.let { cls ->
                        Regex("""rating(\d+)""").find(cls)?.groupValues?.get(1)
                    }.orEmpty()
                }
            }
            val rawTextarea = table.selectFirst("td.t textarea.hidden, textarea.hidden")
                ?.text()?.trim()
                ?.takeIf { it.isNotEmpty() }
            val renderedText = table.selectFirst("td.t div.text, div.text")
                ?.text()?.trim()
                ?: table.selectFirst("td.t")?.clone()?.apply { select("textarea.hidden").remove() }?.text()?.trim()
                .orEmpty()
            val content = when {
                rawTextarea != null -> ForumParser.stripBbcode(rawTextarea).ifBlank { renderedText }
                else -> ForumParser.stripBbcode(renderedText)
            }
            if (content.isNotEmpty() || author.isNotEmpty()) {
                out += VideoComment(
                    author = author.ifEmpty { "匿名用户" },
                    date = date,
                    content = content,
                    score = score
                )
            }
        }
        return out
    }

    fun parseGenres(doc: Document): List<GenreGroup> {
        val root = doc.selectFirst("#genres, div.genrebox, #rightcolumn") ?: doc.body()
        val groups = mutableListOf<GenreGroup>()
        val seenIds = HashSet<String>()

        var currentTitle: String? = null
        var currentItems = mutableListOf<NamedRef>()

        fun flushGroup() {
            if (currentItems.isNotEmpty()) {
                groups += GenreGroup(
                    title = currentTitle?.takeIf { it.isNotBlank() } ?: "全部分类",
                    genres = currentItems.toList()
                )
                currentItems = mutableListOf()
            }
        }

        val candidates = root.select("div.genreheading, h2, div.genreitem")
        if (candidates.any { it.hasClass("genreheading") || it.tagName() == "h2" }) {
            for (el in candidates) {
                if (el.hasClass("genreheading") || el.tagName() == "h2") {
                    flushGroup()
                    currentTitle = el.text().trim()
                } else {
                    val link = el.selectFirst("a[href*=vl_genre.php]") ?: continue
                    val id = extractQueryParam(link.attr("href"), "g") ?: continue
                    val name = link.text().trim()
                    if (name.isNotEmpty() && seenIds.add(id)) {
                        currentItems += NamedRef(id = id, name = name)
                    }
                }
            }
            flushGroup()
        }

        if (groups.isEmpty()) {
            val flat = mutableListOf<NamedRef>()
            root.select("a[href*=vl_genre.php]").forEach { link ->
                val id = extractQueryParam(link.attr("href"), "g") ?: return@forEach
                val name = link.text().trim()
                if (name.isNotEmpty() && seenIds.add(id)) {
                    flat += NamedRef(id = id, name = name)
                }
            }
            if (flat.isNotEmpty()) {
                groups += GenreGroup(title = "全部分类", genres = flat)
            }
        }

        return groups
    }

    fun parseStarRanking(doc: Document, fallbackPage: Int, baseOrigin: String): StarListPage {
        val searchItems = doc.select("div.starbox div.searchitem")
        val nodes = when {
            searchItems.isNotEmpty() -> searchItems
            doc.select("div.starbox").isNotEmpty() -> doc.select("div.starbox")
            else -> emptyList()
        }

        val seen = LinkedHashSet<String>()
        val rawItems = mutableListOf<StarItem>()
        val (currentPage, totalPages, hasNextPage) = parsePagination(doc, fallbackPage)

        if (nodes.isNotEmpty()) {
            nodes.forEachIndexed { idx, node ->
                val link = node.selectFirst("a[href*=vl_star.php]") ?: return@forEachIndexed
                val starId = extractQueryParam(link.attr("href"), "s") ?: return@forEachIndexed
                if (!seen.add(starId)) return@forEachIndexed

                val rawText = node.text().trim()
                val linkText = link.text().trim()
                var parsedRank: Int? = null
                var name = linkText
                leadingRankRegex.matchEntire(rawText)?.let { m ->
                    parsedRank = m.groupValues[1].toIntOrNull()
                    if (name == rawText || name.isBlank()) {
                        name = m.groupValues[2].trim()
                    }
                }
                leadingRankRegex.matchEntire(name)?.let { m ->
                    if (parsedRank == null) parsedRank = m.groupValues[1].toIntOrNull()
                    name = m.groupValues[2].trim()
                }
                val imgEl = node.selectFirst("img")
                val avatarUrl = imgEl?.let {
                    val raw = it.attr("src")
                        .ifBlank { it.attr("data-src") }
                        .ifBlank { it.attr("data-original") }
                        .ifBlank { it.attr("data-lazy-src") }
                    normalizeAssetUrl(raw, baseOrigin)
                }.orEmpty()

                rawItems += StarItem(
                    starId = starId,
                    name = name.ifBlank { linkText },
                    rank = parsedRank ?: (idx + 1),
                    avatarUrl = avatarUrl
                )
            }
        } else {
            val container = doc.selectFirst("#rightcolumn") ?: doc.body()
            container.select("a[href*=vl_star.php]").forEachIndexed { idx, link ->
                val starId = extractQueryParam(link.attr("href"), "s") ?: return@forEachIndexed
                if (!seen.add(starId)) return@forEachIndexed
                val name = link.text().trim()
                if (name.isEmpty()) return@forEachIndexed
                rawItems += StarItem(
                    starId = starId,
                    name = name,
                    rank = idx + 1,
                    avatarUrl = ""
                )
            }
        }

        // Keep explicit parsed ranks when present; avoid regressing ranks on partial last pages.
        val items = if (currentPage == 1 || rawItems.all { it.rank != null && it.rank > rawItems.size }) {
            rawItems
        } else {
            val allExplicit = rawItems.all { it.rank != null }
            if (allExplicit && hasNextPage) {
                val pageOffset = (currentPage - 1) * rawItems.size
                rawItems.mapIndexed { idx, item -> item.copy(rank = pageOffset + idx + 1) }
            } else {
                rawItems.map { it.copy(rank = null) }
            }
        }

        return StarListPage(
            items = items,
            currentPage = currentPage,
            totalPages = totalPages,
            hasNextPage = hasNextPage
        )
    }

    fun parseStarDirectory(doc: Document, fallbackPage: Int, baseOrigin: String): StarListPage {
        val links = doc.select("div.starbox div.searchitem a[href*=vl_star.php]").ifEmpty {
            val root = doc.selectFirst("#rightcolumn") ?: doc.body()
            root.select("a[href*=vl_star.php]")
        }
        val seen = LinkedHashSet<String>()
        val items = mutableListOf<StarItem>()
        for (link in links) {
            val starId = extractQueryParam(link.attr("href"), "s") ?: continue
            if (!seen.add(starId)) continue
            val name = link.text().trim()
            if (name.isEmpty()) continue
            val imgEl = link.parent()?.selectFirst("img")
            val avatarUrl = imgEl?.let {
                normalizeAssetUrl(
                    it.attr("src").ifBlank { it.attr("data-src") },
                    baseOrigin
                )
            }.orEmpty()
            items += StarItem(
                starId = starId,
                name = name,
                rank = null,
                avatarUrl = avatarUrl
            )
        }
        val (currentPage, totalPages, hasNextPage) = parsePagination(doc, fallbackPage)
        return StarListPage(
            items = items,
            currentPage = currentPage,
            totalPages = totalPages,
            hasNextPage = hasNextPage
        )
    }
}
