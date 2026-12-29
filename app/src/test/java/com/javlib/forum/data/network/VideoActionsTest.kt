package com.javlib.forum.data.network

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoActionsTest {

    @Test
    fun parseVideoAjaxIdExtractsScriptVarOrFallsBack() {
        val withStringVar = Jsoup.parse(
            """<html><head><script>var ${'$'}ajaxid = "javme3ylyi";</script></head><body></body></html>"""
        )
        assertEquals("javme3ylyi", CatalogParser.parseVideoAjaxId(withStringVar, "fallback1"))

        val withNumericVar = Jsoup.parse(
            """<html><body><script>${'$'}ajaxid=12345;</script></body></html>"""
        )
        assertEquals("12345", CatalogParser.parseVideoAjaxId(withNumericVar, "fallback2"))

        val withoutVar = Jsoup.parse("<html><body><p>no script</p></body></html>")
        assertEquals("fallback3", CatalogParser.parseVideoAjaxId(withoutVar, "fallback3"))
    }

    @Test
    fun parseVideoUserStatusParsesButtonsCountsAndCheckedScore() {
        val doc = Jsoup.parse(
            """
            <html><body>
              <div id="video_favorite_edit">
                <span id="subscribed" class="favoritetype">
                  <button type="button" class="smalldarkbutton">我想要</button>
                  (<a href="userswanted.php?v=jav1">79</a> 个使用者想要)
                </span>
                <span id="watched" class="favoritetype">
                  <button type="button" class="smallbutton">看过了</button>
                  (<a href="userswatched.php?v=jav1">49</a> 个使用者看过)
                </span>
                <span id="owned" class="favoritetype">
                  <button type="button" class="smalldarkbutton">已拥有</button>
                  (<a href="usersowned.php?v=jav1">36</a> 个使用者拥有)
                </span>
              </div>
              <div id="video_review">
                <input type="radio" name="score" value="7" />
                <input type="radio" name="score" value="8" checked="checked" />
              </div>
            </body></html>
            """.trimIndent()
        )

        val status = CatalogParser.parseVideoUserStatus(doc)
        assertTrue(status.wanted)
        assertEquals(79, status.wantedCount)
        assertFalse(status.watched)
        assertEquals(49, status.watchedCount)
        assertTrue(status.owned)
        assertEquals(36, status.ownedCount)
        assertEquals(8, status.userScore)
    }

    @Test
    fun parseVideoFavoriteAjaxResponseHandlesSuccessLoginAndErrors() {
        val ok = parseVideoFavoriteAjaxResponse("""{"ERROR":1}""")
        assertTrue(ok.ok)
        assertFalse(ok.needsLogin)

        val login = parseVideoFavoriteAjaxResponse("""{"ERROR":-2}""")
        assertFalse(login.ok)
        assertTrue(login.needsLogin)

        val failed = parseVideoFavoriteAjaxResponse("""{"ERROR":0}""")
        assertFalse(failed.ok)
        assertFalse(failed.needsLogin)

        val malformed = parseVideoFavoriteAjaxResponse("{bad")
        assertFalse(malformed.ok)
    }

    @Test
    fun parseVideoRatingAjaxResponseHandlesScoreScalingAndErrors() {
        val ok = parseVideoRatingAjaxResponse("""{"ERROR":1,"SCORE":"87.5"}""")
        assertTrue(ok.ok)
        assertEquals("8.75", ok.updatedScore)

        val okNoScore = parseVideoRatingAjaxResponse("""{"ERROR":1}""")
        assertTrue(okNoScore.ok)
        assertNull(okNoScore.updatedScore)

        val rateLimited = parseVideoRatingAjaxResponse("""{"ERROR":-6}""")
        assertFalse(rateLimited.ok)
        assertFalse(rateLimited.needsLogin)

        val login = parseVideoRatingAjaxResponse("""{"ERROR":-21}""")
        assertFalse(login.ok)
        assertTrue(login.needsLogin)
    }
}
