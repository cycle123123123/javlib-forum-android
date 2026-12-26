package com.javlib.forum.data.network

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class HtmlPageTest {
    private val url = "https://forum.example/cn/myaccount.php"
    private val login = "https://forum.example/cn/login.php"

    @Test
    fun forumListingDistinguishesEmptyTableFromUnexpectedHtml() = runBlocking {
        val board = "https://forum.example/cn/publicgroup.php?id=11"
        val html = WebViewHttpResponse(200, board, "<p>Temporary error</p>")
        val error = runCatching {
            html.parsePage(board, login) { doc, _ -> parseForumListing(doc, 11, 1) }
        }.exceptionOrNull()
        assertTrue(error is IOException)
        val empty = WebViewHttpResponse(200, board, "<table class=pubgroup></table>")
        assertTrue(empty.parsePage(board, login) { doc, _ -> parseForumListing(doc, 11, 1) }.topics.isEmpty())
    }

    @Test
    fun accountExtractionRunsOffCallerAndUsesTheProvidedDocument() = runBlocking {
        val caller = Thread.currentThread()
        val response = WebViewHttpResponse(200, url, "<table id=userinfo><tr><td>before</td></tr></table>")
        val account = response.parsePage(url) { doc, raw ->
            assertNotSame(caller, Thread.currentThread())
            doc.selectFirst("#userinfo td")!!.text("after")
            ForumParser.parseAccountProfile(doc, raw.finalUrl)
        }
        assertEquals("after", account.username)
    }

    @Test
    fun challengePrecedesHttpFailureAndPreventsExtraction() = runBlocking {
        val response = WebViewHttpResponse(503, url, "<form id=challenge-form></form>")
        val error = runCatching { response.parsePage(url) { _, _ -> fail() } }.exceptionOrNull()
        assertTrue(error is CloudflareChallengeException)
        assertEquals(url, (error as CloudflareChallengeException).targetUrl)
    }

    @Test
    fun httpErrorsPrecedeLoginChecks() = runBlocking {
        val response = WebViewHttpResponse(502, login, "Bad gateway")
        val error = runCatching { response.parsePage(url, login) { _, _ -> fail() } }.exceptionOrNull()
        assertEquals(IOException::class.java, error?.javaClass)
        assertTrue(error?.message.orEmpty().contains("502"))
    }

    @Test
    fun protectedPagesRejectLoginWhileAccountCanShowLoggedOutState() = runBlocking {
        for (response in listOf(
            WebViewHttpResponse(200, login, ""),
            WebViewHttpResponse(200, url, "<input name=userid><input type=password>")
        )) {
            val error = runCatching { response.parsePage(url, login) { _, _ -> fail() } }.exceptionOrNull()
            assertTrue(error is LoginRequiredException)
            val profile = response.parsePage(url) { doc, raw -> ForumParser.parseAccountProfile(doc, raw.finalUrl) }
            assertFalse(profile.loggedIn)
        }
    }

    @Test
    fun topicUsesDocumentAndOriginalScriptValues() = runBlocking {
        val html = "<script>\$groupid=16; \$postid='123';</script><div class=boxtitle>Title</div>"
        val result = WebViewHttpResponse(200, url, html).parsePage(url) { doc, raw ->
            doc.select("script").remove()
            ForumParser.parseTopicDetail(doc, raw.body, 1, 11, 1, "https://forum.example")
        }
        assertEquals(16, result.boardId)
        assertEquals("123", result.jsPostId)
        assertEquals("Title", result.title)
    }
}
