package com.javlib.forum.data.network

import com.javlib.forum.data.model.ComboLookupOption
import com.javlib.forum.data.model.ComboSearchDraft
import com.javlib.forum.data.model.NamedRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogComboSearchTest {

    @Test
    fun comboDraftBuildsExactPostFormAndSummaryKeyword() {
        val empty = ComboSearchDraft()
        assertFalse(empty.hasAnyCriteria())
        assertEquals("", empty.buildSummaryKeyword())

        val draft = ComboSearchDraft(
            title = "  test  ",
            startYear = "2024",
            startMonth = "1",
            endYear = "2026",
            endMonth = "",
            minRating = 6,
            maxRating = 9,
            director = ComboLookupOption("6311", "BAB"),
            maker = ComboLookupOption("76", "WANZ"),
            label = ComboLookupOption("10552", "BD-WANZ"),
            genres = listOf(NamedRef("72", "69"), NamedRef("190", "3D"), NamedRef("88", "Extra")),
            casts = listOf(ComboLookupOption("318", "Cast A"), ComboLookupOption("319", "Cast B"))
        )

        assertTrue(draft.hasAnyCriteria())
        val expectedSummary =
            "|影片名称=test||发行日期=2024-1~2026-||使用者评价=6~9|" +
                "|导演=BAB||制作商=WANZ||发行商=BD-WANZ|" +
                "|类别=69||类别=3D||演员=Cast A||演员=Cast B|"
        assertEquals(expectedSummary, draft.buildSummaryKeyword())

        val form = draft.toPostForm()
        assertEquals(15, form.size)
        assertEquals("test", form["title"])
        assertEquals("2024", form["start_year"])
        assertEquals("1", form["start_month"])
        assertEquals("2026", form["end_year"])
        assertEquals("", form["end_month"])
        assertEquals("6", form["min_rating"])
        assertEquals("9", form["max_rating"])
        assertEquals("6311", form["director"])
        assertEquals("76", form["maker"])
        assertEquals("10552", form["label"])
        assertEquals("72", form["genre1"])
        assertEquals("190", form["genre2"])
        assertEquals("318", form["cast1"])
        assertEquals("319", form["cast2"])
        assertEquals(expectedSummary, form["data"])
    }

    @Test
    fun parseSearchAjaxResponseHandlesSuccessCooldownLoginAndErrors() {
        val ok = parseSearchAjaxResponse("""{"ERROR":1,"URL":"vl_searchbycombo.php","ID":12000098,"DELAY":999}""")
        assertTrue(ok.ok)
        assertEquals("vl_searchbycombo.php", ok.url)
        assertEquals("12000098", ok.searchId)

        val cooldown = parseSearchAjaxResponse("""{"ERROR":-3,"URL":"","ID":0,"DELAY":67}""")
        assertFalse(cooldown.ok)
        assertEquals(67, cooldown.cooldownSeconds)
        assertTrue(cooldown.message.contains("67"))

        val login = parseSearchAjaxResponse("""{"ERROR":-99}""")
        assertFalse(login.ok)
        assertTrue(login.needsLogin)

        val bad = parseSearchAjaxResponse("{invalid")
        assertFalse(bad.ok)
    }

    @Test
    fun parseComboLookupResponseParsesQueueAndFiltersInvalid() {
        val ok = parseComboLookupResponse(
            """{"ERROR":1,"Queue":[{"key":"6311","value":"BAB"},{"key":"","value":"Skip"}]}"""
        )
        assertEquals(listOf(ComboLookupOption("6311", "BAB")), ok)

        assertTrue(parseComboLookupResponse("""{"ERROR":0,"Queue":[]}""").isEmpty())
        assertTrue(parseComboLookupResponse("{bad").isEmpty())
    }
}
