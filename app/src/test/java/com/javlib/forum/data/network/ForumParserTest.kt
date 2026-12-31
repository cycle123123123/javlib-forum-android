package com.javlib.forum.data.network

import com.javlib.forum.data.model.DefaultBoards
import com.javlib.forum.data.model.PostBlock
import com.javlib.forum.data.model.PrivateMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForumParserTest {

    @Test
    fun `user posts reuse a later real title without fetching or marking unrelated links`() {
        val html = """
            <table class="post"><tr><td><a href="publictopic.php?id=7">原始主題</a></td></tr></table>
            <table class="post"><tr><td><a href="publictopic.php?id=7&amp;page=2">Existing title</a></td></tr></table>
            <table class="post"><tr><td><a href="publictopic.php?id=8">原始主题</a></td></tr></table>
            <table class="post"><tr><td></td><td><a href="video.php?id=9">Video</a></td></tr></table>
        """.trimIndent()
        val items = ForumParser.parseUserPosts(html, "Alice", 1).items
        assertEquals(listOf("Existing title", "Existing title", "主题 #8", "Video"), items.map { it.targetTitle })
        assertEquals(listOf(null, null, 8, null), items.map { it.missingTitleTopicId })
    }

    @Test
    fun `board snapshot parser requires parsed board rows without returning defaults`() {
        val html = """
            <table class="pubgroup">
              <tr><th>Board</th><th>Topics</th><th>Posts</th><th>Last</th></tr>
              <tr><td class="left"><a href="publicgroup.php?id=7">General</a><div class="desc">Forum</div></td>
                <td>20</td><td>50</td><td>Today</td></tr>
            </table>
        """.trimIndent()
        val boards = ForumParser.parseBoardsOrNull(html)
        assertEquals(ForumParser.parseBoards(html), boards)
        assertEquals(7, boards?.single()?.id)
        assertNull(ForumParser.parseBoardsOrNull("<table class='pubgroup'><tr><th>Board</th></tr></table>"))
    }

    @Test
    fun `isCloudflareChallenge recognizes challenge titles and markup`() {
        assertTrue(ForumParser.isCloudflareChallenge("<title>Just a moment...</title>"))
        assertTrue(ForumParser.isCloudflareChallenge("<title>正在进行安全验证</title>"))
        assertTrue(ForumParser.isCloudflareChallenge("""<div id="challenge-running"></div>"""))
        assertTrue(ForumParser.isCloudflareChallenge("""<script src="/cdn-cgi/challenge-platform/test"></script>"""))
        assertFalse(ForumParser.isCloudflareChallenge("<title>Service unavailable</title>"))
    }

    @Test
    fun `isCloudflareChallenge ignores challenge wording in a normal topic`() {
        val html = """
            <title>请稍候…</title>
            <div id="publicposts">
              <p>请稍候… 模拟提示 Just a moment... 正在进行安全验证</p>
              <a href="https://challenges.cloudflare.com">验证说明</a>
            </div>
        """.trimIndent()
        assertFalse(ForumParser.isCloudflareChallenge(html))
        assertFalse(ForumParser.isCloudflareChallenge("<title>Forum</title><p>请稍候…</p>"))
    }

    @Test
    fun `isLoginPage and isLoggedIn detect account state`() {
        val loginHtml = """<form><input name="userid"><input type="password"></form>"""
        assertTrue(ForumParser.isLoginPage(loginHtml))
        assertFalse(ForumParser.isLoggedIn(loginHtml))

        val loggedInHtml = """<div id="userinfo"><a href="logout.php">Logout</a></div>"""
        assertFalse(ForumParser.isLoginPage(loggedInHtml))
        assertTrue(ForumParser.isLoggedIn(loggedInHtml))
    }

    @Test
    fun `parseBoards extracts boards and falls back to DefaultBoards on empty html`() {
        val html = """
            <table class="pubgroup">
              <tr id="header"><th>版块</th><th>主题</th><th>文章</th><th>最后</th></tr>
              <tr>
                <td class="left"><a href="publicgroup.php?id=11">一般话题</a><div class="desc">畅所欲言</div></td>
                <td>54,942</td><td>344,476</td><td>2026-03-01 12:00</td>
              </tr>
              <tr>
                <td class="left"><a href="publicgroup.php?id=12">许愿池</a><div class="desc">求片求助</div></td>
                <td>19,497</td><td>37,724</td><td>2026-03-02 09:30</td>
              </tr>
            </table>
        """.trimIndent()

        val boards = ForumParser.parseBoards(html)
        assertEquals(2, boards.size)
        assertEquals(11, boards[0].id)
        assertEquals("一般话题", boards[0].name)
        assertEquals("畅所欲言", boards[0].description)
        assertEquals("54,942", boards[0].topicsCount)
        assertEquals(12, boards[1].id)

        val fallback = ForumParser.parseBoards("<html><body></body></html>")
        assertEquals(DefaultBoards, fallback)
    }

    @Test
    fun `parseBoardTopics extracts sticky level, author, and counts`() {
        val html = """
            <div id="rightcolumn"><div class="boxtitle">一般话题</div></div>
            <table class="pubgroup">
              <tr id="header"><th>标题</th><th>作者</th><th>回复</th><th>发表</th><th>最后</th></tr>
              <tr>
                <td class="left"><span class="icn_pinup2"></span><a href="publictopic.php?id=13482">公告帖</a></td>
                <td>admin</td><td>12</td><td>2026-01-01</td><td>2026-01-02</td>
              </tr>
              <tr>
                <td class="left"><span class="icn_pinup1"></span><a href="publictopic.php?id=239014">普通置顶</a></td>
                <td>alice</td><td>3</td><td>2026-02-01</td><td>2026-02-02</td>
              </tr>
            </table>
        """.trimIndent()

        val page = ForumParser.parseBoardTopics(html, boardId = 11, fallbackPage = 1)
        assertEquals("一般话题", page.boardName)
        assertEquals(2, page.topics.size)
        assertEquals(2, page.topics[0].pinnedLevel)
        assertEquals(13482, page.topics[0].id)
        assertEquals(1, page.topics[1].pinnedLevel)
        assertEquals("alice", page.topics[1].author)
    }

    @Test
    fun `parseBoardTopics parses page_selector pagination accurately`() {
        val html = """
            <table class="pubgroup">
              <tr id="header"><th>标题</th></tr>
              <tr><td class="left"><a href="publictopic.php?id=101">主题A</a></td><td>u1</td><td>1</td><td>t1</td><td>t2</td></tr>
            </table>
            <div class="page_selector">
              <span class="page current">3</span>
              <a class="page" href="publicgroup.php?id=11&page=4">4</a>
              <a class="page next" href="publicgroup.php?id=11&page=4">下一页</a>
              <a class="page last" href="publicgroup.php?id=11&page=18">末页</a>
            </div>
        """.trimIndent()

        val page = ForumParser.parseBoardTopics(html, boardId = 11, fallbackPage = 1)
        assertEquals(3, page.currentPage)
        assertEquals(18, page.totalPages)
        assertTrue(page.hasNextPage)
    }

    @Test
    fun `parseTopicDetail extracts js vars, bbcode quotes, images, and bare gif urls`() {
        val html = """
            <script>
              var ${'$'}groupid = "11";
              var ${'$'}topicid = "239014";
              var ${'$'}postid = "";
            </script>
            <div class="boxtitle"><a class="topictitle">测试主题</a></div>
            <div id="publicposts">
              <table class="post" id="post_9988">
                <tr>
                  <td class="info">
                    <div class="userid"><a href="user.php?u=bob">bob</a></div>
                    <div class="nickname"><img class="imageflag" src="/img/cn.png" /></div>
                    <div class="postid">#1</div>
                  </td>
                  <td class="t">
                    <textarea>[quote=alice]原楼内容[/quote]你好
[img]https://example.com/a.jpg[/img]
直接贴动图 https://cdn.example.com/funny.gif
网页链接 https://xgif.cc/gif/123</textarea>
                  </td>
                </tr>
              </table>
            </div>
        """.trimIndent()

        val detail = ForumParser.parseTopicDetail(
            html = html,
            topicId = 239014,
            fallbackBoardId = 11,
            fallbackPage = 1,
            baseOrigin = "https://www.f101w.com"
        )

        assertEquals(11, detail.boardId)
        assertEquals("", detail.jsPostId)
        assertEquals("测试主题", detail.title)
        assertEquals(1, detail.posts.size)
        assertEquals("CN", detail.posts[0].flagCode)
        assertEquals(
            """
                [quote=alice]原楼内容[/quote]你好
                [img]https://example.com/a.jpg[/img]
                直接贴动图 https://cdn.example.com/funny.gif
                网页链接 https://xgif.cc/gif/123
            """.trimIndent(),
            detail.posts[0].originalBbcode
        )

        val blocks = detail.posts[0].blocks
        assertTrue(blocks.any { it is PostBlock.Quote && it.header == "alice" && it.content == "原楼内容" })
        assertTrue(blocks.any { it is PostBlock.Image && it.url == "https://example.com/a.jpg" })
        assertTrue(blocks.any { it is PostBlock.Image && it.url == "https://cdn.example.com/funny.gif" })
        assertTrue(blocks.any { it is PostBlock.Link && it.url == "https://xgif.cc/gif/123" })
    }

    @Test
    fun `parseTopicDetail handles bbcode hide, url labels, inline tags, floor offset, replyTitle, and signature`() {
        val html = """
            <form name="newpost"><input type="hidden" name="title" value="回覆: 长贴标题" /></form>
            <div class="boxtitle"><a class="topictitle">长贴标题</a></div>
            <div id="publicposts">
              <table class="post" id="post_555">
                <tr>
                  <td class="info"><div class="userid"><a href="user.php?u=carol">carol</a></div></td>
                  <td class="t">
                    <textarea>[b]加粗[/b][color=red][size=4]文字[/size][/color] [url=https://a.com]点击这里[/url]
[hide]秘密剧透[/hide]</textarea>
                    <div class="signature">我的个性签名</div>
                  </td>
                </tr>
                <tr><td class="date">2026-03-05 10:00</td></tr>
              </table>
            </div>
        """.trimIndent()

        val detail = ForumParser.parseTopicDetail(
            html = html,
            topicId = 777,
            fallbackBoardId = 11,
            fallbackPage = 3,
            baseOrigin = "https://www.f101w.com"
        )

        assertEquals("回覆: 长贴标题", detail.replyTitle)
        assertEquals(1, detail.posts.size)
        val post = detail.posts[0]
        assertEquals(21, post.floor)
        assertEquals("我的个性签名", post.signature)
        assertEquals("2026-03-05 10:00", post.timestamp)
        assertTrue(post.blocks.any { it is PostBlock.Text && it.content.contains("加粗文字 点击这里") })
        assertTrue(post.blocks.any { it is PostBlock.Link && it.url == "https://a.com" })
        assertTrue(post.blocks.any { it is PostBlock.Hidden && it.content == "秘密剧透" })
    }

    @Test
    fun `parseTopicDetail DOM fallback extracts quote, hiddentext, noimage alt, and filters flags`() {
        val html = """
            <div class="boxtitle"><a class="topictitle">DOM渲染贴</a></div>
            <div id="publicposts">
              <table class="post" id="post_888">
                <tr>
                  <td class="info"><div class="userid"><a href="user.php?u=dave">dave</a></div></td>
                  <td class="t">
                    <div class="posttext">
                      <div class="quote"><div class="quotetitle">eve 说:</div>引用正文</div>
                      <span class="hiddentext">防剧透文本</span>
                      <img src="/img/flags/jp.png" />
                      <img src="/img/noimage.gif" alt="https://img.example.com/1.jpg" />
                      <img src="//cdn.example.com/2.png" />
                      <img src="/uploads/3.webp" />
                      <img src="./local.gif" />
                    </div>
                  </td>
                </tr>
              </table>
            </div>
        """.trimIndent()

        val detail = ForumParser.parseTopicDetail(
            html = html,
            topicId = 888,
            fallbackBoardId = 11,
            fallbackPage = 1,
            baseOrigin = "https://www.f101w.com"
        )

        val blocks = detail.posts[0].blocks
        assertTrue(blocks.any { it is PostBlock.Quote && it.header == "eve 说:" && it.content == "引用正文" })
        assertTrue(blocks.any { it is PostBlock.Hidden && it.content == "防剧透文本" })
        val imgs = blocks.filterIsInstance<PostBlock.Image>().map { it.url }
        assertEquals(
            listOf(
                "https://img.example.com/1.jpg",
                "https://cdn.example.com/2.png",
                "https://www.f101w.com/uploads/3.webp",
                "https://www.f101w.com/cn/local.gif"
            ),
            imgs
        )
    }

    @Test
    fun `parsePmList, parsePmDetail, and parsePmDeleteForm parse inbox and delete form`() {
        val listHtml = """
            <div id="rightcolumn">
              <form method="post" action="pm_inbox.php?123">
                <input type="hidden" name="token" value="abc" />
                <table class="pmlist">
                  <tr id="header"><th>选</th><th>发件人</th><th>标题</th><th>日期</th></tr>
                  <tr>
                    <td><input type="checkbox" name="selectedPMs[]" value="pm_42" /></td>
                    <td>alice</td>
                    <td><a class="new" href="pm_read.php?id=42">未读消息</a></td>
                    <td>2026-03-01</td>
                  </tr>
                  <tr>
                    <td></td>
                    <td>bob</td>
                    <td><a href="pm_read.php?id=43">已读消息</a></td>
                    <td>2026-03-02</td>
                  </tr>
                </table>
              </form>
            </div>
        """.trimIndent()

        val pms = PmParser.parseList(listHtml)
        assertEquals(2, pms.size)
        assertEquals("pm_42", pms[0].id)
        assertTrue(pms[0].unread)
        assertEquals("bob_2026-03-02", pms[1].id)
        assertFalse(pms[1].unread)

        val (action, fields) = PmParser.parseDeleteForm(listHtml, "pm_42")
        assertEquals("pm_inbox.php?123", action)
        assertEquals("abc", fields["token"])
        assertEquals("pm_42", fields["selectedPMs[]"])
        val listWithoutAction = listHtml.replace("action=\"pm_inbox.php?123\"", "")
        assertEquals("", PmParser.parseDeleteForm(listWithoutAction, "pm_42").first)

        val detailHtml = """
            <div id="rightcolumn">
              <div class="boxtitle">私人讯息 :: 未读消息</div>
              <div class="posttext">第一行<br>第二行</div>
            </div>
        """.trimIndent()
        val detail = PmParser.parseDetail(detailHtml, pms[0], isOutbox = false)
        assertEquals("未读消息", detail.subject)
        assertTrue(detail.body.contains("第一行"))
        assertTrue(detail.body.contains("第二行"))

        val emptyFallback = PmParser.parseDetail(
            "<html><body></body></html>",
            PrivateMessage("1", "u", "空标题", "t", false, ""),
            isOutbox = true
        )
        assertEquals("（无正文内容）", emptyFallback.body)
    }

    @Test
    fun `parseAccountProfile extracts logged in user and handles logged out`() {
        val loggedOutHtml = """<form><input name="userid"><input type="password"></form>"""
        assertFalse(ForumParser.parseAccountProfile(loggedOutHtml).loggedIn)

        val profileHtml = """
            <div id="userinfo">
              <a href="logout.php">登出</a>
              <div class="titlebox">
                <table><tr><td>基本资料</td><td>tester01</td><td>中国</td><td>VIP</td></tr></table>
              </div>
            </div>
        """.trimIndent()
        val profile = ForumParser.parseAccountProfile(profileHtml)
        assertTrue(profile.loggedIn)
        assertEquals("tester01", profile.username)
        assertEquals("中国 · VIP", profile.region)
    }

    @Test
    fun `parseFavUsers skips headers and cb0`() {
        val html = """
            <div id="rightcolumn">
              <form method="post" action="mv_favusers.php">
                <input type="hidden" name="mode" value="del" />
                <table class="videotextlist">
                  <tr id="header"><th><input type="checkbox" id="cb0" /></th><th>用户</th></tr>
                  <tr class="header"><td></td><td>用户</td></tr>
                  <tr>
                    <td><input type="checkbox" name="u[]" value="10" /></td>
                    <td><a href="user.php?u=alice">alice</a></td>
                    <td>2026-01-01</td>
                  </tr>
                </table>
              </form>
            </div>
        """.trimIndent()

        val page = ForumParser.parseFavUsers(html)
        assertEquals(1, page.users.size)
        assertEquals("alice", page.users[0].username)
        assertEquals("2026-01-01", page.users[0].subtitle)
    }

    @Test
    fun `parseSignaturePage handles two-form editsign layout`() {
        val html = """
            <div id="rightcolumn">
              <form name="listing">
                <textarea id="edit_text" name="m_text">我的签名档</textarea>
              </form>
              <form name="sig" action="myac_editsign.php?999">
                <input type="hidden" name="signature" value="旧签名" />
                <input type="hidden" name="csrf" value="tok" />
              </form>
            </div>
        """.trimIndent()

        val sig = ForumParser.parseSignaturePage(html)
        assertEquals("我的签名档", sig.currentSignature)
        assertEquals("myac_editsign.php?999", sig.formAction)
        assertEquals("signature", sig.fieldName)
        assertEquals(240, sig.maxLength)
        assertFalse(sig.hiddenFields.containsKey("signature"))
        assertEquals("tok", sig.hiddenFields["csrf"])
    }

    @Test
    fun `parseCommentedList supports table mode and thumbnail mode`() {
        val tableHtml = """
            <div id="rightcolumn">
              <table class="videotextlist">
                <tr class="header"><th>标题</th><th>时间</th></tr>
                <tr>
                  <td><input type="checkbox" value="c1" /><a href="publictopic.php?id=501">讨论帖A</a></td>
                  <td>2026-03-01</td>
                </tr>
              </table>
            </div>
        """.trimIndent()
        val tableRes = ForumParser.parseCommentedList(tableHtml, fallbackPage = 1)
        assertEquals(1, tableRes.items.size)
        assertEquals("c1", tableRes.items[0].id)
        assertEquals("讨论帖A", tableRes.items[0].title)
        assertEquals("2026-03-01", tableRes.items[0].timestamp)

        val thumbHtml = """
            <div id="rightcolumn">
              <div class="videos">
                <div class="video" id="vid_9">
                  <a href="/cn/?v=jav9"><div class="id">ABC-123</div><div class="title">示例影片</div></a>
                </div>
              </div>
            </div>
        """.trimIndent()
        val thumbRes = ForumParser.parseCommentedList(thumbHtml, fallbackPage = 1)
        assertEquals(1, thumbRes.items.size)
        assertEquals("vid_9", thumbRes.items[0].id)
        assertEquals("ABC-123 · 示例影片", thumbRes.items[0].title)
    }

    @Test
    fun `parseForumLink recognizes cross-mirror topics, boards, fragments, and relative links`() {
        assertEquals(
            ForumLinkTarget.Topic(topicId = 256717, page = 1),
            ForumParser.parseForumLink("https://www.javlibrary.com/cn/publictopic.php?id=256717")
        )
        assertEquals(
            ForumLinkTarget.Topic(topicId = 256717, page = 3),
            ForumParser.parseForumLink("https://www.e100k.com/tw/publictopic.php?page=3&amp;id=256717#post_34612096")
        )
        assertEquals(
            ForumLinkTarget.Topic(topicId = 8899, page = 2),
            ForumParser.parseForumLink("publictopic.php?id=8899&page=2")
        )
        assertEquals(
            ForumLinkTarget.Board(boardId = 12, page = 4),
            ForumParser.parseForumLink("https://www.f101w.com/cn/publicgroup.php?id=12&page=4")
        )
        assertNull(ForumParser.parseForumLink("https://weibo.com/3360833920/5372660003375564"))
        assertNull(ForumParser.parseForumLink("https://www.f101w.com/cn/?v=javli777"))
    }

    @Test
    fun `parseTopicDetail resolves relative bbcode and DOM anchor links to clickable PostBlock Link`() {
        val bbHtml = """
            <div class="boxtitle"><a class="topictitle">站内互跳测试</a></div>
            <div id="publicposts">
              <table class="post" id="post_1001">
                <tr>
                  <td class="info"><div class="userid"><a href="user.php?u=alice">alice</a></div></td>
                  <td class="t">
                    <textarea>看这个帖 [url=publictopic.php?id=256717&page=2]原帖链接[/url]</textarea>
                  </td>
                </tr>
              </table>
              <table class="post" id="post_1002">
                <tr>
                  <td class="info"><div class="userid"><a href="user.php?u=bob">bob</a></div></td>
                  <td class="t">
                    <div class="posttext">参考 <a href="publictopic.php?id=99999">另一帖</a></div>
                  </td>
                </tr>
              </table>
            </div>
        """.trimIndent()

        val detail = ForumParser.parseTopicDetail(
            html = bbHtml,
            topicId = 1,
            fallbackBoardId = 11,
            fallbackPage = 1,
            baseOrigin = "https://www.f101w.com"
        )
        assertEquals(2, detail.posts.size)
        assertTrue(
            detail.posts[0].blocks.any {
                it is PostBlock.Link && it.url == "https://www.f101w.com/cn/publictopic.php?id=256717&page=2"
            }
        )
        assertTrue(
            detail.posts[1].blocks.any {
                it is PostBlock.Link && it.url == "https://www.f101w.com/cn/publictopic.php?id=99999"
            }
        )
    }

    @Test
    fun `parseUserProfile extracts real user php fields and follow block button states`() {
        val html = """
            <div id="userinfo">
              <div class="titlebox">
                <div class="boxtitle">基本资料</div>
                <table>
                  <tr>
                    <td><table class="portrait"><tr><td><img src="../img/icn-portrait.jpg" title="ab2642378655"></td></tr></table></td>
                    <td><strong>ab2642378655</strong>未知中国江苏省南京市 (Nanjing City)</td>
                  </tr>
                </table>
                <div class="userbuttons">
                  <div>
                    <input type="button" value="私人讯息" class="smallbutton" onclick="location.href='pm_send.php?recipient=ab2642378655';">
                    <input type="button" value="从最爱移除" class="smallbutton favuserremove" data="user_ab2642378655">
                    <input type="button" value="加入用户黑名单" class="smallbutton btn_blackuseradd " data="user_ab2642378655">
                  </div>
                  <hr>
                  <input type="button" value="121篇文章" class="smallbutton" onclick="location.href='userposts.php?u=ab2642378655';">
                  <input type="button" value="想要19部影片" class="smallbutton" onclick="location.href='userwanted.php?list&amp;u=ab2642378655';">
                  <input type="button" value="看过1部影片" class="smallbutton" onclick="location.href='userwatched.php?list&amp;u=ab2642378655';">
                </div>
                <div class="signature">个性签名示例</div>
              </div>
              <div class="titlebox">
                <div class="boxtitle">自介</div>
                <div class="description">自我介绍示例</div>
              </div>
            </div>
        """.trimIndent()

        val profile = ForumParser.parseUserProfile(html, "ab2642378655")
        assertEquals("ab2642378655", profile.username)
        assertEquals("中国江苏省南京市 (Nanjing City)", profile.location)
        assertEquals("个性签名示例", profile.signature)
        assertEquals("自我介绍示例", profile.bio)
        assertEquals("121篇文章", profile.postsCountLabel)
        assertEquals(listOf("想要19部影片", "看过1部影片"), profile.statsBadges)
        assertTrue(profile.isFollowed)
        assertFalse(profile.isBlocked)
    }

    @Test
    fun `parseUserPosts extracts userposts php items from raw textarea hidden and rendered div text`() {
        val html = """
            <div id="rightcolumn">
              <div class="boxtitle">ab2642378655所发表的文章</div>
              <div id="video_comments">
                <table id="post_34593165" class="post">
                  <tr>
                    <td class="info">
                      <div class="commentid">#34593165</div>
                      <div class="userid"><a href="user.php?u=ab2642378655">ab2642378655</a></div>
                      <div class="nickname"><img src="../img/flags/cn.png" class="imageflag"></div>
                    </td>
                    <td><a href="/cn/publictopic.php?id=184571">原始主题</a></td>
                    <td></td>
                  </tr>
                  <tr>
                    <td class="info"></td>
                    <td class="t">
                      <div class="text"></div>
                      <textarea class="hidden">[b]真实BBCode正文[/b]
[img]https://a.com/1.jpg[/img]</textarea>
                    </td>
                    <td class="scores"></td>
                  </tr>
                  <tr>
                    <td class="date">2026-12-10 15:15:58</td>
                    <td class="toolbar"></td>
                  </tr>
                </table>
                <table id="post_33955929" class="post">
                  <tr>
                    <td class="info"><div class="commentid">#33955929</div></td>
                    <td><a href="/cn/publictopic.php?id=184572">原始主题</a></td>
                  </tr>
                  <tr>
                    <td class="t"><div class="text">已渲染的div正文</div></td>
                  </tr>
                  <tr><td class="date">2026-10-29 18:34:11</td></tr>
                </table>
                <table id="post_33955930" class="post">
                  <tr>
                    <td class="info"><div class="commentid">#33955930</div></td>
                    <td><a href="/cn/publictopic.php?id=184573">原始主题</a></td>
                  </tr>
                  <tr>
                    <td class="t">
                      <div class="text"></div>
                      <textarea class="hidden">[quote=alice]仅引用原文[/quote]</textarea>
                    </td>
                  </tr>
                  <tr><td class="date">2026-10-28 12:00:00</td></tr>
                </table>
              </div>
              <div class="page_selector">
                <span class="page current">1</span>
                <a class="page next" href="/cn/userposts.php?mode=&amp;u=ab2642378655&amp;page=2">下一页</a>
                <a class="page last" href="/cn/userposts.php?mode=&amp;u=ab2642378655&amp;page=7">7</a>
              </div>
            </div>
        """.trimIndent()

        val page = ForumParser.parseUserPosts(html, "ab2642378655", fallbackPage = 1)
        assertEquals(1, page.currentPage)
        assertEquals(7, page.totalPages)
        assertTrue(page.hasNextPage)
        assertEquals(3, page.items.size)

        val item1 = page.items[0]
        assertEquals("34593165", item1.id)
        assertEquals("主题 #184571", item1.targetTitle)
        assertEquals(184571, item1.missingTitleTopicId)
        assertEquals("/cn/publictopic.php?id=184571", item1.targetUrl)
        assertEquals("真实BBCode正文\n[图片]", item1.excerpt)
        assertEquals("2026-12-10 15:15:58", item1.timestamp)
        assertEquals("CN", item1.flagCode)

        assertEquals("主题 #184572", page.items[1].targetTitle)
        assertEquals("已渲染的div正文", page.items[1].excerpt)

        assertEquals("主题 #184573", page.items[2].targetTitle)
        assertEquals("仅引用原文", page.items[2].excerpt)
    }

    @Test
    fun `parseUserProfile respects hidden class and inline display none on dual toggle buttons`() {
        val unfollowedUnblockedHtml = """
            <div id="userinfo">
              <div class="titlebox">
                <table><tr><td><strong>alice</strong></td></tr></table>
                <div class="userbuttons">
                  <div>
                    <input type="button" value="加入我的最爱" class="smallbutton favuseradd" data="user_alice">
                    <input type="button" value="从最爱移除" class="smallbutton favuserremove hidden" data="user_alice">
                    <input type="button" value="加入用户黑名单" class="smallbutton btn_blackuseradd" data="user_alice">
                    <input type="button" value="从用户黑名单移除" class="smallbutton btn_blackuserremove" style="display: none;" data="user_alice">
                  </div>
                </div>
              </div>
            </div>
        """.trimIndent()
        val p1 = ForumParser.parseUserProfile(unfollowedUnblockedHtml, "alice")
        assertFalse(p1.isFollowed)
        assertFalse(p1.isBlocked)

        val followedBlockedHtml = """
            <div id="userinfo">
              <div class="titlebox">
                <table><tr><td><strong>bob</strong></td></tr></table>
                <div class="userbuttons">
                  <div>
                    <input type="button" value="加入我的最爱" class="smallbutton favuseradd hidden" data="user_bob">
                    <input type="button" value="从最爱移除" class="smallbutton favuserremove" data="user_bob">
                    <input type="button" value="加入用户黑名单" class="smallbutton btn_blackuseradd" style="display:none" data="user_bob">
                    <input type="button" value="从用户黑名单移除" class="smallbutton btn_blackuserremove" data="user_bob">
                  </div>
                </div>
              </div>
            </div>
        """.trimIndent()
        val p2 = ForumParser.parseUserProfile(followedBlockedHtml, "bob")
        assertTrue(p2.isFollowed)
        assertTrue(p2.isBlocked)

        val ambiguousRawHtml = """
            <div id="userinfo">
              <div class="titlebox">
                <table><tr><td><strong>carol</strong></td></tr></table>
                <div class="userbuttons">
                  <div>
                    <input type="button" value="加入用户黑名单" class="smallbutton btn_blackuseradd" data="user_carol">
                    <input type="button" value="从用户黑名单移除" class="smallbutton btn_blackuserremove" data="user_carol">
                  </div>
                </div>
              </div>
            </div>
        """.trimIndent()
        val p3 = ForumParser.parseUserProfile(ambiguousRawHtml, "carol")
        assertFalse(p3.isBlocked)
    }

    @Test
    fun `parseTopicDetail preserves originalBbcode integrity alongside rendered posttext and guards table id`() {
        val rawBbcode = "  第一行 [b]粗体[/b]\n[quote=alice]引用\n换行[/quote]\n  [img]https://example.com/pic.jpg[/img]  "
        val html = """
            <div class="boxtitle"><a class="topictitle">BBCode 原文完整性</a></div>
            <div id="publicposts">
              <table class="post" id="post_12345">
                <tr>
                  <td class="info"><div class="userid"><a href="user.php?u=alice">alice</a></div></td>
                  <td class="t">
                    <div class="posttext">第一行 <b>粗体</b></div>
                    <textarea class="hidden">$rawBbcode</textarea>
                  </td>
                </tr>
              </table>
              <table class="post" id="comment_99">
                <tr>
                  <td class="info"><div class="userid"><a href="user.php?u=bob">bob</a></div></td>
                  <td class="t">
                    <textarea>[b]非post_前缀表格[/b]</textarea>
                  </td>
                </tr>
              </table>
              <table class="post" id="post_12346">
                <tr>
                  <td class="info"><div class="userid"><a href="user.php?u=carol">carol</a></div></td>
                  <td class="t">
                    <div class="posttext">仅DOM无textarea</div>
                  </td>
                </tr>
              </table>
            </div>
        """.trimIndent()

        val detail = ForumParser.parseTopicDetail(
            html = html,
            topicId = 500,
            fallbackBoardId = 11,
            fallbackPage = 1,
            baseOrigin = "https://www.f101w.com"
        )

        assertEquals(3, detail.posts.size)
        assertEquals(rawBbcode, detail.posts[0].originalBbcode)
        assertEquals(listOf(PostBlock.Text("第一行 粗体")), detail.posts[0].blocks)
        assertNull(detail.posts[1].originalBbcode)
        assertNull(detail.posts[2].originalBbcode)
    }

    @Test
    fun `parseTopicDetail preserves exact inline media and block order for bbcode and DOM`() {
        val html = """
            <div class="boxtitle"><a class="topictitle">混排顺序测试</a></div>
            <div id="publicposts">
              <table class="post" id="post_2001">
                <tr>
                  <td class="info"><div class="userid"><a href="user.php?u=alice">alice</a></div></td>
                  <td class="t">
                    <textarea>前导文字 [img]https://img.example.com/1.jpg[/img] 中间文字 https://cdn.example.com/2.gif 参考 https://example.com/page [quote=bob]引用内容[/quote] 尾随文字 [hide]隐藏[/hide] https://cdn.example.com/3.webp</textarea>
                  </td>
                </tr>
              </table>
              <table class="post" id="post_2002">
                <tr>
                  <td class="info"><div class="userid"><a href="user.php?u=bob">bob</a></div></td>
                  <td class="t">
                    <div class="posttext">DOM前导<img src="/img/flags/jp.png" /><img src="https://img.example.com/a.png" />链接前<a href="https://img.example.com/b.jpg">看图</a>然后<a href="https://example.com/info">详情页</a>最后 https://cdn.example.com/c.gif</div>
                  </td>
                </tr>
              </table>
            </div>
        """.trimIndent()

        val detail = ForumParser.parseTopicDetail(
            html = html,
            topicId = 501,
            fallbackBoardId = 11,
            fallbackPage = 1,
            baseOrigin = "https://www.f101w.com"
        )

        assertEquals(2, detail.posts.size)
        assertEquals(
            listOf(
                PostBlock.Text("前导文字"),
                PostBlock.Image("https://img.example.com/1.jpg"),
                PostBlock.Text("中间文字"),
                PostBlock.Image("https://cdn.example.com/2.gif"),
                PostBlock.Text("参考"),
                PostBlock.Link("https://example.com/page"),
                PostBlock.Quote("bob", "引用内容"),
                PostBlock.Text("尾随文字"),
                PostBlock.Hidden("隐藏"),
                PostBlock.Image("https://cdn.example.com/3.webp")
            ),
            detail.posts[0].blocks
        )
        assertEquals(
            listOf(
                PostBlock.Text("DOM前导"),
                PostBlock.Image("https://img.example.com/a.png"),
                PostBlock.Text("链接前看图"),
                PostBlock.Image("https://img.example.com/b.jpg"),
                PostBlock.Text("然后详情页"),
                PostBlock.Link("https://example.com/info"),
                PostBlock.Text("最后"),
                PostBlock.Image("https://cdn.example.com/c.gif")
            ),
            detail.posts[1].blocks
        )
    }

    @Test
    fun `parsePmList, parsePmDetail, and parsePmDeleteForm handle outbox, fallback containers, and custom checkboxes`() {
        val outboxHtml = """
            <div id="rightcolumn">
              <form method="post" action="pm_outbox.php?456">
                <input type="hidden" name="csrf" value="xyz" />
                <table class="pmlist">
                  <tr id="header"><th>选</th><th>收件人</th><th>标题</th><th>日期</th></tr>
                  <tr><td colspan="2">忽略短行</td></tr>
                  <tr>
                    <td><input type="checkbox" name="delete_ids[]" value="out_77" /></td>
                    <td>carol</td>
                    <td><a href="pm_read.php?id=77">   </a></td>
                    <td>2026-03-10</td>
                  </tr>
                  <tr>
                    <td><input type="checkbox" name="delete_ids[]" value="out_88" /></td>
                    <td>dave</td>
                    <td><a href="pm_read.php?id=88">发件主题</a></td>
                    <td>2026-03-11</td>
                  </tr>
                </table>
              </form>
            </div>
        """.trimIndent()

        val outbox = PmParser.parseList(outboxHtml)
        assertEquals(1, outbox.size)
        assertEquals("out_88", outbox[0].id)
        assertEquals("dave", outbox[0].senderOrRecipient)
        assertEquals("发件主题", outbox[0].subject)
        assertFalse(outbox[0].unread)

        val (deleteAction, deleteFields) = PmParser.parseDeleteForm(outboxHtml, "out_88")
        assertEquals("pm_outbox.php?456", deleteAction)
        assertEquals("xyz", deleteFields["csrf"])
        assertEquals("out_88", deleteFields["delete_ids[]"])

        val pmTextContainerHtml = """
            <div id="rightcolumn">
              <div class="boxtitle">私人訊息 :: 繁体标题</div>
              <div id="pm_text">第一句<br>第二句</div>
            </div>
        """.trimIndent()
        val detailFromPmText = PmParser.parseDetail(pmTextContainerHtml, outbox[0], isOutbox = true)
        assertTrue(detailFromPmText.isOutbox)
        assertEquals("繁体标题", detailFromPmText.subject)
        assertTrue(detailFromPmText.body.contains("第一句"))
        assertTrue(detailFromPmText.body.contains("\n"))
        assertTrue(detailFromPmText.body.contains("第二句"))

        val tableFallbackHtml = """
            <div id="rightcolumn">
              <table>
                <tr><td>收件人: dave</td></tr>
                <tr><td>標題: 发件主题</td></tr>
                <tr><td>表格正文内容</td></tr>
              </table>
            </div>
        """.trimIndent()
        val detailFromTable = PmParser.parseDetail(tableFallbackHtml, outbox[0], isOutbox = true)
        assertEquals("发件主题", detailFromTable.subject)
        assertEquals("表格正文内容", detailFromTable.body)
    }

    @Test
    fun missingSignatureFormIsNotAnEmptySignature() {
        assertTrue(runCatching { ForumParser.parseSignaturePage("<body>fixture</body>") }.isFailure)
        val page = ForumParser.parseSignaturePage("""<form name="sig"><input name="signature" value=""></form>""")
        assertEquals("", page.currentSignature)
    }

}
