package com.javlib.forum.data.network

import com.javlib.forum.data.model.PrivateMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PrivateMessageSafetyTest {

    private val inboxUrl = "https://www.f101w.com/cn/pm_inbox.php"
    private val outboxUrl = "https://www.f101w.com/cn/pm_outbox.php"
    private val loginUrl = "https://www.f101w.com/cn/myaccount.php"

    private fun loggedInInboxPage(innerHtml: String): String = """
        <html><body>
          <div id="userinfo"><a href="logout.php">Logout</a></div>
          <div id="rightcolumn">$innerHtml</div>
        </body></html>
    """.trimIndent()

    private fun emptyInboxWithHeaderOnly(): String = loggedInInboxPage(
        """
        <form method="post" action="pm_inbox.php?100">
          <table class="pmlist">
            <tr id="header"><th>选</th><th>发件人</th><th>标题</th><th>日期</th></tr>
          </table>
        </form>
        """.trimIndent()
    )

    private fun emptyInboxWithColspanNotice(): String = loggedInInboxPage(
        """
        <form method="post" action="pm_inbox.php?101">
          <table class="pmlist">
            <tr id="header"><th>Select</th><th>Sender</th><th>Subject</th><th>Date</th></tr>
            <tr><td colspan="4">No private messages</td></tr>
          </table>
        </form>
        """.trimIndent()
    )

    private fun inboxWithMessages(
        action: String = "pm_inbox.php?123",
        rows: String = """
            <tr>
              <td><input type="checkbox" name="selectedPMs[]" value="pm_42" /></td>
              <td>alice</td>
              <td><a class="new" href="pm_read.php?id=42">消息42</a></td>
              <td>2026-03-01</td>
            </tr>
            <tr>
              <td><input type="checkbox" name="selectedPMs[]" value="pm_43" checked="checked" /></td>
              <td>bob</td>
              <td><a href="pm_read.php?id=43">消息43</a></td>
              <td>2026-03-02</td>
            </tr>
        """.trimIndent(),
        hiddenToken: String = "tok_1"
    ): String = loggedInInboxPage(
        """
        <form method="post" action="$action">
          <input type="hidden" name="token" value="$hiddenToken" />
          <table class="pmlist">
            <tr id="header"><th>选</th><th>发件人</th><th>标题</th><th>日期</th></tr>
            $rows
          </table>
        </form>
        """.trimIndent()
    )

    @Test
    fun `parsePrivateMessagesResponse accepts structurally confirmed empty inbox and outbox`() {
        val headerOnlyResp = WebViewHttpResponse(200, inboxUrl, emptyInboxWithHeaderOnly())
        assertTrue(parsePrivateMessagesResponse(headerOnlyResp, false, inboxUrl, loginUrl).isEmpty())

        val colspanNoticeResp = WebViewHttpResponse(200, outboxUrl, emptyInboxWithColspanNotice())
        assertTrue(parsePrivateMessagesResponse(colspanNoticeResp, true, outboxUrl, loginUrl).isEmpty())

        val classHeaderHtml = loggedInInboxPage(
            """
            <table class="pmlist">
              <tr class="header"><td>選</td><td>收件人</td><td>標題</td><td>日期</td></tr>
            </table>
            """.trimIndent()
        )
        assertTrue(
            parsePrivateMessagesResponse(
                WebViewHttpResponse(200, outboxUrl, classHeaderHtml),
                true,
                outboxUrl,
                loginUrl
            ).isEmpty()
        )
    }

    private fun emptyRealF101wInbox(): String = loggedInInboxPage(
        """
        <form method="post" action="pm_inbox.php?1700000000">
          <table class="pmlist">
            <tbody>
              <tr id="header">
                <td><input type="checkbox" /></td>
                <td>寄件人</td>
                <td>标题</td>
                <td>日期</td>
              </tr>
            </tbody>
          </table>
        </form>
        """.trimIndent()
    )

    private fun emptyRealF101wOutbox(): String = loggedInInboxPage(
        """
        <form method="post" action="#">
          <table class="pmlist">
            <tbody>
              <tr id="header">
                <td>收件人</td>
                <td>标题</td>
                <td>日期</td>
              </tr>
            </tbody>
          </table>
        </form>
        """.trimIndent()
    )

    @Test
    fun `parsePrivateMessagesResponse accepts real f101w empty 4-col inbox and 3-col outbox`() {
        assertTrue(
            parsePrivateMessagesResponse(
                WebViewHttpResponse(200, inboxUrl, emptyRealF101wInbox()),
                outbox = false,
                listUrl = inboxUrl,
                loginUrl = loginUrl
            ).isEmpty()
        )
        assertTrue(
            parsePrivateMessagesResponse(
                WebViewHttpResponse(200, outboxUrl, emptyRealF101wOutbox()),
                outbox = true,
                listUrl = outboxUrl,
                loginUrl = loginUrl
            ).isEmpty()
        )

        val englishThreeColEmpty = loggedInInboxPage(
            """
            <table class="pmlist">
              <tr id="header"><th>Recipient</th><th>Subject</th><th>Date</th></tr>
              <tr><td colspan="3">No private messages</td></tr>
            </table>
            """.trimIndent()
        )
        assertTrue(
            parsePrivateMessagesResponse(
                WebViewHttpResponse(200, outboxUrl, englishThreeColEmpty),
                outbox = true,
                listUrl = outboxUrl,
                loginUrl = loginUrl
            ).isEmpty()
        )

        val tradChineseThreeColEmpty = loggedInInboxPage(
            """
            <table class="pmlist">
              <tr><th>收件人</th><th>標題</th><th>日期</th></tr>
            </table>
            """.trimIndent()
        )
        assertTrue(
            parsePrivateMessagesResponse(
                WebViewHttpResponse(200, outboxUrl, tradChineseThreeColEmpty),
                outbox = true,
                listUrl = outboxUrl,
                loginUrl = loginUrl
            ).isEmpty()
        )
    }

    @Test
    fun `parsePrivateMessagesResponse parses recognized non-empty 3-col rows by header roles and pm_read link`() {
        val standardOutbox = loggedInInboxPage(
            """
            <form method="post" action="#">
              <table class="pmlist">
                <tbody>
                  <tr id="header"><td>收件人</td><td>标题</td><td>日期</td></tr>
                  <tr>
                    <td>bob</td>
                    <td><a class="new" href="pm_read.php?id=77">你好</a></td>
                    <td>2026-04-01</td>
                  </tr>
                  <tr>
                    <td>carol</td>
                    <td><a href="/cn/pm_read.php?foo=1&amp;id=78#top">回信</a></td>
                    <td>2026-04-02</td>
                  </tr>
                </tbody>
              </table>
            </form>
            """.trimIndent()
        )
        val parsed = parsePrivateMessagesResponse(
            WebViewHttpResponse(200, outboxUrl, standardOutbox),
            outbox = true,
            listUrl = outboxUrl,
            loginUrl = loginUrl
        )
        assertEquals(2, parsed.size)
        assertEquals(
            PrivateMessage(
                id = "77",
                senderOrRecipient = "bob",
                subject = "你好",
                date = "2026-04-01",
                unread = true,
                url = "pm_read.php?id=77"
            ),
            parsed[0]
        )
        assertEquals(
            PrivateMessage(
                id = "78",
                senderOrRecipient = "carol",
                subject = "回信",
                date = "2026-04-02",
                unread = false,
                url = "/cn/pm_read.php?foo=1&id=78#top"
            ),
            parsed[1]
        )

        // Reordered 3-column header maps strictly by header semantic roles, never hardcoded indices
        val reorderedOutbox = loggedInInboxPage(
            """
            <table class="pmlist">
              <tr id="header"><td>标题</td><td>日期</td><td>收件人</td></tr>
              <tr>
                <td><a href="pm_read.php?id=99">重排标题</a></td>
                <td>2026-04-03</td>
                <td>dave</td>
              </tr>
            </table>
            """.trimIndent()
        )
        val reorderedParsed = parsePrivateMessagesResponse(
            WebViewHttpResponse(200, outboxUrl, reorderedOutbox),
            outbox = true,
            listUrl = outboxUrl,
            loginUrl = loginUrl
        )
        assertEquals(1, reorderedParsed.size)
        assertEquals("dave", reorderedParsed[0].senderOrRecipient)
        assertEquals("重排标题", reorderedParsed[0].subject)
        assertEquals("2026-04-03", reorderedParsed[0].date)
        assertEquals("99", reorderedParsed[0].id)

        // When a checkbox value exists in a 3-col row, checkbox value takes precedence over query id
        val withCheckbox = loggedInInboxPage(
            """
            <table class="pmlist">
              <tr id="header"><td>收件人</td><td>标题</td><td>日期</td></tr>
              <tr>
                <td>eve</td>
                <td><input type="checkbox" name="selectedPMs[]" value="pm_cb_1" /><a href="pm_read.php?id=101">带勾选</a></td>
                <td>2026-04-04</td>
              </tr>
            </table>
            """.trimIndent()
        )
        assertEquals(
            "pm_cb_1",
            parsePrivateMessagesResponse(
                WebViewHttpResponse(200, outboxUrl, withCheckbox),
                outbox = true,
                listUrl = outboxUrl,
                loginUrl = loginUrl
            ).single().id
        )
    }

    @Test
    fun `parsePrivateMessagesResponse rejects unknown 3-col headers and misaligned 3-col rows`() {
        val cases = listOf(
            "3-col unknown header labels" to loggedInInboxPage(
                """<table class="pmlist"><tr id="header"><td>标题</td><td>日期</td><td>操作</td></tr></table>"""
            ),
            "3-col duplicate header role" to loggedInInboxPage(
                """<table class="pmlist"><tr id="header"><td>收件人</td><td>收件人</td><td>日期</td></tr></table>"""
            ),
            "3-col blank header cell" to loggedInInboxPage(
                """<table class="pmlist"><tr id="header"><td></td><td>标题</td><td>日期</td></tr></table>"""
            ),
            "3-col header with colspan" to loggedInInboxPage(
                """<table class="pmlist"><tr id="header"><td>收件人</td><td>标题</td><td colspan="2">日期</td></tr></table>"""
            ),
            "3-col th row without id or class and unknown labels" to loggedInInboxPage(
                """<table class="pmlist"><tr><th>A</th><th>B</th><th>C</th></tr></table>"""
            ),
            "3-col data row without pm_read link" to loggedInInboxPage(
                """
                <table class="pmlist">
                  <tr id="header"><td>收件人</td><td>标题</td><td>日期</td></tr>
                  <tr><td>bob</td><td>纯文本标题</td><td>2026-04-01</td></tr>
                </table>
                """.trimIndent()
            ),
            "3-col data row with non-pm link in subject" to loggedInInboxPage(
                """
                <table class="pmlist">
                  <tr id="header"><td>收件人</td><td>标题</td><td>日期</td></tr>
                  <tr><td>bob</td><td><a href="user.php?u=bob">误导链接</a></td><td>2026-04-01</td></tr>
                </table>
                """.trimIndent()
            ),
            "3-col data row with query-spoofed pm_read link" to loggedInInboxPage(
                """
                <table class="pmlist">
                  <tr id="header"><td>收件人</td><td>标题</td><td>日期</td></tr>
                  <tr><td>bob</td><td><a href="other.php?next=pm_read.php">伪造</a></td><td>2026-04-01</td></tr>
                </table>
                """.trimIndent()
            ),
            "3-col data row with pm_read link shifted into peer column" to loggedInInboxPage(
                """
                <table class="pmlist">
                  <tr id="header"><td>收件人</td><td>标题</td><td>日期</td></tr>
                  <tr><td><a href="pm_read.php?id=1">错位</a></td><td>bob</td><td>2026-04-01</td></tr>
                </table>
                """.trimIndent()
            ),
            "3-col data row with pm_read link in both peer and subject" to loggedInInboxPage(
                """
                <table class="pmlist">
                  <tr id="header"><td>收件人</td><td>标题</td><td>日期</td></tr>
                  <tr>
                    <td><a href="pm_read.php?id=1">bob</a></td>
                    <td><a href="pm_read.php?id=2">标题</a></td>
                    <td>2026-04-01</td>
                  </tr>
                </table>
                """.trimIndent()
            ),
            "3-col header with 4-col data row" to loggedInInboxPage(
                """
                <table class="pmlist">
                  <tr id="header"><td>收件人</td><td>标题</td><td>日期</td></tr>
                  <tr>
                    <td><input type="checkbox" name="selectedPMs[]" value="pm_1" /></td>
                    <td>bob</td>
                    <td><a href="pm_read.php?id=1">多列</a></td>
                    <td>2026-04-01</td>
                  </tr>
                </table>
                """.trimIndent()
            ),
            "3-col data row with colspan cell" to loggedInInboxPage(
                """
                <table class="pmlist">
                  <tr id="header"><td>收件人</td><td>标题</td><td>日期</td></tr>
                  <tr><td>bob</td><td colspan="2"><a href="pm_read.php?id=1">合并</a></td><td>2026-04-01</td></tr>
                </table>
                """.trimIndent()
            ),
            "3-col short non-colspan row" to loggedInInboxPage(
                """
                <table class="pmlist">
                  <tr id="header"><td>收件人</td><td>标题</td><td>日期</td></tr>
                  <tr><td>bob</td><td>缺列</td></tr>
                </table>
                """.trimIndent()
            ),
            "3-col colspan row containing pm_read link" to loggedInInboxPage(
                """
                <table class="pmlist">
                  <tr id="header"><td>收件人</td><td>标题</td><td>日期</td></tr>
                  <tr><td colspan="3"><a href="pm_read.php?id=1">消息</a></td></tr>
                </table>
                """.trimIndent()
            ),
            "3-col colspan row containing checkbox" to loggedInInboxPage(
                """
                <table class="pmlist">
                  <tr id="header"><td>收件人</td><td>标题</td><td>日期</td></tr>
                  <tr><td colspan="3"><input type="checkbox" name="selectedPMs[]" value="pm_1" /></td></tr>
                </table>
                """.trimIndent()
            ),
            "3-col data row with blank subject text" to loggedInInboxPage(
                """
                <table class="pmlist">
                  <tr id="header"><td>收件人</td><td>标题</td><td>日期</td></tr>
                  <tr><td>bob</td><td><a href="pm_read.php?id=1">   </a></td><td>2026-04-01</td></tr>
                </table>
                """.trimIndent()
            )
        )

        for ((label, html) in cases) {
            val err = runCatching {
                parsePrivateMessagesResponse(
                    resp = WebViewHttpResponse(200, outboxUrl, html),
                    outbox = true,
                    listUrl = outboxUrl,
                    loginUrl = loginUrl
                )
            }.exceptionOrNull()
            assertTrue("Expected PmParseException for '$label', got $err", err is PmParseException)
        }
    }

    @Test
    fun `executeDeletePrivateMessage handles 3-col outbox positive and negative verification safely`() = runBlocking {
        // 1) Pre-flight 3-col row without checkbox must fail before sending any POST
        val noCheckboxOutbox = loggedInInboxPage(
            """
            <form method="post" action="#">
              <table class="pmlist">
                <tbody>
                  <tr id="header"><td>收件人</td><td>标题</td><td>日期</td></tr>
                  <tr><td>bob</td><td><a href="pm_read.php?id=77">你好</a></td><td>2026-04-01</td></tr>
                </tbody>
              </table>
            </form>
            """.trimIndent()
        )
        var postCount = 0
        val preErr = runCatching {
            executeDeletePrivateMessage(
                pmId = "77",
                isOutbox = true,
                listUrl = outboxUrl,
                loginUrl = loginUrl,
                timestampSec = 1700000000L,
                fetchGet = { WebViewHttpResponse(200, outboxUrl, noCheckboxOutbox) },
                fetchPost = { url, _ ->
                    postCount++
                    WebViewHttpResponse(200, url, emptyRealF101wOutbox())
                },
                parseDispatcher = Dispatchers.Unconfined
            )
        }.exceptionOrNull()
        assertTrue(preErr is PmParseException)
        assertEquals(0, postCount)

        // 2) Valid delete whose post-delete re-read returns real 3-col empty outbox confirms success
        val outboxWithCheckbox = loggedInInboxPage(
            """
            <form method="post" action="#">
              <input type="hidden" name="token" value="tok_out" />
              <table class="pmlist">
                <tbody>
                  <tr id="header"><td>收件人</td><td>标题</td><td>日期</td></tr>
                  <tr>
                    <td>bob</td>
                    <td><input type="checkbox" name="selectedPMs[]" value="pm_77" /><a href="pm_read.php?id=77">你好</a></td>
                    <td>2026-04-01</td>
                  </tr>
                </tbody>
              </table>
            </form>
            """.trimIndent()
        )
        var getCount = 0
        postCount = 0
        val deletedList = executeDeletePrivateMessage(
            pmId = "pm_77",
            isOutbox = true,
            listUrl = outboxUrl,
            loginUrl = loginUrl,
            timestampSec = 1700000000L,
            fetchGet = {
                getCount++
                WebViewHttpResponse(200, outboxUrl, if (getCount == 1) outboxWithCheckbox else emptyRealF101wOutbox())
            },
            fetchPost = { url, _ ->
                postCount++
                WebViewHttpResponse(200, url, emptyRealF101wOutbox())
            },
            parseDispatcher = Dispatchers.Unconfined
        )
        assertTrue(deletedList.isEmpty())
        assertEquals(1, postCount)

        getCount = 0
        postCount = 0
        val remainingMessage = noCheckboxOutbox.replace(
            "pm_read.php?id=77", "https://www.f101w.com/cn/pm_read.php?source=outbox&amp;id=77"
        )
        val stillPresent = runCatching {
            executeDeletePrivateMessage(
                pmId = "pm_77",
                isOutbox = true,
                listUrl = outboxUrl,
                loginUrl = loginUrl,
                timestampSec = 1700000000L,
                fetchGet = {
                    val html = if (++getCount == 1) outboxWithCheckbox else remainingMessage
                    WebViewHttpResponse(200, outboxUrl, html)
                },
                fetchPost = { url, _ ->
                    postCount++
                    WebViewHttpResponse(200, url, emptyRealF101wOutbox())
                },
                parseDispatcher = Dispatchers.Unconfined
            )
        }.exceptionOrNull()
        assertEquals("删除失败：私信仍在列表中", stillPresent?.message)
        assertEquals(1, postCount)

        // 3) Post-delete re-read returning unknown 3-col table must be UNCONFIRMED, never false success
        val unknownThreeCol = loggedInInboxPage(
            """<table class="pmlist"><tr id="header"><td>A</td><td>B</td><td>C</td></tr></table>"""
        )
        getCount = 0
        postCount = 0
        val unconfirmedErr = runCatching {
            executeDeletePrivateMessage(
                pmId = "pm_77",
                isOutbox = true,
                listUrl = outboxUrl,
                loginUrl = loginUrl,
                timestampSec = 1700000000L,
                fetchGet = {
                    getCount++
                    WebViewHttpResponse(200, outboxUrl, if (getCount == 1) outboxWithCheckbox else unknownThreeCol)
                },
                fetchPost = { url, _ ->
                    postCount++
                    WebViewHttpResponse(200, url, unknownThreeCol)
                },
                parseDispatcher = Dispatchers.Unconfined
            )
        }.exceptionOrNull()
        assertTrue(unconfirmedErr is PmDeleteUnconfirmedException)
        assertTrue(unconfirmedErr?.cause is PmParseException)
        assertEquals(1, postCount)

        // 4) Post-delete re-read redirecting to inbox instead of outbox must be UNCONFIRMED
        getCount = 0
        postCount = 0
        val wrongBoxErr = runCatching {
            executeDeletePrivateMessage(
                pmId = "pm_77",
                isOutbox = true,
                listUrl = outboxUrl,
                loginUrl = loginUrl,
                timestampSec = 1700000000L,
                fetchGet = {
                    getCount++
                    if (getCount == 1) {
                        WebViewHttpResponse(200, outboxUrl, outboxWithCheckbox)
                    } else {
                        WebViewHttpResponse(200, inboxUrl, emptyRealF101wInbox())
                    }
                },
                fetchPost = { url, _ ->
                    postCount++
                    WebViewHttpResponse(200, url, emptyRealF101wOutbox())
                },
                parseDispatcher = Dispatchers.Unconfined
            )
        }.exceptionOrNull()
        assertTrue(wrongBoxErr is PmDeleteUnconfirmedException)
        assertTrue(wrongBoxErr?.cause is PmParseException)
        assertEquals(1, postCount)
    }

    @Test
    fun `parsePrivateMessagesResponse rejects missing template, empty table, and changed schemas`() {
        val cases = listOf(
            "missing table on logged-in 200" to loggedInInboxPage("""<div class="boxtitle">私人讯息</div><p>临时维护</p>"""),
            "empty pmlist shell" to loggedInInboxPage("""<table class="pmlist"></table>"""),
            "header with fewer than 4 columns" to loggedInInboxPage(
                """<table class="pmlist"><tr id="header"><th>标题</th><th>日期</th></tr></table>"""
            ),
            "single colspan header" to loggedInInboxPage(
                """<table class="pmlist"><tr id="header"><th colspan="4">私人讯息</th></tr></table>"""
            ),
            "multiple pmlist tables" to loggedInInboxPage(
                """
                <table class="pmlist"><tr id="header"><th>1</th><th>2</th><th>3</th><th>4</th></tr></table>
                <table class="pmlist"><tr id="header"><th>1</th><th>2</th><th>3</th><th>4</th></tr></table>
                """.trimIndent()
            ),
            "non-colspan short data row" to loggedInInboxPage(
                """
                <table class="pmlist">
                  <tr id="header"><th>选</th><th>发件人</th><th>标题</th><th>日期</th></tr>
                  <tr><td>alice</td><td><a href="pm_read.php?id=1">变更列数</a></td><td>2026-03-01</td></tr>
                </table>
                """.trimIndent()
            ),
            "colspan row containing checkbox" to loggedInInboxPage(
                """
                <table class="pmlist">
                  <tr id="header"><th>选</th><th>发件人</th><th>标题</th><th>日期</th></tr>
                  <tr><td colspan="4"><input type="checkbox" name="selectedPMs[]" value="pm_1" /></td></tr>
                </table>
                """.trimIndent()
            ),
            "colspan row containing pm_read link" to loggedInInboxPage(
                """
                <table class="pmlist">
                  <tr id="header"><th>选</th><th>发件人</th><th>标题</th><th>日期</th></tr>
                  <tr><td colspan="4"><a href="pm_read.php?id=1">消息</a></td></tr>
                </table>
                """.trimIndent()
            ),
            "partial change alongside valid row" to inboxWithMessages(
                rows = """
                    <tr>
                      <td><input type="checkbox" name="selectedPMs[]" value="pm_42" /></td>
                      <td>alice</td>
                      <td><a href="pm_read.php?id=42">正常行</a></td>
                      <td>2026-03-01</td>
                    </tr>
                    <tr>
                      <td>bob</td>
                      <td><a href="pm_read.php?id=43">缺列变更行</a></td>
                      <td>2026-03-02</td>
                    </tr>
                """.trimIndent()
            ),
            "only 4-col rows with blank subject column" to inboxWithMessages(
                rows = """
                    <tr>
                      <td><input type="checkbox" name="selectedPMs[]" value="pm_42" /></td>
                      <td><a href="pm_read.php?id=42">标题移位</a></td>
                      <td></td>
                      <td>2026-03-01</td>
                    </tr>
                """.trimIndent()
            )
        )

        for ((label, html) in cases) {
            val err = runCatching {
                parsePrivateMessagesResponse(
                    resp = WebViewHttpResponse(200, inboxUrl, html),
                    outbox = false,
                    listUrl = inboxUrl,
                    loginUrl = loginUrl
                )
            }.exceptionOrNull()
            assertTrue("Expected PmParseException for '$label', got $err", err is PmParseException)
        }
    }

    @Test
    fun `parsePrivateMessagesResponse distinguishes cloudflare, login, and http errors`() {
        val cfErr = runCatching {
            parsePrivateMessagesResponse(
                WebViewHttpResponse(403, inboxUrl, "<title>Just a moment...</title><div id='challenge-running'></div>"),
                false,
                inboxUrl,
                loginUrl
            )
        }.exceptionOrNull()
        assertTrue(cfErr is CloudflareChallengeException)

        val loginErr = runCatching {
            parsePrivateMessagesResponse(
                WebViewHttpResponse(200, inboxUrl, """<html><body><form><input name="userid"><input type="password"></form></body></html>"""),
                false,
                inboxUrl,
                loginUrl
            )
        }.exceptionOrNull()
        assertTrue(loginErr is LoginRequiredException)

        val loggedOutErr = runCatching {
            parsePrivateMessagesResponse(
                WebViewHttpResponse(200, inboxUrl, """<html><body><p>guest</p></body></html>"""),
                false,
                inboxUrl,
                loginUrl
            )
        }.exceptionOrNull()
        assertTrue(loggedOutErr is LoginRequiredException)

        val httpErr = runCatching {
            parsePrivateMessagesResponse(
                WebViewHttpResponse(503, inboxUrl, emptyInboxWithHeaderOnly()),
                false,
                inboxUrl,
                loginUrl
            )
        }.exceptionOrNull()
        assertTrue(httpErr is IOException)
        assertFalse(httpErr is PmParseException)
    }

    @Test
    fun `parsePmDetail converts br to newline without corrupting literal backslash-n`() {
        val fallback = PrivateMessage("pm_1", "alice", "测试", "2026-03-01", true, "pm_read.php?id=1")
        val literalBackslashN = """\n"""
        val pathExample = """C:\new\notes"""
        val html = """
            <div id="rightcolumn">
              <div class="boxtitle">私人讯息 :: 测试</div>
              <div class="posttext">第一行 $literalBackslashN $pathExample<br>第二行<BR/>第三行</div>
            </div>
        """.trimIndent()
        val detail = ForumParser.parsePmDetail(html, fallback, isOutbox = false)
        assertEquals("第一行 $literalBackslashN $pathExample\n第二行\n第三行", detail.body)

        val pmTextFallback = """
            <div id="rightcolumn">
              <div id="pm_text">字面${literalBackslashN}保留<br>换行生效</div>
            </div>
        """.trimIndent()
        assertEquals(
            "字面${literalBackslashN}保留\n换行生效",
            ForumParser.parsePmDetail(pmTextFallback, fallback, isOutbox = true).body
        )

        val tableFallback = """
            <div id="rightcolumn">
              <table>
                <tr><td>收件人: alice</td></tr>
                <tr><td>表格 $pathExample<br>下一行</td></tr>
              </table>
            </div>
        """.trimIndent()
        assertEquals(
            "表格 $pathExample\n下一行",
            ForumParser.parsePmDetail(tableFallback, fallback, isOutbox = true).body
        )
    }

    @Test
    fun `parsePmDeleteForm requires target in same valid POST form and excludes other checkboxes`() {
        val validHtml = inboxWithMessages()
        val (action, fields) = ForumParser.parsePmDeleteForm(validHtml, "pm_42")
        assertEquals("pm_inbox.php?123", action)
        assertEquals(mapOf("token" to "tok_1", "selectedPMs[]" to "pm_42"), fields)
        assertFalse(fields.values.contains("pm_43"))

        // Missing target -> no fake ID fallback
        assertTrue(runCatching { ForumParser.parsePmDeleteForm(validHtml, "missing_99") }.exceptionOrNull() is PmParseException)
        assertTrue(runCatching { ForumParser.parsePmDeleteForm(validHtml, "   ") }.exceptionOrNull() is PmParseException)

        // Synthetic fallback ID when row has no checkbox
        val noCheckboxRow = inboxWithMessages(
            rows = """
                <tr>
                  <td></td>
                  <td>bob</td>
                  <td><a href="pm_read.php?id=43">无勾选框消息</a></td>
                  <td>2026-03-02</td>
                </tr>
            """.trimIndent()
        )
        assertTrue(
            runCatching { ForumParser.parsePmDeleteForm(noCheckboxRow, "bob_2026-03-02") }.exceptionOrNull() is PmParseException
        )

        // Unrelated earlier POST form is ignored in favor of the actual form containing table.pmlist and target
        val withUnrelatedEarlierForm = loggedInInboxPage(
            """
            <form method="post" action="search.php">
              <input type="hidden" name="token" value="wrong_tok" />
              <input type="checkbox" name="selectedPMs[]" value="pm_other" checked />
            </form>
            <form method="post" action="pm_inbox.php?real">
              <input type="hidden" name="token" value="real_tok" />
              <input type="hidden" name="ignored_disabled" value="nope" disabled />
              <table class="pmlist">
                <tr id="header"><th>选</th><th>发件人</th><th>标题</th><th>日期</th></tr>
                <tr>
                  <td><input type="checkbox" name="selectedPMs[]" value="pm_42" /></td>
                  <td>alice</td>
                  <td><a href="pm_read.php?id=42">目标</a></td>
                  <td>2026-03-01</td>
                </tr>
              </table>
            </form>
            """.trimIndent()
        )
        val (realAction, realFields) = ForumParser.parsePmDeleteForm(withUnrelatedEarlierForm, "pm_42")
        assertEquals("pm_inbox.php?real", realAction)
        assertEquals(mapOf("token" to "real_tok", "selectedPMs[]" to "pm_42"), realFields)
        assertFalse(realFields.containsKey("ignored_disabled"))

        // Same-name checkbox in a DIFFERENT form (target missing from the table.pmlist form)
        val sameNameDifferentForm = loggedInInboxPage(
            """
            <form method="post" action="pm_inbox.php?a">
              <table class="pmlist">
                <tr id="header"><th>选</th><th>发件人</th><th>标题</th><th>日期</th></tr>
                <tr>
                  <td><input type="checkbox" name="selectedPMs[]" value="pm_1" /></td>
                  <td>alice</td>
                  <td><a href="pm_read.php?id=1">其他</a></td>
                  <td>2026-03-01</td>
                </tr>
              </table>
            </form>
            <form method="post" action="pm_inbox.php?b">
              <input type="checkbox" name="selectedPMs[]" value="pm_42" />
            </form>
            """.trimIndent()
        )
        assertTrue(runCatching { ForumParser.parsePmDeleteForm(sameNameDifferentForm, "pm_42") }.exceptionOrNull() is PmParseException)

        // GET form, disabled checkbox, unnamed checkbox, HTML5 form override, and duplicate target
        val negativeForms = listOf(
            "get form" to loggedInInboxPage(
                """
                <form method="get" action="pm_inbox.php?1">
                  <table class="pmlist">
                    <tr id="header"><th>选</th><th>发件人</th><th>标题</th><th>日期</th></tr>
                    <tr><td><input type="checkbox" name="selectedPMs[]" value="pm_42" /></td><td>a</td><td><a href="pm_read.php?id=42">s</a></td><td>d</td></tr>
                  </table>
                </form>
                """.trimIndent()
            ),
            "disabled checkbox" to inboxWithMessages(
                rows = """<tr><td><input type="checkbox" name="selectedPMs[]" value="pm_42" disabled /></td><td>a</td><td><a href="pm_read.php?id=42">s</a></td><td>d</td></tr>"""
            ),
            "checkbox without name" to inboxWithMessages(
                rows = """<tr><td><input type="checkbox" value="pm_42" /></td><td>a</td><td><a href="pm_read.php?id=42">s</a></td><td>d</td></tr>"""
            ),
            "html5 form attribute pointing elsewhere" to loggedInInboxPage(
                """
                <form id="f1" method="post" action="pm_inbox.php?1">
                  <table class="pmlist">
                    <tr id="header"><th>选</th><th>发件人</th><th>标题</th><th>日期</th></tr>
                    <tr><td><input type="checkbox" name="selectedPMs[]" value="pm_42" form="other_form" /></td><td>a</td><td><a href="pm_read.php?id=42">s</a></td><td>d</td></tr>
                  </table>
                </form>
                """.trimIndent()
            ),
            "duplicate matching checkboxes in same form" to inboxWithMessages(
                rows = """
                    <tr><td><input type="checkbox" name="selectedPMs[]" value="pm_42" /></td><td>a</td><td><a href="pm_read.php?id=42">s1</a></td><td>d</td></tr>
                    <tr><td><input type="checkbox" name="other[]" value="pm_42" /></td><td>b</td><td><a href="pm_read.php?id=42">s2</a></td><td>d</td></tr>
                """.trimIndent()
            ),
            "duplicate matching forms" to loggedInInboxPage(
                """
                <form method="post" action="pm_inbox.php?1">
                  <table class="pmlist">
                    <tr id="header"><th>选</th><th>发件人</th><th>标题</th><th>日期</th></tr>
                    <tr><td><input type="checkbox" name="selectedPMs[]" value="pm_42" /></td><td>a</td><td><a href="pm_read.php?id=42">s</a></td><td>d</td></tr>
                  </table>
                </form>
                <form method="post" action="pm_inbox.php?2">
                  <table class="pmlist">
                    <tr id="header"><th>选</th><th>发件人</th><th>标题</th><th>日期</th></tr>
                    <tr><td><input type="checkbox" name="selectedPMs[]" value="pm_42" /></td><td>a</td><td><a href="pm_read.php?id=42">s</a></td><td>d</td></tr>
                  </table>
                </form>
                """.trimIndent()
            )
        )
        for ((label, html) in negativeForms) {
            val err = runCatching { ForumParser.parsePmDeleteForm(html, "pm_42") }.exceptionOrNull()
            assertTrue("Expected PmParseException for '$label', got $err", err is PmParseException)
        }
    }

    @Test
    fun `resolvePmDeletePostUrl keeps compatible actions and blocks cross-origin or non-target actions`() {
        val ts = 1700000000L
        assertEquals("https://www.f101w.com/cn/pm_inbox.php?$ts", resolvePmDeletePostUrl("", "pm_inbox.php", inboxUrl, ts))
        assertEquals("https://www.f101w.com/cn/pm_inbox.php?$ts", resolvePmDeletePostUrl("#", "pm_inbox.php", inboxUrl, ts))
        assertEquals("https://www.f101w.com/cn/pm_inbox.php?$ts", resolvePmDeletePostUrl("#list", "pm_inbox.php", inboxUrl, ts))
        assertEquals("https://www.f101w.com/cn/pm_inbox.php?123", resolvePmDeletePostUrl("pm_inbox.php?123", "pm_inbox.php", inboxUrl, ts))
        assertEquals("https://www.f101w.com/cn/pm_inbox.php?123", resolvePmDeletePostUrl("./pm_inbox.php?123", "pm_inbox.php", inboxUrl, ts))
        assertEquals("https://www.f101w.com/cn/pm_inbox.php?123", resolvePmDeletePostUrl("/cn/pm_inbox.php?123", "pm_inbox.php", inboxUrl, ts))
        assertEquals("https://www.f101w.com/cn/pm_inbox.php?123", resolvePmDeletePostUrl("?123", "pm_inbox.php", inboxUrl, ts))
        for (action in listOf("?view=a%2Bb#list", "pm_inbox.php?view=a%2Bb#list")) {
            assertEquals(
                "$inboxUrl?view=a%2Bb",
                resolvePmDeletePostUrl(action, "pm_inbox.php", inboxUrl, ts)
            )
        }
        assertEquals(
            "https://www.f101w.com/cn/pm_inbox.php?123",
            resolvePmDeletePostUrl("https://www.f101w.com/cn/pm_inbox.php?123#frag", "pm_inbox.php", inboxUrl, ts)
        )

        val blocked = listOf(
            "https://evil.example/cn/pm_inbox.php?123",
            "http://www.f101w.com/cn/pm_inbox.php?123",
            "https://www.f101w.com:8443/cn/pm_inbox.php?123",
            "https://www.f101w.com@evil.example/cn/pm_inbox.php?123",
            "//evil.example/cn/pm_inbox.php?123",
            "javascript:void(0)",
            "pm_outbox.php?456",
            "pm_send.php",
            "logout.php",
            "publictopic.php?id=1"
        )
        for (bad in blocked) {
            val err = runCatching { resolvePmDeletePostUrl(bad, "pm_inbox.php", inboxUrl, ts) }.exceptionOrNull()
            assertTrue("Expected rejection for '$bad', got $err", err is PmParseException)
        }
    }

    @Test
    fun `executeDeletePrivateMessage confirms success on valid empty list and sends POST once`() = runBlocking {
        val getResponses = ArrayDeque(
            listOf(
                WebViewHttpResponse(200, inboxUrl, inboxWithMessages(action = "#")),
                WebViewHttpResponse(200, inboxUrl, emptyInboxWithHeaderOnly())
            )
        )
        val posts = mutableListOf<Pair<String, Map<String, String>>>()

        val result = executeDeletePrivateMessage(
            pmId = "pm_42",
            isOutbox = false,
            listUrl = inboxUrl,
            loginUrl = loginUrl,
            timestampSec = 1700000000L,
            fetchGet = { getResponses.removeFirst() },
            fetchPost = { url, form ->
                posts += url to form
                WebViewHttpResponse(200, url, emptyInboxWithHeaderOnly())
            },
            parseDispatcher = Dispatchers.Unconfined
        )

        assertTrue(result.isEmpty())
        assertEquals(1, posts.size)
        assertEquals("https://www.f101w.com/cn/pm_inbox.php?1700000000", posts[0].first)
        assertEquals(mapOf("token" to "tok_1", "selectedPMs[]" to "pm_42"), posts[0].second)
    }

    @Test
    fun `executeDeletePrivateMessage blocks POST when pre-flight list or form is invalid`() = runBlocking {
        val invalidPreStates = listOf(
            inboxWithMessages(action = "https://evil.example/pm_inbox.php"),
            loggedInInboxPage("""<div class="boxtitle">维护中</div>"""),
            inboxWithMessages()
        )
        val targetIds = listOf("pm_42", "pm_42", "missing_99")

        for (i in invalidPreStates.indices) {
            var postCount = 0
            val err = runCatching {
                executeDeletePrivateMessage(
                    pmId = targetIds[i],
                    isOutbox = false,
                    listUrl = inboxUrl,
                    loginUrl = loginUrl,
                    timestampSec = 1700000000L,
                    fetchGet = { WebViewHttpResponse(200, inboxUrl, invalidPreStates[i]) },
                    fetchPost = { url, _ ->
                        postCount++
                        WebViewHttpResponse(200, url, "")
                    },
                    parseDispatcher = Dispatchers.Unconfined
                )
            }.exceptionOrNull()
            assertTrue("Expected PmParseException for case $i, got $err", err is PmParseException)
            assertEquals("POST must not be sent for case $i", 0, postCount)
        }
    }

    @Test
    fun `executeDeletePrivateMessage fails definitely when target remains in valid list or checkbox remains`() = runBlocking {
        var postCount = 0
        val stillInListErr = runCatching {
            executeDeletePrivateMessage(
                pmId = "pm_42",
                isOutbox = false,
                listUrl = inboxUrl,
                loginUrl = loginUrl,
                timestampSec = 1700000000L,
                fetchGet = { WebViewHttpResponse(200, inboxUrl, inboxWithMessages()) },
                fetchPost = { url, _ ->
                    postCount++
                    WebViewHttpResponse(200, url, inboxWithMessages())
                },
                parseDispatcher = Dispatchers.Unconfined
            )
        }.exceptionOrNull()
        assertTrue(stillInListErr is IOException)
        assertFalse(stillInListErr is PmDeleteUnconfirmedException)
        assertEquals("删除失败：私信仍在列表中", stillInListErr?.message)
        assertEquals(1, postCount)

        // Checkbox remains on a blank-subject row while another valid row exists
        val blankSubjectAfterPost = inboxWithMessages(
            rows = """
                <tr>
                  <td><input type="checkbox" name="delete_ids[]" value="pm_42" /></td>
                  <td>alice</td>
                  <td><a href="pm_read.php?id=42">   </a></td>
                  <td>2026-03-01</td>
                </tr>
                <tr>
                  <td><input type="checkbox" name="delete_ids[]" value="pm_43" /></td>
                  <td>bob</td>
                  <td><a href="pm_read.php?id=43">其他</a></td>
                  <td>2026-03-02</td>
                </tr>
            """.trimIndent()
        )
        postCount = 0
        val checkboxStillPresentErr = runCatching {
            executeDeletePrivateMessage(
                pmId = "pm_42",
                isOutbox = false,
                listUrl = inboxUrl,
                loginUrl = loginUrl,
                timestampSec = 1700000000L,
                fetchGet = {
                    WebViewHttpResponse(
                        200, inboxUrl,
                        if (postCount == 0) inboxWithMessages() else blankSubjectAfterPost
                    )
                },
                fetchPost = { url, _ ->
                    postCount++
                    WebViewHttpResponse(200, url, blankSubjectAfterPost)
                },
                parseDispatcher = Dispatchers.Unconfined
            )
        }.exceptionOrNull()
        assertTrue(checkboxStillPresentErr is IOException)
        assertFalse(checkboxStillPresentErr is PmDeleteUnconfirmedException)
        assertEquals("删除失败：私信仍在列表中", checkboxStillPresentErr?.message)
        assertEquals(1, postCount)
    }

    @Test
    fun `executeDeletePrivateMessage marks post-delete re-read failures as unconfirmed without resending POST`() = runBlocking {
        val scenarios: List<Pair<String, Pair<suspend () -> WebViewHttpResponse, Class<out Throwable>?>>> = listOf(
            "network failure" to (suspend { throw IOException("socket timeout") } to IOException::class.java),
            "cloudflare challenge" to (
                suspend {
                    WebViewHttpResponse(403, inboxUrl, "<title>Just a moment...</title><div id='challenge-running'></div>")
                } to CloudflareChallengeException::class.java
                ),
            "login required" to (
                suspend {
                    WebViewHttpResponse(200, inboxUrl, """<html><body><form><input name="userid"><input type="password"></form></body></html>""")
                } to LoginRequiredException::class.java
                ),
            "http 500" to (
                suspend { WebViewHttpResponse(500, inboxUrl, emptyInboxWithHeaderOnly()) } to IOException::class.java
                ),
            "unrecognized 200 logged-in html" to (
                suspend { WebViewHttpResponse(200, inboxUrl, loggedInInboxPage("""<p>模板丢失</p>""")) } to PmParseException::class.java
                ),
            "redirect to a valid but different mailbox" to (
                suspend { WebViewHttpResponse(200, outboxUrl, emptyInboxWithHeaderOnly()) } to PmParseException::class.java
                ),
            "redirect to a different origin" to (
                suspend {
                    WebViewHttpResponse(
                        200, "https://external.example.com/cn/pm_inbox.php", emptyInboxWithHeaderOnly()
                    )
                } to PmParseException::class.java
                )
        )

        for ((label, pair) in scenarios) {
            val (secondGet, expectedCause) = pair
            var getCount = 0
            var postCount = 0
            val err = runCatching {
                executeDeletePrivateMessage(
                    pmId = "pm_42",
                    isOutbox = false,
                    listUrl = inboxUrl,
                    loginUrl = loginUrl,
                    timestampSec = 1700000000L,
                    fetchGet = {
                        getCount++
                        if (getCount == 1) WebViewHttpResponse(200, inboxUrl, inboxWithMessages()) else secondGet()
                    },
                    fetchPost = { url, _ ->
                        postCount++
                        WebViewHttpResponse(200, url, emptyInboxWithHeaderOnly())
                    },
                    parseDispatcher = Dispatchers.Unconfined
                )
            }.exceptionOrNull()

            assertTrue("Expected PmDeleteUnconfirmedException for '$label', got $err", err is PmDeleteUnconfirmedException)
            assertEquals("POST must be sent exactly once for '$label'", 1, postCount)
            assertEquals(2, getCount)
            if (expectedCause != null) {
                assertTrue(
                    "Expected cause ${expectedCause.simpleName} for '$label', got ${err?.cause}",
                    expectedCause.isInstance(err?.cause)
                )
            }
            assertNull(err?.message?.takeIf { it == "删除失败：私信仍在列表中" })
        }
    }

    @Test
    fun `executeDeletePrivateMessage distinguishes POST network, cloudflare, login, and HTTP errors`() = runBlocking {
        // POST network error -> unconfirmed
        var postCount = 0
        val postNetErr = runCatching {
            executeDeletePrivateMessage(
                pmId = "pm_42",
                isOutbox = false,
                listUrl = inboxUrl,
                loginUrl = loginUrl,
                timestampSec = 1700000000L,
                fetchGet = { WebViewHttpResponse(200, inboxUrl, inboxWithMessages()) },
                fetchPost = { _, _ ->
                    postCount++
                    throw IOException("connection reset")
                },
                parseDispatcher = Dispatchers.Unconfined
            )
        }.exceptionOrNull()
        assertTrue(postNetErr is PmDeleteUnconfirmedException)
        assertEquals(1, postCount)

        // POST Cloudflare -> unconfirmed with Cloudflare cause
        postCount = 0
        val postCfErr = runCatching {
            executeDeletePrivateMessage(
                pmId = "pm_42",
                isOutbox = false,
                listUrl = inboxUrl,
                loginUrl = loginUrl,
                timestampSec = 1700000000L,
                fetchGet = { WebViewHttpResponse(200, inboxUrl, inboxWithMessages()) },
                fetchPost = { url, _ ->
                    postCount++
                    WebViewHttpResponse(403, url, "<title>Just a moment...</title><div id='challenge-running'></div>")
                },
                parseDispatcher = Dispatchers.Unconfined
            )
        }.exceptionOrNull()
        assertTrue(postCfErr is PmDeleteUnconfirmedException)
        assertTrue(postCfErr?.cause is CloudflareChallengeException)
        assertEquals(1, postCount)

        // POST Login -> unconfirmed with Login cause
        postCount = 0
        val postLoginErr = runCatching {
            executeDeletePrivateMessage(
                pmId = "pm_42",
                isOutbox = false,
                listUrl = inboxUrl,
                loginUrl = loginUrl,
                timestampSec = 1700000000L,
                fetchGet = { WebViewHttpResponse(200, inboxUrl, inboxWithMessages()) },
                fetchPost = { url, _ ->
                    postCount++
                    WebViewHttpResponse(200, loginUrl, """<html><body><form><input name="userid"><input type="password"></form></body></html>""")
                },
                parseDispatcher = Dispatchers.Unconfined
            )
        }.exceptionOrNull()
        assertTrue(postLoginErr is PmDeleteUnconfirmedException)
        assertTrue(postLoginErr?.cause is LoginRequiredException)
        assertEquals(1, postCount)

        // A server error can follow a completed deletion.
        postCount = 0
        val postHttpErr = runCatching {
            executeDeletePrivateMessage(
                pmId = "pm_42",
                isOutbox = false,
                listUrl = inboxUrl,
                loginUrl = loginUrl,
                timestampSec = 1700000000L,
                fetchGet = { WebViewHttpResponse(200, inboxUrl, inboxWithMessages()) },
                fetchPost = { url, _ ->
                    postCount++
                    WebViewHttpResponse(500, url, "error")
                },
                parseDispatcher = Dispatchers.Unconfined
            )
        }.exceptionOrNull()
        assertTrue(postHttpErr is PmDeleteUnconfirmedException)
        assertTrue(postHttpErr?.message.orEmpty().contains("HTTP 500"))
        assertEquals(1, postCount)
    }
}
