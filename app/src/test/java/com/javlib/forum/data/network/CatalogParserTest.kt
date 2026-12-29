package com.javlib.forum.data.network

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogParserTest {
    private val baseOrigin = "https://www.f101w.com"

    @Test
    fun `parseVideoLink recognizes video detail links and ignores forum links`() {
        assertEquals("javli777aa", CatalogParser.parseVideoLink("https://www.f101w.com/cn/?v=javli777aa", "www.f101w.com"))
        assertEquals("javli777aa", CatalogParser.parseVideoLink("./?v=javli777aa", "www.f101w.com"))
        assertEquals("javli777aa", CatalogParser.parseVideoLink("/cn/?v=javli777aa#comments", "www.f101w.com"))
        assertEquals("javli777aa", CatalogParser.parseVideoLink("?foo=1&v=javli777aa", "www.f101w.com"))
        assertNull(CatalogParser.parseVideoLink("https://www.f101w.com/cn/publictopic.php?id=12&v=abc123", "www.f101w.com"))
        assertNull(CatalogParser.parseVideoLink("https://www.f101w.com/cn/vl_genre.php?g=ab", "www.f101w.com"))
        assertNull(CatalogParser.parseVideoLink("https://example.com/other", "www.f101w.com"))
    }

    @Test
    fun `external video-like links remain web links while the current and known mirrors are supported`() {
        assertNull(CatalogParser.parseVideoLink("https://example.com/index.php?v=abc123", "www.f101w.com"))
        assertNull(CatalogParser.parseVideoLink("//example.com/cn/?v=abc123", "www.f101w.com"))
        assertNull(CatalogParser.parseVideoLink("https://www.f101w.com.example.com/cn/?v=abc123", "www.f101w.com"))
        assertEquals("abc123", CatalogParser.parseVideoLink("//www.javlibrary.com/cn/?v=abc123", "www.f101w.com"))
        assertEquals("abc123", CatalogParser.parseVideoLink("https://my-mirror.example/cn/?v=abc123", "my-mirror.example"))
    }

    @Test
    fun `catalog listing distinguishes a recognized empty page from unexpected html`() {
        val empty = parseCatalogVideoList(Jsoup.parse("<div class=videos></div>"), 1, baseOrigin)
        assertTrue(empty.items.isEmpty())
        val badPage = runCatching { parseCatalogVideoList(Jsoup.parse("<p>Temporary error</p>"), 1, baseOrigin) }
        assertTrue(badPage.exceptionOrNull() is java.io.IOException)
    }

    @Test
    fun `logout confirmation rejects logged-in account and unrecognized responses`() {
        val accountUrl = "$baseOrigin/cn/myaccount.php"
        requireLogoutConfirmation(Jsoup.parse("<input name=userid><input type=password>"), accountUrl)
        for (html in listOf("<div id=userinfo>Alice</div>", "<p>Temporary error</p>")) {
            assertTrue(runCatching { requireLogoutConfirmation(Jsoup.parse(html), accountUrl) }
                .exceptionOrNull() is java.io.IOException)
        }
    }

    @Test
    fun `normalizeAssetUrl handles protocol-relative and relative paths`() {
        assertEquals("https://pics.dmm.co.jp/a.jpg", CatalogParser.normalizeAssetUrl("//pics.dmm.co.jp/a.jpg", baseOrigin))
        assertEquals("https://www.f101w.com/img/a.jpg", CatalogParser.normalizeAssetUrl("/img/a.jpg", baseOrigin))
        assertEquals("https://www.f101w.com/a.jpg", CatalogParser.normalizeAssetUrl("./a.jpg", baseOrigin))
        assertEquals("https://cdn.example.com/x.png", CatalogParser.normalizeAssetUrl("https://cdn.example.com/x.png", baseOrigin))
        assertEquals("", CatalogParser.normalizeAssetUrl("  ", baseOrigin))
    }

    @Test
    fun `parseVideoList extracts videos, normalizes covers, deduplicates and parses pagination`() {
        val html = """
            <html><body>
              <div class="videos">
                <div class="video" id="vid_javli101">
                  <a href="./?v=javli101" title="SSIS-001 First Video">
                    <div class="id">SSIS-001</div>
                    <img src="//pics.dmm.co.jp/ssis001.jpg" />
                    <div class="title">First Video</div>
                  </a>
                </div>
                <div class="video" id="vid_javli101">
                  <a href="./?v=javli101"><div class="id">SSIS-001</div><div class="title">Dup</div></a>
                </div>
                <div class="video" id="vid_javli102">
                  <a href="./?v=javli102">
                    <div class="id">ABP-999</div>
                    <img data-src="/covers/abp999.jpg" />
                    <div class="title">Second Video</div>
                  </a>
                </div>
              </div>
              <div class="page_selector">
                <span class="page current">2</span>
                <a class="page" href="?mode=1&amp;page=3">3</a>
                <a class="page next" href="?mode=1&amp;page=3">&gt;</a>
                <a class="page last" href="?mode=1&amp;page=25">&gt;|</a>
              </div>
            </body></html>
        """.trimIndent()

        val page = CatalogParser.parseVideoList(Jsoup.parse(html), fallbackPage = 1, baseOrigin = baseOrigin)
        assertEquals(2, page.items.size)
        assertEquals("javli101", page.items[0].videoId)
        assertEquals("SSIS-001", page.items[0].code)
        assertEquals("First Video", page.items[0].title)
        assertEquals("https://pics.dmm.co.jp/ssis001.jpg", page.items[0].coverUrl)
        assertEquals("https://www.f101w.com/covers/abp999.jpg", page.items[1].coverUrl)
        assertEquals(2, page.currentPage)
        assertEquals(25, page.totalPages)
        assertTrue(page.hasNextPage)
    }

    @Test
    fun `parseVideoDetail extracts full metadata, cast, genres and comments`() {
        val html = """
            <html><body>
              <div id="video_title"><h3 class="post-title text"><a href="./?v=javli777">SSIS-777 Sample Title</a></h3></div>
              <img id="video_jacket_img" src="//pics.dmm.co.jp/ssis777.jpg" />
              <div id="video_id"><table><tr><td class="header">识别码:</td><td class="text">SSIS-777</td></tr></table></div>
              <div id="video_date"><table><tr><td class="header">发行日期:</td><td class="text">2024-05-01</td></tr></table></div>
              <div id="video_length"><table><tr><td class="header">长度:</td><td class="text"><span class="text">120</span> 分钟</td></tr></table></div>
              <div id="video_director"><span class="director"><a href="vl_director.php?d=d1">Director One</a></span></div>
              <div id="video_maker"><span class="maker"><a href="vl_maker.php?m=m1">S1 NO.1 STYLE</a></span></div>
              <div id="video_label"><span class="label"><a href="vl_label.php?l=l1">S1</a></span></div>
              <div id="video_review"><span class="score">(8.75)</span></div>
              <div id="video_genres">
                <span class="genre"><a href="vl_genre.php?g=g1">单体作品</a></span>
                <span class="genre"><a href="vl_genre.php?g=g2">高清</a></span>
              </div>
              <div id="video_cast">
                <span class="star"><a href="vl_star.php?s=s1">Actress A</a></span>
                <span class="star"><a href="vl_star.php?s=s2">Actress B</a></span>
              </div>
              <div id="video_comments">
                <table class="comment">
                  <tr>
                    <td class="userid"><span class="userid"><a href="user.php?u=alice">alice</a></span></td>
                    <td class="date">2024-05-02</td>
                  </tr>
                  <tr>
                    <td class="t"><textarea class="hidden">Great release!</textarea></td>
                  </tr>
                </table>
              </div>
            </body></html>
        """.trimIndent()

        val doc = Jsoup.parse(html)
        assertTrue(CatalogParser.isVideoDetailPage(doc))

        val detail = CatalogParser.parseVideoDetail(
            doc = doc,
            fallbackVideoId = "fallback",
            baseOrigin = baseOrigin,
            finalUrl = "https://www.f101w.com/cn/?v=javli777"
        )
        assertEquals("javli777", detail.videoId)
        assertEquals("SSIS-777", detail.code)
        assertEquals("Sample Title", detail.title)
        assertEquals("https://pics.dmm.co.jp/ssis777.jpg", detail.coverUrl)
        assertEquals("2024-05-01", detail.releaseDate)
        assertEquals("120", detail.lengthMinutes)
        assertEquals("d1", detail.director?.id)
        assertEquals("S1 NO.1 STYLE", detail.maker?.name)
        assertEquals("l1", detail.label?.id)
        assertEquals("8.75", detail.score)
        assertEquals(2, detail.genres.size)
        assertEquals(2, detail.cast.size)
        assertEquals(1, detail.comments.size)
        assertEquals("alice", detail.comments[0].author)
        assertEquals("Great release!", detail.comments[0].content)
    }

    @Test
    fun `parseVideoDetail parses table review with rating class and pagination flags`() {
        val html = """
            <html><body>
              <div id="video_title"><h3 class="post-title text"><a href="./?v=javme3yc3i">MIKR-140 Sample</a></h3></div>
              <div id="video_reviews">
                <table id="review_34621965" class="review"><tbody>
                  <tr>
                    <td class="info">
                      <div class="rating10" title="10">&nbsp;</div>
                      <div class="userid"><a href="user.php?u=reviewer1">reviewer1</a></div>
                    </td>
                    <td class="t"><div class="text">Amazing cinematography</div></td>
                  </tr>
                  <tr><td class="date">2026-12-15 11:40:30</td></tr>
                </tbody></table>
                <div id="video_reviews_all"><a href="videoreviews.php?v=javme3yc3i">阅读所有评论</a></div>
              </div>
              <div id="video_comments">
                <div id="video_comments_all"><a href="videocomments.php?v=javme3yc3i">阅读所有文章</a></div>
              </div>
            </body></html>
        """.trimIndent()

        val detail = CatalogParser.parseVideoDetail(
            doc = Jsoup.parse(html),
            fallbackVideoId = "javme3yc3i",
            baseOrigin = baseOrigin,
            finalUrl = "https://www.f101w.com/cn/?v=javme3yc3i"
        )
        assertEquals(1, detail.reviews.size)
        assertEquals("reviewer1", detail.reviews[0].author)
        assertEquals("10", detail.reviews[0].score)
        assertEquals("2026-12-15 11:40:30", detail.reviews[0].date)
        assertEquals("Amazing cinematography", detail.reviews[0].content)
        assertTrue(detail.hasMoreReviews)
        assertTrue(detail.hasMoreComments)
    }

    @Test
    fun `parseVideoCommentPage handles multi-page comments and single-page reviews`() {
        val commentsHtml = """
            <html><body>
              <div id="video_comments">
                <table id="comment_1" class="comment"><tbody>
                  <tr><td class="info"><div class="userid"><a href="user.php?u=u1">u1</a></div></td><td class="t"><div class="text">c1</div></td></tr>
                  <tr><td class="date">2026-12-01</td></tr>
                </tbody></table>
              </div>
              <div class="page_selector">
                <span class="page current">1</span>
                <a class="page" href="/cn/videocomments.php?v=jav1&amp;page=2">2</a>
                <a class="page next" href="/cn/videocomments.php?v=jav1&amp;page=2">下一页</a>
              </div>
            </body></html>
        """.trimIndent()
        val cPage = CatalogParser.parseVideoCommentPage(Jsoup.parse(commentsHtml), page = 1, isReviews = false)
        assertEquals(1, cPage.items.size)
        assertEquals("u1", cPage.items[0].author)
        assertEquals(2, cPage.totalPages)
        assertTrue(cPage.hasNextPage)

        val reviewsHtml = """
            <html><body>
              <div id="video_reviews">
                <table id="review_1" class="review"><tbody>
                  <tr><td class="info"><div class="rating9" title="9"></div><div class="userid"><a href="user.php?u=r1">r1</a></div></td><td class="t"><div class="text">great</div></td></tr>
                  <tr><td class="date">2026-12-02</td></tr>
                </tbody></table>
              </div>
              <div class="page_selector"></div>
            </body></html>
        """.trimIndent()
        val rPage = CatalogParser.parseVideoCommentPage(Jsoup.parse(reviewsHtml), page = 1, isReviews = true)
        assertEquals(1, rPage.items.size)
        assertEquals("9", rPage.items[0].score)
        assertFalse(rPage.hasNextPage)
    }

    @Test
    fun `parseGenres handles grouped and flat layouts`() {
        val groupedHtml = """
            <div id="genres">
              <div class="genreheading">主题</div>
              <div class="genreitem"><a href="vl_genre.php?g=g1">剧情</a></div>
              <div class="genreitem"><a href="vl_genre.php?g=g2">纯爱</a></div>
              <div class="genreheading">画质</div>
              <div class="genreitem"><a href="vl_genre.php?g=g3">4K</a></div>
            </div>
        """.trimIndent()
        val grouped = CatalogParser.parseGenres(Jsoup.parse(groupedHtml))
        assertEquals(2, grouped.size)
        assertEquals("主题", grouped[0].title)
        assertEquals(2, grouped[0].genres.size)
        assertEquals("画质", grouped[1].title)

        val flatHtml = """
            <div id="rightcolumn">
              <a href="vl_genre.php?g=ga">A</a>
              <a href="vl_genre.php?g=ga">A dup</a>
              <a href="vl_genre.php?g=gb">B</a>
            </div>
        """.trimIndent()
        val flat = CatalogParser.parseGenres(Jsoup.parse(flatHtml))
        assertEquals(1, flat.size)
        assertEquals("全部分类", flat[0].title)
        assertEquals(2, flat[0].genres.size)
    }

    @Test
    fun `parseStarRanking and parseStarDirectory extract items and ranks`() {
        val rankHtml = """
            <div class="starbox">
              <div class="searchitem">#1 <a href="vl_star.php?s=star1">Alice</a></div>
              <div class="searchitem">#2 <a href="vl_star.php?s=star2">Bob</a></div>
            </div>
            <div class="page_selector">
              <span class="page current">1</span>
              <a class="page next" href="?page=2">&gt;</a>
              <a class="page last" href="?page=5">&gt;|</a>
            </div>
        """.trimIndent()
        val rankPage = CatalogParser.parseStarRanking(Jsoup.parse(rankHtml), 1, baseOrigin)
        assertEquals(2, rankPage.items.size)
        assertEquals(1, rankPage.items[0].rank)
        assertEquals("star1", rankPage.items[0].starId)
        assertEquals("Alice", rankPage.items[0].name)
        assertEquals(5, rankPage.totalPages)
        assertTrue(rankPage.hasNextPage)

        val dirHtml = """
            <div class="starbox">
              <div class="searchitem"><a href="vl_star.php?s=sA1">Anna</a></div>
              <div class="searchitem"><a href="vl_star.php?s=sA2">Ami</a></div>
            </div>
        """.trimIndent()
        val dirPage = CatalogParser.parseStarDirectory(Jsoup.parse(dirHtml), 1, baseOrigin)
        assertEquals(2, dirPage.items.size)
        assertNull(dirPage.items[0].rank)
        assertFalse(dirPage.hasNextPage)
    }

    @Test
    fun `parseVideoDetail extracts td_info div_userid author and strips BBCode from comments`() {
        val html = """
            <html><body>
              <div id="video_id"><table><tr><td class="text">YAKO-104</td></tr></table></div>
              <div id="video_title"><h3 class="post-title"><a>YAKO-104 Sample</a></h3></div>
              <div id="video_comments">
                <table class="comment">
                  <tr>
                    <td class="info">
                      <div class="userid"><a href="user.php?u=uploader">uploader</a></div>
                      <div class="date">2026-12-27 00:21:16</div>
                    </td>
                    <td class="t">
                      <textarea class="hidden">[b][url=https://windfiles.com/abc][color=#00cc00]FHD[/color] YAKO-104[/url][/b]</textarea>
                    </td>
                  </tr>
                </table>
              </div>
            </body></html>
        """.trimIndent()
        val detail = CatalogParser.parseVideoDetail(Jsoup.parse(html), "javli999", baseOrigin)
        assertEquals(1, detail.comments.size)
        assertEquals("uploader", detail.comments[0].author)
        assertEquals("2026-12-27 00:21:16", detail.comments[0].date)
        assertFalse(detail.comments[0].content.contains("[b]"))
        assertFalse(detail.comments[0].content.contains("[color="))
        assertTrue(detail.comments[0].content.contains("FHD"))
        assertTrue(detail.comments[0].content.contains("https://windfiles.com/abc"))
    }

    @Test
    fun `parseVideoDetail extracts numeric length from fallback td_text without duplicate unit`() {
        val html = """
            <html><body>
              <div id="video_id"><table><tr><td class="text">ABC-123</td></tr></table></div>
              <div id="video_length"><table><tr><td class="text">135 分钟</td></tr></table></div>
            </body></html>
        """.trimIndent()
        val detail = CatalogParser.parseVideoDetail(Jsoup.parse(html), "javli123", baseOrigin)
        assertEquals("135", detail.lengthMinutes)
    }

    @Test
    fun `parseVideoDetail comment fallback removes hidden textarea so BBCode does not leak`() {
        val html = """
            <html><body>
              <div id="video_comments">
                <table class="comment">
                  <tr>
                    <td class="info"><div class="userid"><a>user1</a></div></td>
                    <td class="t">
                      Clean visible text
                      <textarea class="hidden"></textarea>
                    </td>
                  </tr>
                </table>
              </div>
            </body></html>
        """.trimIndent()
        val detail = CatalogParser.parseVideoDetail(Jsoup.parse(html), "javli123", baseOrigin)
        assertEquals(1, detail.comments.size)
        assertEquals("user1", detail.comments[0].author)
        assertEquals("Clean visible text", detail.comments[0].content)
    }

    @Test
    fun `parseStarRanking does not regress ranks on partial last page`() {
        val html = """
            <div class="starbox">
              <div class="searchitem"><a href="vl_star.php?s=s1">LastA</a></div>
              <div class="searchitem"><a href="vl_star.php?s=s2">LastB</a></div>
            </div>
            <div class="page_selector">
              <a class="page" href="?page=1">1</a>
              <span class="page current">2</span>
            </div>
        """.trimIndent()
        val page = CatalogParser.parseStarRanking(Jsoup.parse(html), 2, baseOrigin)
        assertEquals(2, page.items.size)
        assertNull(page.items[0].rank)
        assertNull(page.items[1].rank)
    }

    @Test
    fun `parseVideoDetail extracts previewthumbs, upgrades DMM urls, skips videoplayer and deduplicates`() {
        val html = """
            <html><body>
              <div id="video_id"><table><tr><td class="text">SSIS-001</td></tr></table></div>
              <div class="previewthumbs">
                <a class="btn_videoplayer" href="#player"><img src="//pics.dmm.co.jp/player.jpg" /></a>
                <a href="https://pics.dmm.co.jp/digital/video/ssis001/ssis001jp-1.jpg">
                  <img src="//pics.dmm.co.jp/digital/video/ssis001/ssis001-1.jpg" />
                </a>
                <a href="https://pics.dmm.co.jp/digital/video/ssis001/ssis001jp-1.jpg">
                  <img src="//pics.dmm.co.jp/digital/video/ssis001/ssis001-1.jpg" />
                </a>
                <a href="javascript:void(0)">
                  <img data-src="//pics.dmm.co.jp/digital/video/ssis001/ssis001-2.jpg" />
                </a>
              </div>
            </body></html>
        """.trimIndent()
        val detail = CatalogParser.parseVideoDetail(Jsoup.parse(html), "javli001", baseOrigin)
        assertEquals(2, detail.previewImages.size)
        assertEquals("https://pics.dmm.co.jp/digital/video/ssis001/ssis001-1.jpg", detail.previewImages[0].thumbUrl)
        assertEquals("https://pics.dmm.co.jp/digital/video/ssis001/ssis001jp-1.jpg", detail.previewImages[0].fullUrl)
        assertEquals("https://pics.dmm.co.jp/digital/video/ssis001/ssis001-2.jpg", detail.previewImages[1].thumbUrl)
        assertEquals("https://pics.dmm.co.jp/digital/video/ssis001/ssis001jp-2.jpg", detail.previewImages[1].fullUrl)
    }
}
