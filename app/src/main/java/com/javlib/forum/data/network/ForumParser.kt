package com.javlib.forum.data.network

import com.javlib.forum.data.model.CommentedItem
import com.javlib.forum.data.model.CommentedListPage
import com.javlib.forum.data.model.DefaultBoards
import com.javlib.forum.data.model.FavUsersPage
import com.javlib.forum.data.model.ForumBoard
import com.javlib.forum.data.model.ForumPost
import com.javlib.forum.data.model.ForumTopic
import com.javlib.forum.data.model.PostBlock
import com.javlib.forum.data.model.PrivateMessage
import com.javlib.forum.data.model.PrivateMessageDetail
import com.javlib.forum.data.model.SignaturePage
import com.javlib.forum.data.model.SocialUserItem
import com.javlib.forum.data.model.TopicDetailPage
import com.javlib.forum.data.model.TopicListPage
import com.javlib.forum.data.model.UserPostItem
import com.javlib.forum.data.model.UserPostsPage
import com.javlib.forum.data.model.UserProfile
import com.javlib.forum.data.model.UserPublicProfile
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.io.IOException
import java.net.URI

sealed interface PmListParseResult {
    data class Valid(val messages: List<PrivateMessage>) : PmListParseResult
    data class Unrecognized(val reason: String) : PmListParseResult
}

class PmParseException(message: String) : IOException(message)

sealed interface ForumLinkTarget {
    data class Topic(val topicId: Int, val page: Int = 1) : ForumLinkTarget
    data class Board(val boardId: Int, val page: Int = 1) : ForumLinkTarget
}

object ForumParser {

    private val JS_GID_REGEX = Regex("\\\$groupid\\s*=\\s*['\"]?(\\d+)['\"]?")
    private val JS_PID_REGEX = Regex("\\\$postid\\s*=\\s*['\"]([^'\"]*)['\"]")
    private val POST_TABLE_ID_REGEX = Regex("post_[0-9]+")
    private val CLOUDFLARE_TITLES = setOf(
        "just a moment", "请稍候", "請稍候", "正在进行安全验证", "正在進行安全驗證"
    )
    private val FLAG_CODE_REGEX = Regex("/([a-zA-Z]{2})\\.png")
    private val URL_REGEX = Regex("""https?://[^\s<>"'()\[\]{}]+""", RegexOption.IGNORE_CASE)
    private val IMAGE_EXT_REGEX = Regex("""\.(gif|jpe?g|png|webp|bmp)(\?.*)?$""", RegexOption.IGNORE_CASE)
    private val BBCODE_TOKEN_REGEX = Regex(
        """\[quote(?:=([^\]]*))?\]([\s\S]*?)\[/quote\]|\[hide\]([\s\S]*?)\[/hide\]|\[img\]([\s\S]*?)\[/img\]""",
        setOf(RegexOption.IGNORE_CASE)
    )
    private val BBCODE_URL_LABEL_REGEX = Regex("""\[url=([^\]]+)\]([\s\S]*?)\[/url\]""", RegexOption.IGNORE_CASE)
    private val BBCODE_URL_PLAIN_REGEX = Regex("""\[url\]([\s\S]*?)\[/url\]""", RegexOption.IGNORE_CASE)
    private val BBCODE_INLINE_TAG_REGEX = Regex("""\[/?(b|i|u|s|code|center|left|right|size|font|color)(?:=[^\]]*)?\]""", RegexOption.IGNORE_CASE)
    private val MULTI_NEWLINE_REGEX = Regex("\n{3,}")
    private val BBCODE_QUOTE_STRIP_REGEX = Regex("""\[quote[^\]]*\][\s\S]*?\[/quote\]""", RegexOption.IGNORE_CASE)
    private val BBCODE_IMG_STRIP_REGEX = Regex("""\[img\][\s\S]*?\[/img\]""", RegexOption.IGNORE_CASE)
    private val BBCODE_HIDE_STRIP_REGEX = Regex("""\[hide\][\s\S]*?\[/hide\]""", RegexOption.IGNORE_CASE)
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val RELATIVE_FORUM_URL_REGEX = Regex(
        """^(?:\./|/(?:cn|tw|ja|en)/)?(publictopic\.php|publicgroup\.php)\?.*$""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Recognizes JAVLibrary forum topic/board links across any mirror domain, language path,
     * query parameter order, or relative link format.
     */
    fun parseForumLink(rawUrl: String): ForumLinkTarget? {
        val cleaned = rawUrl.trim()
            .replace("&amp;", "&")
            .substringBefore('#')
        if (cleaned.isBlank()) return null

        val path = runCatching { URI(cleaned).path.orEmpty() }
            .getOrDefault(cleaned.substringBefore('?'))
            .lowercase()

        return when {
            path.endsWith("/publictopic.php") || path == "publictopic.php" -> {
                val tid = extractQueryInt(cleaned, "id")?.takeIf { it > 0 } ?: return null
                val page = extractQueryInt(cleaned, "page")?.takeIf { it > 0 } ?: 1
                ForumLinkTarget.Topic(topicId = tid, page = page)
            }
            path.endsWith("/publicgroup.php") || path == "publicgroup.php" -> {
                val bid = extractQueryInt(cleaned, "id")?.takeIf { it > 0 } ?: return null
                val page = extractQueryInt(cleaned, "page")?.takeIf { it > 0 } ?: 1
                ForumLinkTarget.Board(boardId = bid, page = page)
            }
            else -> null
        }
    }

    fun isCloudflareChallenge(html: String): Boolean {
        if ('<' !in html) return false
        val doc = Jsoup.parse(html)
        if (doc.selectFirst("#rightcolumn, table.pubgroup, #publicposts") != null) return false
        val title = doc.title().trimEnd('.', '…').trim().lowercase()
        return title in CLOUDFLARE_TITLES ||
            doc.selectFirst(
                "#challenge-form, #challenge-running, #cf-browser-verification, .cf-browser-verification, " +
                    "script[src*='/cdn-cgi/challenge-platform/']"
            ) != null
    }

    fun isLoginPage(html: String, finalUrl: String = ""): Boolean {
        if (finalUrl.contains("login.php", ignoreCase = true)) return true
        val doc = Jsoup.parse(html)
        return doc.select("input[name=userid]").isNotEmpty() &&
            doc.select("input[type=password]").isNotEmpty()
    }

    fun isLoggedIn(html: String, finalUrl: String = ""): Boolean {
        if (isLoginPage(html, finalUrl)) return false
        val doc = Jsoup.parse(html)
        return doc.select("a[href*=logout.php]").isNotEmpty() ||
            doc.select("#userinfo").isNotEmpty() ||
            doc.select("a[href*=mv_owned.php]").isNotEmpty() ||
            doc.select("a[href*=pm_inbox.php]").isNotEmpty() ||
            doc.select("table.pmlist").isNotEmpty()
    }

    fun parseBoards(html: String): List<ForumBoard> {
        val doc = Jsoup.parse(html)
        val rows = doc.select("table.pubgroup tr").drop(1)
        val result = mutableListOf<ForumBoard>()

        for (row in rows) {
            val link = row.selectFirst("td.left a[href*=publicgroup.php]") ?: continue
            val href = link.attr("href")
            val gid = extractQueryInt(href, "id") ?: continue
            val name = link.text().trim()
            val desc = row.selectFirst("td.left div.desc")?.text()?.trim().orEmpty()
            val cells = row.select("td")
            val topicsCount = cells.getOrNull(1)?.text()?.trim().orEmpty()
            val postsCount = cells.getOrNull(2)?.text()?.trim().orEmpty()
            val lastTime = cells.getOrNull(3)?.text()?.trim().orEmpty()

            result += ForumBoard(
                id = gid,
                name = name,
                description = desc,
                topicsCount = topicsCount,
                postsCount = postsCount,
                lastPostTime = lastTime
            )
        }
        return if (result.isNotEmpty()) result else DefaultBoards
    }

    fun parseBoardTopics(html: String, boardId: Int, fallbackPage: Int): TopicListPage {
        val doc = Jsoup.parse(html)
        val boardName = doc.selectFirst("#rightcolumn div.boxtitle")?.text()?.trim()
            ?.ifBlank { null }
            ?: DefaultBoards.find { it.id == boardId }?.name
            ?: "版块 #$boardId"

        val topics = mutableListOf<ForumTopic>()
        val rows = doc.select("table.pubgroup tr")
        for (row in rows) {
            if (row.id() == "header") continue
            val link = row.selectFirst("td.left a[href*=publictopic.php]") ?: continue
            val tid = extractQueryInt(link.attr("href"), "id") ?: continue
            val title = link.text().trim()
            val pinnedLevel = when {
                row.selectFirst("td.left span.icn_pinup2") != null -> 2
                row.selectFirst("td.left span.icn_pinup1") != null -> 1
                else -> 0
            }
            val cells = row.select("td")
            val author = cells.getOrNull(1)?.text()?.trim().orEmpty()
            val postsCount = cells.getOrNull(2)?.text()?.trim().orEmpty()
            val createdAt = cells.getOrNull(3)?.text()?.trim().orEmpty()
            val lastPostAt = cells.getOrNull(4)?.text()?.trim().orEmpty()

            topics += ForumTopic(
                id = tid,
                boardId = boardId,
                title = title,
                author = author,
                postsCount = postsCount,
                createdAt = createdAt,
                lastPostAt = lastPostAt,
                pinnedLevel = pinnedLevel
            )
        }

        val (currentPage, totalPages, hasNext) = parsePagination(doc, fallbackPage)
        return TopicListPage(
            boardId = boardId,
            boardName = boardName,
            topics = topics,
            currentPage = currentPage,
            totalPages = totalPages,
            hasNextPage = hasNext
        )
    }

    fun parseTopicDetail(
        html: String,
        topicId: Int,
        fallbackBoardId: Int,
        fallbackPage: Int,
        baseOrigin: String
    ): TopicDetailPage {
        val doc = Jsoup.parse(html)
        val title = doc.selectFirst("div.boxtitle a.topictitle")?.text()?.trim()
            ?: doc.selectFirst("div.boxtitle")?.text()?.trim()
            ?: "主题 #$topicId"

        val boardLink = doc.selectFirst("#rightcolumn a[href*=publicgroup.php?id=]")
        val jsGid = JS_GID_REGEX.find(html)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val jsPid = JS_PID_REGEX.find(html)?.groupValues?.getOrNull(1) ?: ""
        val hiddenReplyTitle = doc.selectFirst("form[name=newpost] input[name=title]")?.attr("value")?.trim().orEmpty()
        val boardId = jsGid ?: boardLink?.attr("href")?.let { extractQueryInt(it, "id") } ?: fallbackBoardId
        val boardName = boardLink?.text()?.trim()?.ifBlank { null }
            ?: DefaultBoards.find { it.id == boardId }?.name
            ?: "大众论坛"

        val posts = mutableListOf<ForumPost>()
        val postTables = doc.select("#publicposts table.post")
            .ifEmpty { doc.select("table.post") }
            .ifEmpty { doc.select("table.comment") }
        val baseFloorOffset = (fallbackPage - 1).coerceAtLeast(0) * 10

        postTables.forEachIndexed { idx, table ->
            val postIdRaw = table.id().removePrefix("post_").ifBlank {
                table.selectFirst("td.info div.postid")?.text()?.removePrefix("#")?.trim()
                    ?: "${baseFloorOffset + idx + 1}"
            }
            val authorLink = table.selectFirst("td.info div.userid a")
            val author = authorLink?.text()?.trim()
                ?: table.selectFirst("td.info div.userid")?.text()?.trim()
                ?: "匿名坛友"
            val authorUrl = authorLink?.attr("href").orEmpty()
            val flagSrc = table.selectFirst("td.info div.nickname img.imageflag")?.attr("src").orEmpty()
            val flagCode = FLAG_CODE_REGEX.find(flagSrc)
                ?.groupValues?.getOrNull(1)?.uppercase().orEmpty()

            // 1) Try client-rendered div.posttext
            // 2) Try raw server HTML <textarea> (BBCode before publicpost.min.js runs!)
            // 3) Fallback to raw td.t text
            val postTextEl = table.selectFirst("td.t div.posttext")
            val postTextarea = table.selectFirst("td.t textarea")
            val textareaEl = postTextarea ?: table.selectFirst("textarea")
            val tdT = table.selectFirst("td.t")

            val blocks: List<PostBlock>
            val rawPlainText: String

            val renderedBlocks = if (postTextEl != null) extractPostBlocks(postTextEl, baseOrigin) else emptyList()
            val rawBlocks: List<PostBlock> = if (renderedBlocks.isNotEmpty()) {
                rawPlainText = postTextEl?.text()?.trim().orEmpty()
                renderedBlocks
            } else if (textareaEl != null && textareaEl.text().isNotBlank()) {
                val bbcode = textareaEl.text().trim()
                rawPlainText = stripBbcode(bbcode)
                parseBbcodeToBlocks(bbcode, baseOrigin)
            } else if (tdT != null) {
                val clone = tdT.clone()
                clone.select("input, button, script, style").remove()
                val fallbackBlocks = extractPostBlocks(clone, baseOrigin)
                if (fallbackBlocks.isNotEmpty()) {
                    rawPlainText = clone.text().trim()
                    fallbackBlocks
                } else {
                    val plain = clone.text().trim()
                    rawPlainText = plain
                    if (plain.isNotEmpty()) listOf(PostBlock.Text(plain)) else emptyList()
                }
            } else {
                rawPlainText = ""
                emptyList()
            }
            blocks = expandInlineMediaUrls(rawBlocks)

            val signature = table.selectFirst(".signature")?.text()?.trim().orEmpty()
            val timestamp = table.selectFirst("td.date")?.text()?.trim().orEmpty()

            posts += ForumPost(
                id = postIdRaw,
                floor = baseFloorOffset + idx + 1,
                author = author,
                authorUrl = authorUrl,
                flagCode = flagCode,
                blocks = blocks,
                rawPlainText = rawPlainText,
                originalBbcode = postTextarea?.wholeText()?.takeIf { POST_TABLE_ID_REGEX.matches(table.id()) },
                signature = signature,
                timestamp = timestamp
            )
        }

        val (currentPage, totalPages, hasNext) = parsePagination(doc, fallbackPage)
        return TopicDetailPage(
            topicId = topicId,
            title = title,
            boardId = boardId,
            boardName = boardName,
            posts = posts,
            currentPage = currentPage,
            totalPages = totalPages,
            hasNextPage = hasNext,
            jsPostId = jsPid,
            replyTitle = hiddenReplyTitle.ifBlank { "回覆: $title" },
            opAuthor = if (fallbackPage <= 1) posts.firstOrNull()?.author.orEmpty() else ""
        )
    }

    /**
     * Splits bare image/GIF URLs and external web links out of plain Text blocks
     * so bare .gif/.jpg/.png/.webp URLs render inline automatically and other URLs become tappable.
     */
    private fun expandInlineMediaUrls(input: List<PostBlock>): List<PostBlock> {
        val out = mutableListOf<PostBlock>()

        for (block in input) {
            if (block !is PostBlock.Text) {
                out += block
                continue
            }
            val text = block.content
            val matches = URL_REGEX.findAll(text).toList()
            if (matches.isEmpty()) {
                out += block
                continue
            }

            var cursor = 0
            for (m in matches) {
                if (m.range.first > cursor) {
                    val seg = text.substring(cursor, m.range.first).trim()
                    if (seg.isNotEmpty()) out += PostBlock.Text(seg)
                }
                val rawUrl = m.value.trimEnd('.', ',', ';', ')', ']', '。', '，')
                if (IMAGE_EXT_REGEX.containsMatchIn(rawUrl)) {
                    out += PostBlock.Image(rawUrl)
                } else {
                    out += PostBlock.Link(rawUrl)
                }
                cursor = m.range.last + 1
            }
            if (cursor < text.length) {
                val tail = text.substring(cursor).trim()
                if (tail.isNotEmpty()) out += PostBlock.Text(tail)
            }
        }
        return out
    }

    /**
     * Parses raw JAVLibrary BBCode from <textarea> into structured iOS UI PostBlocks.
     */
    private fun parseBbcodeToBlocks(raw: String, baseOrigin: String): List<PostBlock> {
        val blocks = mutableListOf<PostBlock>()
        val normalized = raw.replace("\r\n", "\n").replace("\r", "\n")

        // Tokenize special block tags: [quote...]...[/quote], [hide]...[/hide], [img]...[/img]
        var cursor = 0
        for (match in BBCODE_TOKEN_REGEX.findAll(normalized)) {
            if (match.range.first > cursor) {
                val textSegment = cleanInlineBbcode(normalized.substring(cursor, match.range.first), baseOrigin)
                if (textSegment.isNotBlank()) {
                    blocks += PostBlock.Text(textSegment)
                }
            }

            val quoteBody = match.groups[2]?.value
            val hideBody = match.groups[3]?.value
            val imgUrl = match.groups[4]?.value

            when {
                quoteBody != null -> {
                    val header = match.groups[1]?.value?.trim().orEmpty().ifBlank { "引用内容" }
                    blocks += PostBlock.Quote(
                        header = header,
                        content = cleanInlineBbcode(quoteBody, baseOrigin)
                    )
                }
                hideBody != null -> {
                    val cleaned = cleanInlineBbcode(hideBody, baseOrigin)
                    if (cleaned.isNotBlank()) {
                        blocks += PostBlock.Hidden(cleaned)
                    }
                }
                imgUrl != null -> {
                    val resolved = resolveUrl(imgUrl.trim(), baseOrigin)
                    if (resolved.isNotBlank()) {
                        blocks += PostBlock.Image(resolved)
                    }
                }
            }
            cursor = match.range.last + 1
        }

        if (cursor < normalized.length) {
            val tail = cleanInlineBbcode(normalized.substring(cursor), baseOrigin)
            if (tail.isNotBlank()) {
                blocks += PostBlock.Text(tail)
            }
        }

        return if (blocks.isNotEmpty()) blocks else listOf(PostBlock.Text(cleanInlineBbcode(normalized, baseOrigin)))
    }

    private fun cleanInlineBbcode(text: String, baseOrigin: String = ""): String {
        return text
            .replace(BBCODE_URL_LABEL_REGEX) { m ->
                val rawUrl = m.groupValues[1].trim()
                val url = if (baseOrigin.isNotBlank() && RELATIVE_FORUM_URL_REGEX.matches(rawUrl)) {
                    resolveUrl(rawUrl, baseOrigin)
                } else {
                    rawUrl
                }
                val label = m.groupValues[2].trim()
                if (label.isBlank() || label == rawUrl || label == url) url else "$label ($url)"
            }
            .replace(BBCODE_URL_PLAIN_REGEX) { m ->
                val rawUrl = m.groupValues[1].trim()
                if (baseOrigin.isNotBlank() && RELATIVE_FORUM_URL_REGEX.matches(rawUrl)) {
                    resolveUrl(rawUrl, baseOrigin)
                } else {
                    rawUrl
                }
            }
            .replace(BBCODE_INLINE_TAG_REGEX, "")
            .replace(MULTI_NEWLINE_REGEX, "\n\n")
            .trim()
    }

    private fun stripBbcode(text: String): String {
        return cleanInlineBbcode(
            text
                .replace(BBCODE_QUOTE_STRIP_REGEX, "")
                .replace(BBCODE_IMG_STRIP_REGEX, "[图片]")
                .replace(BBCODE_HIDE_STRIP_REGEX, "[隐藏内容]")
        )
    }

    private fun resolveUrl(src: String, baseOrigin: String): String {
        return when {
            src.isBlank() -> ""
            src.startsWith("http://") || src.startsWith("https://") -> src
            src.startsWith("//") -> "https:$src"
            src.startsWith("/") -> "$baseOrigin$src"
            else -> "$baseOrigin/cn/${src.removePrefix("./")}"
        }
    }

    private fun extractPostBlocks(root: Element, baseOrigin: String): List<PostBlock> {
        val blocks = mutableListOf<PostBlock>()
        val textBuffer = StringBuilder()

        fun flushText() {
            val cleaned = textBuffer.toString()
                .replace(MULTI_NEWLINE_REGEX, "\n\n")
                .trim()
            if (cleaned.isNotEmpty()) {
                blocks += PostBlock.Text(cleaned)
            }
            textBuffer.clear()
        }

        fun walk(node: Node) {
            when (node) {
                is TextNode -> {
                    textBuffer.append(node.text())
                }
                is Element -> {
                    val tag = node.tagName().lowercase()
                    when {
                        tag == "br" -> textBuffer.append("\n")
                        tag == "textarea" -> {
                            val bb = node.text().trim()
                            if (bb.isNotEmpty()) {
                                flushText()
                                blocks += parseBbcodeToBlocks(bb, baseOrigin)
                            }
                        }
                        tag == "div" && node.hasClass("quote") -> {
                            flushText()
                            val header = node.selectFirst(".quotetitle")?.text()?.trim().orEmpty()
                            val clone = node.clone()
                            clone.select(".quotetitle").remove()
                            val body = clone.text().trim()
                            blocks += PostBlock.Quote(
                                header = header.ifBlank { "引用内容" },
                                content = body
                            )
                        }
                        tag == "span" && (node.hasClass("hiddentext") || node.hasClass("hiddentextshown")) -> {
                            flushText()
                            val hidden = node.text().trim()
                            if (hidden.isNotEmpty()) {
                                blocks += PostBlock.Hidden(hidden)
                            }
                        }
                        tag == "img" -> {
                            val rawSrc = node.attr("src").trim()
                            val altUrl = node.attr("alt").trim().takeIf { it.startsWith("http") }
                            val src = if (rawSrc.contains("noimage.gif") && altUrl != null) altUrl else rawSrc
                            if (src.isNotEmpty() && !src.contains("/img/flags/")) {
                                flushText()
                                val resolved = resolveUrl(src, baseOrigin)
                                if (resolved.isNotBlank()) {
                                    blocks += PostBlock.Image(resolved)
                                }
                            }
                        }
                        tag == "a" -> {
                            val href = node.attr("href").trim()
                            val hasNestedImg = node.selectFirst("img") != null
                            if (hasNestedImg || href.isEmpty() || href.startsWith("#") || href.startsWith("javascript:", ignoreCase = true)) {
                                node.childNodes().forEach { walk(it) }
                            } else {
                                val resolved = resolveUrl(href, baseOrigin)
                                val label = node.text().trim()
                                if (label.isNotBlank() && label != href && label != resolved) {
                                    textBuffer.append(label)
                                }
                                flushText()
                                if (IMAGE_EXT_REGEX.containsMatchIn(resolved)) {
                                    blocks += PostBlock.Image(resolved)
                                } else {
                                    blocks += PostBlock.Link(resolved)
                                }
                            }
                        }
                        tag == "p" || tag == "div" -> {
                            if (textBuffer.isNotEmpty() && !textBuffer.endsWith("\n")) {
                                textBuffer.append("\n")
                            }
                            node.childNodes().forEach { walk(it) }
                            if (textBuffer.isNotEmpty() && !textBuffer.endsWith("\n")) {
                                textBuffer.append("\n")
                            }
                        }
                        else -> {
                            node.childNodes().forEach { walk(it) }
                        }
                    }
                }
            }
        }

        root.childNodes().forEach { walk(it) }
        flushText()
        return blocks
    }

    fun parsePmListResult(html: String): PmListParseResult {
        val doc = Jsoup.parse(html)
        val candidates = pmListTableCandidates(doc)
        if (candidates.isEmpty()) {
            return PmListParseResult.Unrecognized("未找到私信列表表格")
        }
        if (candidates.size > 1) {
            return PmListParseResult.Unrecognized("检测到多个私信列表表格，无法确认页面结构")
        }
        val table = candidates.single()
        val allRows = directRowsOf(table)
        val headerRow = allRows.firstOrNull { isPmHeaderRow(it) }
            ?: allRows.firstOrNull { row ->
                val cells = directCellsOf(row)
                cells.size >= 4 && cells.all { it.tagName().equals("th", ignoreCase = true) }
            }
            ?: allRows.firstOrNull { row ->
                val cells = directCellsOf(row)
                cells.size == 3 &&
                    cells.all { it.tagName().equals("th", ignoreCase = true) } &&
                    resolveThreeColumnPmLayout(cells) != null
            }
            ?: return PmListParseResult.Unrecognized("私信列表缺少表头结构")

        val headerCells = directCellsOf(headerRow)
        val threeColLayout = when {
            headerCells.size >= 4 -> null
            headerCells.size == 3 -> resolveThreeColumnPmLayout(headerCells)
                ?: return PmListParseResult.Unrecognized("私信列表表头列数异常 (${headerCells.size})")
            else -> return PmListParseResult.Unrecognized("私信列表表头列数异常 (${headerCells.size})")
        }

        val list = mutableListOf<PrivateMessage>()
        var hasUnrecognizedRow = false
        var hasSkippedFullRow = false
        for (row in allRows) {
            if (row === headerRow || isPmHeaderRow(row)) continue
            val cells = directCellsOf(row)
            if (cells.isEmpty()) continue
            if (threeColLayout != null) {
                if (cells.size < 3) {
                    val hasColspan = cells.any { it.hasAttr("colspan") }
                    val hasMessageControl = row.selectFirst("input[type=checkbox]") != null ||
                        row.select("a[href]").any(::isPmReadLink)
                    val hasContent = row.text().isNotBlank() ||
                        row.selectFirst("input[type=checkbox], a[href]") != null
                    if ((!hasColspan && hasContent) || (hasColspan && hasMessageControl)) {
                        hasUnrecognizedRow = true
                    }
                    continue
                }
                if (cells.size != 3 || cells.any { it.hasAttr("colspan") }) {
                    hasUnrecognizedRow = true
                    continue
                }
                val peerCell = cells[threeColLayout.peerIndex]
                val subjectCell = cells[threeColLayout.subjectIndex]
                val dateCell = cells[threeColLayout.dateIndex]
                if (peerCell.select("a[href]").any(::isPmReadLink) ||
                    dateCell.select("a[href]").any(::isPmReadLink)
                ) {
                    hasUnrecognizedRow = true
                    continue
                }
                val subjectLink = subjectCell.select("a[href]").firstOrNull(::isPmReadLink)
                val subject = subjectLink?.text()?.trim().orEmpty()
                if (subjectLink == null || subject.isBlank()) {
                    hasUnrecognizedRow = true
                    continue
                }
                val cbVal = row.selectFirst("input[type=checkbox]")?.attr("value")?.trim().orEmpty()
                val sender = peerCell.text().trim()
                val url = subjectLink.attr("href").trim()
                val unread = subjectLink.hasClass("new")
                val date = dateCell.text().trim()
                val fallbackId = pmReadId(url).ifBlank { "${sender}_$date" }
                list += PrivateMessage(
                    id = cbVal.ifBlank { fallbackId },
                    senderOrRecipient = sender,
                    subject = subject,
                    date = date,
                    unread = unread,
                    url = url
                )
                continue
            }

            if (cells.size < 4) {
                val hasColspan = cells.any { it.hasAttr("colspan") }
                val hasMessageControl = row.selectFirst("input[type=checkbox]") != null ||
                    row.selectFirst("a[href*=pm_read.php]") != null
                val hasContent = row.text().isNotBlank() ||
                    row.selectFirst("input[type=checkbox], a[href]") != null
                if ((!hasColspan && hasContent) || (hasColspan && hasMessageControl)) {
                    hasUnrecognizedRow = true
                }
                continue
            }

            val cbVal = row.selectFirst("input[type=checkbox]")?.attr("value")?.trim().orEmpty()
            val sender = cells[1].text().trim()
            val subjectLink = cells[2].selectFirst("a")
            val subject = subjectLink?.text()?.trim() ?: cells[2].text().trim()
            val url = subjectLink?.attr("href")?.trim().orEmpty()
            val unread = subjectLink?.hasClass("new") == true
            val date = cells[3].text().trim()

            if (subject.isNotBlank()) {
                list += PrivateMessage(
                    id = cbVal.ifBlank { "${sender}_$date" },
                    senderOrRecipient = sender,
                    subject = subject,
                    date = date,
                    unread = unread,
                    url = url
                )
            } else {
                hasSkippedFullRow = true
            }
        }
        if (hasUnrecognizedRow) {
            return PmListParseResult.Unrecognized("私信列表存在无法识别的行结构")
        }
        if (list.isEmpty() && hasSkippedFullRow) {
            return PmListParseResult.Unrecognized("私信列表存在无法提取标题的行，无法确认列表为空")
        }
        return PmListParseResult.Valid(list)
    }

    fun parsePmList(html: String): List<PrivateMessage> {
        return when (val result = parsePmListResult(html)) {
            is PmListParseResult.Valid -> result.messages
            is PmListParseResult.Unrecognized -> throw PmParseException(result.reason)
        }
    }

    internal fun hasPmTarget(html: String, pmId: String, targetUrl: String): Boolean {
        if (pmId.isBlank()) return false
        val doc = Jsoup.parse(html)
        val table = pmListTableCandidates(doc).singleOrNull() ?: return false
        if (table.select("input[type=checkbox]").any { it.attr("value").trim() == pmId }) return true
        if (targetUrl.isBlank()) return false
        val targetReadId = pmReadId(targetUrl)
        return table.select("a[href]").any { link ->
            val href = link.attr("href").trim()
            href == targetUrl || (targetReadId.isNotEmpty() && pmReadId(href) == targetReadId)
        }
    }

    fun parsePmDetail(
        html: String,
        fallback: PrivateMessage,
        isOutbox: Boolean
    ): PrivateMessageDetail {
        val doc = Jsoup.parse(html)
        val rightCol = doc.selectFirst("#rightcolumn") ?: doc.body()
        val subject = rightCol.selectFirst("div.boxtitle")?.text()?.trim()
            ?.removePrefix("私人讯息 :: ")
            ?.removePrefix("私人訊息 :: ")
            ?.ifBlank { null }
            ?: fallback.subject

        // Try common JAVLibrary PM reading containers
        val bodyEl = rightCol.selectFirst(".posttext")
            ?: rightCol.selectFirst("#pm_text")
            ?: rightCol.selectFirst("td.t")
            ?: rightCol.select("table tr").lastOrNull { tr ->
                val txt = tr.text().trim()
                txt.isNotBlank() &&
                    !txt.contains("寄件人") &&
                    !txt.contains("收件人") &&
                    !txt.contains("标题") &&
                    !txt.contains("標題")
            }

        val bodyText = if (bodyEl != null) {
            extractElementTextPreservingBreaks(bodyEl)
        } else {
            val clone = rightCol.clone()
            clone.select("div.boxtitle, input, button, script, style, form").remove()
            clone.text().trim()
        }

        return PrivateMessageDetail(
            id = fallback.id,
            senderOrRecipient = fallback.senderOrRecipient,
            subject = subject,
            date = fallback.date,
            body = bodyText.ifBlank { "（无正文内容）" },
            isOutbox = isOutbox,
            url = fallback.url
        )
    }

    fun parsePmDeleteForm(html: String, pmId: String): Pair<String, Map<String, String>> {
        val targetId = pmId.trim()
        if (targetId.isEmpty()) {
            throw PmParseException("无法删除：私信标识为空")
        }
        val doc = Jsoup.parse(html)
        val searchRoot = doc.selectFirst("#rightcolumn") ?: doc
        val candidateForms = searchRoot.select("form").filter { form ->
            form.attr("method").equals("post", ignoreCase = true) &&
                form.select("table.pmlist").isNotEmpty()
        }
        val matchingForms = candidateForms.mapNotNull { form ->
            val formId = form.id().trim()
            val matches = form.select("table.pmlist input[type=checkbox]").filter { cb ->
                val formAttr = cb.attr("form").trim()
                val ownedByForm = formAttr.isEmpty() || (formId.isNotEmpty() && formAttr == formId)
                ownedByForm && cb.attr("value").trim() == targetId
            }
            if (matches.isEmpty()) null else form to matches
        }
        if (matchingForms.isEmpty()) {
            throw PmParseException("无法删除：未在有效 POST 表单中找到目标私信")
        }
        if (matchingForms.size > 1) {
            throw PmParseException("无法删除：在多个表单中检测到目标私信，已取消提交")
        }
        val (form, rawMatches) = matchingForms.single()
        val submittable = rawMatches.filter { cb ->
            !cb.hasAttr("disabled") && cb.attr("name").trim().isNotEmpty()
        }
        if (submittable.isEmpty()) {
            throw PmParseException("无法删除：目标私信选项不可提交（缺少 name 或已禁用）")
        }
        if (submittable.size > 1) {
            throw PmParseException("无法删除：目标私信存在重复选项，已取消提交")
        }
        val cb = submittable.single()
        val cbName = cb.attr("name").trim()
        val action = form.attr("action").trim()
        val fields = LinkedHashMap<String, String>()
        form.select("input[type=hidden]").forEach { input ->
            val name = input.attr("name").trim()
            if (name.isNotEmpty() && !input.hasAttr("disabled")) {
                fields[name] = input.attr("value")
            }
        }
        fields[cbName] = cb.attr("value").trim()
        return action to fields
    }

    private fun pmListTableCandidates(doc: Document): List<Element> {
        val rightCol = doc.selectFirst("#rightcolumn")
        val inRightCol = rightCol?.select("table.pmlist")
        return if (!inRightCol.isNullOrEmpty()) inRightCol else doc.select("table.pmlist")
    }

    private fun directRowsOf(table: Element): List<Element> {
        val rows = mutableListOf<Element>()
        for (child in table.children()) {
            when (child.tagName().lowercase()) {
                "tr" -> rows += child
                "thead", "tbody", "tfoot" -> {
                    child.children().forEach { grandChild ->
                        if (grandChild.tagName().equals("tr", ignoreCase = true)) {
                            rows += grandChild
                        }
                    }
                }
            }
        }
        return rows
    }

    private fun directCellsOf(row: Element): List<Element> {
        return row.children().filter {
            val tag = it.tagName().lowercase()
            tag == "td" || tag == "th"
        }
    }

    private enum class PmColumnRole { PEER, SUBJECT, DATE }

    private data class PmColumnLayout(
        val peerIndex: Int,
        val subjectIndex: Int,
        val dateIndex: Int
    )

    private fun resolveThreeColumnPmLayout(headerCells: List<Element>): PmColumnLayout? {
        if (headerCells.size != 3 || headerCells.any { it.hasAttr("colspan") }) return null
        val roleByIndex = mutableMapOf<PmColumnRole, Int>()
        headerCells.forEachIndexed { idx, cell ->
            val role = classifyPmHeaderRole(cell.text()) ?: return null
            if (roleByIndex.containsKey(role)) return null
            roleByIndex[role] = idx
        }
        val peerIdx = roleByIndex[PmColumnRole.PEER] ?: return null
        val subjectIdx = roleByIndex[PmColumnRole.SUBJECT] ?: return null
        val dateIdx = roleByIndex[PmColumnRole.DATE] ?: return null
        return PmColumnLayout(peerIndex = peerIdx, subjectIndex = subjectIdx, dateIndex = dateIdx)
    }

    private fun classifyPmHeaderRole(rawText: String): PmColumnRole? {
        val normalized = rawText.trim().lowercase()
            .replace(Regex("[\\s:：·•/()（）\\[\\]]+"), "")
        return when (normalized) {
            "收件人", "收件者", "收信人", "寄件人", "寄件者", "发件人", "發件人",
            "发信人", "發信人", "发送人", "發送人", "寄给", "寄給", "发送给", "發送給",
            "recipient", "receiver", "to", "sender", "from" -> PmColumnRole.PEER
            "标题", "標題", "主题", "主題", "主旨", "讯息", "訊息", "消息",
            "subject", "title", "topic", "message" -> PmColumnRole.SUBJECT
            "日期", "时间", "時間", "发送日期", "發送日期", "发送时间", "發送時間",
            "寄出日期", "寄出时间", "寄出時間", "收到日期", "收到时间", "收到時間",
            "date", "time", "sent", "received" -> PmColumnRole.DATE
            else -> null
        }
    }

    private fun isPmReadLink(anchor: Element): Boolean {
        return isPmReadPath(anchor.attr("href"))
    }

    private fun isPmReadPath(rawHref: String): Boolean {
        val href = rawHref.trim()
        if (href.isEmpty() || href.startsWith("javascript:", ignoreCase = true)) return false
        val pathOnly = href.substringBefore('#').substringBefore('?')
        return pathOnly.substringAfterLast('/').equals("pm_read.php", ignoreCase = true)
    }

    private fun pmReadId(href: String): String {
        if (!isPmReadPath(href)) return ""
        val query = href.substringBefore('#').substringAfter('?', "")
        if (query.isEmpty()) return ""
        return query.split('&')
            .firstNotNullOfOrNull { pair ->
                val key = pair.substringBefore('=').trim()
                if (key.equals("id", ignoreCase = true) && pair.contains('=')) {
                    pair.substringAfter('=').trim()
                } else {
                    null
                }
            }
            .orEmpty()
    }

    private fun isPmHeaderRow(row: Element): Boolean {
        return row.id().equals("header", ignoreCase = true) || row.hasClass("header")
    }

    private fun extractElementTextPreservingBreaks(root: Element): String {
        val sb = StringBuilder()
        fun walk(node: Node) {
            when (node) {
                is TextNode -> sb.append(node.text())
                is Element -> {
                    if (node.tagName().equals("br", ignoreCase = true)) {
                        sb.append('\n')
                    } else {
                        node.childNodes().forEach { walk(it) }
                    }
                }
            }
        }
        walk(root)
        return sb.toString().trim()
    }

    fun parseAccountProfile(html: String, finalUrl: String = ""): UserProfile {
        val doc = Jsoup.parse(html)
        if (!isLoggedIn(html, finalUrl)) {
            return UserProfile(loggedIn = false)
        }
        val infoBox = doc.selectFirst("#userinfo .titlebox")
            ?: doc.selectFirst("#userinfo")
            ?: doc.selectFirst("#rightcolumn")
        val ignored = listOf("基本资料", "基本資料", "拥有", "擁有", "我的帐号", "我的帳號", "Profile", "My Account")
        val rawTokens = infoBox?.select("td")
            ?.flatMap { it.text().trim().split(WHITESPACE_REGEX) }
            ?.map { it.trim() }
            ?.filter { token ->
                token.isNotBlank() &&
                    token.length <= 32 &&
                    token != "未知" &&
                    ignored.none { token.contains(it, ignoreCase = true) }
            }
            ?.distinct()
            .orEmpty()

        val username = rawTokens.firstOrNull() ?: "已登录坛友"
        val region = rawTokens.drop(1)
            .take(3)
            .joinToString(" · ")
            .ifBlank { "会话 Cookie 有效" }

        return UserProfile(
            loggedIn = true,
            username = username,
            region = region
        )
    }

    fun parseFavUsers(html: String): FavUsersPage {
        val doc = Jsoup.parse(html)
        val rightCol = doc.selectFirst("#rightcolumn") ?: doc.body()
        val form = rightCol.selectFirst("form[method=post]") ?: rightCol.selectFirst("form")
        val formAction = form?.attr("action")?.ifBlank { "mv_favusers.php" } ?: "mv_favusers.php"
        val hiddenFields = extractHiddenInputs(form)

        val users = mutableListOf<SocialUserItem>()
        val rows = rightCol.select("table.videotextlist tr").ifEmpty { rightCol.select("table tr") }
        for (row in rows) {
            if (row.id() == "header" || row.hasClass("header")) continue
            val userLink = row.selectFirst("a[href*=user.php?u=]")
            val checkbox = row.selectFirst("input[type=checkbox]")
            if (checkbox?.id() == "cb0") continue

            val username = userLink?.text()?.trim()
                ?: row.select("td").getOrNull(1)?.text()?.trim()
                ?: continue
            if (username.isBlank() || username == "用戶" || username == "用户" || username == "使用者") continue

            val cells = row.select("td").map { it.text().trim() }.filter { it.isNotBlank() && it != username }
            users += SocialUserItem(
                username = username,
                subtitle = cells.firstOrNull().orEmpty(),
                profileUrl = userLink?.attr("href").orEmpty(),
                checkboxName = checkbox?.attr("name").orEmpty(),
                checkboxValue = checkbox?.attr("value").orEmpty()
            )
        }

        // Also handle simple link-based favorite user lists outside tables
        if (users.isEmpty()) {
            rightCol.select("a[href*=user.php?u=]").forEach { a ->
                val name = a.text().trim()
                if (name.isNotBlank() && users.none { it.username == name }) {
                    users += SocialUserItem(
                        username = name,
                        profileUrl = a.attr("href")
                    )
                }
            }
        }

        return FavUsersPage(
            users = users,
            removeFormAction = formAction,
            hiddenFields = hiddenFields
        )
    }

    fun parseSignaturePage(html: String): SignaturePage {
        val doc = Jsoup.parse(html)
        val rightCol = doc.selectFirst("#rightcolumn") ?: doc.body()
        // Official myac_editsign.php has two forms:
        // 1) form[name="listing"] with textarea#edit_text[name="m_text"]
        // 2) form[name="sig"] with action="myac_editsign.php?<ts>" and hidden input[name="signature"]
        val sigForm = rightCol.selectFirst("form[name=sig]")
            ?: rightCol.select("form").firstOrNull { it.select("input[name=signature]").isNotEmpty() }
        val textarea = rightCol.selectFirst("textarea#edit_text")
            ?: rightCol.selectFirst("textarea[name=m_text]")
            ?: rightCol.selectFirst("textarea")
        val hiddenSig = sigForm?.selectFirst("input[name=signature]")?.attr("value").orEmpty()
        val currentValue = textarea?.text()?.ifEmpty { hiddenSig } ?: hiddenSig
        val action = sigForm?.attr("action")?.ifBlank { null }
            ?: "myac_editsign.php?${System.currentTimeMillis() / 1000}"

        return SignaturePage(
            currentSignature = currentValue,
            formAction = action,
            fieldName = "signature",
            hiddenFields = extractHiddenInputs(sigForm).filterKeys { it != "signature" },
            maxLength = 240
        )
    }

    fun parseCommentedList(html: String, fallbackPage: Int): CommentedListPage {
        val doc = Jsoup.parse(html)
        val rightCol = doc.selectFirst("#rightcolumn") ?: doc.body()
        val items = mutableListOf<CommentedItem>()

        // Text list mode (table.videotextlist)
        val rows = rightCol.select("table.videotextlist tr")
        for (row in rows) {
            if (row.id() == "header" || row.hasClass("header")) continue
            val link = row.selectFirst("a[href]") ?: continue
            val title = link.text().trim()
            if (title.isBlank()) continue
            val href = link.attr("href")
            val cells = row.select("td")
            val time = cells.lastOrNull()?.text()?.trim().orEmpty().takeIf { it != title }.orEmpty()
            val id = row.selectFirst("input[type=checkbox]")?.attr("value")?.ifBlank { null } ?: href
            items += CommentedItem(
                id = id,
                title = title,
                timestamp = time,
                url = href
            )
        }

        // Thumb mode fallback (.videos .video)
        if (items.isEmpty()) {
            rightCol.select(".videos .video").forEach { card ->
                val a = card.selectFirst("a[href]") ?: return@forEach
                val code = card.selectFirst("div.id")?.text()?.trim().orEmpty()
                val title = card.selectFirst("div.title")?.text()?.trim() ?: a.attr("title")
                val combined = if (code.isNotBlank()) "$code · $title" else title
                if (combined.isNotBlank()) {
                    items += CommentedItem(
                        id = card.id().ifBlank { a.attr("href") },
                        title = combined,
                        timestamp = "",
                        url = a.attr("href")
                    )
                }
            }
        }

        val (currentPage, totalPages, hasNext) = parsePagination(doc, fallbackPage)
        return CommentedListPage(
            items = items,
            currentPage = currentPage,
            totalPages = totalPages,
            hasNextPage = hasNext
        )
    }

    fun parseUserProfile(html: String, requestedUsername: String): UserPublicProfile {
        val doc = Jsoup.parse(html)
        val infoRoot = doc.selectFirst("#userinfo") ?: doc.body()
        val firstBox = infoRoot.selectFirst("div.titlebox") ?: infoRoot
        val strongEl = firstBox.selectFirst("strong")
        val username = strongEl?.text()?.trim()?.ifBlank { null } ?: requestedUsername

        val location = strongEl?.parent()?.let { parentTd ->
            val clone = parentTd.clone()
            clone.select("strong").remove()
            clone.text().trim()
                .removePrefix("未知")
                .removePrefix("Unknown")
                .trim()
        }.orEmpty()

        val signature = infoRoot.selectFirst("div.signature")?.text()?.trim().orEmpty()
        val bio = infoRoot.selectFirst("div.description")?.text()?.trim().orEmpty()

        val buttonsBox = infoRoot.selectFirst("div.userbuttons")
        val isFollowed = isRemoveToggleActive(buttonsBox, "input.favuseradd", "input.favuserremove")
        val isBlocked = isRemoveToggleActive(buttonsBox, "input.btn_blackuseradd", "input.btn_blackuserremove")
        val postsCountLabel = buttonsBox?.selectFirst("input[onclick*=userposts.php]")
            ?.attr("value")?.trim().orEmpty()
        val statsBadges = buttonsBox?.select(
            "input[onclick*=userwanted.php], input[onclick*=userwatched.php], input[onclick*=userowned.php]"
        )?.mapNotNull { el ->
            el.attr("value").trim().ifBlank { null }
        }.orEmpty()

        return UserPublicProfile(
            username = username,
            location = location,
            bio = bio,
            signature = signature,
            postsCountLabel = postsCountLabel,
            statsBadges = statsBadges,
            isFollowed = isFollowed,
            isBlocked = isBlocked
        )
    }

    fun parseUserPosts(html: String, username: String, fallbackPage: Int): UserPostsPage {
        val doc = Jsoup.parse(html)
        val tables = doc.select("#video_comments table.post")
            .ifEmpty { doc.select("table.post") }
        val items = mutableListOf<UserPostItem>()

        for (table in tables) {
            val id = table.id().removePrefix("post_").ifBlank {
                table.selectFirst("div.commentid")?.text()?.removePrefix("#")?.trim().orEmpty()
            }
            val targetLink = table.selectFirst("a[href*=publictopic.php]")
                ?: table.select("tr").firstOrNull()?.select("td")?.getOrNull(1)?.selectFirst("a[href]")
            val targetUrl = targetLink?.attr("href")?.trim().orEmpty()
            val rawLinkText = targetLink?.text()?.trim().orEmpty()
            val parsedTarget = parseForumLink(targetUrl)
            val targetTitle = when {
                (rawLinkText.isBlank() || rawLinkText == "原始主题" || rawLinkText == "原始主題") &&
                    parsedTarget is ForumLinkTarget.Topic -> "主题 #${parsedTarget.topicId}"
                rawLinkText.isNotBlank() -> rawLinkText
                targetUrl.isNotBlank() -> "查看原帖"
                else -> ""
            }

            // Raw server HTML leaves div.text empty and puts BBCode inside textarea.hidden
            val rawBody = table.selectFirst("td.t div.text")?.text()?.trim()?.ifBlank { null }
                ?: table.selectFirst("td.t textarea.hidden, td.t textarea")?.text()?.trim()?.ifBlank { null }
                    ?.let { bb ->
                        stripBbcode(bb).ifBlank {
                            cleanInlineBbcode(bb.replace(Regex("""\[/?quote(?:=[^\]]*)?\]""", RegexOption.IGNORE_CASE), ""))
                        }
                    }
                ?: table.selectFirst("td.t div.posttext")?.text()?.trim()?.ifBlank { null }
                ?: table.selectFirst("td.t")?.let { td ->
                    val clone = td.clone()
                    clone.select("script, style, textarea").remove()
                    clone.text().trim().ifBlank { null }
                }
                ?: ""

            val excerpt = rawBody.take(260)
            val timestamp = table.selectFirst("td.date")?.text()?.trim().orEmpty()
            val flagSrc = table.selectFirst("td.info img.imageflag")?.attr("src").orEmpty()
            val flagCode = FLAG_CODE_REGEX.find(flagSrc)?.groupValues?.getOrNull(1)?.uppercase().orEmpty()

            if (excerpt.isNotBlank() || targetUrl.isNotBlank()) {
                items += UserPostItem(
                    id = id.ifBlank { "${username}_${items.size}" },
                    targetTitle = targetTitle,
                    targetUrl = targetUrl,
                    excerpt = excerpt.ifBlank { "（无正文摘要）" },
                    timestamp = timestamp,
                    flagCode = flagCode
                )
            }
        }

        val (currentPage, totalPages, hasNext) = parsePagination(doc, fallbackPage)
        return UserPostsPage(
            username = username,
            items = items,
            currentPage = currentPage,
            totalPages = totalPages,
            hasNextPage = hasNext
        )
    }

    private fun isElementVisible(el: Element?): Boolean {
        if (el == null) return false
        if (el.hasClass("hidden") || el.hasAttr("hidden")) return false
        if (el.attr("type").equals("hidden", ignoreCase = true)) return false
        val style = el.attr("style").lowercase().replace(" ", "")
        if (style.contains("display:none") || style.contains("visibility:hidden")) return false
        return true
    }

    private fun isRemoveToggleActive(
        buttonsBox: Element?,
        addSelector: String,
        removeSelector: String
    ): Boolean {
        if (buttonsBox == null) return false
        val removeBtn = buttonsBox.selectFirst(removeSelector) ?: return false
        if (!isElementVisible(removeBtn)) return false
        val addBtn = buttonsBox.selectFirst(addSelector)
        if (addBtn != null && isElementVisible(addBtn)) return false
        return true
    }

    private fun extractHiddenInputs(form: Element?): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        form?.select("input[type=hidden]")?.forEach { input ->
            val name = input.attr("name").trim()
            if (name.isNotEmpty()) {
                map[name] = input.attr("value")
            }
        }
        return map
    }

    private fun parsePagination(doc: org.jsoup.nodes.Document, fallbackPage: Int): Triple<Int, Int, Boolean> {
        val selector = doc.selectFirst("div.page_selector")
            ?: return Triple(fallbackPage, fallbackPage, false)
        val current = selector.selectFirst("span.page.current")?.text()?.trim()?.toIntOrNull() ?: fallbackPage
        val lastHref = selector.selectFirst("a.page.last")?.attr("href").orEmpty()
        val lastFromHref = extractQueryInt(lastHref, "page")
        val maxNumberLink = selector.select("a.page").mapNotNull { it.text().trim().toIntOrNull() }.maxOrNull()
        val total = maxOf(current, lastFromHref ?: current, maxNumberLink ?: current)
        val hasNext = selector.selectFirst("a.page.next") != null || current < total
        return Triple(current, total, hasNext)
    }

    private fun extractQueryInt(url: String, key: String): Int? {
        val match = Regex("[?&]$key=(\\d+)").find(url)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()
    }
}
