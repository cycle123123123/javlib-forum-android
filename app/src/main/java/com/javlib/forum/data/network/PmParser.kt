package com.javlib.forum.data.network

import com.javlib.forum.data.model.PrivateMessage
import com.javlib.forum.data.model.PrivateMessageDetail
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.io.IOException

sealed interface PmListParseResult {
    data class Valid(val messages: List<PrivateMessage>) : PmListParseResult
    data class Unrecognized(val reason: String) : PmListParseResult
}

class PmParseException(message: String) : IOException(message)

internal object PmParser {

    fun parseListResult(html: String): PmListParseResult = parseListResult(Jsoup.parse(html))

    private fun parseListResult(doc: Document): PmListParseResult {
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

    fun parseList(html: String): List<PrivateMessage> = parseList(Jsoup.parse(html))

    fun parseList(doc: Document): List<PrivateMessage> {
        return when (val result = parseListResult(doc)) {
            is PmListParseResult.Valid -> result.messages
            is PmListParseResult.Unrecognized -> throw PmParseException(result.reason)
        }
    }

    fun hasTarget(html: String, pmId: String, targetUrl: String): Boolean {
        return hasTarget(Jsoup.parse(html), pmId, targetUrl)
    }

    fun hasTarget(doc: Document, pmId: String, targetUrl: String): Boolean {
        if (pmId.isBlank()) return false
        val table = pmListTableCandidates(doc).singleOrNull() ?: return false
        if (table.select("input[type=checkbox]").any { it.attr("value").trim() == pmId }) return true
        if (targetUrl.isBlank()) return false
        val targetReadId = pmReadId(targetUrl)
        return table.select("a[href]").any { link ->
            val href = link.attr("href").trim()
            href == targetUrl || (targetReadId.isNotEmpty() && pmReadId(href) == targetReadId)
        }
    }

    fun parseDetail(
        html: String,
        fallback: PrivateMessage,
        isOutbox: Boolean
    ): PrivateMessageDetail = parseDetail(Jsoup.parse(html), fallback, isOutbox)

    fun parseDetail(doc: Document, fallback: PrivateMessage, isOutbox: Boolean): PrivateMessageDetail {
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

    fun parseDeleteForm(html: String, pmId: String): Pair<String, Map<String, String>> =
        parseDeleteForm(Jsoup.parse(html), pmId)

    fun parseDeleteForm(doc: Document, pmId: String): Pair<String, Map<String, String>> {
        val targetId = pmId.trim()
        if (targetId.isEmpty()) {
            throw PmParseException("无法删除：私信标识为空")
        }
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
}
