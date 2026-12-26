package com.javlib.forum.data.network

import com.javlib.forum.data.model.PrivateMessage
import com.javlib.forum.data.model.PrivateMessageDetail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.IOException
import java.net.URI

class PmDeleteUnconfirmedException(message: String, cause: Throwable? = null) : IOException(message, cause)

internal class PmRepository(
    private val sessionStore: SessionStore,
    private val webEngine: WebViewHttpEngine,
    private val parseDispatcher: CoroutineDispatcher = Dispatchers.Default
) {
    suspend fun fetchPrivateMessages(outbox: Boolean = false): List<PrivateMessage> {
        val path = if (outbox) "pm_outbox.php" else "pm_inbox.php"
        val listUrl = sessionStore.buildUrl(path)
        val resp = webEngine.fetch(listUrl)
        return withContext(parseDispatcher) {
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
        val url = sessionStore.buildUrl(target)
        val loginUrl = sessionStore.buildUrl("myaccount.php")
        return webEngine.fetch(url).parsePage(url, loginUrl) { doc, _ ->
            PmParser.parseDetail(doc, pm, isOutbox)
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
            fetchPost = { url, form -> webEngine.fetch(url = url, postForm = form) },
            parseDispatcher = parseDispatcher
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
        return withContext(parseDispatcher) {
            val doc = Jsoup.parse(resp.body)
            if (ForumParser.isCloudflareChallenge(doc)) {
                throw CloudflareChallengeException(sessionStore.buildUrl("pm_send.php"))
            }
            if (ForumParser.isLoginPage(doc, resp.finalUrl)) {
                throw LoginRequiredException(sessionStore.buildUrl("myaccount.php"))
            }
            if (resp.statusCode !in 200..299) {
                throw IOException("发送失败 (HTTP ${resp.statusCode})")
            }
            // If pm_send.php still renders the compose form #fm_pm, extract any error message
            if (doc.selectFirst("#fm_pm") != null) {
                val errText = doc.selectFirst(".error, .warning, font[color=red], font[color=#ff0000]")?.text()?.trim()
                throw IOException(errText?.ifBlank { null } ?: "发送失败：请检查收件人 ID 是否正确或对方收件夹是否已满")
            }
            true
        }
    }
}

internal fun parsePrivateMessagesResponse(
    resp: WebViewHttpResponse,
    outbox: Boolean,
    listUrl: String,
    loginUrl: String,
    doc: Document = Jsoup.parse(resp.body)
): List<PrivateMessage> {
    if (ForumParser.isCloudflareChallenge(doc)) {
        throw CloudflareChallengeException(listUrl)
    }
    if (resp.statusCode !in 200..299) {
        throw IOException("请求失败 (HTTP ${resp.statusCode})")
    }
    if (!ForumParser.isLoggedIn(doc, resp.finalUrl)) {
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
    return PmParser.parseList(doc)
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
        val doc = Jsoup.parse(preResp.body)
        val messages = parsePrivateMessagesResponse(
            resp = preResp,
            outbox = isOutbox,
            listUrl = listUrl,
            loginUrl = loginUrl,
            doc = doc
        )
        val target = messages.firstOrNull { it.id == targetId }
            ?: throw PmParseException("无法删除：当前列表中找不到目标私信")
        val (action, formFields) = PmParser.parseDeleteForm(doc, targetId)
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
        val doc = Jsoup.parse(postResp.body)
        when {
            ForumParser.isCloudflareChallenge(doc) -> PmDeleteUnconfirmedException(
                "删除请求返回安全验证，未能确认是否已删除，请完成验证后刷新列表",
                CloudflareChallengeException(listUrl)
            )
            ForumParser.isLoginPage(doc, postResp.finalUrl) -> PmDeleteUnconfirmedException(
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
            val doc = Jsoup.parse(verifyResp.body)
            val parsed = parsePrivateMessagesResponse(
                resp = verifyResp,
                outbox = isOutbox,
                listUrl = listUrl,
                loginUrl = loginUrl,
                doc = doc
            )
            val stillPresent = parsed.any { it.id == targetId } ||
                PmParser.hasTarget(doc, targetId, targetUrl)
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
